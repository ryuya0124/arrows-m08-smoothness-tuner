#!/system/bin/sh
# アンインストール時にウォッチドッグ停止とバインドマウント解除を安全に行う
MODDIR=${0%/*}
if [ -f "$MODDIR/.watch.pid" ]; then
    wpid=$(cat "$MODDIR/.watch.pid" 2>/dev/null)
    [ -n "$wpid" ] && kill "$wpid" 2>/dev/null || true
    rm -f "$MODDIR/.watch.pid"
fi
nsenter -t 1 -m -- umount /vendor/etc/thermal/thermal.conf 2>/dev/null || true
stop thermal_core 2>/dev/null || true
sleep 0.3
start thermal_core 2>/dev/null || true
