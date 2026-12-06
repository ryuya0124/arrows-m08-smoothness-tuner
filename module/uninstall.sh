#!/system/bin/sh
# アンインストール時にバインドマウントを安全に解除する
nsenter -t 1 -m -- umount /vendor/etc/thermal/thermal.conf 2>/dev/null || true
stop thermal_core 2>/dev/null || true
sleep 0.3
start thermal_core 2>/dev/null || true
