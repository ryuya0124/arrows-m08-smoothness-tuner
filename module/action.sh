#!/system/bin/sh
# KernelSU Manager の Action ボタンから手動再適用と状態確認を行う
MODDIR=${0%/*}
watch_running=0
wpid=$(cat "$MODDIR/.watch.pid" 2>/dev/null || true)
[ -n "$wpid" ] && [ -d "/proc/$wpid" ] && watch_running=1
if [ "$watch_running" = "0" ]; then
    setsid sh "$MODDIR/watch.sh" </dev/null >/dev/null 2>&1 &
    sleep 0.2
fi
sh "$MODDIR/apply.sh" "action"
cat "$MODDIR/last_apply.log"
