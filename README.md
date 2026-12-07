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

## 機能一覧（すべて専用アプリから個別 ON/OFF 可能）

設定は `/data/adb/m08_smooth_tune/config.conf` に保存され、既存機能も含めて **全 12 項目を個別に ON/OFF** できます。OFF にした項目は即座に標準値へ復元されます。

### 1. 基本パフォーマンス最適化（既存機能）

1. **`uclamp` 最適化** (`uclamp_tune`)
   - `sched_util_clamp_min_rt_default=384`、`top-app`（`latency_sensitive=1`, `min=15`）、`foreground`（`latency_sensitive=1`, `min=20`）
2. **Big / Medium コア移行性改善** (`core_ctl_tune`)
   - `cpu7/core_ctl/min_cpus=1` で Big コア隔離を解除し、`cpu4` / `cpu0` の `up_thres` を `70` へ調整
3. **メモリ・ZRAM スワップ適正化** (`vm_tune`)
   - RAM 12GB 向けに `swappiness=40`、`vfs_cache_pressure=60`、`watermark_scale_factor=30` へ調整
4. **メモリダイエット強化** (`memory_diet`)
   - ZRAM 先読み停止（`page-cluster=0`）・キャッシュプロセス上限 `80 → 32`・`cached_apps_freezer=enabled` により ZRAM 消費と無駄な常駐メモリを大幅削減（アプリからワンタップのキャッシュ整理 `am kill-all` も実行可能）
5. **常温 CPU サーマルキャップ緩和** (`thermal_cap_relax`)
   - `/vendor/etc/thermal/thermal.conf` の常温 10℃ / 36℃ キャップのみバインドマウントで緩和し、常温時の上限を本来の `2.20 / 3.20 / 3.35GHz` へ解放
   - **ハードウェア保護（`HW_protection=enabled`）・Tj 85℃ 制御・バッテリー／充電／モデム保護・42℃ 以上の段階スロットリングは完全維持**

### 2. 追加軽量化・60Hz / 90Hz 表示最適化・維持

5. **常温アプリ CPU キャップ解除** (`app_opt_cpu_unlock`) ※ソフトリブート後に反映
   - `/product/etc/app_opt_config-fuji.xml` の `global_limit1/2`（2.3/2.4GHz 常温制限）をバインドマウントで解除（45℃ 以上の高温保護は維持）
6. **通常アプリ 90Hz 制限解除** (`app_opt_rr_unlock`) ※ソフトリブート後に反映
   - `base_app` の `<limit rr="90"/>` を 120Hz 化し、120Hz⇄90Hz 切替によるカクつきを軽減
7. **60Hz 動画 1Hz 誤切替ガード** (`sf_60hz_guard`)
   - 端末設定が 60Hz のときだけ `min_refresh_rate=60.0` を自動連動し、YouTube 1080p60 等のコマ落ちを防止（120Hz / 自動へ戻すと自動解除）
8. **60Hz SurfaceFlinger 最適化** (`sf_60hz_timing`) ※ソフトリブート後に反映
   - 60Hz 描画期限を 23.6ms → 15.6ms へ短縮し、`min_60_mml=180`・`min_60=160`・`debug.sf.latch_unsignaled=1` を適用
9. **90Hz SurfaceFlinger 最適化** (`sf_90hz_timing`) ※ソフトリブート後に反映
   - 90Hz 描画期限を 19.2ms → 13.1ms（MediaTek 標準値）へ復元
10. **スリープ中通知の AOSP 標準化** (`sleep_notif_fix`)
    - M08 独自の 60 秒即 Deep Doze タイマーを AOSP 標準（静止約 64 分後・Light 最大 15 分・メンテ 5〜10 分）へ正常化し、省電力を維持しつつ通知遅延を解消
11. **ソフトリブート後の自動維持** (`soft_reboot_keep`)
    - 超軽量ウォッチドッグ（`watch.sh`）により、ソフトリブート後も設定を自動維持（フルリブート時は必ず解除）

### 3. ART 事前最適化（専用アプリ）

- 端末上の未コンパイル（`verify`）パッケージ数と最適化済み（`speed / speed-profile`）件数を可視化
- **推奨 ART 最適化（`bg-dexopt-job`）** および **全アプリ `speed-profile` 実行** をワンタップで実行可能

### 4. 常駐ブロートウェア個別管理（専用アプリ）

任意で **13 グループ** を個別に無効化／復元できます（**KamiFG・通話・FeliCa・使用中ホームは保護**）：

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
   - **ソフトリブート後も自動維持**されます。モジュール効果を完全に外す場合は **フルリブート** または KernelSU Manager からの無効化／アンインストールを行ってください（システム領域は無変更のため安全に復旧できます）。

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
