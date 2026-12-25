package net.ryuya_dev.m08tuner;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * M08 チューニングモジュール設定（全 20 個別項目＋キャッシュ上限）・ART 最適化・常駐 29 パッケージ個別管理を扱うリポジトリ。
 */
public final class TunerRepository {

    // CPU・スケジューラ個別キー（5 項目）
    public static final String KEY_UCLAMP_RT = "uclamp_rt_tune";
    public static final String KEY_UCLAMP_TOP = "uclamp_top_app_tune";
    public static final String KEY_UCLAMP_FG = "uclamp_fg_tune";
    public static final String KEY_CORE_BIG = "core_ctl_big_unisolate";
    public static final String KEY_CORE_UP = "core_ctl_up_thres";

    // メモリ・ZRAM ダイエット個別キー（5 項目＋上限選択）
    public static final String KEY_VM_SWAPPINESS = "vm_swappiness";
    public static final String KEY_VM_VFS_WM = "vm_vfs_watermark";
    public static final String KEY_ZRAM_PC = "zram_page_cluster";
    public static final String KEY_VM_DIRTY = "vm_dirty_tune";
    public static final String KEY_APP_FREEZER = "app_freezer_tune";
    public static final String KEY_MAX_CACHED = "max_cached_processes";
    public static final List<Integer> VALID_MAX_CACHED = Collections.unmodifiableList(Arrays.asList(0, 16, 24, 32, 48, 64));

    // サーマル・app_opt・表示・通知・維持個別キー（10 項目）
    public static final String KEY_THERMAL = "thermal_cap_relax";
    public static final String KEY_APP_OPT_CPU = "app_opt_cpu_unlock";
    public static final String KEY_APP_OPT_RR = "app_opt_rr_unlock";
    public static final String KEY_SF_60HZ_GUARD = "sf_60hz_guard";
    public static final String KEY_SF_60HZ_DUR = "sf_60hz_duration";
    public static final String KEY_SF_60HZ_CPU = "sf_60hz_cpupolicy";
    public static final String KEY_SF_LATCH = "sf_latch_unsignaled";
    public static final String KEY_SF_90HZ_TIMING = "sf_90hz_timing";
    public static final String KEY_SLEEP_NOTIF = "sleep_notif_fix";
    public static final String KEY_SOFT_REBOOT_KEEP = "soft_reboot_keep";

    private static final String MOD_DIR = "/data/adb/modules/m08_smooth_tune";
    private static final String CONF_DIR = "/data/adb/m08_smooth_tune";
    private static final String CONF_FILE = CONF_DIR + "/config.conf";

    private static final String APPLY = "sh " + MOD_DIR + "/apply.sh";
    private static final String MODULE_BLOCKED = "[ -e " + MOD_DIR + "/disable ] || [ -e "
            + MOD_DIR + "/remove ] || [ -e " + MOD_DIR + "/.uninstalling ]";
    private static final String CHECK_MODULE = "if " + MODULE_BLOCKED + " || [ ! -f "
            + MOD_DIR + "/apply.sh ]; then exit 3; fi; ";
    private static final String CURRENT_MODULE = "[ -f " + MOD_DIR + "/common.sh ] && [ -f "
            + MOD_DIR + "/persistent.sh ]";

    private static final String AOSP_IDLE_CONST =
            "light_after_inactive_to=180000,light_idle_to=300000,light_max_idle_to=900000,"
                    + "inactive_to=1800000,sensing_to=240000,locating_to=30000,motion_inactive_to=600000,"
                    + "idle_after_inactive_to=1800000,idle_pending_to=300000,max_idle_pending_to=600000,"
                    + "idle_to=3600000,max_idle_to=21600000,min_time_to_alarm=3600000";

    private static final Pattern PATTERN_ART_CANCEL = Pattern.compile("pm art cancel ([A-Za-z0-9-]+)");

    /**
     * 画面上の配置セクション。
     */
    public enum FeatureSection {
        CPU,
        MEMORY,
        EXTRA
    }

    /**
     * 個別チューニング項目の定義。
     */
    public static final class FeatureSpec {
        public final String key;
        public final int titleRes;
        public final int descRes;
        public final FeatureSection section;
        public final boolean requiresSoftReboot;

        public FeatureSpec(String key, int titleRes, int descRes, FeatureSection section, boolean requiresSoftReboot) {
            this.key = key;
            this.titleRes = titleRes;
            this.descRes = descRes;
            this.section = section;
            this.requiresSoftReboot = requiresSoftReboot;
        }
    }

    /**
     * 常駐ブロートウェア単一パッケージの定義（1 パッケージ = 1 スイッチ）。
     */
    public static final class BloatPackageSpec {
        public final String packageName;
        public final int titleRes;

        public BloatPackageSpec(String packageName, int titleRes) {
            this.packageName = packageName;
            this.titleRes = titleRes;
        }
    }

    /**
     * 常駐パッケージの実機状態。
     */
    public static final class BloatPackageState {
        public final boolean installed;
        public final boolean disabled;
        public final boolean lockedDefaultHome;

        public BloatPackageState(boolean installed, boolean disabled, boolean lockedDefaultHome) {
            this.installed = installed;
            this.disabled = disabled;
            this.lockedDefaultHome = lockedDefaultHome;
        }
    }

    /**
     * ART コンパイル状況の集計結果。
     */
    public static final class ArtStats {
        public final boolean available;
        public final int optimizedCount;
        public final int verifyCount;

        public ArtStats(boolean available, int optimizedCount, int verifyCount) {
            this.available = available;
            this.optimizedCount = optimizedCount;
            this.verifyCount = verifyCount;
        }
    }

    /**
     * ART 最適化の進行フェーズ。
     */
    public enum ArtPhase {
        PREPARING,
        BG_RUNNING,
        FULL_RUNNING,
        CLEANUP,
        RECOUNTING
    }

    /**
     * ART 最適化のリアルタイム進捗スナップショット。
     */
    public static final class ArtProgress {
        public final ArtPhase phase;
        public final int processedCount;
        public final int totalCount;
        public final int performedCount;
        public final int skippedCount;
        public final String currentPackage;
        public final long elapsedSeconds;

