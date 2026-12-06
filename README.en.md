# arrows M08 Smoothness Tuner

[日本語](README.md)

A **KernelSU module** for **FCNT arrows Alpha (M08 / MediaTek MT6897)** that reduces UI micro-stutters and frame drops without modifying system partitions or disabling high-temperature thermal protections.

## Target Device

- **Device**: FCNT arrows Alpha (M08 / `fuji`)
- **SoC**: MediaTek MT6897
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

## What It Tunes

1. **RT thread & foreground `uclamp`**: Sets `sched_util_clamp_min_rt_default=384`, `top-app` (`latency_sensitive=1`, `min=15`), and `foreground` (`latency_sensitive=1`, `min=20`).
2. **Core migration (`core_ctl`)**: Releases Big core isolation (`cpu7/core_ctl/min_cpus=1`) and adjusts `cpu4`/`cpu0` `up_thres=70`.
3. **Memory / swap (12GB RAM)**: Lowers `vm.swappiness=40`, `vfs_cache_pressure=60`, `watermark_scale_factor=30` to avoid unnecessary ZRAM thrashing.
4. **Safe room-temperature thermal threshold adjustment**: Bind-mounts a modified copy of `/vendor/etc/thermal/thermal.conf` that moves only the overly aggressive `10°C` / `36°C` CPU frequency caps to `42°C–45°C`. Hardware protection (`HW_protection=enabled`), `Tj 85°C` control, battery/charger/modem protections, and high-temperature throttling above `42°C` remain untouched.
5. **60Hz 1080p60 video frame-drop mitigation**: Automatically pairs `min_refresh_rate=60.0` only while the user selects 60Hz to prevent erroneous `group 8` (1Hz idle) switching and HWC missed frames (auto-cleared when returning to 120Hz/auto), and restores SurfaceFlinger's 60Hz duration from 23.6ms to 15.6ms with `min_60_mml=180` and `debug.sf.latch_unsignaled=1` (effective after a soft reboot).

## Installation

1. Download `arrows-m08-smoothness-tuner-vX.Y.Z.zip` from [Releases](https://github.com/ryuya0124/arrows-m08-smoothness-tuner/releases).
2. Flash it in KernelSU Manager under the **Modules** tab.
3. Reboot (or run `ksud late-load` on temporary root). You can also tap **Action** in KernelSU Manager to apply immediately and inspect the status log.
   - **Persists across soft reboots** (`zygote` / `system_server` restarts) via a zero-fork lightweight watchdog (`watch.sh`). The tuning only clears on a **full reboot** (or when disabled/uninstalled).
4. Disable or uninstall the module in KernelSU Manager and perform a full reboot to revert completely.

## Build

```bash
python3 scripts/build-zip.py
```

## License

[MIT License](LICENSE)
