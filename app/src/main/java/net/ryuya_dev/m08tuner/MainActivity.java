package net.ryuya_dev.m08tuner;

import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.Toast;

import androidx.activity.EdgeToEdge;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.chip.ChipGroup;
import com.google.android.material.color.DynamicColors;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.google.android.material.progressindicator.LinearProgressIndicator;
import com.google.android.material.textview.MaterialTextView;

import java.util.HashMap;
import java.util.Map;

/**
 * M08 Smoothness Tuner のメイン設定画面。
 * 既存・追加の全チューニング、ART 事前最適化（リアルタイム進捗付き）、常駐ブロートウェアを個別に制御する。
 */
public final class MainActivity extends AppCompatActivity implements TunerSession.Listener {
    private final TunerSession session = TunerSession.INSTANCE;
    private boolean bloatExpanded;
    private boolean firstStart;
    private boolean snapshotRendered;

    private final Map<String, RowHolder> featureRows = new HashMap<>();
    private final Map<String, RowHolder> bloatRows = new HashMap<>();

    private boolean suppressSwitchEvents;

    private ImageView statusIcon;
    private MaterialTextView statusTitle;
    private MaterialTextView statusMessage;
    private LinearProgressIndicator statusProgress;
    private MaterialTextView metricModule;
    private MaterialTextView metricWatchdog;
    private MaterialTextView metricTemp;
    private MaterialTextView metricCpuMax;
    private MaterialTextView metricGuard;
    private MaterialTextView metricMounts;
    private MaterialTextView metricMemory;
    private MaterialCardView softRebootBanner;
    private MaterialTextView maxCachedTitle;
    private ChipGroup maxCachedChipGroup;
    private MaterialButton trimMemoryButton;
    private MaterialTextView artStatsText;
    private View artProgressPanel;
    private MaterialTextView artProgressTitle;
    private MaterialTextView artProgressElapsed;
    private LinearProgressIndicator artProgress;
    private MaterialTextView artProgressDetail;
    private MaterialTextView artProgressPackage;
    private MaterialButton artCancelButton;
    private MaterialButton artBgDexoptButton;
    private MaterialButton artSpeedProfileButton;
    private MaterialTextView logText;
    private MaterialButton refreshButton;
    private MaterialButton reapplyButton;
    private MaterialButton softRebootButton;

    /**
     * スイッチ行の View 参照保持クラス。
     */
    private static final class RowHolder {
        final View root;
        final MaterialTextView title;
        final MaterialTextView desc;
        final MaterialSwitch toggle;

