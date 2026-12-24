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
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;

/**
 * M08 Smoothness Tuner のメイン設定画面。
 * 既存・追加の全チューニング、ART 事前最適化（リアルタイム進捗付き）、常駐ブロートウェアを個別に制御する。
 */
public final class MainActivity extends AppCompatActivity {

    private final TunerRepository repository = new TunerRepository();
    private final ExecutorService controlExecutor = Executors.newSingleThreadExecutor();
    private final ExecutorService artExecutor = Executors.newSingleThreadExecutor();
    private final ExecutorService cancelExecutor = Executors.newSingleThreadExecutor();

    private final Map<String, RowHolder> featureRows = new HashMap<>();
    private final Map<String, RowHolder> bloatRows = new HashMap<>();

    private TunerRepository.Snapshot latestSnapshot = new TunerRepository.Snapshot();
    private TunerRepository.ArtStats latestArtStats = new TunerRepository.ArtStats(false, 0, 0);
    private TunerRepository.ArtCancelHandle activeArtCancelHandle = null;

    private boolean suppressSwitchEvents = false;
    private boolean snapshotLoaded = false;
    private boolean controlBusy = false;
    private boolean artBusy = false;
    private boolean softRebootSuggested = false;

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
        buildBloatRows();
        setupActions();

        refreshAll(true);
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
    protected void onDestroy() {
        super.onDestroy();
        controlExecutor.shutdownNow();
        artExecutor.shutdownNow();
        cancelExecutor.shutdownNow();
    }

    private boolean isActivityInactive() {
        return isFinishing() || isDestroyed();
    }

    private void runOnUiIfActive(Runnable action) {
        if (isActivityInactive()) {
            return;
        }
        runOnUiThread(() -> {
            if (isActivityInactive()) {
                return;
            }
            action.run();
        });
    }

    private boolean executeSafely(ExecutorService executor, Runnable task) {
        if (isActivityInactive() || executor.isShutdown()) {
            return false;
        }
        try {
            executor.execute(task);
            return true;
        } catch (RejectedExecutionException ignored) {
            return false;
        }
    }

    private void startControlTask(int messageRes, Runnable task) {
        // 完了通知はメインスレッドで受けるため、投入が成功してから操作を無効にする。
        if (executeSafely(controlExecutor, task)) {
            setControlBusy(true, getString(messageRes));
        } else if (snapshotLoaded && !isActivityInactive()) {
            renderSnapshot(latestSnapshot);
        }
    }

