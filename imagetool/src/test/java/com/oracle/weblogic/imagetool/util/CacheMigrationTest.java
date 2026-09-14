// Copyright (c) 2026, Oracle and/or its affiliates.
// Licensed under the Universal Permissive License v 1.0 as shown at https://oss.oracle.com/licenses/upl.

package com.oracle.weblogic.imagetool.util;

import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Properties;

import com.oracle.weblogic.imagetool.installer.FmwInstallerType;
import com.oracle.weblogic.imagetool.installer.InstallerMetaData;
import com.oracle.weblogic.imagetool.installer.InstallerType;
import com.oracle.weblogic.imagetool.installer.MiddlewareInstall;
import com.oracle.weblogic.imagetool.settings.ConfigManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("unit")
class CacheMigrationTest {
    private static final String VERSION = "12.2.1.4.0";
    private static final List<InstallerType> STACK = Arrays.asList(
        InstallerType.FMW, InstallerType.SOA, InstallerType.OSB, InstallerType.B2B);
    @TempDir
    Path tempDir;
    private ConfigManager config;
    private final Properties legacy = new Properties();

    @BeforeEach
    void setup() throws Exception {
        TestSetup.setup(tempDir);
        config = ConfigManager.getInstance();
    }

    private Path artifact(String key) throws Exception {
        Path file = tempDir.resolve(key.replace('/', '-') + ".jar");
        Files.write(file, Arrays.asList(key));
        Files.setLastModifiedTime(file, FileTime.from(Instant.parse("2020-06-15T12:00:00Z")));
        legacy.setProperty(key, file.toString());
        return file;
    }

    private Path source() throws Exception {
        Path file = tempDir.resolve(".metadata");
        try (OutputStream output = Files.newOutputStream(file)) {
            legacy.store(output, "v1 FileCacheStore format");
        }
        return file;
    }

    @Test
    void migratesBothPlatformsAndPreparesDependenciesWithoutChangingArtifacts() throws Exception {
        for (Architecture arch : Arrays.asList(Architecture.AMD64, Architecture.ARM64)) {
            // B2B sorts before its base in the legacy file; migration must not require dependency order.
            for (InstallerType type : STACK) {
                artifact(type + "_" + VERSION + "_" + arch);
            }
            artifact("jdk_8u401_b10_" + arch);
            artifact("12345678_" + VERSION + "_" + arch);
        }
        Path source = source();
        byte[] original = Files.readAllBytes(source);
        assertEquals(12, CacheConverterUtil.convert(source.toString()).getImported());
        config = ConfigManager.getInstance(tempDir.resolve("settings.yaml"));
        for (Architecture arch : Arrays.asList(Architecture.AMD64, Architecture.ARM64)) {
            Map<InstallerType, InstallerMetaData> selected = MiddlewareInstall.resolveInstallers(
                FmwInstallerType.SOA_OSB_B2B, VERSION, arch, null);
            assertEquals(STACK, Arrays.asList(selected.keySet().toArray()));
            for (InstallerType type : STACK) {
                InstallerMetaData entry = selected.get(type);
                String key = type + "_" + VERSION + "_" + arch;
                assertEquals(legacy.getProperty(key), entry.getLocation());
                assertEquals(Utils.standardPlatform(arch.toString()), entry.getArchitecture());
                assertEquals(Utils.getSha256Hash(entry.getLocation()), entry.getDigest());
                assertEquals(Instant.parse("2020-06-15T12:00:00Z").atZone(ZoneId.systemDefault())
                    .toLocalDate().toString(), entry.getDateAdded());
                if (type != InstallerType.FMW) {
                    assertEquals(VERSION, entry.getBaseFMWVersion());
                }
                assertEquals(Arrays.asList(key), Files.readAllLines(java.nio.file.Paths.get(entry.getLocation())));
            }
            assertEquals(legacy.getProperty("jdk_8u401_b10_" + arch),
                config.getInstallerForPlatform(InstallerType.JDK, arch, "8u401_b10").getLocation());
            assertEquals(legacy.getProperty("12345678_" + VERSION + "_" + arch),
                config.getPatchForPlatform(Utils.standardPlatform(arch.toString()), "12345678", VERSION)
                    .getLocation());
        }
        MiddlewareInstall build = new MiddlewareInstall(FmwInstallerType.SOA_OSB_B2B, VERSION, null,
            Arrays.asList("linux/amd64", "linux/arm64"), "docker", null);
        Path context = tempDir.resolve("build");
        build.copyFiles(context.toString());
        assertEquals(8, build.getInstallers().size());
        for (Architecture arch : Arrays.asList(Architecture.AMD64, Architecture.ARM64)) {
            for (InstallerType type : STACK) {
                String key = type + "_" + VERSION + "_" + arch;
                assertEquals(Arrays.asList(key), Files.readAllLines(context.resolve("fmw/linux/" + arch)
                    .resolve(key + ".jar")));
            }
        }
        byte[] installers = Files.readAllBytes(tempDir.resolve("installers.yaml"));
        byte[] patches = Files.readAllBytes(tempDir.resolve("patches.yaml"));
        CacheConverterUtil.ConversionResult repeated = CacheConverterUtil.convert(source.toString());
        assertEquals(0, repeated.getImported());
        assertEquals(12, repeated.getUnchanged());
        assertEquals(0, repeated.getFailed());
        assertArrayEquals(installers, Files.readAllBytes(tempDir.resolve("installers.yaml")));
        assertArrayEquals(patches, Files.readAllBytes(tempDir.resolve("patches.yaml")));
        assertArrayEquals(original, Files.readAllBytes(source));
    }