        RowHolder(View root) {
            this.root = root;
            this.title = root.findViewById(R.id.rowTitle);
            this.desc = root.findViewById(R.id.rowDesc);
            this.toggle = root.findViewById(R.id.rowSwitch);
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        DynamicColors.applyToActivityIfAvailable(this);
        EdgeToEdge.enable(this);
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        bindViews();
        setupInsets();
        setupVersionBadge();
        buildFeatureRows();
        setupActions();
        firstStart = savedInstanceState == null;
        if (savedInstanceState != null && savedInstanceState.getBoolean("bloatExpanded")) {
            showBloatRows(true);
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle state) {
        state.putBoolean("bloatExpanded", bloatExpanded);
        super.onSaveInstanceState(state);
    }

    @Override
    protected void onStart() {
        super.onStart();
        session.attach(this);
        if (!session.loaded || (firstStart && !session.artBusy())) session.refresh();
        firstStart = false;
    }

    @Override
    protected void onStop() {
        session.detach(this);
        super.onStop();
    }

    @Override
    protected void onRestoreInstanceState(Bundle savedInstanceState) {
        boolean previouslySuppressed = suppressSwitchEvents;
        suppressSwitchEvents = true;
        try {
            super.onRestoreInstanceState(savedInstanceState);
        } finally {
            suppressSwitchEvents = previouslySuppressed;
        }
    }

    @Override
    public void onControlChanged() {
        boolean busy = session.busyMessage != 0;
        statusProgress.setVisibility(busy ? View.VISIBLE : View.GONE);
        if (session.loaded && (!busy || !snapshotRendered)) {
            renderSnapshot(session.snapshot);
            snapshotRendered = true;
        } else {
            updateInteractiveStates();
            updateArtButtons();
        }
        if (busy) statusMessage.setText(session.busyMessage);

        RootShell.Result result = session.controlResult;
        if (result == null) return;
        session.controlResult = null;
        String message;
        if (!result.isSuccess()) {
            if (result.output.contains("BLOCKED_HOME")) {
                message = getString(R.string.toast_bloat_blocked_home);
            } else if (result.output.startsWith("failures=")) {
                message = getString(R.string.toast_partial_failure, result.output.substring(9).trim());
            } else {
                String reason = result.timedOut ? getString(R.string.timeout)
                        : result.output.trim().isEmpty() ? getString(R.string.exit_code, result.exitCode) : result.output.trim();
                message = getString(R.string.toast_action_failed, reason);
            }
        } else if (session.successMessage == R.string.toast_trim_done) {
            message = getString(R.string.toast_trim_done, memoryText(session.snapshot));
        } else if (session.successMessage != 0) {
            message = getString(session.successMessage);
        } else {
            return;
        }
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    }

    private void bindViews() {
        statusIcon = findViewById(R.id.statusIcon);
        statusTitle = findViewById(R.id.statusTitle);
        statusMessage = findViewById(R.id.statusMessage);
        statusProgress = findViewById(R.id.statusProgress);
        metricModule = findViewById(R.id.metricModule);
        metricWatchdog = findViewById(R.id.metricWatchdog);
        metricTemp = findViewById(R.id.metricTemp);
        metricCpuMax = findViewById(R.id.metricCpuMax);
        metricGuard = findViewById(R.id.metricGuard);
        metricMounts = findViewById(R.id.metricMounts);
        metricMemory = findViewById(R.id.metricMemory);
        softRebootBanner = findViewById(R.id.softRebootBanner);
        maxCachedTitle = findViewById(R.id.maxCachedTitle);
        maxCachedChipGroup = findViewById(R.id.maxCachedChipGroup);
        trimMemoryButton = findViewById(R.id.trimMemoryButton);
        artStatsText = findViewById(R.id.artStatsText);
        artProgressPanel = findViewById(R.id.artProgressPanel);
        artProgressTitle = findViewById(R.id.artProgressTitle);
        artProgressElapsed = findViewById(R.id.artProgressElapsed);
        artProgress = findViewById(R.id.artProgress);
        artProgressDetail = findViewById(R.id.artProgressDetail);
        artProgressPackage = findViewById(R.id.artProgressPackage);
        artCancelButton = findViewById(R.id.artCancelButton);
        artBgDexoptButton = findViewById(R.id.artBgDexoptButton);
        artSpeedProfileButton = findViewById(R.id.artSpeedProfileButton);
        logText = findViewById(R.id.logText);
        refreshButton = findViewById(R.id.refreshButton);
        reapplyButton = findViewById(R.id.reapplyButton);
        softRebootButton = findViewById(R.id.softRebootButton);
    }

    private void setupInsets() {
        View root = findViewById(R.id.root);
        View actionDock = findViewById(R.id.actionDock);
        final int baseRootLeft = root.getPaddingLeft();
        final int baseRootTop = root.getPaddingTop();
        final int baseRootRight = root.getPaddingRight();
        final int baseRootBottom = root.getPaddingBottom();
        final int baseDockLeft = actionDock.getPaddingLeft();
        final int baseDockTop = actionDock.getPaddingTop();
        final int baseDockRight = actionDock.getPaddingRight();
        final int baseDockBottom = actionDock.getPaddingBottom();

        // ステータスバーの余白を root に適用し、スクロール内容の重なりを防ぐ
        ViewCompat.setOnApplyWindowInsetsListener(root, (view, windowInsets) -> {
            Insets bars = windowInsets.getInsets(WindowInsetsCompat.Type.systemBars()
                    | WindowInsetsCompat.Type.displayCutout());
            view.setPadding(baseRootLeft + bars.left, baseRootTop + bars.top, baseRootRight + bars.right, baseRootBottom);
            actionDock.setPadding(baseDockLeft, baseDockTop, baseDockRight, baseDockBottom + bars.bottom);
            return windowInsets;
        });
    }

    private void setupVersionBadge() {
        MaterialTextView versionView = findViewById(R.id.appVersion);
        try {
            PackageInfo info = getPackageManager().getPackageInfo(
                    getPackageName(),
                    PackageManager.PackageInfoFlags.of(0)
            );
            versionView.setText(getString(R.string.version_format, info.versionName));
        } catch (Exception e) {
            versionView.setText("");
        }
    }

    private void buildFeatureRows() {
        LinearLayout cpuContainer = findViewById(R.id.cpuFeatureContainer);
        LinearLayout memoryContainer = findViewById(R.id.memoryFeatureContainer);
        LinearLayout extraContainer = findViewById(R.id.extraFeatureContainer);
        LayoutInflater inflater = LayoutInflater.from(this);

        for (TunerRepository.FeatureSpec spec : TunerRepository.FEATURES) {
            LinearLayout parent;
            if (spec.section == TunerRepository.FeatureSection.CPU) {
                parent = cpuContainer;
            } else if (spec.section == TunerRepository.FeatureSection.MEMORY) {
                parent = memoryContainer;
            } else {
                parent = extraContainer;
            }
            View rowView = inflater.inflate(R.layout.item_toggle_row, parent, false);
            RowHolder holder = new RowHolder(rowView);
            holder.title.setText(spec.titleRes);
            holder.desc.setText(spec.descRes);
            holder.toggle.setOnCheckedChangeListener((buttonView, isChecked) -> {
                if (!suppressSwitchEvents) {
                    onFeatureToggled(spec, isChecked);
                }
            });
            rowView.setOnClickListener(v -> {
                if (holder.toggle.isEnabled()) {
                    holder.toggle.toggle();
                }
            });
            parent.addView(rowView);
            featureRows.put(spec.key, holder);
        }
    }

    private void buildBloatRows() {
        LinearLayout bloatContainer = findViewById(R.id.bloatContainer);
        LayoutInflater inflater = LayoutInflater.from(this);

        for (TunerRepository.BloatPackageSpec spec : TunerRepository.BLOAT_PACKAGES) {
            View rowView = inflater.inflate(R.layout.item_toggle_row, bloatContainer, false);
            RowHolder holder = new RowHolder(rowView);
            holder.title.setText(spec.titleRes);
            holder.desc.setText(spec.packageName);
            holder.toggle.setOnCheckedChangeListener((buttonView, isChecked) -> {
                if (!suppressSwitchEvents) {
                    onBloatToggled(spec, isChecked);
                }
            });
            rowView.setOnClickListener(v -> {
                if (holder.toggle.isEnabled()) {
                    holder.toggle.toggle();
                }
            });
            bloatContainer.addView(rowView);
            bloatRows.put(spec.packageName, holder);
        }
    }

    private void showBloatRows(boolean expanded) {
        bloatExpanded = expanded;
        if (expanded && bloatRows.isEmpty()) {
            buildBloatRows();
            renderSnapshot(session.snapshot);
        }
        findViewById(R.id.bloatContainer).setVisibility(expanded ? View.VISIBLE : View.GONE);
        ((MaterialButton) findViewById(R.id.bloatExpandButton)).setText(
                expanded ? R.string.btn_collapse_bloat : R.string.btn_expand_bloat);
    }

    private void setupActions() {
        findViewById(R.id.bloatExpandButton).setOnClickListener(v -> showBloatRows(!bloatExpanded));
        findViewById(R.id.restoreButton).setOnClickListener(v -> confirmRestore());
        refreshButton.setOnClickListener(v -> session.refresh());
        reapplyButton.setOnClickListener(v -> runReapply());
        softRebootButton.setOnClickListener(v -> confirmSoftReboot());
        findViewById(R.id.bannerSoftRebootButton).setOnClickListener(v -> confirmSoftReboot());
        artBgDexoptButton.setOnClickListener(v -> session.startArt(false));
        artSpeedProfileButton.setOnClickListener(v -> confirmFullArtOptimization());
        artCancelButton.setOnClickListener(v -> session.cancelArt());
        trimMemoryButton.setOnClickListener(v -> runTrimMemory());
        maxCachedChipGroup.setOnCheckedStateChangeListener((group, checkedIds) -> {
            if (suppressSwitchEvents || checkedIds.isEmpty()) {
                return;
            }
            int selectedValue = chipIdToMaxCached(checkedIds.get(0));
            if (selectedValue != session.snapshot.maxCachedProcesses) {
                onMaxCachedSelected(selectedValue);
            }
        });
    }

    private void onFeatureToggled(TunerRepository.FeatureSpec spec, boolean enabled) {
        if (!session.canApply()) {
            renderSnapshot(session.snapshot);
            return;
        }
        TunerRepository.Snapshot current = session.snapshot;
        session.control(R.string.status_busy_applying, R.string.toast_applied, spec.requiresSoftReboot,
                repository -> repository.setFeatureEnabled(spec.key, enabled,
                        current.featureEnabled, current.maxCachedProcesses));
    }

    private void onMaxCachedSelected(int maxCached) {
        if (!session.canApply()) {
            renderSnapshot(session.snapshot);
            return;
        }
        TunerRepository.Snapshot current = session.snapshot;
        session.control(R.string.status_busy_applying, R.string.toast_applied, false,
                repository -> repository.setMaxCachedProcesses(maxCached, current.featureEnabled));
    }

    private static int chipIdToMaxCached(int chipId) {
        if (chipId == R.id.chipCached16) return 16;
        if (chipId == R.id.chipCached24) return 24;
        if (chipId == R.id.chipCached32) return 32;
        if (chipId == R.id.chipCached48) return 48;
        if (chipId == R.id.chipCached64) return 64;
        return 0;
    }

    private static int maxCachedToChipId(int maxCached) {
        switch (maxCached) {
            case 16: return R.id.chipCached16;
            case 24: return R.id.chipCached24;
            case 32: return R.id.chipCached32;
            case 48: return R.id.chipCached48;
            case 64: return R.id.chipCached64;
            default: return R.id.chipCachedDefault;
        }
    }

    private void onBloatToggled(TunerRepository.BloatPackageSpec spec, boolean disable) {
        if (session.busyMessage != 0 || !session.snapshot.rootAvailable) {
            renderSnapshot(session.snapshot);
            return;
        }
        session.control(R.string.status_busy_bloat, R.string.toast_bloat_updated, false,
                repository -> repository.setBloatPackageDisabled(spec.packageName, disable));
    }

    private void runReapply() {
        if (session.canApply()) {
            session.control(R.string.status_busy_applying, R.string.toast_applied, session.snapshot.paused,
                    TunerRepository::reapplyNow);
        }
    }

    private void runTrimMemory() {
        if (session.snapshot.rootAvailable) {
            session.control(R.string.status_busy_trim, R.string.toast_trim_done, false, TunerRepository::trimCachedMemory);
        }
    }

    private void confirmRestore() {
        if (!session.snapshot.supportsRestore || !session.snapshot.rootAvailable) return;
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.btn_restore)
                .setMessage(R.string.dialog_restore_msg)
                .setNegativeButton(R.string.dialog_cancel, null)
                .setPositiveButton(R.string.btn_restore, (dialog, which) ->
                        session.control(R.string.status_busy_restore, R.string.toast_restored, true,
                                TunerRepository::restoreAll))
                .show();
    }

