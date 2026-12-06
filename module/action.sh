#!/system/bin/sh
# KernelSU Manager の Action ボタンから手動再適用と状態確認を行う
MODDIR=${0%/*}
# ウォッチドッグが未起動なら独立セッションで起動しておく
setsid sh "$MODDIR/watch.sh" </dev/null >/dev/null 2>&1 &
sleep 0.2
sh "$MODDIR/apply.sh" "action"
cat "$MODDIR/last_apply.log"
