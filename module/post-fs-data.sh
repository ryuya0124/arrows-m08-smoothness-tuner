#!/system/bin/sh
# 起動を待たせず、原子的に保存された最後の設定から描画プロパティだけを反映する。
MODDIR=${0%/*}
. "$MODDIR/common.sh" || exit 1
module_enabled && [ ! -e "$PAUSED" ] || exit 0
EARLY_BOOT=1
load_config || exit 1
apply_sf
[ "$FAILURES" -eq 0 ]