    private void finishControlTask(TunerRepository.Snapshot snapshot) {
        latestSnapshot = snapshot;
        snapshotLoaded = true;
        setControlBusy(false, null);
        renderSnapshot(snapshot);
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
            Insets bars = windowInsets.getInsets(WindowInsetsCompat.Type.systemBars());
            view.setPadding(baseRootLeft, baseRootTop + bars.top, baseRootRight, baseRootBottom);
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

    private void setupActions() {
        refreshButton.setOnClickListener(v -> refreshAll(true));
        reapplyButton.setOnClickListener(v -> runReapply());
        softRebootButton.setOnClickListener(v -> confirmSoftReboot());
        findViewById(R.id.bannerSoftRebootButton).setOnClickListener(v -> confirmSoftReboot());
        artBgDexoptButton.setOnClickListener(v -> runArtOptimization(false));
        artSpeedProfileButton.setOnClickListener(v -> confirmFullArtOptimization());
        artCancelButton.setOnClickListener(v -> cancelArtOptimization());
        trimMemoryButton.setOnClickListener(v -> runTrimMemory());
        maxCachedChipGroup.setOnCheckedStateChangeListener((group, checkedIds) -> {
            if (suppressSwitchEvents || checkedIds.isEmpty()) {
                return;
            }
            int selectedValue = chipIdToMaxCached(checkedIds.get(0));
            if (selectedValue != latestSnapshot.maxCachedProcesses) {
                onMaxCachedSelected(selectedValue);
            }
        });
    }

    private void refreshAll(boolean alsoLoadArtStats) {
        if (controlBusy) {
            return;
        }
        startControlTask(R.string.status_loading_title, () -> {
            TunerRepository.Snapshot snapshot = repository.loadSnapshot();
            runOnUiIfActive(() -> {
                finishControlTask(snapshot);
                if (alsoLoadArtStats && snapshot.rootAvailable && !artBusy) {
                    refreshArtStatsAsync();
                } else if (!snapshot.rootAvailable) {
                    artStatsText.setText(R.string.art_stats_unavailable);
                }
            });
        });
    }

    private void refreshArtStatsAsync() {
        if (executeSafely(artExecutor, () -> {
            TunerRepository.ArtStats stats = repository.loadArtStats();
            runOnUiIfActive(() -> {
                latestArtStats = stats;
                renderArtStats(stats);
            });
        })) {
            artStatsText.setText(R.string.art_stats_loading);
        }
    }

    private void onFeatureToggled(TunerRepository.FeatureSpec spec, boolean enabled) {
        if (!snapshotLoaded || isActivityInactive()) {
            return;
        }
        if (controlBusy || !latestSnapshot.rootAvailable || !latestSnapshot.moduleInstalled) {
            renderSnapshot(latestSnapshot);
            return;
        }
        Map<String, Boolean> currentCopy = new HashMap<>(latestSnapshot.featureEnabled);
        int currentMaxCached = latestSnapshot.maxCachedProcesses;
        startControlTask(R.string.status_busy_applying, () -> {
            RootShell.Result result = repository.setFeatureEnabled(spec.key, enabled, currentCopy, currentMaxCached);
            TunerRepository.Snapshot updated = repository.loadSnapshot();
            runOnUiIfActive(() -> {
                if (result.isSuccess()) {
                    if (spec.requiresSoftReboot) {
                        softRebootSuggested = true;
                    }
                    Toast.makeText(this, R.string.toast_applied, Toast.LENGTH_SHORT).show();
                } else {
                    Toast.makeText(this, getString(R.string.toast_action_failed, result.output), Toast.LENGTH_LONG).show();
                }
                finishControlTask(updated);
            });
        });
    }

    private void onMaxCachedSelected(int maxCached) {
        if (!snapshotLoaded || isActivityInactive()) {
            return;
        }
        if (controlBusy || !latestSnapshot.rootAvailable) {
            renderSnapshot(latestSnapshot);
            return;
        }
        Map<String, Boolean> currentCopy = new HashMap<>(latestSnapshot.featureEnabled);
        startControlTask(R.string.status_busy_applying, () -> {
            RootShell.Result result = repository.setMaxCachedProcesses(maxCached, currentCopy);
            TunerRepository.Snapshot updated = repository.loadSnapshot();
            runOnUiIfActive(() -> {
                if (result.isSuccess()) {
                    Toast.makeText(this, R.string.toast_applied, Toast.LENGTH_SHORT).show();
                } else {
                    Toast.makeText(this, getString(R.string.toast_action_failed, result.output), Toast.LENGTH_LONG).show();
                }
                finishControlTask(updated);
            });
        });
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
        if (!snapshotLoaded || isActivityInactive()) {
            return;
        }
        if (controlBusy || !latestSnapshot.rootAvailable) {
            renderSnapshot(latestSnapshot);
            return;
        }
        startControlTask(R.string.status_busy_bloat, () -> {
            RootShell.Result result = repository.setBloatPackageDisabled(spec.packageName, disable);
            TunerRepository.Snapshot updated = repository.loadSnapshot();
            runOnUiIfActive(() -> {
                if (result.isSuccess()) {
                    Toast.makeText(this, R.string.toast_bloat_updated, Toast.LENGTH_SHORT).show();
                } else if (result.output.contains("BLOCKED_HOME")) {
                    Toast.makeText(this, R.string.toast_bloat_blocked_home, Toast.LENGTH_LONG).show();
                } else {
                    Toast.makeText(this, getString(R.string.toast_action_failed, result.output), Toast.LENGTH_LONG).show();
                }
                finishControlTask(updated);
            });
        });
    }

    private void runReapply() {
        if (controlBusy || !latestSnapshot.rootAvailable || !latestSnapshot.moduleInstalled) {
            return;
        }
        startControlTask(R.string.status_busy_applying, () -> {
            RootShell.Result result = repository.reapplyNow();
            TunerRepository.Snapshot updated = repository.loadSnapshot();
            runOnUiIfActive(() -> {
                if (result.isSuccess()) {
                    Toast.makeText(this, R.string.toast_applied, Toast.LENGTH_SHORT).show();
                } else {
                    Toast.makeText(this, getString(R.string.toast_action_failed, result.output), Toast.LENGTH_LONG).show();
                }
                finishControlTask(updated);
            });
        });
    }

    private void runTrimMemory() {
        if (controlBusy || !latestSnapshot.rootAvailable) {
            return;
        }
        startControlTask(R.string.status_busy_trim, () -> {
            RootShell.Result result = repository.trimCachedMemory();
            TunerRepository.Snapshot updated = repository.loadSnapshot();
            runOnUiIfActive(() -> {
                if (result.isSuccess()) {
                    Toast.makeText(this, getString(R.string.toast_trim_done, updated.memoryText), Toast.LENGTH_LONG).show();
                } else {
                    Toast.makeText(this, getString(R.string.toast_action_failed, result.output), Toast.LENGTH_LONG).show();
                }
                finishControlTask(updated);
            });
        });
    }

    private void confirmSoftReboot() {
        if (!latestSnapshot.rootAvailable) {
            return;
        }
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.dialog_soft_reboot_title)
                .setMessage(R.string.dialog_soft_reboot_msg)
                .setNegativeButton(R.string.dialog_cancel, null)
                .setPositiveButton(R.string.dialog_run, (dialog, which) -> {
                    if (executeSafely(controlExecutor, repository::softReboot)) {
                        softRebootSuggested = false;
                        softRebootBanner.setVisibility(View.GONE);
                    }
                })
                .show();
    }

