# Changelog

## v1.0.0 (2026-12-06)

- 初回リリース
- FCNT arrows Alpha（M08 / MT6897）向けに、動作を変えず UI の引っかかり・フレーム落ちを軽減する安全なチューニングを実装
  - RT スレッド・`top-app`・`foreground` の `uclamp` 最適化
  - `core_ctl` の Big コア隔離解除と Medium コア移行しきい値の改善
  - RAM 12GB 向けの VM / ZRAM スワップ設定最適化
  - `/vendor/etc/thermal/thermal.conf` の常温 10℃ / 36℃ キャップのみ安全に緩和（HW 保護・Tj 85℃・42℃ 以上の段階スロットリングは維持）
- KernelSU Manager の「アクション」ボタンからの即時再適用・状態確認（`action.sh`）およびオンライン更新（`updateJson`）に対応
