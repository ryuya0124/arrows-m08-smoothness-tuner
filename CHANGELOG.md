# Changelog

## v2.3.3 (2026-12-25)

- 常温時のサーマル調整で 42℃ 以上のしきい値が変わる問題を修正し、適用前に純正設定と照合するようにしました。
- 「全設定復元」を追加しました。永続設定の変更前の値を記録し、他のアプリが変更した値を保護しながら復元します。
- 60Hz ガードをソフトリブート監視から独立させ、画面設定の変更時はガードだけを同期するようにしました。
- 起動時の表示設定、旧版からの設定移行、無効化・削除時の処理を修正しました。適用や再起動の失敗も画面で確認できます。
- 常駐アプリの管理と既定ホームの保護をユーザー 0 に統一し、一覧は展開時に読み込むようにしました。
- ART の集計・進捗・中断判定を修正し、画面回転後も操作を続けられるようにしました。
- 横画面の余白とリフレッシュレート表示を修正し、APK とモジュール ZIP の生成方法を見直しました。

## v2.3.2 (2026-12-25)

- **Gradle を最新安定版（9.9.4）に更新したメンテナンスリリースです**

## v2.3.1 (2026-12-24)

- **ウォッチドッグの PID が再利用された際に無関係なプロセスを誤って終了する問題を修正しました**
  - モジュールと設定アプリの両方で `/proc/<pid>/cmdline` を照合し、`watch.sh` のプロセスかどうかを確認して古いロックと PID ファイルを安全に回収します
- **設定画面を閉じた後にアプリがクラッシュする問題を修正しました**
  - 画面の更新前に `MainActivity` が破棄されていないか確認し、バックグラウンド処理の開始前には `Executor` の終了状態も確認します
- **設定の保存・適用時にファイルの書き込みが競合しないようにしました**
  - 設定ファイルは同じディレクトリ内の一時ファイルから `mv -f` で原子的に置き換え、失敗時の終了コードを正しく返すようにしました
  - `apply.sh` は `mkdir` による排他ロック（`.apply.lock`）で多重実行を防ぎ、一時ファイル名に PID を付けるようにしました
- **ART 最適化の開始直後にキャンセルが反映されない問題を修正しました**
  - ジョブ ID の確定前にキャンセルした場合も、確定後に `cmd package art cancel` を 1 回だけ送信します
- **画面回転時にスイッチやチップが誤作動したり、表示が崩れたりする問題を修正しました**
  - スイッチとチップの自動保存を無効化し、画面の状態を復元する際に変更イベントを抑制します
- **`RootShell` で標準入力・標準出力のストリームが閉じられずに残る問題を修正しました**

## v2.3.0 (2026-12-07)

- **すべてのシステムチューニング項目と常駐アプリを 1 つずつ完全個別 ON/OFF 化しました**
  - **システムチューニング（全 20 個別スイッチ＋キャッシュプロセス上限 6 段階チップ）**：
    - **CPU・スケジューラ（5 項目）**：`uclamp_rt_tune` / `uclamp_top_app_tune` / `uclamp_fg_tune` / `core_ctl_big_unisolate` / `core_ctl_up_thres`
    - **メモリ・ZRAM ダイエット（5 項目＋上限 6 段階＋整理ボタン）**：`vm_swappiness` / `vm_vfs_watermark` / `zram_page_cluster` / `vm_dirty_tune` / `app_freezer_tune` ＋ `max_cached_processes`（`16/24/32/48/64/標準(80)`）
    - **サーマル・app_opt・表示・通知・維持（10 項目）**：`thermal_cap_relax` / `app_opt_cpu_unlock` / `app_opt_rr_unlock` / `sf_60hz_guard` / `sf_60hz_duration` / `sf_60hz_cpupolicy` / `sf_latch_unsignaled` / `sf_90hz_timing` / `sleep_notif_fix` / `soft_reboot_keep`
    - 旧バージョン（`v2.0.x`〜`v2.2.x`）の統合キーからの設定移行も自動対応
  - **常駐ブロートウェア個別管理（全 29 パッケージを 1 パッケージ = 1 スイッチ化）**：
    - グループまとめを廃止し、FCNT AI・Moto PC 連携・Meta Aura・FCNT 会員・ウィジェット・ヘルスケア・ゲーム系・診断／ログ・Wellbeing の全 29 パッケージを 1 つずつ個別に無効化／復元可能にしました（使用中ホームは自動保護、KamiFG・通話・FeliCa は対象外）