        public ArtProgress(
                ArtPhase phase,
                int processedCount,
                int totalCount,
                int performedCount,
                int skippedCount,
                String currentPackage,
                long elapsedSeconds
        ) {
            this.phase = phase;
            this.processedCount = processedCount;
            this.totalCount = totalCount;
            this.performedCount = performedCount;
            this.skippedCount = skippedCount;
            this.currentPackage = currentPackage;
            this.elapsedSeconds = elapsedSeconds;
        }

        public int getPercent() {
            if (totalCount <= 0) {
                return -1;
            }
            int pct = (int) Math.min(100L, (processedCount * 100L) / totalCount);
            return Math.max(0, pct);
        }
    }

    /**
     * ART 最適化の進捗通知コールバック。
     */
    public interface ArtProgressListener {
        void onProgress(ArtProgress progress);
    }

    enum ArtState {
        PREPARING, RUNNING, CANCEL_REQUESTED, FINISHING, COMPLETED, ABORTED, FAILED
    }

    @FunctionalInterface
    interface CancelCommandRunner {
        boolean run(String command);
    }

    /** 開始判定とキャンセル受付を直列化し、終了したジョブへの要求を拒否する。 */
    public static final class ArtCancelHandle {
        private static final Executor DISPATCHER = Executors.newSingleThreadExecutor(task -> {
            Thread thread = new Thread(task, "m08-art-cancel-dispatch");
            thread.setDaemon(true);
            return thread;
        });
        private final boolean full;
        private final CancelCommandRunner runner;
        private ArtState state = ArtState.PREPARING;
        private volatile CompletableFuture<Boolean> cancellation;
        private String jobId;

        public ArtCancelHandle(boolean full) {
            this(full, command -> {
                RootShell.Result result = RootShell.run(command, 10_000L);
                return result.isSuccess() && !result.output.contains("Job not found")
                        && !result.output.contains("Error:");
            });
        }

        ArtCancelHandle(boolean full, CancelCommandRunner runner) {
            this.full = full;
            this.runner = runner;
        }

        synchronized ArtState state() {
            return state;
        }

        synchronized boolean begin() {
            if (state != ArtState.PREPARING) return false;
            state = ArtState.RUNNING;
            return true;
        }

        synchronized void setJobId(String id) {
            if (id == null || !id.matches("[A-Za-z0-9-]+") || jobId != null) return;
            jobId = id;
            dispatchIfReady();
        }

        public synchronized boolean requestCancel() {
            if (state == ArtState.PREPARING) {
                state = ArtState.ABORTED;
            } else if (state == ArtState.RUNNING) {
                state = ArtState.CANCEL_REQUESTED;
                dispatchIfReady();
            } else {
                return false;
            }
            return true;
        }

        private void dispatchIfReady() {
            if (state != ArtState.CANCEL_REQUESTED || cancellation != null || (full && jobId == null)) return;
            String command = full ? "cmd package art cancel " + jobId : "cmd package bg-dexopt-job --cancel";
            cancellation = CompletableFuture.supplyAsync(() -> runner.run(command), DISPATCHER)
                    .exceptionally(error -> false);
        }

        synchronized boolean seal() {
            boolean requested = state == ArtState.CANCEL_REQUESTED;
            state = ArtState.FINISHING;
            return requested;
        }

        boolean cancelSucceeded() {
            return cancellation != null && cancellation.join();
        }

        synchronized void complete(ArtRunResult result) {
            state = result.cancelled ? ArtState.ABORTED : result.success ? ArtState.COMPLETED : ArtState.FAILED;
        }
    }

    /**
     * ART 最適化実行の結果。
     */
    public static final class ArtRunResult {
        public final boolean success;
        public final boolean cancelled;
        public final long elapsedSeconds;
        public final int processedCount;
        public final int performedCount;
        public final int skippedCount;
        public final int failedCount;
        public final int cancelledCount;
        public final boolean cancelFailed;
        public final ArtStats before;
        public final ArtStats after;
        public final String output;

        public ArtRunResult(
                boolean success,
                boolean cancelled,
                long elapsedSeconds,
                int processedCount,
                int performedCount,
                int skippedCount,
                int failedCount,
                int cancelledCount,
                boolean cancelFailed,
                ArtStats before,
                ArtStats after,
                String output
        ) {
            this.success = success;
            this.cancelled = cancelled;
            this.elapsedSeconds = elapsedSeconds;
            this.processedCount = processedCount;
            this.performedCount = performedCount;
            this.skippedCount = skippedCount;
            this.failedCount = failedCount;
            this.cancelledCount = cancelledCount;
            this.cancelFailed = cancelFailed;
            this.before = before;
            this.after = after;
            this.output = output;
        }
    }

    /**
     * 画面表示用の最新スナップショット。
     */
    public static final class Snapshot {
        public boolean rootAvailable;
        public boolean moduleInstalled;
        public boolean moduleDisabled;
        public String moduleVersion = "";
        public String watchdogState = "";
        public String backTempText = "";
        public String cpuMaxText = "";
        public boolean supportsRestore;
        public boolean paused;
        public boolean guardLocked;
        public String peakRate = "";
        public String minRate = "";
        public String mountsText = "";
        public String availableMemory = "";
        public String usedSwap = "";
        public int maxCachedProcesses = 32;
        public String liveMaxCachedText = "";
        public String defaultHomePackage = "";
        public String lastLog = "";
        public final Map<String, Boolean> featureEnabled = new LinkedHashMap<>();
        public final Map<String, BloatPackageState> bloatStates = new LinkedHashMap<>();
    }

