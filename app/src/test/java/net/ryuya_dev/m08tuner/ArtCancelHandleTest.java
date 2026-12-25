package net.ryuya_dev.m08tuner;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

public class ArtCancelHandleTest {
    private final BlockingQueue<String> commands = new LinkedBlockingQueue<>();

    @Test
    public void cancelBeforeJobIdDispatchesOnceOnDaemonThread() throws InterruptedException {
        Thread reader = Thread.currentThread();
        AtomicReference<Thread> sender = new AtomicReference<>();
        TunerRepository.ArtCancelHandle handle = new TunerRepository.ArtCancelHandle(true, command -> {
            sender.set(Thread.currentThread());
            return commands.add(command);
        });

        assertTrue(handle.begin());
        handle.requestCancel();
        handle.requestCancel();
        assertEquals(TunerRepository.ArtState.CANCEL_REQUESTED, handle.state());
        assertTrue(commands.isEmpty());

        handle.setJobId("Job-42");
        assertEquals("cmd package art cancel Job-42", commands.poll(3, TimeUnit.SECONDS));
        assertNotSame(reader, sender.get());
        assertTrue(sender.get().isDaemon());
        assertEquals("m08-art-cancel-dispatch", sender.get().getName());

        handle.setJobId("Job-42");
        handle.setJobId("Job-43");
        handle.requestCancel();
        assertNull(commands.poll(200, TimeUnit.MILLISECONDS));
    }

    @Test
    public void jobIdBeforeCancelSendsOnlyOnce() throws InterruptedException {
        TunerRepository.ArtCancelHandle handle = new TunerRepository.ArtCancelHandle(true, commands::add);
        assertTrue(handle.begin());
        handle.setJobId("123-abC");
        assertTrue(commands.isEmpty());

        handle.requestCancel();
        handle.requestCancel();
        assertEquals(TunerRepository.ArtState.CANCEL_REQUESTED, handle.state());
        assertEquals("cmd package art cancel 123-abC", commands.poll(3, TimeUnit.SECONDS));
        assertTrue(commands.isEmpty());
    }

    @Test
    public void invalidJobIdsDoNotConsumePendingCancel() throws InterruptedException {
        TunerRepository.ArtCancelHandle handle = new TunerRepository.ArtCancelHandle(true, commands::add);
        assertTrue(handle.begin());
        handle.setJobId(null);
        handle.setJobId("not_valid");
        handle.requestCancel();
        handle.setJobId("");
        handle.setJobId("job 2");
        handle.setJobId("job;echo");
        handle.setJobId("job\n");
        assertNull(commands.poll(200, TimeUnit.MILLISECONDS));

        handle.setJobId("Valid-2");
        assertEquals("cmd package art cancel Valid-2", commands.poll(3, TimeUnit.SECONDS));
    }

    @Test
    public void backgroundCancelSendsOnlyOnceWithoutJobId() throws InterruptedException {
        TunerRepository.ArtCancelHandle handle = new TunerRepository.ArtCancelHandle(false, commands::add);
        assertTrue(handle.begin());
        handle.requestCancel();
        handle.setJobId("ignored-1");
        handle.requestCancel();
        assertEquals(TunerRepository.ArtState.CANCEL_REQUESTED, handle.state());
        assertEquals("cmd package bg-dexopt-job --cancel", commands.poll(3, TimeUnit.SECONDS));
        assertTrue(commands.isEmpty());
    }

    @Test
    public void cancelWhileCountingNeverStartsJobOrCancelCommand() {
        TunerRepository.ArtCancelHandle handle = new TunerRepository.ArtCancelHandle(false, commands::add);
        assertTrue(handle.requestCancel());
        assertFalse(handle.begin());
        TunerRepository.ArtStats stats = new TunerRepository.ArtStats(true, 3, 4);
        TunerRepository.ArtRunResult result = new TunerRepository().runArtOptimization(false, stats, null, handle);
        assertTrue(result.cancelled);
        assertFalse(result.success);
        assertEquals(TunerRepository.ArtState.ABORTED, handle.state());
        assertTrue(commands.isEmpty());
    }

    @Test
    public void finishedJobRejectsCancellationDuringRecount() {
        TunerRepository.ArtCancelHandle handle = new TunerRepository.ArtCancelHandle(false, commands::add);
        assertTrue(handle.begin());
        assertFalse(handle.seal());
        assertFalse(handle.requestCancel());
        TunerRepository.ArtRunResult result = new ArtTracker(null).finish(
                new RootShell.Result(0, "", false), false, false, null, null);
        handle.complete(result);
        assertEquals(TunerRepository.ArtState.COMPLETED, handle.state());
        assertFalse(handle.requestCancel());
        assertTrue(commands.isEmpty());
    }

    @Test
    public void rejectedCancelIsAnError() {
        TunerRepository.ArtCancelHandle handle = new TunerRepository.ArtCancelHandle(false, command -> false);
        assertTrue(handle.begin());
        assertTrue(handle.requestCancel());
        assertTrue(handle.seal());
        assertFalse(handle.cancelSucceeded());
        TunerRepository.ArtRunResult result = new ArtTracker(null).finish(
                new RootShell.Result(0, "", false), true, !handle.cancelSucceeded(), null, null);
        handle.complete(result);
        assertEquals(TunerRepository.ArtState.FAILED, handle.state());
        assertFalse(result.cancelled);
        assertFalse(result.success);
    }
}
