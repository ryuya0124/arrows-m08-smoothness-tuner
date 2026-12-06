#!/system/bin/sh
# KernelSU Manager の Action ボタンから手動再適用と状態確認を行う
MODDIR=${0%/*}
sh "$MODDIR/apply.sh"
cat "$MODDIR/last_apply.log"
