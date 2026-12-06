# Changelog

## v1.0.3 (2026-12-06)

- 60Hz 設定時の YouTube 1080p60 動画などで 60fps が出ない／フレーム落ちする問題への対策を追加しました
  - **60Hz 自動ガード**：端末のリフレッシュレート設定が 60Hz のときだけ自動で `min_refresh_rate=60.0` を連動し、`group 8`（1Hz 特殊アイドル）への誤切替と HWC フレーム落ちを防止します（120Hz や自動に戻すと自動解除され、1Hz LTPO 省電力を維持します）
  - **SurfaceFlinger 60Hz タイミング適正化**：`system.prop` と `resetprop` により、60Hz 描画期限（`vendor.debug.sf.dynamic_duration.sf.*.60`）を 23.6ms から MediaTek 本来の 15.6ms へ戻し、`min_60_mml=180`・`min_60=160`・`debug.sf.latch_unsignaled=1` を適用します（ソフトリブート後に SurfaceFlinger へ反映）
- ソフトリブート時に `service.sh` が再実行された際、`watch.sh` が 2 プロセス起動しないようロック機構を強化しました

## v1.0.2 (2026-12-06)

- 実機ソフトリブート検証に基づき、ソフトリブート検知後にフレームワーク初期化完了を待って 15 秒後に追い適用する処理を追加しました
- `watch.sh` のドリフト監視に `foreground/cpu.uclamp.min`（`0.00` へのリセット検知）を追加しました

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
