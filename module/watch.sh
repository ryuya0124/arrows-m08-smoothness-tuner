#!/system/bin/sh
# ソフトリブート監視と画面設定監視を独立して動かす。
MODDIR=${0%/*}
. "$MODDIR/common.sh" || exit 1
CONF_STAMP="$MODDIR/.watch_conf.stamp"
cached_config_present=''
sleep_pid=''
ss_pid=''
soft_reboot_keep=0

cleanup_watch() {
    if [ -n "$sleep_pid" ]; then
        kill "$sleep_pid" 2>/dev/null
    fi
    rm -f "$PIDFILE.$$.tmp" "$CONF_STAMP"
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

screen_on() {
    [ "$#" -gt 0 ] || return 0
    for brightness_path in "$@"; do
        brightness=''
        read -r brightness 2>/dev/null < "$brightness_path"
        # 読み取れない場合も点灯扱いとし、全候補が 0 のときだけ消灯とする。
        case "$brightness" in ''|*[!0]*) return 0 ;; esac
    done
    return 1
}

watch_allowed() {
    module_enabled && [ ! -e "$PAUSED" ]
}

load_flags() {
    config_present=0
    [ ! -f "$CONF_FILE" ] || config_present=1
    # 同時刻の書き換えや、古いファイルへの差し替えも次回の監視で拾う。
    if [ "$cached_config_present" = "$config_present" ] &&
        { [ "$config_present" = 0 ] || [ "$CONF_STAMP" -nt "$CONF_FILE" ]; } &&
        [ "$CONF_STAMP" -nt "$CONF_DIR" ]; then
        return 0
    fi

    # 読み込み中の変更を見逃さないよう先に時刻を記録する。失敗時は毎回読み直す。
    cached_config_present=''
    if printf '%s\n' "$config_present" > "$CONF_STAMP"; then
        cached_config_present=$config_present
    fi
    previous_soft_reboot_keep=$soft_reboot_keep
    load_config && watch_needed || return 1
    # 監視を有効にした直後は、現在の PID を基準にする。
    if [ "$soft_reboot_keep" = 1 ] && [ "$previous_soft_reboot_keep" != 1 ]; then
        ss_pid=$(get_system_server_pid)
    fi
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

watch_allowed || exit 0
acquire_lock "$WATCH_LOCK" 20
case $? in 0) ;; 2) exit 0 ;; *) exit 1 ;; esac
trap 'cleanup_watch' EXIT
trap 'exit 0' INT TERM HUP
watch_allowed && load_flags || exit 0
printf '%s\n' "$$" > "$PIDFILE.$$.tmp" && mv -f "$PIDFILE.$$.tmp" "$PIDFILE" || exit 1

# バックライトの探索は起動時だけ行い、見つかったパスを位置パラメータに保持する。
set --
for backlight_path in /sys/class/backlight/*/brightness \
    /sys/devices/platform/*/backlight/*/brightness /sys/class/leds/*backlight*/brightness; do
    [ ! -f "$backlight_path" ] || set -- "$@" "$backlight_path"
done

screen_lit=1
screen_on "$@" || screen_lit=0
while :; do
    if [ "$screen_lit" = 1 ]; then
        watch_sleep 20
    else
        watch_sleep 60
    fi
    watch_allowed || exit 0
    # 待機中に画面状態が変わった場合も、起床時の明るさで今回の処理を決める。
    if ! screen_on "$@"; then
        screen_lit=0
    else
        screen_lit=1
        load_flags || exit 0
    fi
    if [ "$soft_reboot_keep" = 1 ] && { [ -z "$ss_pid" ] || [ ! -d "/proc/$ss_pid" ]; }; then
        wait_android_ready 60 || exit 1
        watch_sleep 2
        ss_pid=$(get_system_server_pid)
        sh "$MODDIR/apply.sh" soft-reboot
        watch_sleep 15
        watch_allowed && load_flags || exit 0
        if [ "$soft_reboot_keep" = 1 ]; then
            wait_android_ready 60 || exit 1
            sh "$MODDIR/apply.sh" soft-reboot-settle
        fi
        continue
    fi
    [ "$screen_lit" = 1 ] || continue
    if [ "$soft_reboot_keep" = 1 ] && check_drift; then
        wait_android_ready 60 || exit 1
        sh "$MODDIR/apply.sh" drift-restore
    fi
    if [ "$sf_60hz_guard" = 1 ] && [ -f "$SETTINGS_XML" ] &&
        { [ ! -f "$SETTINGS_STAMP" ] || [ "$SETTINGS_XML" -nt "$SETTINGS_STAMP" ]; }; then
        wait_android_ready 60 || exit 1
        sh "$MODDIR/apply.sh" --sync-60hz-guard
    fi
done
