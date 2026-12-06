#!/system/bin/sh
# 起動完了・late-load 完了後にチューニングを適用し、ソフトリブート維持用の監視を起動する
MODDIR=${0%/*}
i=0
while [ "$(getprop sys.boot_completed)" != "1" ] && [ "$i" -lt 30 ]; do
    i=$((i + 1))
    sleep 1
done
sleep 2

# 既に watch.sh が稼働中なら再起動しない
watch_running=0
wpid=$(cat "$MODDIR/.watch.pid" 2>/dev/null || true)
[ -n "$wpid" ] && [ -d "/proc/$wpid" ] && watch_running=1
if [ "$watch_running" = "0" ]; then
    setsid sh "$MODDIR/watch.sh" </dev/null >/dev/null 2>&1 &
    sleep 0.2
fi

sh "$MODDIR/apply.sh" "boot"
