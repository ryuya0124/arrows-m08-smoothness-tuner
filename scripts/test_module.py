#!/usr/bin/env python3
"""端末に接続せず、一時ディレクトリと模擬コマンドでモジュールを検査する。"""

import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import tempfile
import time
import unittest
import zipfile

ROOT = Path(__file__).resolve().parents[1]
THERMAL = """HW_protection=enabled
threshold= [10000, 36000, 38000, 40000, 42000, 46000, 48000]
freq= [2850000, 2300000, 2200000, 2000000, 1800000, 1600000, 1200000]
freq= [3050000, 2300000, 2200000, 2000000, 1800000, 1400000, 1200000]
freq= [1800000, 1500000, 1200000]
threshold= [42000, 50000, 85000]
"""
FLAGS = """thermal_cap_relax=0
app_opt_cpu_unlock=0
app_opt_rr_unlock=0
soft_reboot_keep=0
sf_60hz_guard=0
"""
STUBS = r"""
settings() {
    echo "settings $*" >> calls
    if [ "$1" = --user ]; then [ "$2" = 0 ] || return 1; shift 2; fi
    case "$1" in
        get) if [ -e "$3" ]; then cat "$3"; else echo null; fi ;;
        put)
            [ ! -e "fail.$3" ] || return 1
            if [ -f slow ]; then touch writing; sleep 0.3; fi
            printf '%s' "$4" > "$3"
            touch settings_system.xml ;;
        delete) rm -f "$3" ;;
        *) return 1 ;;
    esac
}
device_config() { settings "$@"; }
getprop() { echo 1; }
resetprop() { echo "resetprop $*" >> calls; }
cmd() {
    echo "cmd $*" >> calls
    case "$2" in
        enabled) if [ -f "idle_$3" ]; then cat "idle_$3"; else echo 1; fi ;;
        enable) echo 1 > "idle_$3" ;;
        disable) echo 0 > "idle_$3" ;;
    esac
}
nsenter() { [ "$5" = cat ] && cat "$6"; }
setsid() { return 1; }
# 模擬環境には Android の /proc がないため、テストで起動したプロセスの生存だけを確認する。
owns_script() { [ -n "$1" ] && kill -0 "$1" 2>/dev/null; }
"""

WATCH_STUBS = r"""
pidof() { echo "pidof $1" >> calls; cat server_pid; }
wait_android_ready() { echo "ready $1" >> calls; }
# 実際には待たず、待機ごとに画面や設定の変更を模擬する。最後は監視を停止する。
sleep() {
    echo "sleep $1" >> calls
    step="./wake.$(grep -c '^sleep ' calls)"
    if [ -f "$step" ]; then . "$step"; else touch "$MODDIR/disable"; fi
}
"""


