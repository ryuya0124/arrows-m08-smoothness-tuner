package net.ryuya_dev.m08tuner;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class TunerLogicTest {
    private static final RootShell.Result OK = new RootShell.Result(0, "", false);

    @Test
    public void formatsOnlyTrailingFractionalZeros() {
        assertEquals("60Hz", TunerRepository.formatRefreshRate("60.00"));
        assertEquals("120Hz", TunerRepository.formatRefreshRate("120.00"));
        assertEquals("90.5Hz", TunerRepository.formatRefreshRate("90.5"));
        assertEquals("60.05Hz", TunerRepository.formatRefreshRate("60.05"));
        assertEquals("", TunerRepository.formatRefreshRate("null"));
    }

    @Test
    public void legacyMemoryOffKeepsDefaultUnlessExplicitlyOverridden() {
        TunerRepository.Snapshot snapshot = new TunerRepository.Snapshot();
        snapshot.liveMaxCachedText = "32";
        Map<String, String> raw = new HashMap<>();
        raw.put(TunerRepository.KEY_VM_DIRTY, "1");
        raw.put("memory_diet", "0");
        TunerRepository.applyConfig(snapshot, raw);
        assertEquals(0, snapshot.maxCachedProcesses);
        assertFalse(snapshot.featureEnabled.get(TunerRepository.KEY_APP_FREEZER));
        assertTrue(snapshot.featureEnabled.get(TunerRepository.KEY_VM_DIRTY));
        raw.put(TunerRepository.KEY_MAX_CACHED, "24");
        TunerRepository.applyConfig(snapshot, raw);
        assertEquals(24, snapshot.maxCachedProcesses);
    }

    @Test
    public void countsEachPackageOnceAndRejectsFailedDumps() {
        String dump = "Dexopt state:\n  [com.example.one]\n arm64: [status=speed-profile]\n"
                + " arm: [status=speed]\n [status=verify]\n"
                + "  [com.example.two]\n arm64: [status=verify]\n arm: [status=run-from-apk]\n";
        TunerRepository.ArtStats stats = ArtTracker.parseStats(new RootShell.Result(0, dump, false));
        assertTrue(stats.available);
        assertEquals(1, stats.optimizedCount);
        assertEquals(1, stats.verifyCount);
        assertFalse(ArtTracker.parseStats(new RootShell.Result(7, dump, false)).available);
        assertFalse(ArtTracker.parseStats(OK).available);
    }

    @Test
    public void backgroundUpdatesOnlyReplaceSkipsForTheSamePackage() {
        ArtTracker tracker = new ArtTracker(null);
        tracker.accept("[packageName = one] status=SKIPPED", false);
        tracker.accept("[packageName = two]", false);
        tracker.accept("[packageName = two] status=PERFORMED", false);
        TunerRepository.ArtRunResult first = tracker.finish(OK, false, false, null, null);
        assertEquals(1, first.skippedCount);
        assertEquals(1, first.performedCount);
        tracker.accept("[packageName = one] status=PERFORMED", false);
        TunerRepository.ArtRunResult second = tracker.finish(OK, false, false, null, null);
        assertEquals(0, second.skippedCount);
        assertEquals(2, second.performedCount);
        assertFalse(TunerRepository.artCommand(false).contains("-T 1"));
        assertTrue(TunerRepository.artCommand(false).contains("-T \"$since\""));
    }

    @Test
    public void failedAndExternallyCancelledResultsOverrideZeroExit() {
        ArtTracker full = new ArtTracker(null);
        full.accept("[app.one]", true);
        full.accept("DexContainerFileDexoptResult{status=FAILED, abi=arm64}", true);
        full.accept("[app.two]", true);
        full.accept("DexContainerFileDexoptResult{status=SKIPPED, abi=arm64}", true);
        full.accept("Final Status: FAILED", true);
        TunerRepository.ArtRunResult failure = full.finish(OK, false, false, null, null);
        assertFalse(failure.success);
        assertFalse(failure.cancelled);
        assertEquals(1, failure.failedCount);
        assertEquals(1, failure.skippedCount);

        ArtTracker background = new ArtTracker(null);
        background.accept("[packageName = app.two] status=CANCELLED", false);
        background.accept("Job cancelled. See logs for details", false);
        TunerRepository.ArtRunResult aborted = background.finish(OK, false, false, null, null);
        assertFalse(aborted.success);
        assertTrue(aborted.cancelled);
        assertEquals(1, aborted.cancelledCount);
    }

    @Test
    public void throttlesLinesButPublishesPhaseChangesImmediately() {
        List<TunerRepository.ArtProgress> updates = new ArrayList<>();
        ArtTracker tracker = new ArtTracker(updates::add);
        tracker.phase(TunerRepository.ArtPhase.FULL_RUNNING);
        for (int i = 0; i < 200; i++) tracker.accept("[app." + i + "]", true);
        tracker.phase(TunerRepository.ArtPhase.RECOUNTING);
        assertTrue(updates.size() < 10);
        TunerRepository.ArtProgress last = updates.get(updates.size() - 1);
        assertEquals(TunerRepository.ArtPhase.RECOUNTING, last.phase);
        assertEquals(200, last.processedCount);
    }
}
