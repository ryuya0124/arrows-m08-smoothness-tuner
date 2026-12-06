# arrows M08 Smoothness Tuner

[English](README.en.md)

FCNT arrows Alpha（M08 / MediaTek MT6897）向けの **KernelSU モジュール**です。  
高いハードウェア性能を持ちながら日常操作で引っかかり（マイクロスタッタ・フレーム落ち）が発生しやすい原因に対し、システムパーティションを変更せず安全にチューニングして滑らかさを改善します。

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

## チューニング内容と安全設計

1. **RT スレッド・フォアグラウンドの `uclamp` 最適化**
   - `sched_util_clamp_min_rt_default = 384`（標準 `0`）により SurfaceFlinger や入力処理の立ち上がり遅延を軽減
   - `top-app`（`latency_sensitive=1`, `min=15`）および SystemUI が動作する `foreground`（`latency_sensitive=1`, `min=20`）の応答性を改善
2. **Big / Medium コア移行性の改善**
   - `cpu7/core_ctl/min_cpus = 1` で Big コア隔離を解除し、`cpu4` / `cpu0` の `up_thres` を `70` へ調整
3. **RAM 12GB 向けメモリ・スワップ設定の適正化**
   - `vm.swappiness = 40`（標準 `100`）、`vfs_cache_pressure = 60`、`watermark_scale_factor = 30`（標準 `95`）で過剰なスワップアウトとページフォルトを抑制
4. **常温サーマルキャップの安全な緩和**
   - 標準の `/vendor/etc/thermal/thermal.conf` にある 10℃（室温以下）および 36℃ からの過剰な CPU 上限キャップのみ、バインドマウントで `42℃〜45℃` 以降へ緩和
   - **ハードウェア保護（`HW_protection=enabled`）・Tj 85℃ 制御・バッテリー／充電／モデム保護・42℃ 以上の段階スロットリングは一切変更せず維持**します
   - `mtkpower-service` 等の HAL プロセス再起動は行わず、システムパーティションも書き換えません
5. **60Hz 動画再生（YouTube 1080p60 等）のフレーム落ち対策**
   - 端末設定が 60Hz のときだけ `min_refresh_rate=60.0` を自動連動させ、`group 8`（1Hz 特殊アイドル）への誤切替と HWC フレーム落ちを防止（120Hz / 自動へ戻すと自動解除）
   - `system.prop` / `resetprop` で 60Hz の SurfaceFlinger 描画期限を 23.6ms → 15.6ms（本来の値）へ適正化し、`min_60_mml=180`・`debug.sf.latch_unsignaled=1` を適用（ソフトリブート後に SurfaceFlinger へ反映）

## インストールと使い方

1. [Releases](https://github.com/ryuya0124/arrows-m08-smoothness-tuner/releases) から `arrows-m08-smoothness-tuner-vX.Y.Z.zip` をダウンロードします。
2. KernelSU Manager の「モジュール」タブから ZIP を選択してインストールします。
3. 再起動（または一時 root の再起動後に `ksud late-load`）すると自動適用されます。
   - 再起動せず今すぐ反映したい場合は、KernelSU Manager のモジュール一覧から **「アクション」** ボタンを押すと即時適用され、適用結果と温度ログが表示されます。
   - **ソフトリブート（`zygote` / `system_server` 再起動）後も自動維持**されます（超軽量ウォッチドッグが再起動や設定リセットを検知して自動復元します）。効果が外れるのは **フルリブート時**（およびモジュール無効化・アンインストール時）のみです。
4. 元に戻す場合は KernelSU Manager から無効化またはアンインストールしてフルリブートしてください（システム変更なしのため完全に元へ戻ります）。

## ビルド方法

```bash
python3 scripts/build-zip.py
```

`dist/` にモジュール ZIP と `SHA256SUMS.txt` が生成されます。

## ライセンス

[MIT License](LICENSE)
