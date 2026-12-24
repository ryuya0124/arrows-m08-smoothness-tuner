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
            commands.add(command);
        });

        assertFalse(handle.isCancelled());
        handle.requestCancel();
        handle.requestCancel();
        assertTrue(handle.isCancelled());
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
    public void jobIdBeforeCancelSendsOnlyOnce() {
        TunerRepository.ArtCancelHandle handle = new TunerRepository.ArtCancelHandle(true, commands::add);
        handle.setJobId("123-abC");
        assertTrue(commands.isEmpty());

        handle.requestCancel();
        handle.requestCancel();
        assertTrue(handle.isCancelled());
        assertEquals("cmd package art cancel 123-abC", commands.poll());
        assertTrue(commands.isEmpty());
    }

    @Test
    public void invalidJobIdsDoNotConsumePendingCancel() throws InterruptedException {
        TunerRepository.ArtCancelHandle handle = new TunerRepository.ArtCancelHandle(true, commands::add);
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
    public void backgroundCancelSendsOnlyOnceWithoutJobId() {
        TunerRepository.ArtCancelHandle handle = new TunerRepository.ArtCancelHandle(false, commands::add);
        handle.requestCancel();
        handle.setJobId("ignored-1");
        handle.requestCancel();
        assertTrue(handle.isCancelled());
        assertEquals("cmd package bg-dexopt-job --cancel", commands.poll());
        assertTrue(commands.isEmpty());
    }
}