## v2.2.1 (2026-12-07)

- **キャッシュプロセス上限をアプリから自由に選択できるようにしました**（`max_cached_processes`）
  - Material 3 フィルターチップで **`16 (軽量)` / `24` / `32 (推奨)` / `48` / `64` / `標準 (80)`** の 6 段階をワンタップ切替可能にしました
  - 現在 ActivityManager で有効な実効値（`CUR_MAX_CACHED_PROCESSES`）を見出し横にリアルタイム表示し、選択値は `/data/adb/m08_smooth_tune/config.conf` へ保存されソフトリブート後も維持されます

## v2.2.0 (2026-12-07)

- **メモリダイエット強化トグル（`memory_diet`）をモジュールおよび設定アプリへ追加しました**
  - ZRAM 先読み停止（`vm.page-cluster=0`）、ダーティキャッシュ適正化（`5/15`）、`extra_free_kbytes=49152`、`stat_interval=10` を適用
  - M08 の過剰なキャッシュプロセス上限（`CUR_MAX_CACHED_PROCESSES=80`）を AOSP 標準の `32` へ引き下げ、`cached_apps_freezer=enabled` を有効化（実機検証で ZRAM スワップ `2.8GB → 1.2GB`・物理空き RAM `384MB → 1,241MB` に改善）
- **設定アプリへライブメモリ表示＆ワンタップキャッシュ整理機能を追加しました**
  - ステータスカードに現在の `空き RAM / ZRAM 使用量` をリアルタイム表示し、不要なキャッシュプロセスのみを安全に解放する **「キャッシュプロセスを今すぐ整理（`am kill-all`）」** ボタンを追加
- **常駐ブロートウェア個別管理を 5 → 13 グループへ大幅拡充しました**（通話・FeliCa・ランチャー・KamiFG 等は保護）
  - Meta / Aura 事前導入広告（`com.facebook.aura` 等）、FCNT 会員・コミュニティ、FCNT メモリクリーン、FCNT サイドバー・ウィジェット、FCNT ヘルスケア・歩数計、FCNT ゲームモード系、OEM 診断・ログ収集・PartnerSetup、Digital Wellbeing を追加

## v2.1.1 (2026-12-07)

- **スリープ中通知修正（`sleep_notif_fix`）を AOSP 標準 Doze 準拠へ改善しました**
  - Deep Doze や App Standby を無効化するのではなく、M08 独自の超攻撃的タイマー（画面消灯 60 秒で即 Deep Doze）を `device_idle_constants` により **AOSP 標準値** へ正常化します
    - `inactive_to=30m` / `sensing_to=4m` / `locating_to=30s` / `motion_inactive_to=10m` / `idle_after_inactive_to=30m`（完全静止約 64 分後に Deep Doze）
    - `light_after_inactive_to=3m` / `light_max_idle_to=15m` / `idle_pending_to=5m` / `max_idle_pending_to=10m` / `min_time_to_alarm=1h`
  - Deep Doze・Light Doze・App Standby はすべて AOSP 通り有効なまま動作するため、長時間の就寝時省電力と日常の確実な通知受信を両立します（OFF 時は `device_idle_constants` を削除して即座に M08 標準へ復元）

## v2.1.0 (2026-12-07)

- **スリープ中通知遅延の修正トグル（`sleep_notif_fix`）をモジュールおよび設定アプリへ追加しました**
  - M08 標準の超攻撃的 Deep Doze（画面消灯わずか約 60 秒で突入し、1〜6 時間バックグラウンド通信・通常優先度プッシュを凍結）のみを安全に無効化し、省電力性の高い **Light Doze は有効のまま維持** します（`cmd deviceidle disable deep` / `enable light`）
  - あわせて `app_standby_enabled=0` により、LINE やメッセージ等の通知アプリが `RARE` / `RESTRICTED` バケットへ自動降格されて通知が遅延するのを防ぎます
  - 個別 ON/OFF に対応し、OFF に戻すと即座に Deep Doze と App Standby を標準状態へ復元します（ソフトリブート後も `watch.sh` により自動維持）