    @Test
    void preservesEveryV1ArchitectureAlias() throws Exception {
        for (String alias : Arrays.asList("amd64", "linux/amd64", "x86_64", "arm64", "linux/arm64", "aarch64")) {
            CacheMigrationTest scenario = new CacheMigrationTest();
            scenario.tempDir = Files.createTempDirectory(tempDir, "case-");
            scenario.setup();
            scenario.preservesEveryV1ArchitectureAlias(alias);
        }
    }

    private void preservesEveryV1ArchitectureAlias(String alias) throws Exception {
        Path jdk = artifact("jdk_8u401_b10_" + alias);
        Path patch = artifact("12345678_122140_" + alias);
        assertEquals(2, CacheConverterUtil.convert(source().toString()).getImported());
        Architecture arch = Architecture.fromString(alias);
        assertEquals(jdk.toString(), config.getInstallerForPlatform(InstallerType.JDK, arch, "8u401_b10")
            .getLocation());
        assertEquals(patch.toString(), config.getPatchForPlatform(Utils.standardPlatform(alias), "12345678", VERSION)
            .getLocation());
    }

    @Test
    void unsuffixedBaseFallsBackForBothPlatformsButExplicitEntriesWin() throws Exception {
        Path generic = artifact("fmw_" + VERSION);
        Path amd = artifact("fmw_" + VERSION + "_amd64");
        artifact("soa_" + VERSION + "_amd64");
        artifact("soa_" + VERSION + "_arm64");
        Path patch = artifact("12345678_" + VERSION);
        Path amdPatch = artifact("12345678_" + VERSION + "_amd64");
        Path wdt = artifact("wdt_4.3.0");
        Path opatch = artifact("28186730_13.9.4.2.10");
        assertEquals(0, CacheConverterUtil.convert(source().toString()).getFailed());
        config = ConfigManager.getInstance(tempDir.resolve("settings.yaml"));
        for (Architecture arch : Arrays.asList(Architecture.AMD64, Architecture.ARM64)) {
            Map<InstallerType, InstallerMetaData> stack = MiddlewareInstall.resolveInstallers(
                FmwInstallerType.SOA, VERSION, arch, null);
            assertEquals((arch == Architecture.AMD64 ? amd : generic).toString(),
                stack.get(InstallerType.FMW).getLocation());
            assertEquals((arch == Architecture.AMD64 ? amdPatch : patch).toString(),
                config.getPatchForPlatform(Utils.standardPlatform(arch.toString()), "12345678", VERSION)
                    .getLocation());
            assertEquals(wdt.toString(), config.getInstallerForPlatform(InstallerType.WDT, arch, "4.3.0")
                .getLocation());
            assertEquals(opatch.toString(), config.getPatchForPlatform(Utils.standardPlatform(arch.toString()),
                "28186730", "13.9.4.2.10").getLocation());
        }
    }

