# arrows M08 Smoothness Tuner

[日本語](README.md)

A **KernelSU module** and **Material 3 companion settings app (`net.ryuya_dev.m08tuner`)** for **FCNT arrows Alpha (M08 / MediaTek MT6897)** that reduces UI micro-stutters and 60Hz/90Hz frame drops without modifying system partitions or disabling high-temperature thermal protections.

## Target Device

- **Device**: FCNT arrows Alpha (M08 / `fuji`)
- **SoC**: MediaTek MT6897 (Dimensity 8350 class)
- **Root**: KernelSU (including temporary root / `ksud late-load` via [arrows-root-m08](https://github.com/ryuya0124/arrows-root-m08))

## Measured Results (Same-Condition Benchmark on M08)

| Metric | Stock (Before) | Tuned (After) | Delta |
|---|---:|---:|---|
| CPU stall time (PSI during test) | 2.40 s | **1.22 s** | **-49%** |
| Major page faults (during test) | 6,186 | **281** | **-95%** |
| Settings Janky / Legacy Janky | 0.82% / 5.99% | **0.28% / 2.28%** | **~1/3** |
| Settings p99 frame time | 48 ms | **15 ms** | **-69%** |
| SystemUI p99 / Missed Vsync | 25 ms / 2 | **17 ms / 0** | **-32% / zero** |
| Launcher (fjhome) p99 / Missed Vsync | 20 ms / 1 | **13 ms / 0** | **-35% / zero** |
| Back temperature (`back_temp`) delta | +0.39 °C | **±0.00 °C** | No extra heat |

## Features (All Individually Toggleable ON/OFF)

Preferences are stored in `/data/adb/m08_smooth_tune/config.conf`. Every existing and new feature (12 switches total) can be toggled independently via the companion app, cleanly reverting to stock when turned OFF.

### 1. Core Performance Tuning (Existing)

1. **`uclamp` optimization** (`uclamp_tune`): Sets `sched_util_clamp_min_rt_default=384`, `top-app` (`latency_sensitive=1`, `min=15`), and `foreground` (`latency_sensitive=1`, `min=20`).
2. **Core migration** (`core_ctl_tune`): Releases Big core isolation (`cpu7/core_ctl/min_cpus=1`) and adjusts `cpu4`/`cpu0` `up_thres=70`.
3. **Memory / ZRAM tuning** (`vm_tune`): Sets `vm.swappiness=40`, `vfs_cache_pressure=60`, `watermark_scale_factor=30` for 12GB RAM.
4. **Memory diet boost** (`memory_diet`): Sets `page-cluster=0`, lowers max cached processes from `80` to `32`, and enables `cached_apps_freezer` (plus one-tap cached process trimming in the companion app).
5. **Room-temperature thermal cap relaxation** (`thermal_cap_relax`): Bind-mounts a modified `/vendor/etc/thermal/thermal.conf` unlocking room-temperature `10°C`/`36°C` CPU caps to `2.20 / 3.20 / 3.35GHz` while keeping hardware protection (`HW_protection=enabled`), `Tj 85°C`, battery/charger/modem protections, and `>=42°C` throttling completely intact.

### 2. Extra Lightness, 60Hz / 90Hz Display & Persistence

5. **Unlock room-temp app CPU caps** (`app_opt_cpu_unlock`, soft reboot): Unlocks `global_limit1/2` (2.3/2.4GHz) in `/product/etc/app_opt_config-fuji.xml` via bind mount (keeps `45°C` thermal protection).
6. **Unlock 90Hz base app cap** (`app_opt_rr_unlock`, soft reboot): Raises `<limit rr="90"/>` to `120Hz` to eliminate unnecessary 120Hz⇄90Hz switches.
7. **60Hz video 1Hz-drop guard** (`sf_60hz_guard`): Syncs `min_refresh_rate=60.0` only while 60Hz mode is selected (auto-cleared when returning to 120Hz/auto).
8. **60Hz SurfaceFlinger tuning** (`sf_60hz_timing`, soft reboot): Restores 60Hz SF duration (23.6ms → 15.6ms), sets `min_60_mml=180`, `min_60=160`, and `debug.sf.latch_unsignaled=1`.
9. **90Hz SurfaceFlinger tuning** (`sf_90hz_timing`, soft reboot): Restores 90Hz SF duration (19.2ms → 13.1ms MediaTek default).
10. **AOSP standard Doze timing** (`sleep_notif_fix`): Replaces M08’s aggressive 60s Deep Doze timers with standard AOSP `device_idle_constants` (~64m stillness before Deep Doze, 15m max Light Doze, 5–10m maintenance windows) while keeping Deep Doze, Light Doze, and App Standby enabled.
11. **Soft-reboot persistence** (`soft_reboot_keep`): Ultra-lightweight watchdog (`watch.sh`) keeps tuning active across soft reboots; full reboot always clears all module effects.

### 3. ART Pre-optimization (Companion App)

- Displays live counts of optimized (`speed / speed-profile`) vs unoptimized (`verify`) packages.
- One-tap execution for Android's official parallel **`bg-dexopt-job`** or full **`speed-profile`** compilation.

### 4. Resident Bloatware Manager (Companion App)

Independently disable or re-enable **13 optional resident app groups** (KamiFG, telephony, FeliCa, and active default launcher are protected):

- FCNT AI (`com.fcnt.aicore`, `com.fcnt.createwithai`, `com.fcnt.aiservices`)
- Moto PC Link / Smart Connect (`com.motorola.mobiledesktop`, `com.motorola.mobiledesktop.core`)
- Simple Home (`com.fujitsu.mobile_phone.fjhome_simple`)
- Moto Launcher (`com.motorola.launcher3`)
- MotoCare (`com.motorola.motocare`)
- Meta / Aura promos (`com.facebook.aura`, `com.aura.oobe.motorola`)
- FCNT Community & Member apps (`rakurakucommunity`, `lamembers`, `Recommend`, `Araikata`)
- FCNT Memory Cleaner (`com.fujitsu.mobile_phone.memoryclean`)
- FCNT Sidebar & OEM widgets (`slideinlauncher`, `NXwidget`, `SimpleClockWidget`, `WeatherWidget`)
- FCNT Health & Pedometer (`healthcare`, `fjpedometerservice`)
- FCNT Game Mode & Launcher (`gamemode`, `gamelauncher`, `gamegallery`)
- OEM Diagnostics & Partner Setup (`nativedropboxagent`, `bug2go`, `collectdevicelog`, `partnersetup`)
- Digital Wellbeing (`com.google.android.apps.wellbeing`)

## Installation

1. Download from [Releases](https://github.com/ryuya0124/arrows-m08-smoothness-tuner/releases):
   - **Module ZIP**: `arrows-m08-smoothness-tuner-vX.Y.Z.zip`
   - **Companion APK**: `arrows-m08-smoothness-tuner-vX.Y.Z-release.apk`
2. Flash the module ZIP in KernelSU Manager under **Modules**.
3. Install the companion APK and grant superuser access to **M08 Smoothness Tuner** (`net.ryuya_dev.m08tuner`) in KernelSU Manager.
4. Toggle individual optimizations, run ART pre-optimization, inspect live status/logs, or trigger a soft reboot right from the app.

## Build

```bash
./gradlew assembleRelease lintRelease
python3 scripts/build-zip.py
```

## License

[MIT License](LICENSE)
