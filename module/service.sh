#!/system/bin/sh
# 起動完了・late-load 完了後にチューニングを適用し、ソフトリブート維持用の監視を起動する
MODDIR=${0%/*}
i=0
while [ "$(getprop sys.boot_completed)" != "1" ] && [ "$i" -lt 30 ]; do
    i=$((i + 1))
    sleep 1
done
sleep 2
# 独立セッションで起動し、ソフトリブート（zygote/system_server 再起動）後も生き残らせる
setsid sh "$MODDIR/watch.sh" </dev/null >/dev/null 2>&1 &
sleep 0.2
sh "$MODDIR/apply.sh" "boot"
