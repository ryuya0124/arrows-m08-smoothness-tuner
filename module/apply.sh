#!/system/bin/sh
# 設定の差分保存・適用・復元はすべて同じロック内で実行する。
MODDIR=${0%/*}
REASON=${1:-manual}
LOG="$MODDIR/last_apply.log"
. "$MODDIR/common.sh" || exit 1
. "$MODDIR/persistent.sh" || exit 1
. "$MODDIR/overlays.sh" || exit 1

check_enabled() {
    [ ! -e "$MODDIR/.uninstalling" ] || return 1
    [ "$REASON" = --restore ] || module_enabled
}

cleanup_apply() {
    rm -f "$CONF_DIR/.config.tmp.$$" "$SETTINGS_STAMP.$$" "$MODDIR/"*.tmp.$$
    release_lock "$APPLY_LOCK"
}

write_val() {
    # 機種やカーネルによって存在しない任意ノードだけをスキップする。
    [ -f "$1" ] || return 0
    printf '%s' "$2" > "$1" || failed "$1"
}

apply_kernel() {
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
}

manage_watchdog() {
    local attempts=0
    if ! watch_needed || ! module_enabled || [ -e "$PAUSED" ]; then
        stop_watchdog
        return
    fi
    is_watch_pid "$(cat "$PIDFILE" 2>/dev/null)" && return 0
    # 起動側はロックを回収しない。所有権は watch.sh 自身が判定する。
    setsid sh "$MODDIR/watch.sh" </dev/null >/dev/null 2>&1 &
    while [ "$attempts" -lt 20 ]; do
        sleep 0.2
        is_watch_pid "$(cat "$PIDFILE" 2>/dev/null)" && return 0
        attempts=$((attempts + 1))
    done
    return 1
}

log_status() {
    watch_pid=$(cat "$MODDIR/.watch.pid" 2>/dev/null)
    watch_state="stopped"
    if is_watch_pid "$watch_pid"; then
        watch_state="running (pid=$watch_pid)"
    fi
    guard_state="standby"
    [ "$sf_60hz_guard" = "0" ] && guard_state="disabled"
    [ -f "$SNAPSHOTS/min_refresh_rate" ] && guard_state="active (60Hz locked)"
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
}

apply_all() {
    echo "[$(date '+%Y-%m-%d %H:%M:%S')] m08_smooth_tune ($REASON)"
    if [ "$REASON" = --restore ]; then
        # 選択内容は保持し、次の明示的な再適用まで監視と起動時の適用を停止する。
        : > "$PAUSED" || return 1
        stop_watchdog || failed "監視停止"
        restore_persistent
        set_feature_defaults 0
    else
        apply_persistent
        sync_60hz_guard || failed min_refresh_rate
    fi
    apply_kernel
    apply_overlays
    apply_sf
    if [ "$REASON" != --restore ]; then
        manage_watchdog || failed "監視の更新"
    fi
    log_status
    echo "failures=$FAILURES"
}

check_enabled || exit 3
acquire_lock "$APPLY_LOCK" 150 || exit 1
trap 'cleanup_apply' EXIT
trap 'exit 1' INT TERM HUP
check_enabled || exit 3

case "$REASON" in
    --restore) ;;
    --set|app-manual|manual|action)
        load_config || exit 1
        if [ "$REASON" = --set ]; then
            [ "$#" = 3 ] && set_option "$2" "$3" || exit 2
            save_config || exit 1
        fi
        [ -f "$CONF_FILE" ] || save_config || exit 1
        rm -f "$PAUSED" || exit 1 ;;
    *)
        [ ! -e "$PAUSED" ] || exit 3
        load_config || exit 1
        case "$REASON" in
            --sync-60hz-guard|display-setting-change)
                sync_60hz_guard || exit 1
                exit 0 ;;
            soft-reboot|soft-reboot-settle|drift-restore)
                [ "$soft_reboot_keep" = 1 ] || exit 0 ;;
            boot) ;;
            *) exit 2 ;;
        esac
        [ -f "$CONF_FILE" ] || save_config || exit 1 ;;
esac
check_enabled || exit 3
apply_all > "$LOG" 2>&1 || exit 1
if [ "$FAILURES" -ne 0 ]; then
    echo "failures=$FAILURES" >&2
    exit 1
fi
