package net.ryuya_dev.m08tuner;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

/**
 * KernelSU 経由で root シェルコマンドを安全に実行するユーティリティ。
 */
public final class RootShell {

    /**
     * 標準出力を行単位で受け取るコールバック。
     */
    public interface LineListener {
        void onLine(String line);
    }

    /**
     * コマンド実行結果。
     */
    public static final class Result {
        public final int exitCode;
        public final String output;
        public final boolean timedOut;

        public Result(int exitCode, String output, boolean timedOut) {
            this.exitCode = exitCode;
            this.output = output;
            this.timedOut = timedOut;
        }

        public boolean isSuccess() {
            return !timedOut && exitCode == 0;
        }
    }

    private RootShell() {
    }

    /**
     * 既定タイムアウト（25 秒）で root コマンドを実行する。
     */
    public static Result run(String command) {
        return run(command, 25_000L);
    }

    /**
     * 指定タイムアウト（ミリ秒）で root コマンドを実行する。
     */
    public static Result run(String command, long timeoutMs) {
        return runProcess(new ProcessBuilder("su", "-c", command), timeoutMs);
    }

    static Result runProcess(ProcessBuilder builder, long timeoutMs) {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        return executeProcess(builder, timeoutMs, "m08-su-reader", (process, accepting) -> {
            try (InputStream input = process.getInputStream()) {
                byte[] chunk = new byte[4096];
                int read;
                while ((read = input.read(chunk)) != -1 && accepting.get()) {
                    buffer.write(chunk, 0, read);
                }
            }
        }, () -> new String(buffer.toByteArray(), StandardCharsets.UTF_8));
    }

    /**
     * 出力を行単位でリアルタイム通知しながら root コマンドを実行する。
     */
    public static Result runStreaming(String command, long timeoutMs, LineListener listener) {
        return runStreamingProcess(new ProcessBuilder("su", "-c", command), timeoutMs, listener);
    }

    static Result runStreamingProcess(ProcessBuilder builder, long timeoutMs, LineListener listener) {
        Deque<String> tailLines = new ArrayDeque<>(32);
        return executeProcess(builder, timeoutMs, "m08-su-stream", (process, accepting) -> {
            try (InputStream input = process.getInputStream();
                 BufferedReader reader = new BufferedReader(new InputStreamReader(input, StandardCharsets.UTF_8))) {
                String line;
                while (accepting.get() && (line = reader.readLine()) != null) {
                    synchronized (tailLines) {
                        if (tailLines.size() >= 30) {
                            tailLines.removeFirst();
                        }
                        tailLines.addLast(line);
                    }
                    if (listener != null && accepting.get()) {
                        listener.onLine(line);
                    }
                }
            }
        }, () -> joinTail(tailLines));
    }

    private interface OutputReader {
        void read(Process process, AtomicBoolean accepting) throws IOException;
    }

    private static Result executeProcess(
            ProcessBuilder builder,
            long timeoutMs,
            String readerName,
            OutputReader readOutput,
            Supplier<String> getOutput
    ) {
        Process process = null;
        Thread readerThread = null;
        AtomicBoolean accepting = new AtomicBoolean(true);
        AtomicReference<Exception> readerError = new AtomicReference<>();
        try {
            builder.redirectErrorStream(true);
            process = builder.start();
            closeQuietly(process.getOutputStream());

            Process child = process;
            readerThread = new Thread(() -> {
                try {
                    readOutput.read(child, accepting);
                } catch (IOException | RuntimeException error) {
                    readerError.set(error);
                }
            }, readerName);
            readerThread.setDaemon(true);
            readerThread.start();

            boolean finished = process.waitFor(timeoutMs, TimeUnit.MILLISECONDS);
            if (!finished) {
                accepting.set(false);
                process.destroyForcibly();
            }
            readerThread.join(finished ? 2000L : 1000L);
            accepting.set(false);
            if (!finished || readerThread.isAlive()) {
                return new Result(-1, getOutput.get(), true);
            }
            if (readerError.get() != null) {
                return new Result(-1, readerError.get().toString(), false);
            }
            return new Result(process.exitValue(), getOutput.get(), false);
        } catch (Exception e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            String message = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
            return new Result(-1, message, false);
        } finally {
            accepting.set(false);
            if (readerThread != null && readerThread.isAlive()) {
                readerThread.interrupt();
            }
            if (process != null) {
                if (process.isAlive()) {
                    process.destroyForcibly();
                }
                closeQuietly(process.getInputStream());
                closeQuietly(process.getErrorStream());
            }
        }
    }

    private static void closeQuietly(Closeable closeable) {
        try {
            closeable.close();
        } catch (IOException ignored) {
            // 後始末の失敗で元の実行結果を上書きしない。
        }
    }

    private static String joinTail(Deque<String> lines) {
        StringBuilder sb = new StringBuilder();
        synchronized (lines) {
            for (String line : lines) {
                if (sb.length() > 0) {
                    sb.append('\n');
                }
                sb.append(line);
            }
        }
        return sb.toString();
    }
}
