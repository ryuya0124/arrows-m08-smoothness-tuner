# Changelog

## v1.0.1 (2026-12-06)

- ソフトリブート（`zygote` / `system_server` 再起動）後もチューニングを維持する超軽量ウォッチドッグ（`watch.sh`）を追加しました
  - 通常時はシェル組み込み `read` と `/proc/<pid>` 確認のみで動作し、余分なプロセス生成や CPU 負荷を発生させません
  - `system_server` の再起動や `uclamp` / `core_ctl` / `vm` のリセットを検知すると自動で再適用します
  - フルリブート時のみカーネルごと初期化されて効果が外れます（モジュール無効化・アンインストール時はウォッチドッグも自動終了します）

## v1.0.0 (2026-12-06)

- 初回リリース
- FCNT arrows Alpha（M08 / MT6897）向けに、動作を変えず UI の引っかかり・フレーム落ちを軽減する安全なチューニングを実装
  - RT スレッド・`top-app`・`foreground` の `uclamp` 最適化
  - `core_ctl` の Big コア隔離解除と Medium コア移行しきい値の改善
  - RAM 12GB 向けの VM / ZRAM スワップ設定最適化
  - `/vendor/etc/thermal/thermal.conf` の常温 10℃ / 36℃ キャップのみ安全に緩和（HW 保護・Tj 85℃・42℃ 以上の段階スロットリングは維持）
- KernelSU Manager の「アクション」ボタンからの即時再適用・状態確認（`action.sh`）およびオンライン更新（`updateJson`）に対応
