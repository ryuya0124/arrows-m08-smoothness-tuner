#!/system/bin/sh
# ソフトリブート（system_server 再起動）および設定リセットを低負荷監視し、チューニングを維持する
# フルリブート時はカーネルごと初期化されるため効果は完全に外れる

MODDIR=${0%/*}
PIDFILE="$MODDIR/.watch.pid"

# 二重起動防止
if [ -f "$PIDFILE" ]; then
    read -r old_pid < "$PIDFILE" 2>/dev/null || old_pid=""
    if [ -n "$old_pid" ] && [ "$old_pid" != "$$" ] && [ -r "/proc/$old_pid/cmdline" ]; then
        case "$(tr '\0' ' ' < "/proc/$old_pid/cmdline" 2>/dev/null)" in
            *watch.sh*) exit 0 ;;
        esac
    fi
fi
printf "%s\n" "$$" > "$PIDFILE"

trap 'rm -f "$PIDFILE"; exit 0' INT TERM HUP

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
    # シェル組み込み read のみでチェックし、通常時の fork をゼロに保つ
    read -r v < /proc/sys/kernel/sched_util_clamp_min_rt_default 2>/dev/null && [ "$v" != "384" ] && return 0
    read -r v < /dev/cpuctl/top-app/cpu.uclamp.latency_sensitive 2>/dev/null && [ "$v" != "1" ] && return 0
    read -r v < /dev/cpuctl/foreground/cpu.uclamp.latency_sensitive 2>/dev/null && [ "$v" != "1" ] && return 0
    read -r v < /dev/cpuctl/foreground/cpu.uclamp.min 2>/dev/null && [ "$v" = "0.00" ] && return 0
    read -r v < /sys/devices/system/cpu/cpu7/core_ctl/min_cpus 2>/dev/null && [ "$v" != "1" ] && return 0
    read -r v < /proc/sys/vm/swappiness 2>/dev/null && [ "$v" != "40" ] && return 0
    return 1
}

ss_pid=$(get_system_server_pid)

while true; do
    sleep 10

    # モジュール無効化・削除時は自動終了
    if [ -f "$MODDIR/disable" ] || [ -f "$MODDIR/remove" ] || [ ! -d "$MODDIR" ]; then
        rm -f "$PIDFILE"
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
        [ -f "$MODDIR/disable" ] || [ -f "$MODDIR/remove" ] || [ ! -d "$MODDIR" ] && { rm -f "$PIDFILE"; exit 0; }
        sh "$MODDIR/apply.sh" "soft-reboot-settle"
        continue
    fi

    # sysfs / sysctl 値のリセットを検知した場合は再適用
    if check_drift; then
        sh "$MODDIR/apply.sh" "drift-restore"
    fi
done
