#!/system/bin/sh
# KernelSU / Magisk インストール時の確認と権限設定スクリプト

ui_print "- arrows M08 Smoothness Tuner (v1.0.2)"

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
set_perm "$MODPATH/action.sh" 0 0 0755
set_perm "$MODPATH/uninstall.sh" 0 0 0755

ui_print "- インストール完了（ソフトリブート後も自動維持、フルリブートで復帰）"
ui_print "- KernelSU Manager の「アクション」ボタンから即時適用・状態確認が可能です"
