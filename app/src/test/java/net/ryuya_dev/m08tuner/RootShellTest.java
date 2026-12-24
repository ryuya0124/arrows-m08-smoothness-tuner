package net.ryuya_dev.m08tuner;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public class RootShellTest {
    private static final long TIMEOUT_MS = 3_000L;

    @Test(timeout = 5_000L)
    public void catReceivesEndOfInput() {
        RootShell.Result result = RootShell.runProcess(new ProcessBuilder("sh", "-c", "cat"), TIMEOUT_MS);

        assertTrue(result.output, result.isSuccess());
        assertEquals("", result.output);
    }

    @Test(timeout = 5_000L)
    public void streamingCatReceivesEndOfInput() {
        List<String> lines = new ArrayList<>();
        RootShell.Result result = RootShell.runStreamingProcess(
                new ProcessBuilder("sh", "-c", "cat"), TIMEOUT_MS, lines::add);

        assertTrue(result.output, result.isSuccess());
        assertEquals("", result.output);
        assertTrue(lines.isEmpty());
    }

    @Test
    public void streamingDeliversLinesIncludingUnterminatedLastLine() {
        List<String> lines = new ArrayList<>();
        RootShell.Result result = RootShell.runStreamingProcess(
                new ProcessBuilder("sh", "-c", "printf 'first\\nsecond\\nthird'"), TIMEOUT_MS, lines::add);

        assertTrue(result.output, result.isSuccess());
        assertEquals(Arrays.asList("first", "second", "third"), lines);
        assertEquals("first\nsecond\nthird", result.output);
    }

    @Test
    public void nonzeroExitPreservesStandardError() {
        RootShell.Result result = RootShell.runProcess(
                new ProcessBuilder("sh", "-c", "printf 'failed' >&2; exit 17"), TIMEOUT_MS);

        assertFalse(result.isSuccess());
        assertFalse(result.timedOut);
        assertEquals(17, result.exitCode);
        assertEquals("failed", result.output);
    }

    @Test(timeout = 5_000L)
    public void processTimeoutReportsFailure() {
        assertTimedOut(RootShell.runProcess(new ProcessBuilder("sh", "-c", "exec sleep 10"), 100L));
    }

    @Test(timeout = 5_000L)
    public void streamingTimeoutReportsFailure() {
        assertTimedOut(RootShell.runStreamingProcess(
                new ProcessBuilder("sh", "-c", "exec sleep 10"), 100L, null));
    }

    private static void assertTimedOut(RootShell.Result result) {
        assertTrue(result.timedOut);
        assertFalse(result.isSuccess());
        assertEquals(-1, result.exitCode);
    }
}