    public static final List<FeatureSpec> FEATURES = Collections.unmodifiableList(Arrays.asList(
            // CPU・スケジューラ（5 項目）
            new FeatureSpec(KEY_UCLAMP_RT, R.string.feat_uclamp_rt_title, R.string.feat_uclamp_rt_desc, FeatureSection.CPU, false),
            new FeatureSpec(KEY_UCLAMP_TOP, R.string.feat_uclamp_top_title, R.string.feat_uclamp_top_desc, FeatureSection.CPU, false),
            new FeatureSpec(KEY_UCLAMP_FG, R.string.feat_uclamp_fg_title, R.string.feat_uclamp_fg_desc, FeatureSection.CPU, false),
            new FeatureSpec(KEY_CORE_BIG, R.string.feat_core_big_title, R.string.feat_core_big_desc, FeatureSection.CPU, false),
            new FeatureSpec(KEY_CORE_UP, R.string.feat_core_up_title, R.string.feat_core_up_desc, FeatureSection.CPU, false),
            // メモリ・ZRAM ダイエット（5 項目）
            new FeatureSpec(KEY_VM_SWAPPINESS, R.string.feat_vm_swappiness_title, R.string.feat_vm_swappiness_desc, FeatureSection.MEMORY, false),
            new FeatureSpec(KEY_VM_VFS_WM, R.string.feat_vm_vfs_title, R.string.feat_vm_vfs_desc, FeatureSection.MEMORY, false),
            new FeatureSpec(KEY_ZRAM_PC, R.string.feat_zram_pc_title, R.string.feat_zram_pc_desc, FeatureSection.MEMORY, false),
            new FeatureSpec(KEY_VM_DIRTY, R.string.feat_vm_dirty_title, R.string.feat_vm_dirty_desc, FeatureSection.MEMORY, false),
            new FeatureSpec(KEY_APP_FREEZER, R.string.feat_freezer_title, R.string.feat_freezer_desc, FeatureSection.MEMORY, false),
            // サーマル・app_opt・表示・通知・維持（10 項目）
            new FeatureSpec(KEY_THERMAL, R.string.feat_thermal_title, R.string.feat_thermal_desc, FeatureSection.EXTRA, false),
            new FeatureSpec(KEY_APP_OPT_CPU, R.string.feat_app_opt_cpu_title, R.string.feat_app_opt_cpu_desc, FeatureSection.EXTRA, true),
            new FeatureSpec(KEY_APP_OPT_RR, R.string.feat_app_opt_rr_title, R.string.feat_app_opt_rr_desc, FeatureSection.EXTRA, true),
            new FeatureSpec(KEY_SF_60HZ_GUARD, R.string.feat_60hz_guard_title, R.string.feat_60hz_guard_desc, FeatureSection.EXTRA, false),
            new FeatureSpec(KEY_SF_60HZ_DUR, R.string.feat_sf_60hz_dur_title, R.string.feat_sf_60hz_dur_desc, FeatureSection.EXTRA, true),
            new FeatureSpec(KEY_SF_60HZ_CPU, R.string.feat_sf_60hz_cpu_title, R.string.feat_sf_60hz_cpu_desc, FeatureSection.EXTRA, true),
            new FeatureSpec(KEY_SF_LATCH, R.string.feat_sf_latch_title, R.string.feat_sf_latch_desc, FeatureSection.EXTRA, true),
            new FeatureSpec(KEY_SF_90HZ_TIMING, R.string.feat_sf_90hz_title, R.string.feat_sf_90hz_desc, FeatureSection.EXTRA, true),
            new FeatureSpec(KEY_SLEEP_NOTIF, R.string.feat_sleep_notif_title, R.string.feat_sleep_notif_desc, FeatureSection.EXTRA, false),
            new FeatureSpec(KEY_SOFT_REBOOT_KEEP, R.string.feat_soft_reboot_keep_title, R.string.feat_soft_reboot_keep_desc, FeatureSection.EXTRA, false)
    ));

    public static final List<BloatPackageSpec> BLOAT_PACKAGES = Collections.unmodifiableList(Arrays.asList(
            new BloatPackageSpec("com.fcnt.aicore", R.string.pkg_fcnt_aicore),
            new BloatPackageSpec("com.fcnt.createwithai", R.string.pkg_fcnt_createwithai),
            new BloatPackageSpec("com.fcnt.aiservices", R.string.pkg_fcnt_aiservices),
            new BloatPackageSpec("com.motorola.mobiledesktop", R.string.pkg_moto_desktop),
            new BloatPackageSpec("com.motorola.mobiledesktop.core", R.string.pkg_moto_desktop_core),
            new BloatPackageSpec("com.fujitsu.mobile_phone.fjhome_simple", R.string.pkg_simple_home),
            new BloatPackageSpec("com.motorola.launcher3", R.string.pkg_moto_launcher),
            new BloatPackageSpec("com.facebook.aura", R.string.pkg_meta_aura),
            new BloatPackageSpec("com.aura.oobe.motorola", R.string.pkg_aura_oobe),
            new BloatPackageSpec("com.fcnt.mobile_phone.rakurakucommunity", R.string.pkg_rakuraku_comm),
            new BloatPackageSpec("com.fcnt.mobile_phone.lamembers", R.string.pkg_lamembers),
            new BloatPackageSpec("com.fujitsu.mobile_phone.Recommend", R.string.pkg_fcnt_recommend),
            new BloatPackageSpec("com.fujitsu.mobile_phone.Araikata", R.string.pkg_fcnt_araikata),
            new BloatPackageSpec("com.fujitsu.mobile_phone.memoryclean", R.string.pkg_fcnt_memclean),
            new BloatPackageSpec("com.fujitsu.mobile_phone.slideinlauncher", R.string.pkg_fcnt_slidein),
            new BloatPackageSpec("com.fujitsu.mobile_phone.NXwidget", R.string.pkg_fcnt_nxwidget),
            new BloatPackageSpec("com.fujitsu.mobile_phone.SimpleClockWidget", R.string.pkg_fcnt_clockwidget),
            new BloatPackageSpec("com.fujitsu.mobile_phone.WeatherWidget", R.string.pkg_fcnt_weatherwidget),
            new BloatPackageSpec("com.fujitsu.mobile_phone.healthcare", R.string.pkg_fcnt_healthcare),
            new BloatPackageSpec("com.fujitsu.mobile_phone.fjpedometerservice", R.string.pkg_fcnt_pedometer),
            new BloatPackageSpec("com.fcnt.mobile_phone.gamemode", R.string.pkg_fcnt_gamemode),
            new BloatPackageSpec("com.fcnt.mobile_phone.gamelauncher", R.string.pkg_fcnt_gamelauncher),
            new BloatPackageSpec("com.fcnt.mobile_phone.gamegallery", R.string.pkg_fcnt_gamegallery),
            new BloatPackageSpec("com.motorola.motocare", R.string.pkg_motocare),
            new BloatPackageSpec("com.motorola.android.nativedropboxagent", R.string.pkg_moto_dropbox),
            new BloatPackageSpec("com.motorola.bug2go", R.string.pkg_moto_bug2go),
            new BloatPackageSpec("com.fcnt.mobile_phone.collectdevicelog", R.string.pkg_fcnt_devicelog),
            new BloatPackageSpec("com.google.android.partnersetup", R.string.pkg_google_partner),
            new BloatPackageSpec("com.google.android.apps.wellbeing", R.string.pkg_wellbeing)
    ));

