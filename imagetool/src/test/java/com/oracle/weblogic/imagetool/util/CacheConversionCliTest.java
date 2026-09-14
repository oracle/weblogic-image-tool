// Copyright (c) 2026, Oracle and/or its affiliates.
// Licensed under the Universal Permissive License v 1.0 as shown at https://oss.oracle.com/licenses/upl.

package com.oracle.weblogic.imagetool.util;

import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.attribute.PosixFilePermission;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import com.oracle.weblogic.imagetool.cli.ImageTool;
import com.oracle.weblogic.imagetool.settings.SettingsFile;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

@Tag("unit")
class CacheConversionCliTest {
    @TempDir
    Path tempDir;
    private int invocation;

    private static String readText(Path path) throws Exception {
        return new String(Files.readAllBytes(path), java.nio.charset.StandardCharsets.UTF_8);
    }

    private static Path writeText(Path path, String text) throws Exception {
        return Files.write(path, text.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    private Path source(Path cache, Properties entries) throws Exception {
        Files.createDirectories(cache);
        Path file = cache.resolve(".metadata");
        try (OutputStream output = Files.newOutputStream(file)) {
            entries.store(output, "v1 cache");
        }
        return file;
    }

    private Properties validEntry() throws Exception {
        Properties entries = new Properties();
        Path artifact = Files.write(tempDir.resolve("installer = café.jar"), Arrays.asList("artifact"));
        entries.setProperty("wls_12.2.1.4.0_amd64", artifact.toString());
        return entries;
    }

    private String cli(String cacheEnv, int expected, String... args) throws Exception {
        Path output = tempDir.resolve("cli-" + invocation++ + ".log");
        List<String> command = new ArrayList<>(Arrays.asList(
            Paths.get(System.getProperty("java.home"), "bin", "java").toString(),
            "-Duser.home=" + tempDir, "-cp",
            System.getProperty("surefire.test.class.path", System.getProperty("java.class.path")),
            ImageTool.class.getName()));
        // Include child-process CLI execution in coverage when Maven supplies a JaCoCo agent.
        for (String option : java.lang.management.ManagementFactory.getRuntimeMXBean().getInputArguments()) {
            if (option.startsWith("-javaagent:") && option.contains("jacoco")) {
                command.add(1, option);
            }
        }
        command.addAll(Arrays.asList(args));
        ProcessBuilder builder = new ProcessBuilder(command).directory(tempDir.toFile());
        builder.environment().remove("WLSIMG_CACHEDIR");
        if (cacheEnv != null) {
            builder.environment().put("WLSIMG_CACHEDIR", cacheEnv);
        }
        builder.redirectErrorStream(true).redirectOutput(output.toFile());
        Process process = builder.start();
        if (!process.waitFor(20, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            throw new AssertionError("Cache CLI did not terminate: " + readText(output));
        }
        String text = readText(output);
        assertEquals(expected, process.exitValue(), text);
        if (expected != 0) {
            assertFalse(text.contains("Successfully converted"), text);
        }
        return text;
    }

    @Test
    void convertsUsingActualCliPathsAndRerunsWithoutDuplicates() throws Exception {
        for (String location : Arrays.asList("default", "environment", "empty-environment",
            "blank-environment", "relative")) {
            CacheConversionCliTest scenario = new CacheConversionCliTest();
            scenario.tempDir = Files.createTempDirectory(tempDir, "case-");
            scenario.convertsUsingActualCliPathsAndRerunsWithoutDuplicates(location);
        }
    }

    private void convertsUsingActualCliPathsAndRerunsWithoutDuplicates(String location) throws Exception {
        Path cache = tempDir.resolve(location.equals("environment") || location.equals("relative")
            ? "custom-cache" : "cache");
        String env = location.equals("environment") ? cache.toString()
            : location.equals("relative") ? "custom-cache"
            : location.equals("empty-environment") ? "" : location.equals("blank-environment") ? " " : null;
        Path destination = location.equals("environment") || location.equals("relative")
            ? cache : tempDir.resolve(".imagetool");
        Path original = source(cache, validEntry());
        byte[] originalBytes = Files.readAllBytes(original);
        String output = cli(env, 0, "cache", "convert");
        assertTrue(output.contains("imported=1, unchanged=0, ignored=0, failed=0"), output);
        assertTrue(output.contains("installers.yaml"), output);
        assertTrue(output.contains("patches.yaml"), output);
        assertTrue(output.contains("platform compatibility is not verified"), output);
        byte[] metadata = Files.readAllBytes(destination.resolve("installers.yaml"));
        output = cli(env, 0, "cache", "convert");
        assertTrue(output.contains("imported=0, unchanged=1, ignored=0, failed=0"), output);
        assertArrayEquals(metadata, Files.readAllBytes(destination.resolve("installers.yaml")));
        assertArrayEquals(originalBytes, Files.readAllBytes(original));
        output = cli(env, 0, "cache", "listInstallers");
        assertTrue(output.contains("12.2.1.4.0"), output);
        assertTrue(output.contains("linux/amd64"), output);
    }

    @Test
    void missingSourceFailsWithoutCreatingDestination() throws Exception {
        String output = cli(null, 1, "cache", "convert");
        assertTrue(output.contains(tempDir.resolve("cache/.metadata").toString()), output);
        assertTrue(output.contains("No entries converted"), output);
        assertFalse(Files.exists(tempDir.resolve(".imagetool")));
    }

    @Test
    void emptySourceSucceedsWithZeroCounts() throws Exception {
        source(tempDir.resolve("cache"), new Properties());
        String output = cli(null, 0, "cache", "convert");
        assertTrue(output.contains("imported=0, unchanged=0, ignored=0, failed=0"), output);
    }

    @Test
    void mixedInputReportsEntryAndPartialProgressThenAllowsRetry() throws Exception {
        for (String kind : Arrays.asList("missing", "directory", "invalid-key", "invalid-path")) {
            CacheConversionCliTest scenario = new CacheConversionCliTest();
            scenario.tempDir = Files.createTempDirectory(tempDir, "case-");
            scenario.mixedInputReportsEntryAndPartialProgressThenAllowsRetry(kind);
        }
    }

    private void mixedInputReportsEntryAndPartialProgressThenAllowsRetry(String kind) throws Exception {
        Path cache = tempDir.resolve("cache");
        Properties entries = validEntry();
        String key = kind.equals("invalid-key") ? "unsupported_1" : "jdk_8u401_arm64";
        String path = kind.equals("directory") ? tempDir.toString()
            : kind.equals("invalid-path") ? "bad\u0000path" : tempDir.resolve("missing.jar").toString();
        entries.setProperty(key, path);
        entries.setProperty("cache.dir", cache.toString());
        source(cache, entries);
        String output = cli(null, 1, "cache", "convert");
        assertTrue(output.contains(key), output);
        assertTrue(output.contains(path), output);
        assertTrue(output.contains("imported=1, unchanged=0, ignored=1, failed=1"), output);
        assertTrue(output.contains("conversion incomplete"), output);
        assertTrue(output.contains("retry"), output);
        entries.remove(key);
        source(cache, entries);
        output = cli(null, 0, "cache", "convert");
        assertTrue(output.contains("imported=0, unchanged=1, ignored=1, failed=0"), output);
    }

    @Test
    void malformedPropertiesFailWithSourceAndCauseAndPreserveExistingMetadata() throws Exception {
        Path cache = tempDir.resolve("custom-cache");
        Path original = source(cache, validEntry());
        cli(cache.toString(), 0, "cache", "convert");
        byte[] metadata = Files.readAllBytes(cache.resolve("installers.yaml"));
        writeText(original, "jdk_8u401=\\uZZZZ\n");
        String output = cli(cache.toString(), 1, "cache", "convert");
        assertTrue(output.contains(original.toString()), output);
        assertTrue(output.contains("Malformed"), output);
        assertArrayEquals(metadata, Files.readAllBytes(cache.resolve("installers.yaml")));
    }

    @Test
    void respectsCustomMetadataLocationsAndPreservesSettings() throws Exception {
        Path cache = tempDir.resolve("custom-cache");
        source(cache, validEntry());
        Path installers = tempDir.resolve("metadata elsewhere/installers.yaml");
        Path settings = cache.resolve("settings.yaml");
        new SettingsFile(settings).save(Collections.singletonMap("installerSettingsFile", installers.toString()));
        byte[] original = Files.readAllBytes(settings);
        String output = cli(cache.toString(), 0, "cache", "convert");
        assertTrue(output.contains(installers.toString()), output);
        assertArrayEquals(original, Files.readAllBytes(settings));
        assertTrue(Files.exists(installers));
        assertFalse(Files.exists(cache.resolve("installers.yaml")));
    }

    @Test
    void conflictingDestinationFailsAndKeepsOriginalEntry() throws Exception {
        Path cache = tempDir.resolve("custom-cache");
        Properties entries = validEntry();
        source(cache, entries);
        cli(cache.toString(), 0, "cache", "convert");
        Path replacement = writeText(tempDir.resolve("replacement.jar"), "different");
        entries.setProperty("wls_12.2.1.4.0_amd64", replacement.toString());
        source(cache, entries);
        byte[] metadata = Files.readAllBytes(cache.resolve("installers.yaml"));
        String output = cli(cache.toString(), 1, "cache", "convert");
        assertTrue(output.contains("Conflicting v2 entry"), output);
        assertTrue(output.contains(replacement.toString()), output);
        assertTrue(output.contains("installer = café.jar"), output);
        assertArrayEquals(metadata, Files.readAllBytes(cache.resolve("installers.yaml")));
    }

    @Test
    void destinationFailuresIncludePathOrCauseWithoutFalseSuccess() throws Exception {
        for (String kind : Arrays.asList("bad-settings", "bad-installers", "blocked-destination")) {
            CacheConversionCliTest scenario = new CacheConversionCliTest();
            scenario.tempDir = Files.createTempDirectory(tempDir, "case-");
            scenario.destinationFailuresIncludePathOrCauseWithoutFalseSuccess(kind);
        }
    }

    private void destinationFailuresIncludePathOrCauseWithoutFalseSuccess(String kind) throws Exception {
        Path cache = tempDir.resolve("custom-cache");
        source(cache, validEntry());
        if (kind.equals("bad-settings")) {
            writeText(cache.resolve("settings.yaml"), "not a mapping");
        } else if (kind.equals("bad-installers")) {
            writeText(cache.resolve("installers.yaml"), "not a mapping");
        } else {
            Path blocker = writeText(tempDir.resolve("blocked"), "keep me");
            new SettingsFile(cache.resolve("settings.yaml")).save(Collections.singletonMap(
                "installerSettingsFile", blocker.resolve("installers.yaml").toString()));
        }
        String output = cli(cache.toString(), 1, "cache", "convert");
        assertTrue(output.contains(kind.equals("bad-settings") ? "settings.yaml" : "installers.yaml"), output);
        assertTrue(output.contains("failed"), output);
        if (kind.equals("blocked-destination")) {
            assertEquals("keep me", readText(tempDir.resolve("blocked")));
        }
    }

    @Test
    void unreadableSourceReturnsFailureWithCause() throws Exception {
        permissionFailure("source");
    }

    @Test
    void unreadableArtifactReturnsFailureWithoutSavingEmptyDigest() throws Exception {
        permissionFailure("artifact");
    }

    @Test
    void unwritableDestinationReportsEntryAndPreservesMetadata() throws Exception {
        permissionFailure("destination");
    }

    private void permissionFailure(String kind) throws Exception {
        assumeTrue(Files.getFileStore(tempDir).supportsFileAttributeView("posix"));
        Path cache = tempDir.resolve("custom-cache");
        Properties entries = validEntry();
        Path source = source(cache, entries);
        cli(cache.toString(), 0, "cache", "convert");
        byte[] existing = Files.readAllBytes(cache.resolve("installers.yaml"));
        Path artifact = Paths.get(entries.getProperty("wls_12.2.1.4.0_amd64"));
        entries.setProperty("jdk_8u401_arm64", artifact.toString());
        source(cache, entries);
        Path blocked = kind.equals("source") ? source : kind.equals("artifact") ? artifact : cache;
        Set<PosixFilePermission> original = Files.getPosixFilePermissions(blocked);
        try {
            Files.setPosixFilePermissions(blocked, kind.equals("destination")
                ? java.nio.file.attribute.PosixFilePermissions.fromString("r-x------") : Collections.emptySet());
            assumeTrue(kind.equals("destination") ? !Files.isWritable(blocked) : !Files.isReadable(blocked),
                "This user bypasses filesystem permissions");
            String output = cli(cache.toString(), 1, "cache", "convert");
            assertTrue(output.contains(blocked.toString()), output);
            if (!kind.equals("source")) {
                assertTrue(output.contains("jdk_8u401_arm64"), output);
                assertTrue(output.contains("conversion incomplete"), output);
            }
        } finally {
            Files.setPosixFilePermissions(blocked, original);
        }
        assertArrayEquals(existing, Files.readAllBytes(cache.resolve("installers.yaml")));
    }
}
