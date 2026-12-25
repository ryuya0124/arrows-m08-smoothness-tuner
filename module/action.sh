#!/system/bin/sh
# 適用結果をログ表示の終了コードで上書きしない。
MODDIR=${0%/*}
sh "$MODDIR/apply.sh" action
status=$?
[ "$status" -eq 3 ] || cat "$MODDIR/last_apply.log"
exit "$status"
