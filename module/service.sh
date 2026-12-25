#!/system/bin/sh
# 監視の要否は起動時の適用処理で一元的に判断する。
MODDIR=${0%/*}
. "$MODDIR/common.sh" || exit 1
module_enabled && [ ! -e "$PAUSED" ] || exit 0
wait_android_ready 30 || exit 1
sleep 2
exec sh "$MODDIR/apply.sh" boot
