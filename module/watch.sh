#!/system/bin/sh
# ソフトリブート監視と画面設定監視を独立して動かす。
MODDIR=${0%/*}
. "$MODDIR/common.sh" || exit 1
sleep_pid=''

cleanup_watch() {
    if [ -n "$sleep_pid" ]; then
        kill "$sleep_pid" 2>/dev/null
    fi
    rm -f "$PIDFILE.$$.tmp"
    if [ "$(cat "$PIDFILE" 2>/dev/null)" = "$$" ]; then
        rm -f "$PIDFILE"
    fi
    release_lock "$WATCH_LOCK"
}

watch_sleep() {
    # 待機中の停止要求で直ちにロックを解放できるよう、子プロセスを待つ。
    sleep "$1" &
    sleep_pid=$!
    wait "$sleep_pid"
    sleep_pid=''
}

load_flags() {
    module_enabled && [ ! -e "$PAUSED" ] && load_config && watch_needed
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

load_flags || exit 0
acquire_lock "$WATCH_LOCK" 20
case $? in 0) ;; 2) exit 0 ;; *) exit 1 ;; esac
trap 'cleanup_watch' EXIT
trap 'exit 0' INT TERM HUP
load_flags || exit 0
printf '%s\n' "$$" > "$PIDFILE.$$.tmp" && mv -f "$PIDFILE.$$.tmp" "$PIDFILE" || exit 1

ss_pid=''
[ "$soft_reboot_keep" = 0 ] || ss_pid=$(get_system_server_pid)
while :; do
    watch_sleep 10
    load_flags || exit 0
    if [ "$soft_reboot_keep" = 1 ]; then
        if [ -z "$ss_pid" ] || [ ! -d "/proc/$ss_pid" ]; then
            wait_android_ready 60 || exit 1
            watch_sleep 2
            ss_pid=$(get_system_server_pid)
            sh "$MODDIR/apply.sh" soft-reboot
            watch_sleep 15
            load_flags || exit 0
            if [ "$soft_reboot_keep" = 1 ]; then
                wait_android_ready 60 || exit 1
                sh "$MODDIR/apply.sh" soft-reboot-settle
            fi
            continue
        fi
        if check_drift; then
            wait_android_ready 60 || exit 1
            sh "$MODDIR/apply.sh" drift-restore
        fi
    fi
    if [ "$sf_60hz_guard" = 1 ] && [ -f "$SETTINGS_XML" ] &&
        { [ ! -f "$SETTINGS_STAMP" ] || [ "$SETTINGS_XML" -nt "$SETTINGS_STAMP" ]; }; then
        wait_android_ready 60 || exit 1
        sh "$MODDIR/apply.sh" --sync-60hz-guard
    fi
done
