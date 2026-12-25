#!/system/bin/sh
# 変更前と最後に書き込んだ値をキーごとに記録する。未設定と空文字列を区別する。
SNAPSHOTS="$CONF_DIR/snapshots"
AOSP_IDLE_CONST="light_after_inactive_to=180000,light_idle_to=300000,light_max_idle_to=900000,inactive_to=1800000,sensing_to=240000,locating_to=30000,motion_inactive_to=600000,idle_after_inactive_to=1800000,idle_pending_to=300000,max_idle_pending_to=600000,idle_to=3600000,max_idle_to=21600000,min_time_to_alarm=3600000"

read_setting() {
    local raw
    case "$1" in
        min_refresh_rate) raw=$(settings --user 0 get system min_refresh_rate) || return 1 ;;
        max_cached_processes) raw=$(device_config get activity_manager max_cached_processes) || return 1 ;;
        idle_deep|idle_light)
            raw=$(cmd deviceidle enabled "${1#idle_}") || return 1
            case "$raw" in 0|1) ;; *) return 1 ;; esac ;;
        cached_apps_freezer|app_standby_enabled|device_idle_constants)
            raw=$(settings get global "$1") || return 1 ;;
        *) return 1 ;;
    esac
    case "$raw" in
        null) printf 'absent' ;;
        *'
'*|'Error:'*|'Exception '*|"Can't find service:"*) return 1 ;;
        *) printf 'value:%s' "$raw" ;;
    esac
}

write_setting() {
    local operation value
    case "$2" in
        absent) operation=delete ;;
        value:*) operation=put; value=${2#value:} ;;
        *) return 1 ;;
    esac
    case "$1" in
        min_refresh_rate) set -- settings --user 0 "$operation" system min_refresh_rate ;;
        max_cached_processes) set -- device_config "$operation" activity_manager max_cached_processes ;;
        idle_deep|idle_light)
            case "$2" in
                value:1) cmd deviceidle enable "${1#idle_}" </dev/null ;;
                value:0) cmd deviceidle disable "${1#idle_}" </dev/null ;;
                *) return 1 ;;
            esac
            return ;;
        cached_apps_freezer|app_standby_enabled|device_idle_constants)
            set -- settings "$operation" global "$1" ;;
        *) return 1 ;;
    esac
    [ "$operation" = put ] && set -- "$@" "$value"
    "$@" </dev/null >/dev/null
}

is_sixty() {
    case "$1" in
        60) return 0 ;;
        60.0*) case "${1#60.}" in *[!0]*) return 1 ;; *) return 0 ;; esac ;;
    esac
    return 1
}

matches_setting() {
    [ "$2" = "$3" ] && return 0
    [ "$1" = min_refresh_rate ] && is_sixty "${2#value:}" && is_sixty "${3#value:}"
}

read_record() {
    {
        IFS= read -r original && IFS= read -r owned
    } < "$1" || return 1
    case "$original" in absent|value:*) ;; *) return 1 ;; esac
    case "$owned" in value:*) ;; *) return 1 ;; esac
}

manage_setting() {
    local record="$SNAPSHOTS/$1" current original owned target="value:$2" actual
    local pending="$SNAPSHOTS/.$1.tmp.$$"
    current=$(read_setting "$1") || return 1
    original=$current
    if [ -f "$record" ]; then
        read_record "$record" || return 1
        # 他の設定アプリによる変更は次の同期でも上書きしない。
        matches_setting "$1" "$current" "$owned" || return 0
    elif [ "$1" = min_refresh_rate ]; then
        case "$current" in
            absent|value:0) ;;
            value:0.0*) case "${current#value:0.}" in *[!0]*) return 0 ;; esac ;;
            *) return 0 ;;
        esac
    fi
    matches_setting "$1" "$current" "$target" && return 0
    mkdir -p "$SNAPSHOTS" || return 1
    (umask 077; printf '%s\n%s\n' "$original" "$target" > "$pending") || return 1
    if ! write_setting "$1" "$target"; then
        rm -f "$pending"
        return 1
    fi
    # 書き込み失敗を終了コードで返さない端末でも、読戻しが一致して初めて管理を開始する。
    if ! actual=$(read_setting "$1"); then
        # コマンド成功後に読戻しだけが失敗した場合も、次回の照合用に元値を残す。
        mv -f "$pending" "$record"
        return 1
    fi
    if matches_setting "$1" "$actual" "$target"; then
        mv -f "$pending" "$record" && return 0
        write_setting "$1" "$current" || return 1
    fi
    rm -f "$pending"
    return 1
}

restore_setting() {
    local record="$SNAPSHOTS/$1" current original owned
    [ -f "$record" ] || return 0
    read_record "$record" || return 1
    current=$(read_setting "$1") || return 1
    if matches_setting "$1" "$current" "$owned"; then
        write_setting "$1" "$original" || return 1
        current=$(read_setting "$1") && matches_setting "$1" "$current" "$original" || return 1
    fi
    rm -f "$record"
}

restore_persistent() {
    local name
    for name in cached_apps_freezer app_standby_enabled device_idle_constants min_refresh_rate max_cached_processes idle_deep idle_light; do
        restore_setting "$name" || failed "$name"
    done
}

apply_persistent() {
    if [ "$app_freezer_tune" = 1 ]; then
        manage_setting cached_apps_freezer enabled || failed cached_apps_freezer
    else
        restore_setting cached_apps_freezer || failed cached_apps_freezer
    fi
    if [ "$max_cached_processes" = 0 ]; then
        restore_setting max_cached_processes || failed max_cached_processes
    else
        manage_setting max_cached_processes "$max_cached_processes" || failed max_cached_processes
    fi
    if [ "$sleep_notif_fix" = 1 ]; then
        manage_setting idle_deep 1 || failed "deviceidle deep"
        manage_setting idle_light 1 || failed "deviceidle light"
        manage_setting app_standby_enabled 1 || failed app_standby_enabled
        manage_setting device_idle_constants "$AOSP_IDLE_CONST" || failed device_idle_constants
    else
        restore_setting idle_deep || failed "deviceidle deep"
        restore_setting idle_light || failed "deviceidle light"
        restore_setting app_standby_enabled || failed app_standby_enabled
        restore_setting device_idle_constants || failed device_idle_constants
    fi
}

sync_60hz_guard() {
    local peak stamp="$SETTINGS_STAMP.$$"
    # 読込開始前の時刻だけを確定する。処理中の変更や失敗は次回の監視で拾う。
    if [ -f "$SETTINGS_XML" ]; then
        touch -r "$SETTINGS_XML" "$stamp" || return 1
    fi
    if [ "$sf_60hz_guard" = 1 ]; then
        peak=$(settings --user 0 get system peak_refresh_rate </dev/null) || return 1
    fi
    if [ "$sf_60hz_guard" = 1 ] && is_sixty "$peak"; then
        manage_setting min_refresh_rate 60.0 || return 1
    else
        restore_setting min_refresh_rate || return 1
    fi
    if [ -f "$stamp" ]; then
        mv -f "$stamp" "$SETTINGS_STAMP"
    fi
}
