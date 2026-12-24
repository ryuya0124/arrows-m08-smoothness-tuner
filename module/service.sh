#!/system/bin/sh
# 起動完了・late-load 完了後にチューニングを適用する（watch.sh の起動有無は apply.sh が設定に従い制御）
MODDIR=${0%/*}
APPLY_LOCK="$MODDIR/.apply.lock"

is_watch_pid() {
    _pid=$1
    case "$_pid" in ''|*[!0-9]*) return 1 ;; esac
    [ -r "/proc/$_pid/cmdline" ] || return 1
    _cmdline=$(tr '\0' ' ' < "/proc/$_pid/cmdline" 2>/dev/null || true)
    case "$_cmdline" in *watch.sh*) return 0 ;; *) return 1 ;; esac
}

is_apply_pid() {
    _pid=$1
    case "$_pid" in ''|*[!0-9]*) return 1 ;; esac
    [ -r "/proc/$_pid/cmdline" ] || return 1
    _cmdline=$(tr '\0' ' ' < "/proc/$_pid/cmdline" 2>/dev/null || true)
    case "$_cmdline" in *apply.sh*) return 0 ;; *) return 1 ;; esac
}

remove_stale_apply_lock() {
    # 調べたディレクトリ内で PID を再確認し、他の待機者が取り直したロックを削除しない。
    (
        cd "$APPLY_LOCK" 2>/dev/null || exit 1
        if [ -f pid ]; then
            [ "$(cat pid 2>/dev/null)" = "$1" ] || exit 1
            rm pid 2>/dev/null || exit 1
        fi
    ) && rmdir "$APPLY_LOCK" 2>/dev/null
}

i=0
while [ "$(getprop sys.boot_completed)" != "1" ] && [ "$i" -lt 30 ]; do
    i=$((i + 1))
    sleep 1
done
sleep 2

# 再起動前の PID が別のプロセスに割り当てられていたら、記録だけを回収する。
wpid=$(cat "$MODDIR/.watch.pid" 2>/dev/null || true)
if [ -z "$wpid" ] && [ -d "$MODDIR/.watch.lock" ]; then
    sleep 0.1
    wpid=$(cat "$MODDIR/.watch.pid" 2>/dev/null || true)
fi
if ! is_watch_pid "$wpid" && [ "$(cat "$MODDIR/.watch.pid" 2>/dev/null)" = "$wpid" ]; then
    rm -f "$MODDIR/.watch.pid"
    rm -rf "$MODDIR/.watch.lock"
fi
if [ -d "$APPLY_LOCK" ]; then
    holder_pid=$(cat "$APPLY_LOCK/pid" 2>/dev/null || true)
    if [ -z "$holder_pid" ]; then
        sleep 0.2
        holder_pid=$(cat "$APPLY_LOCK/pid" 2>/dev/null || true)
    fi
    if ! is_apply_pid "$holder_pid"; then
        remove_stale_apply_lock "$holder_pid" || true
    fi
fi
sh "$MODDIR/apply.sh" "boot"
