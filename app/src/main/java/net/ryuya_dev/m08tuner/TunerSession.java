package net.ryuya_dev.m08tuner;

import android.os.Handler;
import android.os.Looper;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.function.Function;

/** アプリのプロセス内で作業を保持する。画面の登録・状態変更・通知はメインスレッドに限る。 */
final class TunerSession {
    static final TunerSession INSTANCE = new TunerSession();

    interface Listener {
        void onControlChanged();
        void onArtChanged();
    }

    private final Handler main = new Handler(Looper.getMainLooper());
    private final TunerRepository repository = new TunerRepository();
    private final Executor controlExecutor = Executors.newSingleThreadExecutor();
    private final Executor artExecutor = Executors.newSingleThreadExecutor();
    private Listener listener;
    private CompletableFuture<TunerRepository.ArtStats> statsFuture;
    private TunerRepository.ArtCancelHandle artHandle;

    TunerRepository.Snapshot snapshot = new TunerRepository.Snapshot();
    TunerRepository.ArtStats stats;
    TunerRepository.ArtProgress progress;
    TunerRepository.ArtRunResult lastArtResult;
    boolean artNotice;
    boolean loaded;
    boolean suggestReboot;
    int busyMessage;
    int successMessage;
    RootShell.Result controlResult;

    private TunerSession() {
    }

    void attach(Listener screen) {
        listener = screen;
        screen.onControlChanged();
        screen.onArtChanged();
    }

    void detach(Listener screen) {
        if (listener == screen) listener = null;
    }

    boolean canApply() {
        return busyMessage == 0 && snapshot.rootAvailable && snapshot.moduleInstalled && !snapshot.moduleDisabled;
    }

    void refresh() {
        control(R.string.status_loading_title, 0, false, null);
    }

    void control(int busy, int success, boolean needsReboot, Function<TunerRepository, RootShell.Result> task) {
        if (busyMessage != 0) return;
        busyMessage = busy;
        if (listener != null) listener.onControlChanged();
        controlExecutor.execute(() -> {
            RootShell.Result result = task == null ? null : task.apply(repository);
            // 再起動の失敗時は現在の案内を維持し、起動中のサービスには再接続しない。
            TunerRepository.Snapshot updated = busy == R.string.status_busy_reboot ? null : repository.loadSnapshot();
            main.post(() -> {
                if (updated != null) snapshot = updated;
                loaded = true;
                busyMessage = 0;
                successMessage = success;
                controlResult = result;
                if (result != null && result.isSuccess()) {
                    if (busy == R.string.status_busy_reboot) suggestReboot = false;
                    else if (needsReboot) suggestReboot = true;
                }
                if (listener != null) listener.onControlChanged();
                if (!snapshot.rootAvailable) {
                    stats = null;
                    notifyArt();
                } else if (task == null && !artBusy()) {
                    refreshStats();
                }
            });
        });
    }

    boolean artBusy() {
        return artHandle != null;
    }

    boolean statsLoading() {
        return statsFuture != null;
    }

    TunerRepository.ArtState artState() {
        return artHandle == null ? null : artHandle.state();
    }

    private void notifyArt() {
        if (listener != null) listener.onArtChanged();
    }

    private CompletableFuture<TunerRepository.ArtStats> refreshStats() {
        if (statsFuture != null) return statsFuture;
        CompletableFuture<TunerRepository.ArtStats> request =
                CompletableFuture.supplyAsync(repository::loadArtStats, artExecutor);
        statsFuture = request;
        request.thenAccept(result -> main.post(() -> {
            if (statsFuture != request) return;
            statsFuture = null;
            stats = result;
            notifyArt();
        }));
        notifyArt();
        return request;
    }

    void startArt(boolean full) {
        if (artBusy() || !snapshot.rootAvailable) return;
        TunerRepository.ArtCancelHandle handle = new TunerRepository.ArtCancelHandle(full);
        artHandle = handle;
        progress = new TunerRepository.ArtProgress(TunerRepository.ArtPhase.PREPARING, 0, 0, 0, 0, "", 0);
        notifyArt();
        // 一覧更新と事前集計が重なるときも同じ取得結果を利用する。
        CompletableFuture<TunerRepository.ArtStats> before = statsFuture != null ? statsFuture
                : stats == null ? refreshStats() : CompletableFuture.completedFuture(stats);
        before.thenAcceptAsync(initial -> {
            if (handle.state() == TunerRepository.ArtState.ABORTED) return;
            TunerRepository.ArtRunResult result = repository.runArtOptimization(full, initial,
                    update -> main.post(() -> {
                        if (handle != artHandle) return;
                        progress = update;
                        notifyArt();
                    }), handle);
            main.post(() -> {
                if (handle != artHandle) return;
                artHandle = null;
                progress = null;
                stats = result.after;
                lastArtResult = result;
                artNotice = true;
                notifyArt();
            });
        }, artExecutor);
    }

    void cancelArt() {
        if (artHandle == null || !artHandle.requestCancel()) return;
        if (artHandle.state() == TunerRepository.ArtState.ABORTED) {
            // 共有中の統計取得は残し、最適化だけを待たずに中断する。
            lastArtResult = new ArtTracker(null).finish(
                    new RootShell.Result(0, "", false), true, false, stats, stats);
            artHandle = null;
            progress = null;
            artNotice = true;
        }
        notifyArt();
    }
}