## v2.0.2 (2026-12-06)

- **専用設定アプリ（`net.ryuya_dev.m08tuner`）へ R8 最適化・リソース縮小・ロケール最適化を適用し大幅に軽量化しました**
  - `minifyEnabled true` / `shrinkResources true` / `proguard-android-optimize.txt` + `localeFilters = ['ja', 'en']` を有効化
  - **APK サイズ**：`11.7 MB` → **`1.4 MB`（約 -88%）**
  - **DEX サイズ**：2 ファイル合計 `9.95 MB` → 単一 `classes.dex` **`0.68 MB`（約 -93%、MultiDex 解消）**
  - **`resources.arsc`**：`1.29 MB` → **`0.46 MB`（-64%）**

## v2.0.1 (2026-12-06)

- **ART 事前最適化のリアルタイム進捗表示とキャンセル機能を追加しました**（`net.ryuya_dev.m08tuner`）
  - **全アプリ `speed-profile` 実行**：プログレスバー（`0%`〜`100%`）・処理済み／総件数・最適化済み／スキップ件数・現在処理中のパッケージ名・経過時間（`分:秒`）をリアルタイム表示します
  - **推奨 ART 最適化（`bg-dexopt-job`）**：`ArtService` の処理結果をリアルタイム取得し、処理済み件数・最適化済み／スキップ件数・現在処理中のパッケージ名・経過時間を表示します
  - 実行中にワンタップで安全に中断できる **「最適化をキャンセル」** ボタンを追加しました

## v2.0.0 (2026-12-06)

- **専用設定アプリ（Material 3 コンパニオン APK: `net.ryuya_dev.m08tuner`）を追加しました**
  - 既存の v1 系チューニング（`uclamp`・`core_ctl`・`vm`・常温サーマルキャップ緩和・60Hz ガード・60Hz SF 最適化・ソフトリブート維持）を含む **全 10 項目を個別に ON/OFF** できます（OFF 時は即座に標準値へ復元）
  - ライブ状態（モジュール版数・ウォッチドッグ・背面温度・CPU 最大周波数・60Hz ガード・バインドマウント）と実行ログを確認でき、再適用・確認付きソフトリブートも行えます
- **追加軽量化（A-1 / A-2）を実装しました**（KamiFG は対象外）
  - **`app_opt_config-fuji.xml` の常温 CPU キャップ解除**（`global_limit1/2` の 2.3/2.4GHz 制限を解除。45℃ 以上の高温保護は完全維持）
  - **通常アプリ 90Hz 制限解除**（`base_app` の `<limit rr="90"/>` を 120Hz 化し、120Hz⇄90Hz 切替のカクつきを軽減）
  - **90Hz SurfaceFlinger 最適化**（`vendor.debug.sf.dynamic_duration.sf.*.90` を 19.2ms から MediaTek 本来の 13.1ms へ復元）
- **ART 事前最適化機能を追加しました**
  - 設定アプリから現在のコンパイル状況（`speed / speed-profile` 件数と `verify` 件数）を確認し、公式並列最適化（`bg-dexopt-job`）または全アプリ `speed-profile` 最適化をワンタップ実行できます
- **常駐ブロートウェア個別管理（B-4）を追加しました**
  - FCNT AI・Moto PC 連携 / Smart Connect・シンプルホーム・Moto Launcher・MotoCare の 5 グループを個別に無効化／復元できます（使用中のデフォルトホームは誤無効化防止のため自動保護）
- **サーマルキャップ解除の確実性を改善しました**
  - `thermal_safe.conf` へ明示的に `u:object_r:vendor_configs_file:s0` を設定し、マウント切替時に `vendor.mtkpower-service.mediatek` と `thermal_core` を連携再起動することで、常温の CPU 上限（2.20 / 3.20 / 3.35GHz）が確実に反映・復元されるよう修正しました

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
