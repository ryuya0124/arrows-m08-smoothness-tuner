package net.ryuya_dev.m08tuner;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

/**
 * KernelSU 経由で root シェルコマンドを安全に実行するユーティリティ。
 */
public final class RootShell {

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
        Process process = null;
        try {
            ProcessBuilder builder = new ProcessBuilder("su", "-c", command);
            builder.redirectErrorStream(true);
            process = builder.start();

            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            final InputStream input = process.getInputStream();
            Thread readerThread = new Thread(() -> {
                byte[] chunk = new byte[4096];
                try {
                    int read;
                    while ((read = input.read(chunk)) != -1) {
                        buffer.write(chunk, 0, read);
                    }
                } catch (IOException ignored) {
                    // プロセス終了時のストリームクローズは無視する
                }
            }, "m08-su-reader");
            readerThread.start();

            boolean finished = process.waitFor(timeoutMs, TimeUnit.MILLISECONDS);
            if (!finished) {
                process.destroyForcibly();
                readerThread.join(1000L);
                return new Result(-1, buffer.toString(StandardCharsets.UTF_8.name()), true);
            }

            readerThread.join(2000L);
            int exitCode = process.exitValue();
            return new Result(exitCode, buffer.toString(StandardCharsets.UTF_8.name()), false);
        } catch (Exception e) {
            if (process != null) {
                process.destroyForcibly();
            }
            String message = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
            return new Result(-1, message, false);
        }
    }
}
