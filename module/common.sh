#!/system/bin/sh
# MODDIR は呼び出し元で設定する。設定値や保存ファイルはスクリプトとして読み込まない。
CONF_DIR=/data/adb/m08_smooth_tune
CONF_FILE="$CONF_DIR/config.conf"
APPLY_LOCK="$MODDIR/.apply.lock"
WATCH_LOCK="$MODDIR/.watch.lock"
PIDFILE="$MODDIR/.watch.pid"
SETTINGS_STAMP="$MODDIR/.settings_stamp"
SETTINGS_XML=/data/system/users/0/settings_system.xml
PAUSED="$MODDIR/.restored"
FAILURES=0
FEATURES="uclamp_rt_tune uclamp_top_app_tune uclamp_fg_tune core_ctl_big_unisolate core_ctl_up_thres
vm_swappiness vm_vfs_watermark zram_page_cluster vm_dirty_tune app_freezer_tune
thermal_cap_relax app_opt_cpu_unlock app_opt_rr_unlock sf_60hz_guard sf_60hz_duration
sf_60hz_cpupolicy sf_latch_unsignaled sf_90hz_timing sleep_notif_fix soft_reboot_keep"

failed() {
    FAILURES=$((FAILURES + 1))
    echo "失敗: $1" >&2
}

module_enabled() {
    [ -d "$MODDIR" ] && [ ! -e "$MODDIR/disable" ] && [ ! -e "$MODDIR/remove" ] &&
        [ ! -e "$MODDIR/.uninstalling" ]
}

watch_needed() {
    [ "$soft_reboot_keep" = 1 ] || [ "$sf_60hz_guard" = 1 ]
}

set_feature_defaults() {
    for feature in $FEATURES; do
        eval "$feature=$1"
    done
    max_cached_processes=32
}

set_option() {
    case "$1" in
        max_cached_processes)
            case "$2" in 0|16|24|32|48|64) max_cached_processes=$2; return 0 ;; esac ;;
        *)
            case "$2" in 0|1) ;; *) return 1 ;; esac
            for feature in $FEATURES; do
                # 評価に渡す変数名は固定リストのものだけに限る。
                if [ "$feature" = "$1" ]; then
                    eval "$feature=$2"
                    return 0
                fi
            done ;;
    esac
    return 1
}

load_config() {
    set_feature_defaults 1
    [ -f "$CONF_FILE" ] || return 0
    [ -r "$CONF_FILE" ] || return 1
    # 行の並びにかかわらず、統合キーを展開してから個別キーを優先する。
    while IFS='=' read -r key value || [ -n "$key" ]; do
        case "$value" in 0|1) ;; *) continue ;; esac
        case "$key" in
            uclamp_tune) uclamp_rt_tune=$value; uclamp_top_app_tune=$value; uclamp_fg_tune=$value ;;
            core_ctl_tune) core_ctl_big_unisolate=$value; core_ctl_up_thres=$value ;;
            vm_tune) vm_swappiness=$value; vm_vfs_watermark=$value ;;
            memory_diet)
                zram_page_cluster=$value; vm_dirty_tune=$value; app_freezer_tune=$value
                max_cached_processes=$((value * 32)) ;;
            sf_60hz_timing) sf_60hz_duration=$value; sf_60hz_cpupolicy=$value; sf_latch_unsignaled=$value ;;
        esac
    done < "$CONF_FILE" || return 1
    while IFS='=' read -r key value || [ -n "$key" ]; do
        set_option "$key" "$value" || continue
    done < "$CONF_FILE"
}

save_config() {
    mkdir -p "$CONF_DIR" || return 1
    for feature in $FEATURES max_cached_processes; do
        eval "option_value=\$$feature"
        printf '%s=%s\n' "$feature" "$option_value" || return 1
    done > "$CONF_DIR/.config.tmp.$$" &&
        chmod 0600 "$CONF_DIR/.config.tmp.$$" &&
        mv -f "$CONF_DIR/.config.tmp.$$" "$CONF_FILE"
}

# PID 再利用時に別のプロセスを所有者と誤認しない。
owns_script() {
    case "$1" in ''|0|*[!0-9]*) return 1 ;; esac
    [ -r "/proc/$1/cmdline" ] &&
        tr '\0' '\n' < "/proc/$1/cmdline" 2>/dev/null | grep -Fxq "$MODDIR/$2"
}

is_watch_pid() {
    owns_script "$1" watch.sh
}

