#!/system/bin/sh
# KernelSU / Magisk インストール時の確認と権限設定スクリプト

VERSION=$(sed -n 's/^version=//p' "$MODPATH/module.prop")
ui_print "- arrows M08 Smoothness Tuner ($VERSION)"

PLATFORM=$(getprop ro.board.platform)
MODEL=$(getprop ro.product.model)
ui_print "- Device: $MODEL ($PLATFORM)"

if [ "$PLATFORM" != "mt6897" ] && [ "$MODEL" != "M08" ]; then
    ui_print "! Warning: FCNT arrows Alpha (M08 / mt6897) 向けのモジュールです"
    ui_print "! 他機種では一部のノードが存在せずスキップされます"
fi

set_perm_recursive "$MODPATH" 0 0 0755 0644
set_perm "$MODPATH/apply.sh" 0 0 0755
set_perm "$MODPATH/watch.sh" 0 0 0755
set_perm "$MODPATH/service.sh" 0 0 0755
set_perm "$MODPATH/post-fs-data.sh" 0 0 0755
set_perm "$MODPATH/late-load.sh" 0 0 0755
set_perm "$MODPATH/action.sh" 0 0 0755
set_perm "$MODPATH/uninstall.sh" 0 0 0755

ui_print "- インストール完了（専用設定アプリから機能別に個別 ON/OFF 可能）"
ui_print "- app_opt / SurfaceFlinger 設定はソフトリブート後に反映されます"