    private void confirmFullArtOptimization() {
        if (artBusy || !latestSnapshot.rootAvailable) {
            return;
        }
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.dialog_art_full_title)
                .setMessage(R.string.dialog_art_full_msg)
                .setNegativeButton(R.string.dialog_cancel, null)
                .setPositiveButton(R.string.dialog_run, (dialog, which) -> runArtOptimization(true))
                .show();
    }

    private void cancelArtOptimization() {
        TunerRepository.ArtCancelHandle handle = activeArtCancelHandle;
        if (handle == null || !executeSafely(cancelExecutor, handle::requestCancel)) {
            return;
        }
        artCancelButton.setEnabled(false);
        artProgressTitle.setText(R.string.art_cancelling);
    }

    private void runArtOptimization(boolean fullSpeedProfile) {
        if (artBusy || !latestSnapshot.rootAvailable) {
            return;
        }
        TunerRepository.ArtCancelHandle cancelHandle = new TunerRepository.ArtCancelHandle(fullSpeedProfile);
        TunerRepository.ArtStats beforeCopy = latestArtStats;
        Runnable task = () -> {
            TunerRepository.ArtRunResult result = repository.runArtOptimization(
                    fullSpeedProfile,
                    beforeCopy,
                    progress -> runOnUiIfActive(() -> renderArtProgress(progress)),
                    cancelHandle
            );
            runOnUiIfActive(() -> {
                artBusy = false;
                activeArtCancelHandle = null;
                artProgressPanel.setVisibility(View.GONE);
                latestArtStats = result.after;
                updateArtButtons();
                renderArtStats(result.after);
                if (result.cancelled) {
                    String summary = getString(
                            R.string.art_cancelled_format,
                            result.elapsedSeconds,
                            result.processedCount
                    );
                    Toast.makeText(this, summary, Toast.LENGTH_LONG).show();
                    appendLogBanner(summary);
                } else if (result.success) {
                    String summary = getString(
                            R.string.art_done_format,
                            result.elapsedSeconds,
                            result.performedCount,
                            result.skippedCount,
                            result.before.optimizedCount,
                            result.after.optimizedCount
                    );
                    Toast.makeText(this, summary, Toast.LENGTH_LONG).show();
                    appendLogBanner(summary);
                } else {
                    String err = getString(R.string.art_failed_format, result.output);
                    Toast.makeText(this, err, Toast.LENGTH_LONG).show();
                    appendLogBanner(err);
                }
            });
        };
        if (!executeSafely(artExecutor, task)) {
            return;
        }
        artBusy = true;
        activeArtCancelHandle = cancelHandle;
        updateArtButtons();
        artCancelButton.setEnabled(true);
        artProgressPanel.setVisibility(View.VISIBLE);
        artProgress.setIndeterminate(true);
        artProgressTitle.setText(R.string.art_phase_preparing);
        artProgressElapsed.setText(getString(R.string.art_progress_elapsed, 0, 0));
        artProgressDetail.setText("");
        artProgressPackage.setText("");
    }

    private void renderArtProgress(TunerRepository.ArtProgress progress) {
        if (!artBusy || progress == null) {
            return;
        }
        long minutes = progress.elapsedSeconds / 60L;
        long seconds = progress.elapsedSeconds % 60L;
        artProgressElapsed.setText(getString(R.string.art_progress_elapsed, minutes, seconds));

        int percent = progress.getPercent();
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
        String existing = latestSnapshot.lastLog == null ? "" : latestSnapshot.lastLog;
        String combined = message + (existing.isEmpty() ? "" : "\n---\n" + existing);
        logText.setText(combined);
    }

    private void setControlBusy(boolean busy, String busyMessage) {
        controlBusy = busy;
        statusProgress.setVisibility(busy ? View.VISIBLE : View.GONE);
        if (busy && busyMessage != null) {
            statusMessage.setText(busyMessage);
        }
        updateInteractiveStates();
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
            statusTitle.setText(R.string.status_ready_title);
            statusMessage.setText(R.string.status_ready_msg);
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
                metricModule.setText(snapshot.moduleVersion.isEmpty() ? "installed" : snapshot.moduleVersion);
            }
            metricWatchdog.setText(snapshot.watchdogState.isEmpty() ? getString(R.string.value_unknown) : snapshot.watchdogState);
            metricTemp.setText(snapshot.backTempText.isEmpty() ? getString(R.string.value_unknown) : snapshot.backTempText);
            metricCpuMax.setText(snapshot.cpuMaxText.isEmpty() ? getString(R.string.value_unknown) : snapshot.cpuMaxText);
            metricGuard.setText(snapshot.guardStateText.isEmpty() ? getString(R.string.value_unknown) : snapshot.guardStateText);
            metricMounts.setText(snapshot.mountsText.isEmpty() ? getString(R.string.value_unknown) : snapshot.mountsText);
            metricMemory.setText(snapshot.memoryText.isEmpty() ? getString(R.string.value_unknown) : snapshot.memoryText);
        }

        softRebootBanner.setVisibility(
                softRebootSuggested && snapshot.rootAvailable && snapshot.moduleInstalled ? View.VISIBLE : View.GONE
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

        if (snapshot.lastLog != null && !snapshot.lastLog.isEmpty()) {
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
        boolean canControlModule = !controlBusy && latestSnapshot.rootAvailable
                && latestSnapshot.moduleInstalled && !latestSnapshot.moduleDisabled;
        for (RowHolder holder : featureRows.values()) {
            holder.toggle.setEnabled(canControlModule);
            holder.root.setAlpha(canControlModule ? 1.0f : 0.5f);
        }

        for (TunerRepository.BloatPackageSpec spec : TunerRepository.BLOAT_PACKAGES) {
            RowHolder holder = bloatRows.get(spec.packageName);
            TunerRepository.BloatPackageState state = latestSnapshot.bloatStates.get(spec.packageName);
            if (holder != null) {
                boolean canToggle = !controlBusy && latestSnapshot.rootAvailable
                        && state != null && state.installed && !state.lockedDefaultHome;
                holder.toggle.setEnabled(canToggle);
                holder.root.setAlpha(canToggle ? 1.0f : 0.5f);
            }
        }

        refreshButton.setEnabled(!controlBusy);
        reapplyButton.setEnabled(canControlModule);
        softRebootButton.setEnabled(!controlBusy && latestSnapshot.rootAvailable);
        trimMemoryButton.setEnabled(!controlBusy && latestSnapshot.rootAvailable);
        boolean canSelectCached = !controlBusy && latestSnapshot.rootAvailable;
        for (int i = 0; i < maxCachedChipGroup.getChildCount(); i++) {
            maxCachedChipGroup.getChildAt(i).setEnabled(canSelectCached);
        }
        maxCachedChipGroup.setAlpha(canSelectCached ? 1.0f : 0.5f);
    }

    private void updateArtButtons() {
        boolean canRunArt = !artBusy && latestSnapshot.rootAvailable;
        artBgDexoptButton.setEnabled(canRunArt);
        artSpeedProfileButton.setEnabled(canRunArt);
    }
}
