# arrows M08 Smoothness Tuner

[English](README.en.md)

FCNT arrows Alpha（M08 / MediaTek MT6897）向けの **KernelSU モジュール** および **専用 Material 3 設定アプリ（`net.ryuya_dev.m08tuner`）** です。  
高いハードウェア性能を持ちながら日常操作や 60Hz 動画再生で引っかかりが発生しやすい原因に対し、システムパーティションを一切書き換えず安全にチューニングして滑らかさを改善します。

## 対象端末

- **機種**：FCNT arrows Alpha（M08 / `fuji`）
- **SoC**：MediaTek MT6897（Dimensity 8350 クラス）
- **環境**：KernelSU（[arrows-root-m08](https://github.com/ryuya0124/arrows-root-m08) による一時 root / `ksud late-load` にも対応）

## 実測ベンチマーク（M08 実機・同条件比較）

設定画面スクロール・通知シェード開閉・ホーム画面スワイプの自動操作テストでの計測結果です。

| 指標 | 標準（Before） | 適用後（After） | 変化 |
|---|---:|---:|---|
| CPU 待ちストール（テスト中 PSI） | 2.40 秒 | **1.22 秒** | **-49%** |
| メジャーページフォルト（テスト中） | 6,186 回 | **281 回** | **-95%** |
| 設定画面 Janky / Legacy Janky | 0.82% / 5.99% | **0.28% / 2.28%** | **約 1/3** |
| 設定画面 p99 フレーム時間 | 48 ms | **15 ms** | **-69%** |
| SystemUI（通知シェード）p99 / Missed Vsync | 25 ms / 2 | **17 ms / 0** | **-32% / ゼロ** |
| ホーム（fjhome）p99 / Missed Vsync | 20 ms / 1 | **13 ms / 0** | **-35% / ゼロ** |
| 背面温度（`back_temp`）変化 | +0.39 ℃ | **±0.00 ℃** | 発熱増なし |

## 設定アプリでできること

`/data/adb/m08_smooth_tune/config.conf` に **20 個のスイッチと 6 段階のキャッシュプロセス上限** を保存します。常駐アプリの管理と ART 最適化は別の操作です。

### 1. CPU・スケジューラとメモリ（各 5 項目）

- RT スレッド、top-app、foreground の uclamp、Big コアの隔離解除、コア移行しきい値を個別に切り替えられます。
- スワップ傾向、VFS キャッシュとウォーターマーク、ZRAM 先読み、ダーティキャッシュ、キャッシュアプリの Freezer を調整できます。
- キャッシュ上限は **16 / 24 / 32 / 48 / 64 / 標準** から選択します。「標準」はモジュールの上限指定を解除します。v2.2.0 の `memory_diet=0` も、明示的な上限指定がなければ標準に移行します。

### 2. サーマル・表示・通知と自動維持（10 項目）

- **サーマル** は常温時の CPU 上限を緩和し、36・38・40℃ のしきい値を 37・39・41℃ に変更します。純正ファイルと照合し、42℃ 以上のしきい値が一つでも異なる場合は適用しません。
- **app_opt** の常温 CPU 制限と通常アプリの 90Hz 制限は個別に解除できます。
- **60Hz ガード** はユーザー 0 が 60Hz を選択し、最低レートが未設定または 0 の場合だけ 60Hz に固定します。120Hz・自動への切り替えやガードの OFF で、管理中の値だけを元に戻します。
- **SurfaceFlinger** は 60Hz の描画期限、動画経路の CPU 下限、latch_unsignaled、90Hz の描画期限を個別に調整できます。app_opt と SurfaceFlinger の変更後はソフトリブートしてください。
- **スリープ中の通知** は Doze のタイマーを AOSP 標準に合わせます。
- **ソフトリブート後の自動維持** は Android の再起動やカーネル設定のリセットを検出して再適用します。OFF でも 60Hz ガードは独立して監視を続けます。

### 3. ART 事前最適化（専用アプリ）

- 端末上の未コンパイル（`verify`）パッケージ数と最適化済み（`speed / speed-profile`）件数を可視化
- **推奨 ART 最適化（`bg-dexopt-job`）** および **全アプリ `speed-profile` 実行** をワンタップで実行可能

### 4. 常駐ブロートウェア個別管理（専用アプリ）

一覧を展開すると **29 パッケージ** を 1 件ずつ無効化・再有効化できます。表示と変更はユーザー 0 のみが対象で、既定のホームは保護されます。KamiFG・通話・FeliCa は対象外です。

- FCNT AI（`com.fcnt.aicore`, `com.fcnt.createwithai`, `com.fcnt.aiservices`）
- Moto PC 連携 / Smart Connect（`com.motorola.mobiledesktop`, `com.motorola.mobiledesktop.core`）
- シンプルホーム（`com.fujitsu.mobile_phone.fjhome_simple`）
- Moto Launcher（`com.motorola.launcher3`）
- MotoCare（`com.motorola.motocare`）
- Meta / Aura 事前導入広告（`com.facebook.aura`, `com.aura.oobe.motorola`）
- FCNT 会員・コミュニティ・おすすめ（らくらくコミュニティ / La Member's / おすすめ 等）
- FCNT メモリクリーン（`com.fujitsu.mobile_phone.memoryclean`）
- FCNT サイドバー・ウィジェット（スライドインランチャー / NX・時計・天気ウィジェット）
- FCNT ヘルスケア・歩数計（`healthcare`, `fjpedometerservice`）
- FCNT ゲームモード・ゲーム系（`gamemode`, `gamelauncher`, `gamegallery`）
- 診断・ログ収集・PartnerSetup（`nativedropboxagent`, `bug2go`, `collectdevicelog`, `partnersetup`）
- Digital Wellbeing（`com.google.android.apps.wellbeing`）

## インストールと使い方

1. [Releases](https://github.com/ryuya0124/arrows-m08-smoothness-tuner/releases) から以下をダウンロードします：
   - **モジュール ZIP**：`arrows-m08-smoothness-tuner-vX.Y.Z.zip`
   - **専用設定アプリ APK**（任意・推奨）：`arrows-m08-smoothness-tuner-vX.Y.Z-release.apk`
2. KernelSU Manager の「モジュール」タブからモジュール ZIP をインストールします。
3. 専用設定アプリ APK をインストールし、KernelSU Manager のスーパーユーザー設定で **M08 Smoothness Tuner**（`net.ryuya_dev.m08tuner`）を許可します。
4. アプリ上から各項目を個別に ON/OFF したり、ART 事前最適化・再適用・ソフトリブートを実行できます。

アプリとモジュールは同じ版を推奨します。v2.2.x のモジュールでは、グループ内の 1 項目でも OFF の場合、再適用時にはグループ全体を OFF にします。

## 設定を元に戻す

**フルリブート後も Android の永続設定は残ります。** 有効なモジュールは起動時にも設定を再適用します。無効化だけでは永続設定は戻りません。

1. root が利用できるうちに、実行ログの下の **「全設定復元」** を押します。無効化・削除予約済みでもモジュールが残っていれば実行できます。root シェルでは `sh /data/adb/modules/m08_smooth_tune/apply.sh --restore` でも実行できます。
2. 自動適用が停止し、モジュールのマウントを解除します。表示の変更はソフトリブート後に反映されます。選択内容は残り、「今すぐ再適用」、設定変更、KernelSU の Action で再開します。
3. 使用を終了する場合は復元結果を確認してから KernelSU で無効化・削除してください。削除時にも復元を試みますが、起動中に Android のサービスが利用できない場合は失敗することがあります。

v2.3.3 以降は、初回変更前の `cached_apps_freezer`、`app_standby_enabled`、`device_idle_constants`、`min_refresh_rate`、`max_cached_processes` を `/data/adb/m08_smooth_tune/snapshots/` に記録します。現在値がモジュールの設定値と一致するときだけ元の値に戻し、元が未設定なら削除します。旧版で記録されていない変更前の値は復元できません。常駐アプリの無効化と ART 最適化は復元対象外です。

## ビルド方法

```bash
# コンパニオン APK（リリースビルド）
./gradlew assembleRelease lintRelease

# KernelSU モジュール ZIP + APK 配置 + SHA256SUMS.txt 生成
python3 scripts/build-zip.py
```

`dist/` にモジュール ZIP・署名済みリリース APK・`SHA256SUMS.txt` が生成されます。

## ライセンス

[MIT License](LICENSE)

## 開発を応援する

このプロジェクトが役に立ったら、[GitHub Sponsors](https://github.com/sponsors/ryuya0124) で開発を応援していただけるとうれしいです。

[![開発を応援する](https://img.shields.io/badge/Sponsor-EA4AAA?style=for-the-badge&logo=githubsponsors&logoColor=white)](https://github.com/sponsors/ryuya0124)
