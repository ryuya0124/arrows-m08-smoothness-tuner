#!/system/bin/sh
# ソフトリブート（system_server 再起動）・設定リセット・60Hz 切替を低負荷監視する
# フルリブート時はカーネルごと初期化されるため効果は完全に外れる

MODDIR=${0%/*}
CONF_FILE="/data/adb/m08_smooth_tune/config.conf"
PIDFILE="$MODDIR/.watch.pid"
LOCKDIR="$MODDIR/.watch.lock"
SETTINGS_STAMP="$MODDIR/.settings_stamp"
SETTINGS_XML="/data/system/users/0/settings_system.xml"

is_watch_pid() {
    _pid=$1
    case "$_pid" in ''|*[!0-9]*) return 1 ;; esac
    [ -r "/proc/$_pid/cmdline" ] || return 1
    _cmdline=$(tr '\0' ' ' < "/proc/$_pid/cmdline" 2>/dev/null || true)
    case "$_cmdline" in *watch.sh*) return 0 ;; *) return 1 ;; esac
}

cleanup_watch() {
    rm -f "$PIDFILE.$$.tmp"
    # 停止要求の後に新しい監視プロセスが起動している場合は、そのロックを残す。
    if [ "$(cat "$PIDFILE" 2>/dev/null)" = "$$" ]; then
        rm -f "$PIDFILE"
        rm -rf "$LOCKDIR"
    fi
}

# 既存の watch.sh が生きている場合は重複起動せず終了する
if ! mkdir "$LOCKDIR" 2>/dev/null; then
    old_pid=$(cat "$PIDFILE" 2>/dev/null || true)
    if [ -z "$old_pid" ]; then
        # 別の監視プロセスがロック取得直後に PID を公開するのを待つ。
        sleep 0.1
        old_pid=$(cat "$PIDFILE" 2>/dev/null || true)
    fi
    if [ -n "$old_pid" ] && [ "$old_pid" != "$$" ] && is_watch_pid "$old_pid"; then
        exit 0
    fi
    [ "$(cat "$PIDFILE" 2>/dev/null)" = "$old_pid" ] || exit 0
    rm -f "$PIDFILE" 2>/dev/null || true
    rm -rf "$LOCKDIR" 2>/dev/null || true
    mkdir "$LOCKDIR" 2>/dev/null || exit 0
fi

trap 'cleanup_watch' EXIT
trap 'exit 0' INT TERM HUP
printf "%s\n" "$$" > "$PIDFILE.$$.tmp" && mv -f "$PIDFILE.$$.tmp" "$PIDFILE" || exit 1

load_flags() {
    uclamp_rt_tune=1
    uclamp_top_app_tune=1
    uclamp_fg_tune=1
    core_ctl_big_unisolate=1
    vm_swappiness=1
    zram_page_cluster=1
    sf_60hz_guard=1
    soft_reboot_keep=1
    [ -f "$CONF_FILE" ] || return 0
    while IFS='=' read -r k v; do
        case "$k" in
            uclamp_tune)
                case "$v" in 0|1) uclamp_rt_tune="$v"; uclamp_top_app_tune="$v"; uclamp_fg_tune="$v" ;; esac
                ;;
            core_ctl_tune)
                case "$v" in 0|1) core_ctl_big_unisolate="$v" ;; esac
                ;;
            vm_tune)
                case "$v" in 0|1) vm_swappiness="$v" ;; esac
                ;;
            memory_diet)
                case "$v" in 0|1) zram_page_cluster="$v" ;; esac
                ;;
            uclamp_rt_tune|uclamp_top_app_tune|uclamp_fg_tune|core_ctl_big_unisolate|vm_swappiness|zram_page_cluster|sf_60hz_guard|soft_reboot_keep)
                case "$v" in 0|1) eval "$k=$v" ;; esac
                ;;
        esac
    done < "$CONF_FILE"
}

get_system_server_pid() {
    pidof system_server 2>/dev/null | cut -d' ' -f1
}

wait_android_ready() {
    w=0
    while [ "$w" -lt 60 ]; do
        [ -f "$MODDIR/disable" ] || [ -f "$MODDIR/remove" ] || [ ! -d "$MODDIR" ] && exit 0
        if [ "$(getprop sys.boot_completed 2>/dev/null)" = "1" ]; then
            ss=$(get_system_server_pid)
            [ -n "$ss" ] && return 0
        fi
        w=$((w + 1))
        sleep 1
    done
    return 0
}

check_drift() {
    # 有効な個別項目だけをシェル組み込み read でチェックし、通常時の fork をゼロに保つ
    if [ "$uclamp_rt_tune" = "1" ]; then
        read -r v < /proc/sys/kernel/sched_util_clamp_min_rt_default 2>/dev/null && [ "$v" != "384" ] && return 0
    fi
    if [ "$uclamp_top_app_tune" = "1" ]; then
        read -r v < /dev/cpuctl/top-app/cpu.uclamp.latency_sensitive 2>/dev/null && [ "$v" != "1" ] && return 0
    fi
    if [ "$uclamp_fg_tune" = "1" ]; then
        read -r v < /dev/cpuctl/foreground/cpu.uclamp.latency_sensitive 2>/dev/null && [ "$v" != "1" ] && return 0
        read -r v < /dev/cpuctl/foreground/cpu.uclamp.min 2>/dev/null && [ "$v" = "0.00" ] && return 0
    fi
    if [ "$core_ctl_big_unisolate" = "1" ]; then
        read -r v < /sys/devices/system/cpu/cpu7/core_ctl/min_cpus 2>/dev/null && [ "$v" != "1" ] && return 0
    fi
    if [ "$vm_swappiness" = "1" ]; then
        read -r v < /proc/sys/vm/swappiness 2>/dev/null && [ "$v" != "40" ] && return 0
    fi
    if [ "$zram_page_cluster" = "1" ]; then
        read -r v < /proc/sys/vm/page-cluster 2>/dev/null && [ "$v" != "0" ] && return 0
    fi
    return 1
}

ss_pid=$(get_system_server_pid)

while true; do
    sleep 10

    # モジュール無効化・削除時は自動終了
    if [ -f "$MODDIR/disable" ] || [ -f "$MODDIR/remove" ] || [ ! -d "$MODDIR" ]; then
        exit 0
    fi

    load_flags
    if [ "$soft_reboot_keep" = "0" ]; then
        exit 0
    fi

    # ソフトリブート（system_server の PID 消滅・変更）を検知
    if [ -z "$ss_pid" ] || [ ! -d "/proc/$ss_pid" ]; then
        wait_android_ready
        sleep 2
        ss_pid=$(get_system_server_pid)
        sh "$MODDIR/apply.sh" "soft-reboot"
        # ソフトリブート後のフレームワーク初期化による上書きを吸収するため 15 秒後にも追い適用
        sleep 15
        [ -f "$MODDIR/disable" ] || [ -f "$MODDIR/remove" ] || [ ! -d "$MODDIR" ] && exit 0
        sh "$MODDIR/apply.sh" "soft-reboot-settle"
        continue
    fi

    # 画面設定（60Hz / 120Hz）の変更を fork ゼロの -nt 比較で検知
    if [ "$sf_60hz_guard" = "1" ] && [ -f "$SETTINGS_XML" ] && [ "$SETTINGS_XML" -nt "$SETTINGS_STAMP" ]; then
        sh "$MODDIR/apply.sh" "display-setting-change"
        continue
    fi

    # sysfs / sysctl 値のリセットを検知した場合は再適用
    if check_drift; then
        sh "$MODDIR/apply.sh" "drift-restore"
    fi
done