    private static final Map<String, FeatureSpec> FEATURE_BY_KEY = new HashMap<>();
    private static final Map<String, BloatPackageSpec> BLOAT_BY_PKG = new HashMap<>();

    static {
        for (FeatureSpec spec : FEATURES) {
            FEATURE_BY_KEY.put(spec.key, spec);
        }
        for (BloatPackageSpec spec : BLOAT_PACKAGES) {
            BLOAT_BY_PKG.put(spec.packageName, spec);
        }
    }

    static String buildSnapshotCommand() {
        StringBuilder cmd = new StringBuilder();
        cmd.append("echo ROOT=1; ");
        cmd.append("if [ -d ").append(MOD_DIR).append(" ]; then echo MOD=1; ");
        cmd.append("grep '^version=' ").append(MOD_DIR).append("/module.prop 2>/dev/null | head -n 1; ");
        cmd.append("if ").append(MODULE_BLOCKED).append("; then echo MOD_DIS=1; fi; ");
        cmd.append("if ").append(CURRENT_MODULE).append("; then echo RESTORE=1; fi; ");
        cmd.append("[ -f ").append(MOD_DIR).append("/.restored ] && echo PAUSED=1; ");
        cmd.append("wp=$(cat ").append(MOD_DIR).append("/.watch.pid 2>/dev/null); ");
        cmd.append("case \"$wp\" in ''|*[!0-9]*) wp='' ;; esac; ");
        cmd.append("if [ -n \"$wp\" ] && [ -r \"/proc/$wp/cmdline\" ] && ")
                .append("tr '\\0' ' ' < \"/proc/$wp/cmdline\" 2>/dev/null | grep -q 'watch\\.sh'; ")
                .append("then echo WATCH=running:$wp; else echo WATCH=stopped; fi; ");
        cmd.append("[ -f ").append(CONF_DIR).append("/snapshots/min_refresh_rate ] && echo GUARD_LOCK=1 || echo GUARD_LOCK=0; ");
        cmd.append("else echo MOD=0; echo WATCH=stopped; fi; ");
        cmd.append("grep -q '/vendor/etc/thermal/thermal.conf' /proc/1/mountinfo 2>/dev/null && echo M_THERMAL=1 || echo M_THERMAL=0; ");
        cmd.append("grep -q '/product/etc/app_opt_config-fuji.xml' /proc/1/mountinfo 2>/dev/null && echo M_APPOPT=1 || echo M_APPOPT=0; ");
        cmd.append("echo P0=$(cat /sys/devices/system/cpu/cpufreq/policy0/scaling_max_freq 2>/dev/null); ");
        cmd.append("echo P4=$(cat /sys/devices/system/cpu/cpufreq/policy4/scaling_max_freq 2>/dev/null); ");
        cmd.append("echo P7=$(cat /sys/devices/system/cpu/cpufreq/policy7/scaling_max_freq 2>/dev/null); ");
        cmd.append("echo TEMP=$(cat /sys/class/thermal/thermal_zone9/temp 2>/dev/null); ");
        cmd.append("awk '/^MemAvailable:/{a=$2} /^SwapTotal:/{st=$2} /^SwapFree:/{sf=$2} END{printf \"MEM_AVAIL=%d\\nSWAP_USED=%d\\n\", a, (st-sf)}' /proc/meminfo 2>/dev/null; ");
        cmd.append("dumpsys activity settings 2>/dev/null | sed -n 's/.*CUR_MAX_CACHED_PROCESSES=\\([0-9][0-9]*\\).*/CUR_CACHED=\\1/p' | head -n 1; ");
        cmd.append("echo PEAK=$(settings --user 0 get system peak_refresh_rate </dev/null 2>/dev/null); ");
        cmd.append("echo MIN=$(settings --user 0 get system min_refresh_rate </dev/null 2>/dev/null); ");
        cmd.append("HOME_CMP=$(cmd package resolve-activity --brief --user 0 -c android.intent.category.HOME -a android.intent.action.MAIN 2>/dev/null | tail -n 1); ");
        cmd.append("echo HOME=${HOME_CMP%%/*}; ");
        cmd.append("echo ===CONF===; [ -f ").append(CONF_FILE).append(" ] && cat ").append(CONF_FILE).append("; ");
        cmd.append("echo ===PKGS===; pm list packages --user 0 2>/dev/null; ");
        cmd.append("echo ===DISPKGS===; pm list packages -d --user 0 2>/dev/null; ");
        cmd.append("echo ===LOG===; if [ -f ").append(MOD_DIR).append("/last_apply.log ]; then tail -n 25 ")
                .append(MOD_DIR).append("/last_apply.log; fi");
        return cmd.toString();
    }

