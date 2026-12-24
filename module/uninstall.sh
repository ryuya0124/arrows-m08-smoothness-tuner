#!/system/bin/sh
# アンインストール時にウォッチドッグ停止・60Hz ガード解除・バインドマウント解除を安全に行う
MODDIR=${0%/*}

is_watch_pid() {
    _pid=$1
    case "$_pid" in ''|*[!0-9]*) return 1 ;; esac
    [ -r "/proc/$_pid/cmdline" ] || return 1
    _cmdline=$(tr '\0' ' ' < "/proc/$_pid/cmdline" 2>/dev/null || true)
    case "$_cmdline" in *watch.sh*) return 0 ;; *) return 1 ;; esac
}

wpid=$(cat "$MODDIR/.watch.pid" 2>/dev/null || true)
if is_watch_pid "$wpid"; then
    kill "$wpid" 2>/dev/null || true
fi
rm -f "$MODDIR/.watch.pid"
rm -rf "$MODDIR/.watch.lock" "$MODDIR/.apply.lock"
if [ -f "$MODDIR/.managed_min_rr" ]; then
    settings --user 0 delete system min_refresh_rate </dev/null >/dev/null 2>&1 || true
    rm -f "$MODDIR/.managed_min_rr"
fi
cmd deviceidle enable deep </dev/null >/dev/null 2>&1 || true
cmd deviceidle enable light </dev/null >/dev/null 2>&1 || true
settings put global app_standby_enabled 1 </dev/null >/dev/null 2>&1 || true
settings delete global device_idle_constants </dev/null >/dev/null 2>&1 || true
device_config delete activity_manager max_cached_processes </dev/null >/dev/null 2>&1 || true
settings put global cached_apps_freezer device_default </dev/null >/dev/null 2>&1 || true
nsenter -t 1 -m -- umount /product/etc/app_opt_config-fuji.xml 2>/dev/null || true
nsenter -t 1 -m -- umount /vendor/etc/thermal/thermal.conf 2>/dev/null || true
stop thermal_core 2>/dev/null || true
sleep 0.3
start thermal_core 2>/dev/null || true