    private void confirmSoftReboot() {
        if (!session.snapshot.rootAvailable) {
            return;
        }
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.dialog_soft_reboot_title)
                .setMessage(R.string.dialog_soft_reboot_msg)
                .setNegativeButton(R.string.dialog_cancel, null)
                .setPositiveButton(R.string.dialog_run, (dialog, which) -> {
                    session.control(R.string.status_busy_reboot, 0, false, TunerRepository::softReboot);
                })
                .show();
    }

    private void confirmFullArtOptimization() {
        if (session.artBusy() || !session.snapshot.rootAvailable) {
            return;
        }
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.dialog_art_full_title)
                .setMessage(R.string.dialog_art_full_msg)
                .setNegativeButton(R.string.dialog_cancel, null)
                .setPositiveButton(R.string.dialog_run, (dialog, which) -> session.startArt(true))
                .show();
    }

    @Override
    public void onArtChanged() {
        updateArtButtons();
        if (session.statsLoading()) {
            artStatsText.setText(R.string.art_stats_loading);
        } else {
            renderArtStats(session.stats);
        }
        artProgressPanel.setVisibility(session.artBusy() ? View.VISIBLE : View.GONE);
        if (session.artBusy()) {
            TunerRepository.ArtState state = session.artState();
            artCancelButton.setEnabled(state == TunerRepository.ArtState.PREPARING
                    || state == TunerRepository.ArtState.RUNNING);
            renderArtProgress(session.progress);
            if (state == TunerRepository.ArtState.CANCEL_REQUESTED || state == TunerRepository.ArtState.ABORTED) {
                artProgressTitle.setText(R.string.art_cancelling);
            }
        }
        if (session.artNotice) {
            session.artNotice = false;
            String summary = artSummary(session.lastArtResult);
            Toast.makeText(this, summary, Toast.LENGTH_LONG).show();
            appendLogBanner(summary);
        }
    }

    private String artSummary(TunerRepository.ArtRunResult result) {
        if (result.cancelFailed) return getString(R.string.art_cancel_failed);
        if (result.cancelled) return getString(R.string.art_cancelled_format, result.elapsedSeconds, result.processedCount);
        if (!result.success) {
            if (result.failedCount > 0) return getString(R.string.art_abnormal, result.failedCount, result.cancelledCount);
            return getString(R.string.art_failed_format, result.output);
        }
        if (!result.before.available || !result.after.available) {
            return getString(R.string.art_done_no_stats, result.performedCount, result.skippedCount);
        }
        return getString(R.string.art_done_format, result.elapsedSeconds, result.performedCount,
                result.skippedCount, result.before.optimizedCount, result.after.optimizedCount);
    }

    private void renderArtProgress(TunerRepository.ArtProgress progress) {
        if (!session.artBusy() || progress == null) {
            return;
        }
        long minutes = progress.elapsedSeconds / 60L;
        long seconds = progress.elapsedSeconds % 60L;
        artProgressElapsed.setText(getString(R.string.art_progress_elapsed, minutes, seconds));

        int percent = progress.getPercent();
        if (percent < 0 && !artProgress.isIndeterminate()) artProgress.setIndeterminate(true);
        switch (progress.phase) {
            case PREPARING:
                artProgressTitle.setText(R.string.art_phase_preparing);
                break;
            case BG_RUNNING:
                artProgressTitle.setText(R.string.art_phase_bg_running);
                break;
            case FULL_RUNNING:
                if (percent >= 0) {
                    artProgressTitle.setText(getString(R.string.art_phase_full_running, percent));
                    artProgress.setProgressCompat(percent, true);
                } else {
                    artProgressTitle.setText(R.string.status_busy_art);
                }
                break;
            case CLEANUP:
                artProgressTitle.setText(R.string.art_phase_cleanup);
                if (percent >= 0) {
                    artProgress.setProgressCompat(100, true);
                }
                break;
            case RECOUNTING:
                artProgressTitle.setText(R.string.art_phase_recounting);
                break;
        }

        if (progress.totalCount > 0) {
            artProgressDetail.setText(getString(
                    R.string.art_progress_detail_total,
                    progress.processedCount,
                    progress.totalCount,
                    progress.performedCount,
                    progress.skippedCount
            ));
        } else if (progress.processedCount > 0) {
            artProgressDetail.setText(getString(
                    R.string.art_progress_detail_count,
                    progress.processedCount,
                    progress.performedCount,
                    progress.skippedCount
            ));
        } else {
            artProgressDetail.setText("");
        }

        if (progress.currentPackage != null && !progress.currentPackage.isEmpty()) {
            artProgressPackage.setText(getString(R.string.art_progress_pkg, progress.currentPackage));
            artProgressPackage.setVisibility(View.VISIBLE);
        } else {
            artProgressPackage.setVisibility(View.GONE);
        }
    }

    private void appendLogBanner(String message) {
        String existing = session.snapshot.lastLog == null ? "" : session.snapshot.lastLog;
        String combined = message + (existing.isEmpty() ? "" : "\n---\n" + existing);
        logText.setText(combined);
    }

    private String guardText(TunerRepository.Snapshot snapshot) {
        if (snapshot.paused || !Boolean.TRUE.equals(snapshot.featureEnabled.get(TunerRepository.KEY_SF_60HZ_GUARD))) {
            return getString(R.string.value_disabled);
        }
        if (snapshot.guardLocked) return getString(R.string.guard_locked);
        return getString(R.string.guard_waiting,
                snapshot.peakRate.isEmpty() ? getString(R.string.value_auto) : snapshot.peakRate,
                snapshot.minRate.isEmpty() ? getString(R.string.value_unknown) : snapshot.minRate);
    }

    private String memoryText(TunerRepository.Snapshot snapshot) {
        return snapshot.availableMemory.isEmpty() ? getString(R.string.value_unknown)
                : getString(R.string.memory_format, snapshot.availableMemory, snapshot.usedSwap);
    }

    private void renderSnapshot(TunerRepository.Snapshot snapshot) {
        if (!snapshot.rootAvailable) {
            statusIcon.setImageResource(R.drawable.ic_error);
            statusTitle.setText(R.string.status_no_root_title);
            statusMessage.setText(R.string.status_no_root_msg);
        } else if (!snapshot.moduleInstalled) {
            statusIcon.setImageResource(R.drawable.ic_warning);
            statusTitle.setText(R.string.status_no_module_title);
            statusMessage.setText(R.string.status_no_module_msg);
        } else if (snapshot.moduleDisabled) {
            statusIcon.setImageResource(R.drawable.ic_warning);
            statusTitle.setText(R.string.status_module_disabled_title);
            statusMessage.setText(R.string.status_module_disabled_msg);
        } else {
            statusIcon.setImageResource(R.drawable.ic_check_circle);
            statusTitle.setText(snapshot.paused ? R.string.status_paused_title : R.string.status_ready_title);
            statusMessage.setText(snapshot.paused ? R.string.status_paused_msg : R.string.status_ready_msg);
        }

        if (!snapshot.rootAvailable) {
            metricModule.setText(R.string.value_unknown);
            metricWatchdog.setText(R.string.value_unknown);
            metricTemp.setText(R.string.value_unknown);
            metricCpuMax.setText(R.string.value_unknown);
            metricGuard.setText(R.string.value_unknown);
            metricMounts.setText(R.string.value_unknown);
            metricMemory.setText(R.string.value_unknown);
        } else {
            if (!snapshot.moduleInstalled) {
                metricModule.setText(R.string.value_not_installed);
            } else if (snapshot.moduleDisabled) {
                metricModule.setText(getString(
                        R.string.module_disabled_format,
                        snapshot.moduleVersion,
                        getString(R.string.value_disabled)
                ));
            } else {
                metricModule.setText(snapshot.moduleVersion.isEmpty() ? getString(R.string.value_installed) : snapshot.moduleVersion);
            }
            metricWatchdog.setText(snapshot.watchdogState.isEmpty() ? getString(R.string.value_unknown) : snapshot.watchdogState);
            metricTemp.setText(snapshot.backTempText.isEmpty() ? getString(R.string.value_unknown) : snapshot.backTempText);
            metricCpuMax.setText(snapshot.cpuMaxText.isEmpty() ? getString(R.string.value_unknown) : snapshot.cpuMaxText);
            metricGuard.setText(guardText(snapshot));
            metricMounts.setText(snapshot.mountsText.isEmpty() ? getString(R.string.value_unknown) : snapshot.mountsText);
            metricMemory.setText(memoryText(snapshot));
        }

        softRebootBanner.setVisibility(
                session.suggestReboot && snapshot.rootAvailable && snapshot.moduleInstalled ? View.VISIBLE : View.GONE
        );

        if (snapshot.rootAvailable && snapshot.liveMaxCachedText != null && !snapshot.liveMaxCachedText.isEmpty()) {
            maxCachedTitle.setText(getString(R.string.max_cached_title_live, snapshot.liveMaxCachedText));
        } else {
            maxCachedTitle.setText(R.string.max_cached_title);
        }

        suppressSwitchEvents = true;
        try {
            maxCachedChipGroup.check(maxCachedToChipId(snapshot.maxCachedProcesses));
            for (TunerRepository.FeatureSpec spec : TunerRepository.FEATURES) {
                RowHolder holder = featureRows.get(spec.key);
                if (holder != null) {
                    boolean enabled = Boolean.TRUE.equals(snapshot.featureEnabled.get(spec.key));
                    holder.toggle.setChecked(enabled);
                }
            }
            for (TunerRepository.BloatPackageSpec spec : TunerRepository.BLOAT_PACKAGES) {
                RowHolder holder = bloatRows.get(spec.packageName);
                TunerRepository.BloatPackageState state = snapshot.bloatStates.get(spec.packageName);
                if (holder != null) {
                    if (state != null) {
                        holder.toggle.setChecked(state.disabled);
                        if (!state.installed) {
                            holder.desc.setText(R.string.bloat_not_installed);
                        } else if (state.lockedDefaultHome) {
                            holder.desc.setText(R.string.bloat_locked_default_home);
                        } else {
                            holder.desc.setText(spec.packageName);
                        }
                    } else {
                        holder.toggle.setChecked(false);
                        holder.desc.setText(spec.packageName);
                    }
                }
            }
        } finally {
            suppressSwitchEvents = false;
        }

        if (session.lastArtResult != null) {
            appendLogBanner(artSummary(session.lastArtResult));
        } else if (snapshot.lastLog != null && !snapshot.lastLog.isEmpty()) {
            logText.setText(snapshot.lastLog);
        } else {
            logText.setText(R.string.log_empty);
        }

        updateInteractiveStates();
        updateArtButtons();
    }

    private void renderArtStats(TunerRepository.ArtStats stats) {
        if (stats != null && stats.available) {
            artStatsText.setText(getString(R.string.art_stats_format, stats.optimizedCount, stats.verifyCount));
        } else {
            artStatsText.setText(R.string.art_stats_unavailable);
        }
    }

    private void updateInteractiveStates() {
        boolean controlBusy = session.busyMessage != 0;
        boolean canControlModule = session.canApply();
        for (RowHolder holder : featureRows.values()) {
            holder.toggle.setEnabled(canControlModule);
            holder.root.setAlpha(canControlModule ? 1.0f : 0.5f);
        }

        for (TunerRepository.BloatPackageSpec spec : TunerRepository.BLOAT_PACKAGES) {
            RowHolder holder = bloatRows.get(spec.packageName);
            TunerRepository.BloatPackageState state = session.snapshot.bloatStates.get(spec.packageName);
            if (holder != null) {
                boolean canToggle = !controlBusy && session.snapshot.rootAvailable
                        && state != null && state.installed && !state.lockedDefaultHome;
                holder.toggle.setEnabled(canToggle);
                holder.root.setAlpha(canToggle ? 1.0f : 0.5f);
            }
        }

        refreshButton.setEnabled(!controlBusy);
        reapplyButton.setEnabled(canControlModule);
        softRebootButton.setEnabled(!controlBusy && session.snapshot.rootAvailable);
        trimMemoryButton.setEnabled(!controlBusy && session.snapshot.rootAvailable);
        findViewById(R.id.bannerSoftRebootButton).setEnabled(!controlBusy && session.snapshot.rootAvailable);
        findViewById(R.id.restoreButton).setEnabled(!controlBusy && session.snapshot.rootAvailable
                && session.snapshot.moduleInstalled && session.snapshot.supportsRestore);
        boolean canSelectCached = canControlModule;
        for (int i = 0; i < maxCachedChipGroup.getChildCount(); i++) {
            maxCachedChipGroup.getChildAt(i).setEnabled(canSelectCached);
        }
        maxCachedChipGroup.setAlpha(canSelectCached ? 1.0f : 0.5f);
    }

    private void updateArtButtons() {
        boolean canRunArt = !session.artBusy() && session.snapshot.rootAvailable;
        artBgDexoptButton.setEnabled(canRunArt);
        artSpeedProfileButton.setEnabled(canRunArt);
    }
}