    /**
     * 端末の最新状態を一括取得する（軽量・高速）。
     */
    public Snapshot loadSnapshot() {
        Snapshot snapshot = new Snapshot();
        for (FeatureSpec spec : FEATURES) {
            snapshot.featureEnabled.put(spec.key, true);
        }

        RootShell.Result res = RootShell.run(buildSnapshotCommand(), 20_000L);
        if (!res.isSuccess() || !res.output.contains("ROOT=1")) {
            snapshot.rootAvailable = false;
            return snapshot;
        }
        snapshot.rootAvailable = true;

        String p0 = "";
        String p4 = "";
        String p7 = "";
        String tempRaw = "";
        String memAvailKb = "";
        String swapUsedKb = "";
        String peak = "";
        String min = "";
        boolean thermalMounted = false;
        boolean appOptMounted = false;
        boolean guardLocked = false;
        Map<String, String> rawConf = new LinkedHashMap<>();
        Map<String, Boolean> installedPackages = new HashMap<>();
        Map<String, Boolean> disabledPackages = new HashMap<>();
        StringBuilder logBuilder = new StringBuilder();

        String section = "HEADER";
        String[] lines = res.output.split("\\r?\\n");
        for (String line : lines) {
            if ("===CONF===".equals(line)) {
                section = "CONF";
                continue;
            } else if ("===PKGS===".equals(line)) {
                section = "PKGS";
                continue;
            } else if ("===DISPKGS===".equals(line)) {
                section = "DISPKGS";
                continue;
            } else if ("===LOG===".equals(line)) {
                section = "LOG";
                continue;
            }

            if ("HEADER".equals(section)) {
                if ("MOD=1".equals(line)) {
                    snapshot.moduleInstalled = true;
                } else if ("MOD_DIS=1".equals(line)) {
                    snapshot.moduleDisabled = true;
                } else if ("RESTORE=1".equals(line)) {
                    snapshot.supportsRestore = true;
                } else if ("PAUSED=1".equals(line)) {
                    snapshot.paused = true;
                } else if (line.startsWith("version=")) {
                    snapshot.moduleVersion = line.substring("version=".length()).trim();
                } else if (line.startsWith("WATCH=")) {
                    snapshot.watchdogState = line.substring("WATCH=".length()).trim();
                } else if ("GUARD_LOCK=1".equals(line)) {
                    guardLocked = true;
                } else if ("M_THERMAL=1".equals(line)) {
                    thermalMounted = true;
                } else if ("M_APPOPT=1".equals(line)) {
                    appOptMounted = true;
                } else if (line.startsWith("P0=")) {
                    p0 = line.substring(3).trim();
                } else if (line.startsWith("P4=")) {
                    p4 = line.substring(3).trim();
                } else if (line.startsWith("P7=")) {
                    p7 = line.substring(3).trim();
                } else if (line.startsWith("TEMP=")) {
                    tempRaw = line.substring(5).trim();
                } else if (line.startsWith("MEM_AVAIL=")) {
                    memAvailKb = line.substring(10).trim();
                } else if (line.startsWith("SWAP_USED=")) {
                    swapUsedKb = line.substring(10).trim();
                } else if (line.startsWith("CUR_CACHED=")) {
                    snapshot.liveMaxCachedText = line.substring(11).trim();
                } else if (line.startsWith("PEAK=")) {
                    peak = line.substring(5).trim();
                } else if (line.startsWith("MIN=")) {
                    min = line.substring(4).trim();
                } else if (line.startsWith("HOME=")) {
                    snapshot.defaultHomePackage = line.substring(5).trim();
                }
            } else if ("CONF".equals(section)) {
                int eq = line.indexOf('=');
                if (eq > 0) {
                    rawConf.put(line.substring(0, eq).trim(), line.substring(eq + 1).trim());
                }
            } else if ("PKGS".equals(section)) {
                if (line.startsWith("package:")) {
                    installedPackages.put(line.substring("package:".length()).trim(), Boolean.TRUE);
                }
            } else if ("DISPKGS".equals(section)) {
                if (line.startsWith("package:")) {
                    disabledPackages.put(line.substring("package:".length()).trim(), Boolean.TRUE);
                }
            } else if ("LOG".equals(section)) {
                if (logBuilder.length() > 0) {
                    logBuilder.append('\n');
                }
                logBuilder.append(line);
            }
        }

        applyConfig(snapshot, rawConf);

        snapshot.backTempText = formatTemp(tempRaw);
        snapshot.cpuMaxText = formatCpuFreq(p0) + " / " + formatCpuFreq(p4) + " / " + formatCpuFreq(p7);

        snapshot.peakRate = formatRefreshRate(peak);
        snapshot.minRate = formatRefreshRate(min);
        snapshot.guardLocked = guardLocked && "60Hz".equals(snapshot.minRate);
        snapshot.mountsText = "thermal:" + (thermalMounted ? "ON" : "OFF")
                + "  app_opt:" + (appOptMounted ? "ON" : "OFF");
        snapshot.availableMemory = formatGb(memAvailKb);
        snapshot.usedSwap = formatGb(swapUsedKb);
        snapshot.lastLog = logBuilder.toString().trim();

        for (BloatPackageSpec pkgSpec : BLOAT_PACKAGES) {
            String pkg = pkgSpec.packageName;
            boolean installed = Boolean.TRUE.equals(installedPackages.get(pkg));
            boolean disabled = installed && Boolean.TRUE.equals(disabledPackages.get(pkg));
            boolean isDefaultHome = pkg.equals(snapshot.defaultHomePackage);
            snapshot.bloatStates.put(pkg, new BloatPackageState(installed, disabled, isDefaultHome));
        }

        return snapshot;
    }

    static void applyConfig(Snapshot snapshot, Map<String, String> rawConf) {
        snapshot.maxCachedProcesses = "0".equals(rawConf.get("memory_diet")) ? 0 : 32;
        // 旧バージョンの統合キーを個別キーへ移行適用した上で、明示的な個別キーで上書きする
        applyLegacyFlag(rawConf, "uclamp_tune", snapshot.featureEnabled, KEY_UCLAMP_RT, KEY_UCLAMP_TOP, KEY_UCLAMP_FG);
        applyLegacyFlag(rawConf, "core_ctl_tune", snapshot.featureEnabled, KEY_CORE_BIG, KEY_CORE_UP);
        applyLegacyFlag(rawConf, "vm_tune", snapshot.featureEnabled, KEY_VM_SWAPPINESS, KEY_VM_VFS_WM);
        applyLegacyFlag(rawConf, "memory_diet", snapshot.featureEnabled, KEY_ZRAM_PC, KEY_VM_DIRTY, KEY_APP_FREEZER);
        applyLegacyFlag(rawConf, "sf_60hz_timing", snapshot.featureEnabled, KEY_SF_60HZ_DUR, KEY_SF_60HZ_CPU, KEY_SF_LATCH);

        for (Map.Entry<String, String> entry : rawConf.entrySet()) {
            String k = entry.getKey();
            String v = entry.getValue();
            if (FEATURE_BY_KEY.containsKey(k) && ("0".equals(v) || "1".equals(v))) {
                snapshot.featureEnabled.put(k, "1".equals(v));
            } else if (KEY_MAX_CACHED.equals(k)) {
                try {
                    int parsed = Integer.parseInt(v);
                    if (VALID_MAX_CACHED.contains(parsed) && Integer.toString(parsed).equals(v)) {
                        snapshot.maxCachedProcesses = parsed;
                    }
                } catch (NumberFormatException ignored) {
                    // 不正値は既定値を維持する
                }
            }
        }
    }