    @Test
    void missingBaseIsDiagnosedAndNeverReplacedByWrongPlatformOrVersion() throws Exception {
        for (String base : Arrays.asList("absent", "other-platform", "other-version")) {
            CacheMigrationTest scenario = new CacheMigrationTest();
            scenario.tempDir = Files.createTempDirectory(tempDir, "case-");
            scenario.setup();
            scenario.missingBaseIsDiagnosedAndNeverReplacedByWrongPlatformOrVersion(base);
        }
    }

    private void missingBaseIsDiagnosedAndNeverReplacedByWrongPlatformOrVersion(String base) throws Exception {
        artifact("soa_" + VERSION + "_arm64");
        if (base.equals("other-platform")) {
            artifact("fmw_" + VERSION + "_amd64");
        } else if (base.equals("other-version")) {
            artifact("fmw_14.1.2.0.0_arm64");
        }
        assertEquals(0, CacheConverterUtil.convert(source().toString()).getFailed());
        IllegalArgumentException failure = assertThrows(IllegalArgumentException.class,
            () -> MiddlewareInstall.resolveInstallers(FmwInstallerType.SOA, VERSION, Architecture.ARM64, null));
        assertTrue(failure.getMessage().contains("fmw"), failure.getMessage());
        assertTrue(failure.getMessage().contains("arm64"), failure.getMessage());
        assertTrue(failure.getMessage().contains(VERSION), failure.getMessage());
        assertNull(config.getInstallerForPlatform(InstallerType.FMW, Architecture.ARM64, VERSION));
    }

    @Test
    void preservesExistingDependencyOverrideAndUnrelatedEntriesWhenMerging() throws Exception {
        Path soa = artifact("soa_" + VERSION + "_amd64");
        Path fmw = artifact("fmw_14.1.2.0.0_amd64");
        config.addInstaller(InstallerType.FMW, "14.1.2.0.0",
            new InstallerMetaData("amd64", fmw.toString(), "14.1.2.0.0", null));
        config.addInstaller(InstallerType.SOA, VERSION,
            new InstallerMetaData("amd64", soa.toString(), VERSION, "14.1.2.0.0"));
        config.addInstaller(InstallerType.WLS, "unrelated",
            new InstallerMetaData("arm64", fmw.toString(), "14.1.2.0.0", null));
        CacheConverterUtil.ConversionResult result = CacheConverterUtil.convert(source().toString());
        assertEquals(2, result.getUnchanged());
        assertEquals(0, result.getFailed());
        assertEquals("14.1.2.0.0", MiddlewareInstall.resolveInstallers(FmwInstallerType.SOA, VERSION,
            Architecture.AMD64, null).get(InstallerType.FMW).getProductVersion());
        assertEquals(1, config.getInstallers().get("WLS").get("unrelated").size());
    }

    @Test
    void conflictingArchitectureAliasesAreReportedWithoutOverwriting() throws Exception {
        Path first = artifact("jdk_8u401_amd64");
        artifact("jdk_8u401_x86_64");
        CacheConverterUtil.ConversionResult result = CacheConverterUtil.convert(source().toString());
        assertEquals(1, result.getImported());
        assertEquals(1, result.getFailed());
        assertEquals(first.toString(), config.getInstallerForPlatform(InstallerType.JDK, Architecture.AMD64, "8u401")
            .getLocation());
        assertEquals(1, config.getInstallers().get("JDK").get("8u401").size());
    }

    @Test
    void repeatedUpperLevelInsertionNormalizesDependencyBeforeDuplicateCheck() throws Exception {
        Path artifact = artifact("b2b_" + VERSION + "_amd64");
        for (int attempt = 0; attempt < 2; attempt++) {
            config.addInstaller(InstallerType.B2B, VERSION,
                new InstallerMetaData("amd64", artifact.toString(), VERSION, null));
        }
        List<InstallerMetaData> entries = config.getInstallers().get("B2B").get(VERSION);
        assertEquals(1, entries.size());
        assertEquals(VERSION, entries.get(0).getBaseFMWVersion());
    }
}