lock_owner_alive() {
    if [ "$1" = "$WATCH_LOCK" ]; then
        is_watch_pid "$2"
    else
        owns_script "$2" apply.sh || owns_script "$2" uninstall.sh
    fi
}

acquire_lock() {
    local directory="$1" limit="$2" attempts=0 holder empty_count=0
    while [ "$attempts" -lt "$limit" ]; do
        if mkdir "$directory" 2>/dev/null; then
            # 作成直後に中断された場合も、別の所有者が公開した PID を上書きしない。
            if (set -C; printf '%s\n' "$$" > "$directory/pid"); then
                return 0
            fi
        fi
        attempts=$((attempts + 1))
        holder=$(cat "$directory/pid" 2>/dev/null)
        if [ -z "$holder" ]; then
            empty_count=$((empty_count + 1))
            if [ "$empty_count" -lt 10 ]; then
                sleep 0.2
                continue
            fi
        elif lock_owner_alive "$directory" "$holder"; then
            [ "$directory" = "$WATCH_LOCK" ] && return 2
            empty_count=0
            sleep 0.2
            continue
        fi
        # 元のディレクトリ内で再照合する。空でない新しいロックは削除しない。
        (
            cd "$directory" 2>/dev/null || exit 1
            [ "$(cat pid 2>/dev/null)" = "$holder" ] || exit 1
            [ ! -f pid ] || rm pid || exit 1
        ) && rmdir "$directory" 2>/dev/null
        empty_count=0
    done
    echo "ロック取得失敗: $directory" >&2
    return 1
}

release_lock() {
    if [ "$(cat "$1/pid" 2>/dev/null)" = "$$" ]; then
        rm -f "$1/pid" && rmdir "$1"
    fi
}

stop_watchdog() {
    local watch_pid attempts=0
    watch_pid=$(cat "$PIDFILE" 2>/dev/null)
    if is_watch_pid "$watch_pid"; then
        kill "$watch_pid" 2>/dev/null || ! is_watch_pid "$watch_pid"
        # 直後に再度 ON にされたとき、終了待ちの旧プロセスを稼働中と誤認しない。
        while is_watch_pid "$watch_pid"; do
            [ "$attempts" -lt 20 ] || return 1
            attempts=$((attempts + 1))
            sleep 0.1
        done
    fi
}

get_system_server_pid() {
    pidof system_server 2>/dev/null | cut -d' ' -f1
}

wait_android_ready() {
    local remaining=$1
    while [ "$remaining" -gt 0 ]; do
        if [ "$2" != restore ]; then
            module_enabled && [ ! -e "$PAUSED" ] || return 1
        fi
        if [ "$(getprop sys.boot_completed)" = 1 ] && [ -n "$(get_system_server_pid)" ] &&
            settings --user 0 get system peak_refresh_rate </dev/null >/dev/null 2>&1; then
            return 0
        fi
        remaining=$((remaining - 1))
        sleep 1
    done
    echo "Android の起動待ちがタイムアウトしました" >&2
    return 1
}

# 起動初期は setprop を使わず、通知を発生させない resetprop のみを使う。
set_sf_prop() {
    if [ -x /data/adb/ksu/bin/resetprop ]; then
        /data/adb/ksu/bin/resetprop -n "$1" "$2"
    elif [ -x /data/adb/ksud ]; then
        /data/adb/ksud resetprop -n "$1" "$2"
    elif command -v resetprop >/dev/null 2>&1; then
        resetprop -n "$1" "$2"
    else
        [ "$EARLY_BOOT" != 1 ] && setprop "$1" "$2"
    fi || failed "$1"
}

apply_sf() {
    local duration60=23600000 duration90=19200000 policy=88 mml=88 stage
    [ "$sf_60hz_duration" = 1 ] && duration60=15600000
    [ "$sf_90hz_timing" = 1 ] && duration90=13100000
    if [ "$sf_60hz_cpupolicy" = 1 ]; then
        policy=160
        mml=180
    fi
    for stage in late early earlyGl; do
        set_sf_prop "vendor.debug.sf.dynamic_duration.sf.$stage.60" "$duration60"
        set_sf_prop "vendor.debug.sf.dynamic_duration.sf.$stage.90" "$duration90"
    done
    set_sf_prop vendor.debug.sf.cpupolicy.min_60_mml "$mml"
    set_sf_prop vendor.debug.sf.cpupolicy.min_60 "$policy"
    set_sf_prop debug.sf.latch_unsignaled "$sf_latch_unsignaled"
}
