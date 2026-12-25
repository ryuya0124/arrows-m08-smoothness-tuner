package net.ryuya_dev.m08tuner;

import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** ART の複数の DEX・ABI の結果を、パッケージ名に基づいてまとめる。 */
final class ArtTracker {
    private static final Pattern PACKAGE = Pattern.compile("^\\[([a-zA-Z0-9._-]+)]$");
    private static final Pattern LOG_PACKAGE = Pattern.compile("\\[packageName\\s*=\\s*([^\\]]+)\\]");
    private static final Pattern FILTER = Pattern.compile("\\bstatus=([a-z-]+)");
    private static final Pattern RESULT = Pattern.compile(
            "(?:\\bstatus\\s*=\\s*|Final Status:\\s*|^)(PERFORMED|SKIPPED|FAILED|CANCELLED)\\b");
    private static final long INTERVAL = TimeUnit.MILLISECONDS.toNanos(150);

    static TunerRepository.ArtStats parseStats(RootShell.Result result) {
        Set<String> optimized = new HashSet<>();
        Set<String> verify = new HashSet<>();
        String current = "";
        boolean found = false;
        if (result.isSuccess()) {
            for (String raw : result.output.split("\\r?\\n")) {
                String line = raw.trim();
                Matcher header = PACKAGE.matcher(line);
                if (header.matches()) {
                    current = header.group(1);
                    continue;
                }
                if (current.isEmpty()) continue;
                Matcher filter = FILTER.matcher(line);
                while (filter.find()) {
                    found = true;
                    switch (filter.group(1)) {
                        case "speed":
                        case "speed-profile":
                        case "everything":
                        case "everything-profile":
                            optimized.add(current);
                            break;
                        case "verify":
                        case "run-from-apk":
                            verify.add(current);
                            break;
                    }
                }
            }
        }
        // 同じパッケージに両方の状態がある場合は最適化済みを優先する。
        verify.removeAll(optimized);
        return new TunerRepository.ArtStats(found, optimized.size(), verify.size());
    }

    private final TunerRepository.ArtProgressListener listener;
    private final long start = System.nanoTime();
    private final Set<String> seen = new HashSet<>();
    private final Set<String> performed = new HashSet<>();
    private final Set<String> skipped = new HashSet<>();
    private final Set<String> failed = new HashSet<>();
    private final Set<String> cancelled = new HashSet<>();
    private TunerRepository.ArtPhase phase;
    private String current = "";
    private int total;
    private long lastUpdate;
    private boolean hasFileResults;

    ArtTracker(TunerRepository.ArtProgressListener listener) {
        this.listener = listener;
    }

    synchronized void phase(TunerRepository.ArtPhase next) {
        phase = next;
        current = "";
        emit(true);
    }

    synchronized void accept(String line, boolean full) {
        if (line.startsWith("M08_TOTAL=")) {
            try {
                total = Integer.parseInt(line.substring("M08_TOTAL=".length()).trim());
            } catch (NumberFormatException ignored) {
                // 件数が読めない場合は不定表示を続ける。
            }
            emit(true);
            return;
        }
        Matcher header = (full ? PACKAGE : LOG_PACKAGE).matcher(line);
        boolean hasPackage = header.find();
        if (hasPackage) {
            current = header.group(1).trim();
            seen.add(current);
        }
        // ログにパッケージがない場合は直前の別アプリに結果を紐づけない。
        String name = full || hasPackage ? current : "";
        // 詳細出力の末尾には全体の結果が一行だけ出る。最後のパッケージには加算しない。
        boolean summary = line.startsWith("Final Status:");
        if (summary && hasFileResults) name = "";
        Matcher result = RESULT.matcher(line);
        boolean changed = hasPackage;
        while (result.find()) {
            changed = true;
            if (full && !summary && !name.isEmpty()) hasFileResults = true;
            switch (result.group(1)) {
                case "PERFORMED":
                    if (!name.isEmpty()) {
                        performed.add(name);
                        skipped.remove(name);
                    }
                    break;
                case "SKIPPED":
                    if (!name.isEmpty() && !performed.contains(name)) skipped.add(name);
                    break;
                case "FAILED":
                    if (!name.isEmpty() || failed.isEmpty()) failed.add(name);
                    break;
                case "CANCELLED":
                    if (!name.isEmpty() || cancelled.isEmpty()) cancelled.add(name);
                    break;
            }
        }
        if (line.startsWith("Job cancelled") && cancelled.isEmpty()) cancelled.add("");
        if (line.startsWith("Job encountered a fatal error") && failed.isEmpty()) failed.add("");
        if (changed) emit(false);
    }

    synchronized boolean abnormal() {
        return !failed.isEmpty() || !cancelled.isEmpty();
    }

    synchronized void emit(boolean force) {
        long now = System.nanoTime();
        if (listener == null || (!force && now - lastUpdate < INTERVAL)) return;
        lastUpdate = now;
        listener.onProgress(new TunerRepository.ArtProgress(phase, seen.size(), total,
                performed.size(), skipped.size(), current, TimeUnit.NANOSECONDS.toSeconds(now - start)));
    }

    synchronized TunerRepository.ArtRunResult finish(RootShell.Result command, boolean userCancelled,
            boolean cancelFailed, TunerRepository.ArtStats before, TunerRepository.ArtStats after) {
        boolean aborted = !cancelFailed && failed.isEmpty() && (userCancelled || !cancelled.isEmpty());
        boolean success = command.isSuccess() && !aborted && !cancelFailed && failed.isEmpty();
        return new TunerRepository.ArtRunResult(success, aborted,
                TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - start), seen.size(),
                performed.size(), skipped.size(), failed.size(), cancelled.size(), cancelFailed,
                before, after, command.output.trim());
    }
}
