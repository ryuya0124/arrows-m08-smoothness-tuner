#!/system/bin/sh
# 待機中の適用もロック取得後の再検査で停止させる。
MODDIR=${0%/*}
: > "$MODDIR/.uninstalling" || exit 1
. "$MODDIR/common.sh" || exit 1
. "$MODDIR/persistent.sh" || exit 1
. "$MODDIR/overlays.sh" || exit 1
acquire_lock "$APPLY_LOCK" 300 || exit 1
trap 'release_lock "$APPLY_LOCK"' EXIT
trap 'exit 1' INT TERM HUP
stop_watchdog || failed "監視停止"
set_feature_defaults 0
apply_overlays

if [ -d "$SNAPSHOTS" ] && [ "$(getprop sys.boot_completed)" != 1 ]; then
    # 削除が起動初期の場合はモジュール削除後も使える読込済み関数だけで復元を試みる。
    (
        trap - EXIT
        wait_android_ready 180 restore || exit 1
        [ ! -d "$MODDIR" ] || [ -e "$MODDIR/.uninstalling" ] || exit 1
        restore_persistent
        [ "$FAILURES" -eq 0 ]
    ) </dev/null > "$CONF_DIR/restore.log" 2>&1 &
else
    restore_persistent
fi
[ "$FAILURES" -eq 0 ]
