#!/system/bin/sh
# 起動完了・late-load 完了後にチューニングを適用する（watch.sh の起動有無は apply.sh が設定に従い制御）
MODDIR=${0%/*}
i=0
while [ "$(getprop sys.boot_completed)" != "1" ] && [ "$i" -lt 30 ]; do
    i=$((i + 1))
    sleep 1
done
sleep 2
sh "$MODDIR/apply.sh" "boot"
