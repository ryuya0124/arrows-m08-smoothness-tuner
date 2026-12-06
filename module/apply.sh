#!/system/bin/sh
# arrows M08 (MT6897) 向け安全パフォーマンス・滑らかさ・60Hz 動画対策適用スクリプト

MODDIR=${0%/*}
LOG="$MODDIR/last_apply.log"
REASON=${1:-manual}
MANAGED_MIN_FLAG="$MODDIR/.managed_min_rr"
SETTINGS_STAMP="$MODDIR/.settings_stamp"
SETTINGS_XML="/data/system/users/0/settings_system.xml"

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
    # 端末設定が 60Hz のときだけ min_refresh_rate=60.0 を連動させ group 8 誤切替を防ぐ
    # 120Hz / 自動へ戻した場合は自動解除し、1Hz LTPO 省電力を維持する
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
    [ -f "$SETTINGS_XML" ] && touch -r "$SETTINGS_XML" "$SETTINGS_STAMP" 2>/dev/null || touch "$SETTINGS_STAMP" 2>/dev/null || true
}

{
    echo "[$(date '+%Y-%m-%d %H:%M:%S')] m08_smooth_tune apply start (reason=$REASON)"

    # 1. RT スレッドとフォアグラウンド／トップアプリの uclamp 最適化
    write_val /proc/sys/kernel/sched_util_clamp_min_rt_default 384
    write_val /dev/cpuctl/top-app/cpu.uclamp.latency_sensitive 1
    write_val /dev/cpuctl/top-app/cpu.uclamp.min 15
    write_val /dev/cpuctl/foreground/cpu.uclamp.latency_sensitive 1
    write_val /dev/cpuctl/foreground/cpu.uclamp.min 20

    # 2. Big / Medium コアの移行性改善（Big コア隔離の解除）
    write_val /sys/devices/system/cpu/cpu7/core_ctl/min_cpus 1
    write_val /sys/devices/system/cpu/cpu4/core_ctl/up_thres 70
    write_val /sys/devices/system/cpu/cpu0/core_ctl/up_thres 70

    # 3. RAM 12GB 向けのメモリ・ZRAM スワップ適正化
    write_val /proc/sys/vm/swappiness 40
    write_val /proc/sys/vm/vfs_cache_pressure 60
    write_val /proc/sys/vm/watermark_scale_factor 30

    # 4. 常温 10℃ / 36℃ の過剰な CPU キャップのみ緩和（HW保護・Tj 85℃・42℃以上の段階制御は完全維持）
    SRC_THERMAL=/vendor/etc/thermal/thermal.conf
    MOD_THERMAL="$MODDIR/thermal_safe.conf"
    if [ -f "$SRC_THERMAL" ]; then
        if [ ! -f "$MOD_THERMAL" ]; then
            cp "$SRC_THERMAL" "$MOD_THERMAL"
            sed -i 's/threshold= \[10000, 47000, 56000\]/threshold= [45000, 48000, 56000]/' "$MOD_THERMAL"
            sed -i 's/threshold= \[10000, 36000, 38000, 40000, 42000, 46000, 48000\]/threshold= [42000, 44000, 45000, 46000, 47000, 48000, 50000]/g' "$MOD_THERMAL"
            chmod 0644 "$MOD_THERMAL"
            chcon --reference="$SRC_THERMAL" "$MOD_THERMAL" 2>/dev/null || true
        fi
        if ! grep -q "$SRC_THERMAL" /proc/1/mountinfo 2>/dev/null; then
            nsenter -t 1 -m -- mount --bind "$MOD_THERMAL" "$SRC_THERMAL" 2>/dev/null || true
            stop thermal_core 2>/dev/null || true
            sleep 0.3
            start thermal_core 2>/dev/null || true
            sleep 0.5
        fi
    fi

    # 5. CPU 上限周波数の初期解放（常温時の不要な 2.3GHz キャップを戻す）
    write_val /sys/devices/system/cpu/cpufreq/policy0/scaling_max_freq 2200000
    write_val /sys/devices/system/cpu/cpufreq/policy4/scaling_max_freq 3200000
    write_val /sys/devices/system/cpu/cpufreq/policy7/scaling_max_freq 3350000

    # 6. 60Hz 動画再生向け SurfaceFlinger プロパティ（ソフトリブート後に SurfaceFlinger へ反映）
    set_prop_safe vendor.debug.sf.dynamic_duration.sf.late.60 15600000
    set_prop_safe vendor.debug.sf.dynamic_duration.sf.early.60 15600000
    set_prop_safe vendor.debug.sf.dynamic_duration.sf.earlyGl.60 15600000
    set_prop_safe vendor.debug.sf.cpupolicy.min_60_mml 180
    set_prop_safe vendor.debug.sf.cpupolicy.min_60 160
    set_prop_safe debug.sf.latch_unsignaled 1

    # 7. 60Hz 設定時の group 8 誤切替ガードを同期
    sync_60hz_guard

    watch_pid=$(cat "$MODDIR/.watch.pid" 2>/dev/null || true)
    watch_state="stopped"
    if [ -n "$watch_pid" ] && [ -d "/proc/$watch_pid" ]; then
        watch_state="running (pid=$watch_pid)"
    fi
    guard_state="standby"
    [ -f "$MANAGED_MIN_FLAG" ] && guard_state="active (60Hz locked)"

    echo "watchdog=$watch_state"
    echo "60hz_guard=$guard_state (peak=$(settings --user 0 get system peak_refresh_rate </dev/null 2>/dev/null) min=$(settings --user 0 get system min_refresh_rate </dev/null 2>/dev/null))"
    echo "sf_60_prop: late=$(getprop vendor.debug.sf.dynamic_duration.sf.late.60) min_60_mml=$(getprop vendor.debug.sf.cpupolicy.min_60_mml) latch=$(getprop debug.sf.latch_unsignaled)"
    echo "rt_uclamp=$(cat /proc/sys/kernel/sched_util_clamp_min_rt_default 2>/dev/null)"
    echo "top-app: min=$(cat /dev/cpuctl/top-app/cpu.uclamp.min 2>/dev/null) lat=$(cat /dev/cpuctl/top-app/cpu.uclamp.latency_sensitive 2>/dev/null)"
    echo "foreground: min=$(cat /dev/cpuctl/foreground/cpu.uclamp.min 2>/dev/null) lat=$(cat /dev/cpuctl/foreground/cpu.uclamp.latency_sensitive 2>/dev/null)"
    echo "core_ctl: cpu7_min=$(cat /sys/devices/system/cpu/cpu7/core_ctl/min_cpus 2>/dev/null) cpu4_up=$(cat /sys/devices/system/cpu/cpu4/core_ctl/up_thres 2>/dev/null)"
    echo "vm: swappiness=$(cat /proc/sys/vm/swappiness 2>/dev/null) vfs=$(cat /proc/sys/vm/vfs_cache_pressure 2>/dev/null) wm=$(cat /proc/sys/vm/watermark_scale_factor 2>/dev/null)"
    echo "cpufreq_max: p0=$(cat /sys/devices/system/cpu/cpufreq/policy0/scaling_max_freq 2>/dev/null) p4=$(cat /sys/devices/system/cpu/cpufreq/policy4/scaling_max_freq 2>/dev/null) p7=$(cat /sys/devices/system/cpu/cpufreq/policy7/scaling_max_freq 2>/dev/null)"
    echo "back_temp=$(cat /sys/class/thermal/thermal_zone9/temp 2>/dev/null)"
    echo "[$(date '+%Y-%m-%d %H:%M:%S')] m08_smooth_tune apply done"
} > "$LOG" 2>&1