    private static void applyLegacyFlag(
            Map<String, String> rawConf,
            String legacyKey,
            Map<String, Boolean> target,
            String... newKeys
    ) {
        String v = rawConf.get(legacyKey);
        if ("0".equals(v) || "1".equals(v)) {
            boolean enabled = "1".equals(v);
            for (String nk : newKeys) {
                target.put(nk, enabled);
            }
        }
    }

    /**
     * 個別チューニング項目の ON/OFF を保存し、モジュール apply.sh とフォールバックで即時反映する。
     */
    public RootShell.Result setFeatureEnabled(
            String key,
            boolean enabled,
            Map<String, Boolean> currentState,
            int currentMaxCached
    ) {
        if (!FEATURE_BY_KEY.containsKey(key)) {
            return new RootShell.Result(1, "invalid key", false);
        }
        return RootShell.run(buildSetFeatureCommand(key, enabled, currentState, currentMaxCached), 60_000L);
    }

    static String buildSetFeatureCommand(
            String key,
            boolean enabled,
            Map<String, Boolean> currentState,
            int currentMaxCached
    ) {
        if (!FEATURE_BY_KEY.containsKey(key)) throw new IllegalArgumentException("key");
        StringBuilder confLines = buildConfigLines(key, enabled, currentState, currentMaxCached);
        StringBuilder fallback = new StringBuilder();
        appendDirectFallback(fallback, key, enabled);
        return buildApplyCommand(key, enabled ? 1 : 0, confLines, fallback);
    }

    private static String buildApplyCommand(String key, int value, StringBuilder confLines, StringBuilder fallback) {
        // 現行版は差分だけを渡し、初期作成から適用までの排他と終了コードをモジュールに委ねる。
        return CHECK_MODULE + "if " + CURRENT_MODULE + "; then exec " + APPLY + " --set " + key + " " + value + "; fi; "
                // 旧版は差分指定に対応していない。保存用ロックを解放してから旧 apply.sh を呼ぶ。
                + "lock=" + MOD_DIR + "/.apply.lock; mkdir \"$lock\" || exit 1; "
                + "TMP_CONF=\"" + CONF_DIR + "/.config.conf.tmp.$$\"; "
                + "unlock() { rm -f \"$TMP_CONF\" \"$lock/pid\"; rmdir \"$lock\"; }; "
                + "trap unlock EXIT; echo $$ > \"$lock/pid\" || exit 1; "
                + CHECK_MODULE + "mkdir -p " + CONF_DIR
                + " && printf '%s' '" + confLines + "' > \"$TMP_CONF\""
                + " && chmod 0600 \"$TMP_CONF\" && mv -f \"$TMP_CONF\" " + CONF_FILE + " || exit $?; "
                + "unlock || exit 1; trap - EXIT; " + CHECK_MODULE + APPLY + " app-toggle || exit $?; "
                + CHECK_MODULE + "rc=0" + fallback + "; exit \"$rc\"";
    }

    private static void appendDirectFallback(StringBuilder cmd, String key, boolean enabled) {
        switch (key) {
            case KEY_UCLAMP_RT:
                cmd.append("; printf ").append(enabled ? "384" : "0")
                        .append(" > /proc/sys/kernel/sched_util_clamp_min_rt_default 2>/dev/null || rc=$?");
                break;
            case KEY_UCLAMP_TOP:
                cmd.append("; printf ").append(enabled ? "1" : "0")
                        .append(" > /dev/cpuctl/top-app/cpu.uclamp.latency_sensitive 2>/dev/null || rc=$?")
                        .append("; printf ").append(enabled ? "15" : "0")
                        .append(" > /dev/cpuctl/top-app/cpu.uclamp.min 2>/dev/null || rc=$?");
                break;
            case KEY_UCLAMP_FG:
                cmd.append("; printf ").append(enabled ? "1" : "0")
                        .append(" > /dev/cpuctl/foreground/cpu.uclamp.latency_sensitive 2>/dev/null || rc=$?")
                        .append("; printf ").append(enabled ? "20" : "0")
                        .append(" > /dev/cpuctl/foreground/cpu.uclamp.min 2>/dev/null || rc=$?");
                break;
            case KEY_CORE_BIG:
                cmd.append("; printf ").append(enabled ? "1" : "0")
                        .append(" > /sys/devices/system/cpu/cpu7/core_ctl/min_cpus 2>/dev/null || rc=$?");
                break;
            case KEY_CORE_UP:
                cmd.append("; printf ").append(enabled ? "70" : "100")
                        .append(" > /sys/devices/system/cpu/cpu4/core_ctl/up_thres 2>/dev/null || rc=$?")
                        .append("; printf ").append(enabled ? "70" : "80")
                        .append(" > /sys/devices/system/cpu/cpu0/core_ctl/up_thres 2>/dev/null || rc=$?");
                break;
            case KEY_VM_SWAPPINESS:
                cmd.append("; printf ").append(enabled ? "40" : "100")
                        .append(" > /proc/sys/vm/swappiness 2>/dev/null || rc=$?");
                break;
            case KEY_VM_VFS_WM:
                cmd.append("; printf ").append(enabled ? "60" : "100")
                        .append(" > /proc/sys/vm/vfs_cache_pressure 2>/dev/null || rc=$?")
                        .append("; printf ").append(enabled ? "30" : "95")
                        .append(" > /proc/sys/vm/watermark_scale_factor 2>/dev/null || rc=$?");
                break;
            case KEY_ZRAM_PC:
                cmd.append("; printf ").append(enabled ? "0" : "3")
                        .append(" > /proc/sys/vm/page-cluster 2>/dev/null || rc=$?");
                break;
            case KEY_VM_DIRTY:
                cmd.append("; printf ").append(enabled ? "5" : "10")
                        .append(" > /proc/sys/vm/dirty_background_ratio 2>/dev/null || rc=$?")
                        .append("; printf ").append(enabled ? "15" : "20")
                        .append(" > /proc/sys/vm/dirty_ratio 2>/dev/null || rc=$?")
                        .append("; printf ").append(enabled ? "49152" : "24300")
                        .append(" > /proc/sys/vm/extra_free_kbytes 2>/dev/null || rc=$?")
                        .append("; printf ").append(enabled ? "10" : "1")
                        .append(" > /proc/sys/vm/stat_interval 2>/dev/null || rc=$?");
                break;
            case KEY_APP_FREEZER:
                cmd.append("; settings put global cached_apps_freezer ")
                        .append(enabled ? "enabled" : "device_default")
                        .append(" </dev/null >/dev/null 2>&1 || rc=$?");
                break;
            case KEY_SF_60HZ_DUR:
                String dur60 = enabled ? "15600000" : "23600000";
                appendResetProp(cmd, "vendor.debug.sf.dynamic_duration.sf.late.60", dur60);
                appendResetProp(cmd, "vendor.debug.sf.dynamic_duration.sf.early.60", dur60);
                appendResetProp(cmd, "vendor.debug.sf.dynamic_duration.sf.earlyGl.60", dur60);
                break;
            case KEY_SF_60HZ_CPU:
                appendResetProp(cmd, "vendor.debug.sf.cpupolicy.min_60_mml", enabled ? "180" : "88");
                appendResetProp(cmd, "vendor.debug.sf.cpupolicy.min_60", enabled ? "160" : "88");
                break;
            case KEY_SF_LATCH:
                appendResetProp(cmd, "debug.sf.latch_unsignaled", enabled ? "1" : "0");
                break;
            case KEY_SF_90HZ_TIMING:
                String dur90 = enabled ? "13100000" : "19200000";
                appendResetProp(cmd, "vendor.debug.sf.dynamic_duration.sf.late.90", dur90);
                appendResetProp(cmd, "vendor.debug.sf.dynamic_duration.sf.early.90", dur90);
                appendResetProp(cmd, "vendor.debug.sf.dynamic_duration.sf.earlyGl.90", dur90);
                break;
            case KEY_SLEEP_NOTIF:
                cmd.append("; cmd deviceidle enable deep </dev/null >/dev/null 2>&1 || rc=$?")
                        .append("; cmd deviceidle enable light </dev/null >/dev/null 2>&1 || rc=$?")
                        .append("; settings put global app_standby_enabled 1 </dev/null >/dev/null 2>&1 || rc=$?");
                if (enabled) {
                    cmd.append("; settings put global device_idle_constants '").append(AOSP_IDLE_CONST)
                            .append("' </dev/null >/dev/null 2>&1 || rc=$?");
                } else {
                    cmd.append("; settings delete global device_idle_constants </dev/null >/dev/null 2>&1 || rc=$?");
                }
                break;
            default:
                break;
        }
    }