class ModuleTest(unittest.TestCase):
    def setUp(self):
        work = tempfile.TemporaryDirectory()
        self.addCleanup(work.cleanup)
        self.root = Path(work.name)
        self.module = self.root / "module"
        self.config = self.root / "config"
        self.config.mkdir()
        self.file = self.config / "config.conf"
        self.file.write_text(FLAGS)
        shutil.copytree(ROOT / "module", self.module)
        for path in self.module.glob("*.sh"):
            source = path.read_text().replace("/data/adb/m08_smooth_tune", "./config")
            source = source.replace("/data/system/users/0/settings_system.xml", "./settings_system.xml")
            # /proc/sys/ の途中にある /sys/ を二重に置換しない。
            source = re.sub(r"/(?:proc|sys|dev/cpuctl|data/adb|vendor|product)/", r"./fake\g<0>", source)
            if path.name == "common.sh":
                source += STUBS
            path.write_text(source)
        (self.root / "calls").touch()
        (self.root / "settings_system.xml").touch()

    def run_shell(self, *args, status=0):
        result = subprocess.run(["sh", *args], cwd=self.root, text=True, capture_output=True, timeout=10)
        log = self.module / "last_apply.log"
        self.assertEqual(status, result.returncode, result.stderr + (log.read_text() if log.exists() else ""))
        return result.stdout.strip()

    def sync(self, status=0):
        self.run_shell("module/apply.sh", "--sync-60hz-guard", status=status)

    def fake_node(self, path, value):
        node = self.root / "fake" / path.lstrip("/")
        node.parent.mkdir(parents=True, exist_ok=True)
        node.write_text(f"{value}\n")

    def run_watch(self, *wake_actions):
        # 設定の解析とドリフト判定は実物を使い、判定されれば必ず復旧対象になる値を用意する。
        common = self.module / "common.sh"
        source = common.read_text().replace("load_config() {", "load_config() {\n    echo load >> calls")
        common.write_text(source + WATCH_STUBS)
        (self.module / "apply.sh").write_text('echo "$1" >> calls\n')
        self.fake_node("/proc/sys/kernel/sched_util_clamp_min_rt_default", 0)
        (self.root / "fake/proc/123").mkdir()
        (self.root / "server_pid").write_text("123\n")
        # ファイルシステムの時刻精度にかかわらず、最初のスタンプより確実に古くする。
        disabled = self.root / "disabled.conf"
        disabled.write_text(FLAGS)
        for path in (self.file, self.config, disabled):
            os.utime(path, (100000, 100000))
        for index, action in enumerate(wake_actions, 1):
            (self.root / f"wake.{index}").write_text(action + "\n")
        self.run_shell("module/watch.sh")
        self.assertEqual(list(self.module.glob(".watch*")), [])
        return (self.root / "calls").read_text().splitlines()

    def test_guard_only_and_restore(self):
        self.file.write_text("soft_reboot_keep=0\nsf_60hz_guard=1\n")
        peak = self.root / "peak_refresh_rate"
        minimum = self.root / "min_refresh_rate"
        for original in (None, "0", "0.00"):
            if original is not None:
                minimum.write_text(original)
            peak.write_text("60.00")
            os.utime(self.root / "settings_system.xml", (100000, 100000))
            self.sync()
            self.assertEqual(minimum.read_text(), "60.0")
            self.assertEqual((self.module / ".settings_stamp").stat().st_mtime, 100000)
            minimum.write_text("60")
            peak.write_text("120")
            self.sync()
            self.assertEqual(minimum.read_text() if minimum.exists() else None, original)
        self.assertNotIn("resetprop", (self.root / "calls").read_text())
        self.assertFalse((self.module / "last_apply.log").exists())

    def test_failed_write_and_external_change(self):
        self.file.write_text("sf_60hz_guard=1\n")
        (self.root / "peak_refresh_rate").write_text("60")
        failure = self.root / "fail.min_refresh_rate"
        failure.touch()
        self.sync(status=1)
        self.assertFalse((self.config / "snapshots/min_refresh_rate").exists())
        failure.unlink()
        self.sync()
        minimum = self.root / "min_refresh_rate"
        minimum.write_text("90")
        self.file.write_text("sf_60hz_guard=0\n")
        self.sync()
        self.assertEqual(minimum.read_text(), "90")

    def test_disabled_or_removed_only_permits_restore(self):
        for name in ("disable", "remove"):
            marker = self.module / name
            marker.touch()
            self.sync(status=3)
            self.run_shell("module/apply.sh", "--set", "vm_swappiness", "1", status=3)
            self.assertEqual(self.file.read_text(), FLAGS)
            self.assertEqual((self.root / "calls").read_text(), "")
            self.run_shell("module/apply.sh", "--restore")
            (self.root / "calls").write_text("")
            marker.unlink()

    def test_settings_survive_updates_until_restore(self):
        idle = self.root / "device_idle_constants"
        cache = self.root / "max_cached_processes"
        standby = self.root / "app_standby_enabled"
        deep = self.root / "idle_deep"
        deep.write_text("0")
        idle.write_text("a=1,b=2")
        cache.write_text("72")
        self.run_shell("module/apply.sh", "boot")
        self.assertEqual(deep.read_text().strip(), "1")
        self.run_shell("module/apply.sh", "--set", "max_cached_processes", "48")
        self.assertEqual(cache.read_text(), "48")
        standby.write_text("0")
        self.run_shell("module/apply.sh", "--restore")
        self.assertEqual(standby.read_text(), "0")
        self.assertEqual(deep.read_text().strip(), "0")
        self.assertEqual(cache.read_text(), "72")
        self.assertEqual(idle.read_text(), "a=1,b=2")
        self.assertFalse((self.root / "cached_apps_freezer").exists())
        self.run_shell("module/apply.sh", "boot", status=3)

    def test_uninstall_waits_for_active_apply(self):
        (self.root / "slow").touch()
        process = subprocess.Popen(["sh", "module/apply.sh", "boot"], cwd=self.root,
                                   stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        try:
            for _ in range(100):
                if (self.root / "writing").exists():
                    break
                time.sleep(.02)
            self.assertTrue((self.root / "writing").exists())
            self.run_shell("module/uninstall.sh")
            self.assertIsNotNone(process.poll())
            self.assertFalse((self.root / "max_cached_processes").exists())
            self.assertFalse((self.root / "cached_apps_freezer").exists())
            self.sync(status=3)
        finally:
            process.wait(timeout=5)

    def test_watchdog_waits_for_pid_publication(self):
        self.file.write_text("soft_reboot_keep=0\nsf_60hz_guard=1\n")
        lock = self.module / ".watch.lock"
        lock.mkdir()
        watch = subprocess.Popen(["sh", "module/watch.sh"], cwd=self.root)
        try:
            time.sleep(.35)
            self.assertIsNone(watch.poll())
            self.assertFalse((self.module / ".watch.pid").exists())
            (lock / "pid").write_text(str(os.getpid()))
            self.assertEqual(watch.wait(timeout=4), 0)
            self.assertEqual((lock / "pid").read_text(), str(os.getpid()))
        finally:
            if watch.poll() is None:
                watch.terminate()
                watch.wait(timeout=4)

    def test_watch_m08_screen_off_skips_checks_until_wake(self):
        self.fake_node("/sys/class/leds/lcd-backlight/brightness", 0)
        self.file.write_text("soft_reboot_keep=1\nsf_60hz_guard=1\n")
        calls = self.run_watch(
            'cat disabled.conf > "$CONF_FILE"; touch -t 202001010000 "$CONF_STAMP" "$CONF_FILE"',
            ":",
            "echo 128 > fake/sys/class/leds/lcd-backlight/brightness",
        )
        self.assertEqual(calls, ["load", "pidof system_server", "sleep 60", "sleep 60", "sleep 60", "load"])

    def test_watch_m08_screen_off_restores_after_soft_reboot(self):
        self.fake_node("/sys/class/leds/lcd-backlight/brightness", 0)
        self.file.write_text("soft_reboot_keep=1\nsf_60hz_guard=1\n")
        calls = self.run_watch(
            "rmdir fake/proc/123; mkdir fake/proc/456; echo 456 > server_pid",
            ":", ":", ":", 'touch "$PAUSED"',
        )
        self.assertEqual(calls, [
            "load", "pidof system_server", "sleep 60", "ready 60", "sleep 2", "pidof system_server",
            "soft-reboot", "sleep 15", "ready 60", "soft-reboot-settle", "sleep 60", "sleep 60",
        ])

    def test_watch_screen_on_caches_config_and_reloads_equal_timestamp(self):
        self.fake_node("/sys/class/leds/lcd-backlight/brightness", 128)
        self.file.write_text("soft_reboot_keep=1\nsf_60hz_guard=1\n")
        calls = self.run_watch(
            ":",
            'cat disabled.conf > "$CONF_FILE"; touch -t 202001010000 "$CONF_STAMP" "$CONF_FILE"',
        )
        self.assertEqual(calls, [
            "load", "pidof system_server", "sleep 20", "ready 60", "drift-restore",
            "ready 60", "--sync-60hz-guard", "sleep 20", "load",
        ])

    def test_watch_uses_only_initial_backlights_and_checks_all_paths(self):
        self.fake_node("/sys/class/backlight/panel/brightness", 1)
        self.fake_node("/sys/devices/platform/display/backlight/panel/brightness", 0)
        self.fake_node("/sys/class/leds/lcd-backlight/brightness", 0)
        self.file.write_text("soft_reboot_keep=0\nsf_60hz_guard=1\n")
        calls = self.run_watch(
            "echo 0 > fake/sys/class/backlight/panel/brightness\n"
            "mkdir fake/sys/class/leds/new-backlight; echo 1 > fake/sys/class/leds/new-backlight/brightness",
            "echo 1 > fake/sys/devices/platform/display/backlight/panel/brightness",
        )
        self.assertEqual(calls, ["load", "sleep 20", "sleep 60", "ready 60", "--sync-60hz-guard", "sleep 20"])

    def test_watch_missing_backlight_and_replaced_config(self):
        self.file.write_text("soft_reboot_keep=0\nsf_60hz_guard=1\n")
        (self.module / ".watch_conf.stamp").touch()
        # 古い設定ファイルへの差し替えはディレクトリの更新時刻で検出する。
        calls = self.run_watch('mv disabled.conf "$CONF_FILE"; touch -t 202001010000 "$CONF_STAMP" "$CONF_DIR"')
        self.assertEqual(calls, ["load", "sleep 20", "load"])

    def test_watch_config_deletion_and_recreation(self):
        self.file.write_text("soft_reboot_keep=0\nsf_60hz_guard=1\n")
        # 更新時刻が古いままでも、削除時は既定値に戻し、再作成時は新しい設定を読む。
        calls = self.run_watch(
            'rm "$CONF_FILE"; touch -r disabled.conf "$CONF_DIR"',
            'cp -p disabled.conf "$CONF_FILE"; touch -r disabled.conf "$CONF_DIR"',
        )
        self.assertEqual(calls, [
            "load", "sleep 20", "load", "pidof system_server", "ready 60", "drift-restore",
            "ready 60", "--sync-60hz-guard", "sleep 20", "load",
        ])

    def test_concurrent_deltas_preserve_both_edits(self):
        (self.root / "slow").touch()
        first = subprocess.Popen(["sh", "module/apply.sh", "--set", "vm_swappiness", "0"], cwd=self.root)
        try:
            self.run_shell("module/apply.sh", "--set", "uclamp_rt_tune", "0")
            self.assertEqual(first.wait(timeout=5), 0)
            config = self.file.read_text().splitlines()
            self.assertIn("vm_swappiness=0", config)
            self.assertIn("uclamp_rt_tune=0", config)
            self.assertEqual(len(config), 21)
        finally:
            first.wait(timeout=5)

    def test_failed_restore_can_be_retried(self):
        minimum = self.root / "min_refresh_rate"
        minimum.write_text("0.00")
        (self.root / "peak_refresh_rate").write_text("60.0")
        self.file.write_text("sf_60hz_guard=1\n")
        self.sync()
        failure = self.root / "fail.min_refresh_rate"
        failure.touch()
        self.run_shell("module/apply.sh", "--restore", status=1)
        self.assertTrue((self.config / "snapshots/min_refresh_rate").exists())
        failure.unlink()
        self.run_shell("module/apply.sh", "--restore")
        self.assertEqual(minimum.read_text(), "0.00")

    def test_legacy_priority_and_guard_without_soft_reboot(self):
        probe = 'MODDIR=module; . module/common.sh; load_config && watch_needed && ' \
                'echo "$max_cached_processes $zram_page_cluster $vm_dirty_tune $uclamp_rt_tune"'
        legacy = "memory_diet=0\nuclamp_tune=1\n"
        modern = "soft_reboot_keep=0\nsf_60hz_guard=1\nvm_dirty_tune=1\nuclamp_rt_tune=0\n"
        for config in (legacy + modern, modern + legacy):
            self.file.write_text(config)
            self.assertEqual(self.run_shell("-c", probe), "0 0 1 0")
        self.file.write_text("max_cached_processes=24\n" + modern + legacy)
        self.assertEqual(self.run_shell("-c", probe), "24 0 1 0")

    def test_thermal_high_stages_and_ota(self):
        stock = self.root / "stock"
        stock.write_text(THERMAL)
        self.run_shell("-c", ". module/overlays.sh; build_thermal stock safe")
        safe = self.root / "safe"
        self.assertIn("37000, 39000, 41000, 42000, 46000, 48000", safe.read_text())
        safe.write_text(safe.read_text().replace("46000", "47000"))
        self.run_shell("-c", ". module/overlays.sh; validate_high_stages stock safe", status=1)
        refresh = ". module/common.sh; . module/overlays.sh; refresh_stock thermal stock cached"
        self.run_shell("-c", refresh)
        stock.write_text("")
        self.run_shell("-c", refresh, status=1)
        self.assertEqual((self.root / "cached").read_text(), THERMAL)
        stock.write_text(THERMAL + "ota=2\n")
        self.run_shell("-c", refresh)
        self.assertEqual((self.root / "cached").read_text(), stock.read_text())

    def test_app_opt_rejects_truncation_and_handles_individual_switches(self):
        xml = '<root>\n<a>0, 1800000, 4, 2400000, 7, 2400000</a>\n' \
              '<b>0, 1800000, 4, 2300000, 7, 2300000</b>\n<limit rr="90"/>\n'
        source = self.root / "stock"
        source.write_text(xml)
        validate = ". module/overlays.sh; validate_stock app_opt stock"
        self.run_shell("-c", validate, status=1)
        source.write_text(xml + "</root>\n")
        self.run_shell("-c", validate + " && app_opt_cpu_unlock=1 && app_opt_rr_unlock=0 && build_app_opt stock safe")
        self.assertIn("3350000", (self.root / "safe").read_text())
        self.assertIn('rr="90"', (self.root / "safe").read_text())

    def test_early_properties_and_timeout(self):
        self.file.write_text("sf_60hz_timing=0\nsf_90hz_timing=0\n")
        self.run_shell("module/post-fs-data.sh")
        calls = (self.root / "calls").read_text()
        self.assertIn("late.60 23600000", calls)
        self.assertIn("late.90 19200000", calls)
        self.assertIn("latch_unsignaled 0", calls)
        self.assertNotIn("15600000", calls)
        self.run_shell("-c", "MODDIR=module; . module/common.sh; getprop() { echo 0; }; "
                             "sleep() { :; }; wait_android_ready 1", status=1)

    def test_action_preserves_partial_failure_and_rejects_bad_delta(self):
        (self.root / "fail.cached_apps_freezer").touch()
        output = self.run_shell("module/action.sh", status=1)
        self.assertIn("failures=1", output)
        self.run_shell("module/apply.sh", "--set", "max_cached_processes", "17", status=2)
        self.run_shell("module/apply.sh", "--set", "x;touch bad", "1", status=2)
        self.assertFalse((self.root / "bad").exists())

    def test_apk_metadata_must_match_before_packing(self):
        script = self.root / "scripts/build-zip.py"
        script.parent.mkdir()
        shutil.copy(ROOT / "scripts/build-zip.py", script)
        apk = self.root / "app/build/outputs/apk/release/app-release.apk"
        apk.parent.mkdir(parents=True)
        apk.touch()
        metadata = apk.with_name("output-metadata.json")
        for name, code, valid in (("2.3.3", 234, False), ("2.3.4", 233, False), ("2.3.4", 234, True)):
            metadata.write_text(json.dumps({"elements": [
                {"outputFile": apk.name, "versionName": name, "versionCode": code}
            ]}))
            result = subprocess.run(["python3", str(script)], capture_output=True)
            self.assertEqual(result.returncode == 0, valid)
            self.assertEqual(bool(list((self.root / "dist").glob("*.apk"))), valid)
        with zipfile.ZipFile(next((self.root / "dist").glob("*.zip"))) as archive:
            self.assertIsNone(archive.testzip())
            self.assertIn("common.sh", archive.namelist())


if __name__ == "__main__":
    unittest.main()
