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

## Companion app controls

The module saves **20 switches and a six-option cached process limit** in `/data/adb/m08_smooth_tune/config.conf`. ART optimization and resident app management are separate operations.

### 1. CPU and memory (five switches each)

- Adjust uclamp for RT threads, top-app and foreground, Big core isolation and core migration thresholds independently.
- Control swappiness, VFS cache and watermarks, ZRAM read-ahead, dirty memory and the cached app freezer.
- Choose **16 / 24 / 32 / 48 / 64 / Default** for the cached process limit. Default releases the module override. The v2.2.0 setting `memory_diet=0` migrates to Default unless an explicit limit exists.

### 2. Thermal, display, notifications and persistence (ten switches)

- **Thermal tuning** relaxes CPU caps at normal temperatures and moves the 36, 38 and 40°C thresholds to 37, 39 and 41°C. The module rejects changes if any threshold at or above 42°C differs from stock.
- **app_opt** has separate switches for normal-temperature CPU caps and the 90Hz limit on regular apps.
- **60Hz guard** sets the minimum to 60Hz only when user 0 selects 60Hz and the previous minimum is unset or zero. Switching to 120Hz or automatic mode, or turning off the guard, restores the minimum if it is still managed.
- **SurfaceFlinger** has switches for 60Hz frame duration, video CPU policy, latch_unsignaled and 90Hz frame duration. Soft reboot after changing app_opt or SurfaceFlinger settings.
- **Sleep notifications** use AOSP Doze timers.
- **Soft-reboot persistence** reapplies tuning when Android restarts or kernel settings reset. The 60Hz guard keeps working independently when this switch is off.

### 3. ART Pre-optimization (Companion App)

- Displays live counts of optimized (`speed / speed-profile`) vs unoptimized (`verify`) packages.
- One-tap execution for Android's official parallel **`bg-dexopt-job`** or full **`speed-profile`** compilation.

### 4. Resident Bloatware Manager (Companion App)

Expand the list to individually disable or re-enable **29 packages**. Listing, home app protection and changes apply only to user 0. The default home app is protected. KamiFG, telephony and FeliCa are excluded.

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

Use matching app and module versions. On v2.2.x modules, turning off any member of a group disables the whole group on reapplication.

## Restoring settings

**Persistent Android settings survive a full reboot.** An enabled module reapplies tuning on boot. Disabling it alone leaves persistent values in place.

1. While root is available, tap **Restore all settings** below the log. This works while the module is still installed, even if disabled or marked for removal. From a root shell, run `sh /data/adb/modules/m08_smooth_tune/apply.sh --restore`.
2. The module pauses automatic tuning and releases its bind mounts. Soft reboot to refresh display settings. Saved preferences remain available. Tap Reapply, change a setting or use the KernelSU Action to resume.
3. To stop using the module, check the restoration result before disabling or removing it in KernelSU. Uninstall also attempts restoration, which can fail if Android services are unavailable during boot.

Starting with v2.3.3, the module saves the original state of `cached_apps_freezer`, `app_standby_enabled`, `device_idle_constants`, `min_refresh_rate` and `max_cached_processes` under `/data/adb/m08_smooth_tune/snapshots/` before changing each value. It restores a value only if it still matches the module override, deleting the key if it was originally absent. It cannot recover values that older releases never recorded. Disabled apps and ART optimizations are unaffected.

## Build

```bash
./gradlew assembleRelease lintRelease
python3 scripts/build-zip.py
```

## License

[MIT License](LICENSE)

## Support development

If this project helps you, consider supporting my work on [GitHub Sponsors](https://github.com/sponsors/ryuya0124).

[![Support development](https://img.shields.io/badge/Sponsor-EA4AAA?style=for-the-badge&logo=githubsponsors&logoColor=white)](https://github.com/sponsors/ryuya0124)