    private static void appendResetProp(StringBuilder cmd, String prop, String val) {
        cmd.append("; /data/adb/ksu/bin/resetprop -n ").append(prop).append(' ').append(val)
                .append(" 2>/dev/null || /data/adb/ksud resetprop ").append(prop).append(' ').append(val)
                .append(" 2>/dev/null || rc=$?");
    }

    /**
     * キャッシュプロセス上限（0=端末標準、16/24/32/48/64=指定値）を保存して即時反映する。
     */
    public RootShell.Result setMaxCachedProcesses(int maxCached, Map<String, Boolean> currentState) {
        if (!VALID_MAX_CACHED.contains(maxCached)) {
            return new RootShell.Result(1, "invalid max_cached_processes", false);
        }
        return RootShell.run(buildSetMaxCachedCommand(maxCached, currentState), 60_000L);
    }

    static String buildSetMaxCachedCommand(int maxCached, Map<String, Boolean> currentState) {
        if (!VALID_MAX_CACHED.contains(maxCached)) throw new IllegalArgumentException("max_cached_processes");
        StringBuilder confLines = buildConfigLines(null, false, currentState, maxCached);
        StringBuilder fallback = new StringBuilder();
        if (maxCached > 0) {
            fallback.append("; device_config put activity_manager max_cached_processes ").append(maxCached)
                    .append(" </dev/null >/dev/null 2>&1 || rc=$?");
        } else {
            fallback.append("; device_config delete activity_manager max_cached_processes </dev/null >/dev/null 2>&1 || rc=$?");
        }
        return buildApplyCommand(KEY_MAX_CACHED, maxCached, confLines, fallback);
    }

    private static StringBuilder buildConfigLines(
            String overrideKey,
            boolean overrideValue,
            Map<String, Boolean> currentState,
            int maxCached
    ) {
        Map<String, Boolean> selected = new HashMap<>(currentState);
        if (overrideKey != null) selected.put(overrideKey, overrideValue);
        StringBuilder confLines = new StringBuilder();
        // v2.2.x では一つでも OFF の項目があれば、そのグループ全体を OFF に保つ。
        appendGroup(confLines, selected, "uclamp_tune", KEY_UCLAMP_RT, KEY_UCLAMP_TOP, KEY_UCLAMP_FG);
        appendGroup(confLines, selected, "core_ctl_tune", KEY_CORE_BIG, KEY_CORE_UP);
        appendGroup(confLines, selected, "vm_tune", KEY_VM_SWAPPINESS, KEY_VM_VFS_WM);
        appendGroup(confLines, selected, "memory_diet", KEY_ZRAM_PC, KEY_VM_DIRTY, KEY_APP_FREEZER);
        appendGroup(confLines, selected, "sf_60hz_timing", KEY_SF_60HZ_DUR, KEY_SF_60HZ_CPU, KEY_SF_LATCH);
        for (FeatureSpec spec : FEATURES) {
            boolean value = Boolean.TRUE.equals(selected.get(spec.key));
            confLines.append(spec.key).append('=').append(value ? '1' : '0').append('\n');
        }
        int safeCached = VALID_MAX_CACHED.contains(maxCached) ? maxCached : 32;
        confLines.append(KEY_MAX_CACHED).append('=').append(safeCached).append('\n');
        return confLines;
    }

    private static void appendGroup(StringBuilder lines, Map<String, Boolean> selected,
            String group, String... members) {
        boolean allEnabled = true;
        for (String member : members) allEnabled &= Boolean.TRUE.equals(selected.get(member));
        lines.append(group).append('=').append(allEnabled ? '1' : '0').append('\n');
    }

    /**
     * バックグラウンドの不要キャッシュプロセスのみを安全に解放する（実行中アプリ・通知サービスは維持）。
     */
    public RootShell.Result trimCachedMemory() {
        return RootShell.run("am kill-all </dev/null >/dev/null 2>&1", 20_000L);
    }

