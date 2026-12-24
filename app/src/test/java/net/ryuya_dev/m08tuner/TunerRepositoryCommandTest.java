package net.ryuya_dev.m08tuner;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.Map;

public class TunerRepositoryCommandTest {
    private static final String CONF_DIR = "/data/adb/m08_smooth_tune";
    private static final String MOD_DIR = "/data/adb/modules/m08_smooth_tune";
    private static final Map<String, Boolean> STATE = Collections.emptyMap();

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    @Test
    public void snapshotRequiresNumericPidAndWatchCommandLine() {
        String command = TunerRepository.buildSnapshotCommand();
        assertTrue(command.contains("case \"$wp\" in ''|*[!0-9]*) wp=''"));
        assertTrue(command.contains("[ -n \"$wp\" ] && [ -r \"/proc/$wp/cmdline\" ]"));
        assertTrue(command.contains("tr '\\0' ' ' < \"/proc/$wp/cmdline\" 2>/dev/null | grep -q 'watch\\.sh'"));
        assertTrue(command.contains("then echo WATCH=running:$wp; else echo WATCH=stopped; fi"));
        assertValidShell(command);
    }

    @Test
    public void featureCommandSavesAtomicallyAndPreservesStatus() {
        String command = TunerRepository.buildSetFeatureCommand(
                TunerRepository.KEY_UCLAMP_RT, true, STATE, 32);
        assertTrue(command.contains("uclamp_rt_tune=1\n"));
        assertTrue(command.contains("max_cached_processes=32\n"));
        assertAtomicSaveAndStatus(command);
        assertTrue(command.contains("if [ \"$rc\" -eq 0 ]; then :; printf 384"));
    }

    @Test
    public void maxCachedCommandsSaveAtomicallyAndPreserveStatus() {
        for (int value : TunerRepository.VALID_MAX_CACHED) {
            String command = TunerRepository.buildSetMaxCachedCommand(value, STATE);
            assertTrue(command.contains("max_cached_processes=" + value + "\n"));
            assertAtomicSaveAndStatus(command);
            String operation = value == 0 ? "delete" : "put";
            assertTrue(command.contains("if [ \"$rc\" -eq 0 ]; then :; device_config " + operation));
            assertValidShell(command);
        }
    }

    @Test
    public void allFeaturesHaveValidShellSyntaxEvenWithoutFallback() {
        for (TunerRepository.FeatureSpec feature : TunerRepository.FEATURES) {
            assertValidShell(TunerRepository.buildSetFeatureCommand(feature.key, true, STATE, 32));
            assertValidShell(TunerRepository.buildSetFeatureCommand(feature.key, false, STATE, 32));
        }
    }

    @Test
    public void failedSaveKeepsPreviousFileAndSkipsApplyAndFallback() throws IOException {
        Path config = folder.newFolder("config").toPath().resolve("config.conf");
        writeUtf8(config, "previous\n");
        writeUtf8(folder.newFolder("module").toPath().resolve("apply.sh"), "touch applied\n");

        RootShell.Result result = runLocalMaxCachedCommand("mv() { return 23; }; ");

        assertEquals(23, result.exitCode);
        assertEquals("previous\n", readUtf8(config));
        assertArrayEquals(new String[]{"config.conf"}, config.getParent().toFile().list());
        assertFalse(Files.exists(folder.getRoot().toPath().resolve("applied")));
        assertFalse(Files.exists(folder.getRoot().toPath().resolve("fallback")));
    }

    @Test
    public void failedApplyReturnsItsStatusAndSkipsFallback() throws IOException {
        writeUtf8(folder.newFolder("module").toPath().resolve("apply.sh"), "exit 37\n");

        RootShell.Result result = runLocalMaxCachedCommand("");

        assertEquals(37, result.exitCode);
        assertFalse(Files.exists(folder.getRoot().toPath().resolve("fallback")));
    }

    @Test
    public void missingModuleStillRunsFallbackAndKeepsSuccessfulSaveStatus() throws IOException {
        RootShell.Result result = runLocalMaxCachedCommand("");

        assertTrue(result.output, result.isSuccess());
        assertEquals("put activity_manager max_cached_processes 48",
                readUtf8(folder.getRoot().toPath().resolve("fallback")));
    }

    private static void writeUtf8(Path path, String content) throws IOException {
        Files.write(path, content.getBytes(StandardCharsets.UTF_8));
    }

    private static String readUtf8(Path path) throws IOException {
        return new String(Files.readAllBytes(path), StandardCharsets.UTF_8);
    }

    private static void assertAtomicSaveAndStatus(String command) {
        assertTrue(command.contains("TMP_CONF=\"" + CONF_DIR + "/.config.conf.tmp.$$\""));
        assertTrue(command.contains("mkdir -p " + CONF_DIR + " && printf '%s' '"));
        assertTrue(command.contains("' > \"$TMP_CONF\" && chmod 0644 \"$TMP_CONF\""
                + " && mv -f \"$TMP_CONF\" " + CONF_DIR + "/config.conf; rc=$?; "));
        assertTrue(command.contains("if [ \"$rc\" -ne 0 ]; then rm -f \"$TMP_CONF\" 2>/dev/null || true; exit \"$rc\"; fi; "));
        assertTrue(command.contains("if [ -f " + MOD_DIR + "/apply.sh ]; then sh "
                + MOD_DIR + "/apply.sh app-toggle; rc=$?; fi; "));
        assertTrue(command.endsWith("fi; exit \"$rc\""));
    }

    private static void assertValidShell(String command) {
        RootShell.Result result = RootShell.runProcess(new ProcessBuilder("sh", "-n", "-c", command), 3_000L);
        assertTrue(result.output + "\n" + command, result.isSuccess());
    }

    private RootShell.Result runLocalMaxCachedCommand(String setup) {
        // 端末のパスを一時ディレクトリ内に置き換え、直接反映の呼び出しだけを記録する。
        String command = TunerRepository.buildSetMaxCachedCommand(48, STATE)
                .replace(CONF_DIR, "./config")
                .replace(MOD_DIR, "./module");
        assertFalse(command.contains("/data/"));
        String fallback = "device_config() { printf '%s' \"$*\" > fallback; return 9; }; ";
        ProcessBuilder builder = new ProcessBuilder("sh", "-c", setup + fallback + command);
        return RootShell.runProcess(builder.directory(folder.getRoot()), 3_000L);
    }
}
