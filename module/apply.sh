#!/system/bin/sh
# arrows M08 (MT6897) 向け全項目・完全個別 ON/OFF 対応チューニング適用スクリプト

MODDIR=${0%/*}
LOG="$MODDIR/last_apply.log"
CONF_DIR="/data/adb/m08_smooth_tune"
CONF_FILE="$CONF_DIR/config.conf"
TMP_CONF="$CONF_DIR/.config.conf.tmp.$$"
TMP_APPOPT="$MODDIR/app_opt_safe.xml.tmp.$$"
APPLY_LOCK="$MODDIR/.apply.lock"
APPLY_LOCK_HELD=0
REASON=${1:-manual}
MANAGED_MIN_FLAG="$MODDIR/.managed_min_rr"
SETTINGS_STAMP="$MODDIR/.settings_stamp"
SETTINGS_XML="/data/system/users/0/settings_system.xml"

# 既定値（全 20 個別トグル＋キャッシュプロセス上限）
uclamp_rt_tune=1
uclamp_top_app_tune=1
uclamp_fg_tune=1
core_ctl_big_unisolate=1
core_ctl_up_thres=1
vm_swappiness=1
vm_vfs_watermark=1
zram_page_cluster=1
vm_dirty_tune=1
app_freezer_tune=1
thermal_cap_relax=1
app_opt_cpu_unlock=1
app_opt_rr_unlock=1
sf_60hz_guard=1
sf_60hz_duration=1
sf_60hz_cpupolicy=1
sf_latch_unsignaled=1
sf_90hz_timing=1
sleep_notif_fix=1
soft_reboot_keep=1
max_cached_processes=32

is_watch_pid() {
    _pid=$1
    case "$_pid" in ''|*[!0-9]*) return 1 ;; esac
    [ -r "/proc/$_pid/cmdline" ] || return 1
    _cmdline=$(tr '\0' ' ' < "/proc/$_pid/cmdline" 2>/dev/null || true)
    case "$_cmdline" in *watch.sh*) return 0 ;; *) return 1 ;; esac
}

is_apply_pid() {
    _pid=$1
    case "$_pid" in ''|*[!0-9]*) return 1 ;; esac
    [ -r "/proc/$_pid/cmdline" ] || return 1
    _cmdline=$(tr '\0' ' ' < "/proc/$_pid/cmdline" 2>/dev/null || true)
    case "$_cmdline" in *apply.sh*) return 0 ;; *) return 1 ;; esac
}

remove_stale_apply_lock() {
    # 調べたディレクトリ内で PID を再確認し、他の待機者が取り直したロックを削除しない。
    (
        cd "$APPLY_LOCK" 2>/dev/null || exit 1
        if [ -f pid ]; then
            [ "$(cat pid 2>/dev/null)" = "$1" ] || exit 1
            rm pid 2>/dev/null || exit 1
        fi
    ) && rmdir "$APPLY_LOCK" 2>/dev/null
}

acquire_apply_lock() {
    attempts=0
    while :; do
        # 回収と再取得が重なっても、先に公開された所有者の PID は上書きしない。
        if mkdir "$APPLY_LOCK" 2>/dev/null && (set -C; printf "%s\n" "$$" > "$APPLY_LOCK/pid"); then
            APPLY_LOCK_HELD=1
            return 0
        fi
        if [ "$attempts" -ge 100 ]; then
            echo "apply.sh: 適用ロックを取得できませんでした" >&2
            return 1
        fi
        attempts=$((attempts + 1))
        holder_pid=$(cat "$APPLY_LOCK/pid" 2>/dev/null || true)
        if [ -z "$holder_pid" ]; then
            sleep 0.2
            holder_pid=$(cat "$APPLY_LOCK/pid" 2>/dev/null || true)
            [ -n "$holder_pid" ] && continue
        elif [ "$holder_pid" != "$$" ] && is_apply_pid "$holder_pid"; then
            sleep 0.2
            continue
        fi
        remove_stale_apply_lock "$holder_pid" || true
    done
}

release_apply_lock() {
    rm -f "$TMP_APPOPT" "$TMP_CONF" 2>/dev/null || true
    if [ "$APPLY_LOCK_HELD" = "1" ] && [ "$(cat "$APPLY_LOCK/pid" 2>/dev/null)" = "$$" ]; then
        rm -rf "$APPLY_LOCK"
        APPLY_LOCK_HELD=0
    fi
}

ensure_config() {
    mkdir -p "$CONF_DIR" || return 1
    if [ ! -f "$CONF_FILE" ]; then
        cat <<'EOF' > "$TMP_CONF" || return 1
uclamp_rt_tune=1
uclamp_top_app_tune=1
uclamp_fg_tune=1
core_ctl_big_unisolate=1
core_ctl_up_thres=1
vm_swappiness=1
vm_vfs_watermark=1
zram_page_cluster=1
vm_dirty_tune=1
app_freezer_tune=1
thermal_cap_relax=1
app_opt_cpu_unlock=1
app_opt_rr_unlock=1
sf_60hz_guard=1
sf_60hz_duration=1
sf_60hz_cpupolicy=1
sf_latch_unsignaled=1
sf_90hz_timing=1
sleep_notif_fix=1
soft_reboot_keep=1
max_cached_processes=32
EOF
        chmod 0644 "$TMP_CONF" || return 1
        # 既定値の準備中にアプリが設定を保存した場合は、そちらを優先する。
        if [ ! -f "$CONF_FILE" ]; then
            mv -f "$TMP_CONF" "$CONF_FILE" || return 1
        fi
    fi

    # 1パス目：旧バージョンの統合キーからの移行互換
    while IFS='=' read -r k v; do
        case "$k" in
            uclamp_tune)
                case "$v" in 0|1) uclamp_rt_tune="$v"; uclamp_top_app_tune="$v"; uclamp_fg_tune="$v" ;; esac
                ;;
            core_ctl_tune)
                case "$v" in 0|1) core_ctl_big_unisolate="$v"; core_ctl_up_thres="$v" ;; esac
                ;;
            vm_tune)
                case "$v" in 0|1) vm_swappiness="$v"; vm_vfs_watermark="$v" ;; esac
                ;;
            memory_diet)
                case "$v" in 0|1) zram_page_cluster="$v"; vm_dirty_tune="$v"; app_freezer_tune="$v" ;; esac
                ;;
            sf_60hz_timing)
                case "$v" in 0|1) sf_60hz_duration="$v"; sf_60hz_cpupolicy="$v"; sf_latch_unsignaled="$v" ;; esac
                ;;
        esac
    done < "$CONF_FILE"

    # 2パス目：許可された個別キー（0/1 およびキャッシュ上限値）を読み込む
    while IFS='=' read -r k v; do
        case "$k" in
            uclamp_rt_tune|uclamp_top_app_tune|uclamp_fg_tune|core_ctl_big_unisolate|core_ctl_up_thres|vm_swappiness|vm_vfs_watermark|zram_page_cluster|vm_dirty_tune|app_freezer_tune|thermal_cap_relax|app_opt_cpu_unlock|app_opt_rr_unlock|sf_60hz_guard|sf_60hz_duration|sf_60hz_cpupolicy|sf_latch_unsignaled|sf_90hz_timing|sleep_notif_fix|soft_reboot_keep)
                case "$v" in
                    0|1) eval "$k=$v" ;;
                esac
                ;;
            max_cached_processes)
                case "$v" in
                    0|16|24|32|48|64) max_cached_processes="$v" ;;
                esac
                ;;
        esac
    done < "$CONF_FILE"
}

write_val() {
    [ -f "$1" ] || return 0
    printf "%s" "$2" > "$1" 2>/dev/null || true
}

set_prop_safe() {
    if [ -x /data/adb/ksu/bin/resetprop ]; then
        /data/adb/ksu/bin/resetprop -n "$1" "$2" 2>/dev/null || /data/adb/ksu/bin/resetprop "$1" "$2" 2>/dev/null || true
    elif [ -x /data/adb/ksud ]; then
        /data/adb/ksud resetprop "$1" "$2" 2>/dev/null || true
    else
        setprop "$1" "$2" 2>/dev/null || true
    fi
}

sync_60hz_guard() {
    if [ "$sf_60hz_guard" = "1" ]; then
        peak=$(settings --user 0 get system peak_refresh_rate </dev/null 2>/dev/null)
        min=$(settings --user 0 get system min_refresh_rate </dev/null 2>/dev/null)
        changed=0
        case "$peak" in
            60|60.0|60.00*)
                if [ -z "$min" ] || [ "$min" = "null" ] || [ "$min" = "0" ] || [ "$min" = "0.0" ]; then
                    settings --user 0 put system min_refresh_rate 60.0 </dev/null >/dev/null 2>&1 || true
                    : > "$MANAGED_MIN_FLAG"
                    changed=1
                fi
                ;;
            *)
                if [ -f "$MANAGED_MIN_FLAG" ]; then
                    settings --user 0 delete system min_refresh_rate </dev/null >/dev/null 2>&1 || true
                    rm -f "$MANAGED_MIN_FLAG"
                    changed=1
                fi
                ;;
        esac
        [ "$changed" = "1" ] && sleep 1
    else
        if [ -f "$MANAGED_MIN_FLAG" ]; then
            settings --user 0 delete system min_refresh_rate </dev/null >/dev/null 2>&1 || true
            rm -f "$MANAGED_MIN_FLAG"
            sleep 1
        fi
    fi
    [ -f "$SETTINGS_XML" ] && touch -r "$SETTINGS_XML" "$SETTINGS_STAMP" 2>/dev/null || touch "$SETTINGS_STAMP" 2>/dev/null || true
}

manage_watchdog() {
    wpid=$(cat "$MODDIR/.watch.pid" 2>/dev/null || true)
    if [ -z "$wpid" ] && [ -d "$MODDIR/.watch.lock" ]; then
        sleep 0.1
        wpid=$(cat "$MODDIR/.watch.pid" 2>/dev/null || true)
    fi
    if [ "$soft_reboot_keep" = "1" ]; then
        if ! is_watch_pid "$wpid"; then
            rm -f "$MODDIR/.watch.pid"
            rm -rf "$MODDIR/.watch.lock"
            setsid sh "$MODDIR/watch.sh" </dev/null >/dev/null 2>&1 &
            sleep 0.2
        fi
    else
        if is_watch_pid "$wpid"; then
            kill "$wpid" 2>/dev/null || true
        fi
        rm -f "$MODDIR/.watch.pid"
        rm -rf "$MODDIR/.watch.lock"
    fi
}

trap 'release_apply_lock' EXIT
trap 'exit 1' INT TERM HUP
acquire_apply_lock || exit 1
ensure_config || exit 1

{
    echo "[$(date '+%Y-%m-%d %H:%M:%S')] m08_smooth_tune apply start (reason=$REASON)"

    # 1. uclamp 個別最適化（RT / top-app / foreground）
    if [ "$uclamp_rt_tune" = "1" ]; then
        write_val /proc/sys/kernel/sched_util_clamp_min_rt_default 384
    else
        write_val /proc/sys/kernel/sched_util_clamp_min_rt_default 0
    fi

    if [ "$uclamp_top_app_tune" = "1" ]; then
        write_val /dev/cpuctl/top-app/cpu.uclamp.latency_sensitive 1
        write_val /dev/cpuctl/top-app/cpu.uclamp.min 15
    else
        write_val /dev/cpuctl/top-app/cpu.uclamp.latency_sensitive 0
        write_val /dev/cpuctl/top-app/cpu.uclamp.min 0
    fi

    if [ "$uclamp_fg_tune" = "1" ]; then
        write_val /dev/cpuctl/foreground/cpu.uclamp.latency_sensitive 1
        write_val /dev/cpuctl/foreground/cpu.uclamp.min 20
    else
        write_val /dev/cpuctl/foreground/cpu.uclamp.latency_sensitive 0
        write_val /dev/cpuctl/foreground/cpu.uclamp.min 0
    fi

    # 2. core_ctl 個別最適化（Big コア隔離解除 / コア移行しきい値）
    if [ "$core_ctl_big_unisolate" = "1" ]; then
        write_val /sys/devices/system/cpu/cpu7/core_ctl/min_cpus 1
    else
        write_val /sys/devices/system/cpu/cpu7/core_ctl/min_cpus 0
    fi

    if [ "$core_ctl_up_thres" = "1" ]; then
        write_val /sys/devices/system/cpu/cpu4/core_ctl/up_thres 70
        write_val /sys/devices/system/cpu/cpu0/core_ctl/up_thres 70
    else
        write_val /sys/devices/system/cpu/cpu4/core_ctl/up_thres 100
        write_val /sys/devices/system/cpu/cpu0/core_ctl/up_thres 80
    fi

    # 3. メモリ・ZRAM・ダイエット個別最適化
    if [ "$vm_swappiness" = "1" ]; then
        write_val /proc/sys/vm/swappiness 40
    else
        write_val /proc/sys/vm/swappiness 100
    fi

    if [ "$vm_vfs_watermark" = "1" ]; then
        write_val /proc/sys/vm/vfs_cache_pressure 60
        write_val /proc/sys/vm/watermark_scale_factor 30
    else
        write_val /proc/sys/vm/vfs_cache_pressure 100
        write_val /proc/sys/vm/watermark_scale_factor 95
    fi

    if [ "$zram_page_cluster" = "1" ]; then
        write_val /proc/sys/vm/page-cluster 0
    else
        write_val /proc/sys/vm/page-cluster 3
    fi

    if [ "$vm_dirty_tune" = "1" ]; then
        write_val /proc/sys/vm/dirty_background_ratio 5
        write_val /proc/sys/vm/dirty_ratio 15
        write_val /proc/sys/vm/extra_free_kbytes 49152
        write_val /proc/sys/vm/stat_interval 10
    else
        write_val /proc/sys/vm/dirty_background_ratio 10
        write_val /proc/sys/vm/dirty_ratio 20
        write_val /proc/sys/vm/extra_free_kbytes 24300
        write_val /proc/sys/vm/stat_interval 1
    fi

    if [ "$app_freezer_tune" = "1" ]; then
        settings put global cached_apps_freezer enabled </dev/null >/dev/null 2>&1 || true
    else
        settings put global cached_apps_freezer device_default </dev/null >/dev/null 2>&1 || true
    fi

    # キャッシュプロセス上限の個別指定（0=端末標準 80、16/24/32/48/64=指定値）
    case "$max_cached_processes" in
        16|24|32|48|64)
            device_config put activity_manager max_cached_processes "$max_cached_processes" </dev/null >/dev/null 2>&1 || true
            ;;
        *)
            device_config delete activity_manager max_cached_processes </dev/null >/dev/null 2>&1 || true
            ;;
    esac

    # 4. 常温 10℃ / 36℃ の過剰な CPU キャップのみ緩和（HW保護・Tj 85℃・42℃以上の段階制御は完全維持）
    SRC_THERMAL=/vendor/etc/thermal/thermal.conf
    STOCK_THERMAL="$MODDIR/thermal_stock.conf"
    MOD_THERMAL="$MODDIR/thermal_safe.conf"
    if [ "$thermal_cap_relax" = "1" ]; then
        if [ -f "$SRC_THERMAL" ]; then
            if [ ! -f "$STOCK_THERMAL" ]; then
                if grep -q "$SRC_THERMAL" /proc/1/mountinfo 2>/dev/null; then
                    nsenter -t 1 -m -- umount "$SRC_THERMAL" 2>/dev/null || true
                fi
                nsenter -t 1 -m -- cat "$SRC_THERMAL" > "$STOCK_THERMAL" 2>/dev/null || cp "$SRC_THERMAL" "$STOCK_THERMAL"
                chmod 0644 "$STOCK_THERMAL"
            fi
            if [ ! -f "$MOD_THERMAL" ]; then
                cp "$STOCK_THERMAL" "$MOD_THERMAL"
                sed -i 's/freq= \[1800000, 1500000, 1200000\]/freq= [2200000, 1500000, 1200000]/' "$MOD_THERMAL"
                sed -i 's/threshold= \[10000, 36000, 38000, 40000, 42000, 46000, 48000\]/threshold= [10000, 42000, 44000, 45000, 46000, 47000, 48000]/g' "$MOD_THERMAL"
                sed -i 's/freq= \[2850000, 2300000, 2200000, 2000000, 1800000, 1600000, 1200000\]/freq= [3200000, 2300000, 2200000, 2000000, 1800000, 1600000, 1200000]/' "$MOD_THERMAL"
                sed -i 's/freq= \[3050000, 2300000, 2200000, 2000000, 1800000, 1400000, 1200000\]/freq= [3350000, 2300000, 2200000, 2000000, 1800000, 1400000, 1200000]/' "$MOD_THERMAL"
                chmod 0644 "$MOD_THERMAL"
            fi
            chcon u:object_r:vendor_configs_file:s0 "$MOD_THERMAL" 2>/dev/null || true
            if ! grep -q "$SRC_THERMAL" /proc/1/mountinfo 2>/dev/null; then
                nsenter -t 1 -m -- mount --bind "$MOD_THERMAL" "$SRC_THERMAL" 2>/dev/null || true
                stop thermal_core 2>/dev/null || true
                stop vendor.mtkpower-service.mediatek 2>/dev/null || true
                sleep 0.3
                start vendor.mtkpower-service.mediatek 2>/dev/null || true
                sleep 0.6
                start thermal_core 2>/dev/null || true
                sleep 0.8
            fi
        fi
        write_val /sys/devices/system/cpu/cpufreq/policy0/scaling_max_freq 2200000
        write_val /sys/devices/system/cpu/cpufreq/policy4/scaling_max_freq 3200000
        write_val /sys/devices/system/cpu/cpufreq/policy7/scaling_max_freq 3350000
    else
        if grep -q "$SRC_THERMAL" /proc/1/mountinfo 2>/dev/null; then
            nsenter -t 1 -m -- umount "$SRC_THERMAL" 2>/dev/null || true
            stop thermal_core 2>/dev/null || true
            stop vendor.mtkpower-service.mediatek 2>/dev/null || true
            sleep 0.3
            start vendor.mtkpower-service.mediatek 2>/dev/null || true
            sleep 0.6
            start thermal_core 2>/dev/null || true
            sleep 0.8
        fi
    fi

    # 5. app_opt_config-fuji.xml の個別制御（常温 CPU キャップ解除 / 通常アプリ 90Hz 制限解除、45℃ 高温保護は維持）
    SRC_APPOPT=/product/etc/app_opt_config-fuji.xml
    STOCK_APPOPT="$MODDIR/app_opt_stock.xml"
    MOD_APPOPT="$MODDIR/app_opt_safe.xml"
    if [ -f "$SRC_APPOPT" ]; then
        if [ "$app_opt_cpu_unlock" = "1" ] || [ "$app_opt_rr_unlock" = "1" ]; then
            if [ ! -f "$STOCK_APPOPT" ]; then
                if grep -q "$SRC_APPOPT" /proc/1/mountinfo 2>/dev/null; then
                    nsenter -t 1 -m -- umount "$SRC_APPOPT" 2>/dev/null || true
                fi
                nsenter -t 1 -m -- cat "$SRC_APPOPT" > "$STOCK_APPOPT" 2>/dev/null || cp "$SRC_APPOPT" "$STOCK_APPOPT"
                chmod 0644 "$STOCK_APPOPT"
            fi
            cp "$STOCK_APPOPT" "$TMP_APPOPT"
            if [ "$app_opt_cpu_unlock" = "1" ]; then
                sed -i 's/>0, 1800000, 4, 2400000, 7, 2400000</>0, 2200000, 4, 3200000, 7, 3350000</' "$TMP_APPOPT"
                sed -i 's/>0, 1800000, 4, 2300000, 7, 2300000</>0, 2200000, 4, 3200000, 7, 3350000</' "$TMP_APPOPT"
            fi
            if [ "$app_opt_rr_unlock" = "1" ]; then
                sed -i 's|<limit rr="90"/>|<limit rr="120"/>|' "$TMP_APPOPT"
            fi
            need_remount=0
            if [ ! -f "$MOD_APPOPT" ] || ! cmp -s "$TMP_APPOPT" "$MOD_APPOPT"; then
                mv "$TMP_APPOPT" "$MOD_APPOPT"
                chmod 0644 "$MOD_APPOPT"
                chcon u:object_r:system_file:s0 "$MOD_APPOPT" 2>/dev/null || true
                need_remount=1
            else
                rm -f "$TMP_APPOPT"
            fi
            chcon u:object_r:system_file:s0 "$MOD_APPOPT" 2>/dev/null || true
            if [ "$need_remount" = "1" ] && grep -q "$SRC_APPOPT" /proc/1/mountinfo 2>/dev/null; then
                nsenter -t 1 -m -- umount "$SRC_APPOPT" 2>/dev/null || true
            fi
            if ! grep -q "$SRC_APPOPT" /proc/1/mountinfo 2>/dev/null; then
                nsenter -t 1 -m -- mount --bind "$MOD_APPOPT" "$SRC_APPOPT" 2>/dev/null || true
            fi
        else
            if grep -q "$SRC_APPOPT" /proc/1/mountinfo 2>/dev/null; then
                nsenter -t 1 -m -- umount "$SRC_APPOPT" 2>/dev/null || true
            fi
        fi
    fi

    # 6. SurfaceFlinger プロパティ個別最適化（ソフトリブート後に SurfaceFlinger へ反映）
    if [ "$sf_60hz_duration" = "1" ]; then
        set_prop_safe vendor.debug.sf.dynamic_duration.sf.late.60 15600000
        set_prop_safe vendor.debug.sf.dynamic_duration.sf.early.60 15600000
        set_prop_safe vendor.debug.sf.dynamic_duration.sf.earlyGl.60 15600000
    else
        set_prop_safe vendor.debug.sf.dynamic_duration.sf.late.60 23600000
        set_prop_safe vendor.debug.sf.dynamic_duration.sf.early.60 23600000
        set_prop_safe vendor.debug.sf.dynamic_duration.sf.earlyGl.60 23600000
    fi

    if [ "$sf_60hz_cpupolicy" = "1" ]; then
        set_prop_safe vendor.debug.sf.cpupolicy.min_60_mml 180
        set_prop_safe vendor.debug.sf.cpupolicy.min_60 160
    else
        set_prop_safe vendor.debug.sf.cpupolicy.min_60_mml 88
        set_prop_safe vendor.debug.sf.cpupolicy.min_60 88
    fi

    if [ "$sf_latch_unsignaled" = "1" ]; then
        set_prop_safe debug.sf.latch_unsignaled 1
    else
        set_prop_safe debug.sf.latch_unsignaled 0
    fi

    if [ "$sf_90hz_timing" = "1" ]; then
        set_prop_safe vendor.debug.sf.dynamic_duration.sf.late.90 13100000
        set_prop_safe vendor.debug.sf.dynamic_duration.sf.early.90 13100000
        set_prop_safe vendor.debug.sf.dynamic_duration.sf.earlyGl.90 13100000
    else
        set_prop_safe vendor.debug.sf.dynamic_duration.sf.late.90 19200000
        set_prop_safe vendor.debug.sf.dynamic_duration.sf.early.90 19200000
        set_prop_safe vendor.debug.sf.dynamic_duration.sf.earlyGl.90 19200000
    fi

    # 7. スリープ中通知の AOSP 標準化（M08 独自の 60 秒即 Deep Doze を AOSP 標準タイマーへ正常化）
    AOSP_IDLE_CONST="light_after_inactive_to=180000,light_idle_to=300000,light_max_idle_to=900000,inactive_to=1800000,sensing_to=240000,locating_to=30000,motion_inactive_to=600000,idle_after_inactive_to=1800000,idle_pending_to=300000,max_idle_pending_to=600000,idle_to=3600000,max_idle_to=21600000,min_time_to_alarm=3600000"
    if [ "$sleep_notif_fix" = "1" ]; then
        cmd deviceidle enable deep </dev/null >/dev/null 2>&1 || true
        cmd deviceidle enable light </dev/null >/dev/null 2>&1 || true
        settings put global app_standby_enabled 1 </dev/null >/dev/null 2>&1 || true
        settings put global device_idle_constants "$AOSP_IDLE_CONST" </dev/null >/dev/null 2>&1 || true
    else
        cmd deviceidle enable deep </dev/null >/dev/null 2>&1 || true
        cmd deviceidle enable light </dev/null >/dev/null 2>&1 || true
        settings put global app_standby_enabled 1 </dev/null >/dev/null 2>&1 || true
        settings delete global device_idle_constants </dev/null >/dev/null 2>&1 || true
    fi

    # 8. 60Hz 設定時の group 8 誤切替ガードを同期
    sync_60hz_guard

    # 9. ウォッチドッグの起動・停止を反映
    manage_watchdog

    watch_pid=$(cat "$MODDIR/.watch.pid" 2>/dev/null || true)
    watch_state="stopped"
    if is_watch_pid "$watch_pid"; then
        watch_state="running (pid=$watch_pid)"
    fi
    guard_state="standby"
    [ "$sf_60hz_guard" = "0" ] && guard_state="disabled"
    [ -f "$MANAGED_MIN_FLAG" ] && guard_state="active (60Hz locked)"
    appopt_mount="off"
    grep -q "$SRC_APPOPT" /proc/1/mountinfo 2>/dev/null && appopt_mount="mounted"
    thermal_mount="off"
    grep -q "$SRC_THERMAL" /proc/1/mountinfo 2>/dev/null && thermal_mount="mounted"

    echo "watchdog=$watch_state"
    echo "mounts: thermal=$thermal_mount app_opt=$appopt_mount (cpu=$app_opt_cpu_unlock rr=$app_opt_rr_unlock)"
    echo "60hz_guard=$guard_state (peak=$(settings --user 0 get system peak_refresh_rate </dev/null 2>/dev/null) min=$(settings --user 0 get system min_refresh_rate </dev/null 2>/dev/null))"
    idle_mode="stock"
    [ -n "$(settings get global device_idle_constants </dev/null 2>/dev/null | grep 'inactive_to=1800000')" ] && idle_mode="aosp"
    echo "sleep_notif: doze_profile=$idle_mode deep=$(cmd deviceidle enabled deep </dev/null 2>/dev/null) light=$(cmd deviceidle enabled light </dev/null 2>/dev/null)"
    echo "sf_prop: 60=$(getprop vendor.debug.sf.dynamic_duration.sf.late.60) 90=$(getprop vendor.debug.sf.dynamic_duration.sf.late.90) mml=$(getprop vendor.debug.sf.cpupolicy.min_60_mml) latch=$(getprop debug.sf.latch_unsignaled)"
    echo "rt_uclamp=$(cat /proc/sys/kernel/sched_util_clamp_min_rt_default 2>/dev/null)"
    echo "top-app: min=$(cat /dev/cpuctl/top-app/cpu.uclamp.min 2>/dev/null) lat=$(cat /dev/cpuctl/top-app/cpu.uclamp.latency_sensitive 2>/dev/null)"
    echo "foreground: min=$(cat /dev/cpuctl/foreground/cpu.uclamp.min 2>/dev/null) lat=$(cat /dev/cpuctl/foreground/cpu.uclamp.latency_sensitive 2>/dev/null)"
    echo "core_ctl: cpu7_min=$(cat /sys/devices/system/cpu/cpu7/core_ctl/min_cpus 2>/dev/null) cpu4_up=$(cat /sys/devices/system/cpu/cpu4/core_ctl/up_thres 2>/dev/null)"
    echo "vm: swappiness=$(cat /proc/sys/vm/swappiness 2>/dev/null) vfs=$(cat /proc/sys/vm/vfs_cache_pressure 2>/dev/null) wm=$(cat /proc/sys/vm/watermark_scale_factor 2>/dev/null) pc=$(cat /proc/sys/vm/page-cluster 2>/dev/null)"
    echo "mem_diet: max_cached=$(device_config get activity_manager max_cached_processes </dev/null 2>/dev/null) freezer=$(settings get global cached_apps_freezer </dev/null 2>/dev/null)"
    echo "cpufreq_max: p0=$(cat /sys/devices/system/cpu/cpufreq/policy0/scaling_max_freq 2>/dev/null) p4=$(cat /sys/devices/system/cpu/cpufreq/policy4/scaling_max_freq 2>/dev/null) p7=$(cat /sys/devices/system/cpu/cpufreq/policy7/scaling_max_freq 2>/dev/null)"
    echo "back_temp=$(cat /sys/class/thermal/thermal_zone9/temp 2>/dev/null)"
    echo "[$(date '+%Y-%m-%d %H:%M:%S')] m08_smooth_tune apply done"
} > "$LOG" 2>&1