    /**
     * モジュール設定を今すぐ再適用する。
     */
    public RootShell.Result reapplyNow() {
        return RootShell.run(CHECK_MODULE + APPLY + " app-manual", 60_000L);
    }

    public RootShell.Result restoreAll() {
        // --restore を無視して全設定を適用する旧モジュールには絶対に渡さない。
        return RootShell.run(CURRENT_MODULE + " || exit 3; " + APPLY + " --restore", 60_000L);
    }

    /**
     * ソフトリブート（SurfaceFlinger + Zygote 再起動）を実行する。
     */
    public RootShell.Result softReboot() {
        return RootShell.run("setprop ctl.restart surfaceflinger && setprop ctl.restart zygote", 10_000L);
    }

    /**
     * 指定の単一パッケージをユーザー 0 のみで無効化／有効化する（使用中デフォルトホームは保護）。
     */
    public RootShell.Result setBloatPackageDisabled(String packageName, boolean disable) {
        if (!BLOAT_BY_PKG.containsKey(packageName) || !packageName.matches("[a-zA-Z0-9._]+")) {
            return new RootShell.Result(1, "unknown package", false);
        }

        return RootShell.run(packageCommand(packageName, disable), 25_000L);
    }

    static String packageCommand(String packageName, boolean disable) {
        if (!BLOAT_BY_PKG.containsKey(packageName) || !packageName.matches("[a-zA-Z0-9._]+")) {
            throw new IllegalArgumentException("package");
        }
        StringBuilder cmd = new StringBuilder();
        if (disable) {
            cmd.append("home=$(cmd package resolve-activity --brief --user 0 -c android.intent.category.HOME ")
                    .append("-a android.intent.action.MAIN) || exit 1; ")
                    .append("home=$(printf '%s\\n' \"$home\" | tail -n 1); ")
                    .append("case \"$home\" in */*) ;; *) exit 1 ;; esac; ")
                    .append("if [ \"${home%%/*}\" = \"").append(packageName)
                    .append("\" ]; then echo BLOCKED_HOME; exit 2; fi; ");
        }
        return cmd.append("pm ").append(disable ? "disable-user" : "enable")
                .append(" --user 0 ").append(packageName).append(" || exit $?; ")
                .append("packages=$(pm list packages ").append(disable ? "-d" : "-e")
                .append(" --user 0) || exit 1; printf '%s\\n' \"$packages\" | grep -Fxq 'package:")
                .append(packageName).append("'").toString();
    }

    /**
     * ART コンパイル状態（speed / speed-profile 件数と verify 件数）を取得する。
     */
    public ArtStats loadArtStats() {
        return ArtTracker.parseStats(RootShell.run("pm art dump", 45_000L));
    }

    static String artCommand(boolean full) {
        if (full) {
            return "echo M08_TOTAL=$(pm list packages --user 0 | wc -l); "
                    + "cmd package compile -m speed-profile --full -v -a";
        }
        // 開始前の最終行を含めないよう、端末の時刻で読み出し開始位置を指定する。
        return "since=$(/system/bin/date '+%s.%N') || exit 1; "
                + "logcat -v raw -T \"$since\" -s ArtService:I & logger=$!; "
                + "cmd package bg-dexopt-job; rc=$?; "
                + "kill \"$logger\" 2>/dev/null; wait \"$logger\" 2>/dev/null; exit \"$rc\"";
    }

    /** 準備が完了した時点でキャンセルを再確認し、再集計に入る前に受付を閉じる。 */
    public ArtRunResult runArtOptimization(boolean full, ArtStats before,
            ArtProgressListener listener, ArtCancelHandle handle) {
        ArtTracker tracker = new ArtTracker(listener);
        tracker.phase(ArtPhase.PREPARING);
        if (!handle.begin()) {
            return tracker.finish(new RootShell.Result(0, "", false), true, false, before, before);
        }
        tracker.phase(full ? ArtPhase.FULL_RUNNING : ArtPhase.BG_RUNNING);
        ScheduledExecutorService ticker = Executors.newSingleThreadScheduledExecutor();
        ticker.scheduleAtFixedRate(() -> tracker.emit(false), 1, 1, TimeUnit.SECONDS);
        try {
            RootShell.Result result = RootShell.runStreaming(artCommand(full), 600_000L, raw -> {
                String line = raw.trim();
                Matcher cancel = PATTERN_ART_CANCEL.matcher(line);
                if (cancel.find()) handle.setJobId(cancel.group(1));
                tracker.accept(line, full);
            });
            boolean requested = handle.seal();
            boolean cancelFailed = requested && !handle.cancelSucceeded();
            if (full && !requested && result.isSuccess() && !tracker.abnormal()) {
                tracker.phase(ArtPhase.CLEANUP);
                RootShell.Result cleanup = RootShell.run("cmd package art cleanup", 60_000L);
                if (!cleanup.isSuccess()) result = cleanup;
            }
            tracker.phase(ArtPhase.RECOUNTING);
            ArtStats after = loadArtStats();
            ArtRunResult summary = tracker.finish(result, requested, cancelFailed, before, after);
            handle.complete(summary);
            return summary;
        } finally {
            ticker.shutdown();
        }
    }

    private static String formatTemp(String milliCelsius) {
        if (milliCelsius == null || milliCelsius.isEmpty()) {
            return "—";
        }
        try {
            double c = Double.parseDouble(milliCelsius) / 1000.0;
            return String.format(Locale.US, "%.1f℃", c);
        } catch (NumberFormatException e) {
            return "—";
        }
    }

    private static String formatCpuFreq(String khz) {
        if (khz == null || khz.isEmpty()) {
            return "—";
        }
        try {
            double ghz = Double.parseDouble(khz) / 1_000_000.0;
            return String.format(Locale.US, "%.2fG", ghz);
        } catch (NumberFormatException e) {
            return "—";
        }
    }

    static String formatRefreshRate(String value) {
        if (value == null || !value.matches("[0-9]+(?:\\.[0-9]+)?")) return "";
        return value.replaceFirst("\\.0+$", "") + "Hz";
    }

    private static String formatGb(String kb) {
        try {
            return String.format(Locale.US, "%.1f", Math.max(0L, Long.parseLong(kb)) / (1024.0 * 1024.0));
        } catch (NumberFormatException ignored) {
            return "—";
        }
    }
}
