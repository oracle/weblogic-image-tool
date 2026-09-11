// Copyright (c) 2026, Oracle and/or its affiliates.
// Licensed under the Universal Permissive License v 1.0 as shown at https://oss.oracle.com/licenses/upl.

package com.oracle.weblogic.imagetool.installer;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.Map;

import com.oracle.weblogic.imagetool.ResourceUtils;
import com.oracle.weblogic.imagetool.api.model.CachedFile;
import com.oracle.weblogic.imagetool.settings.ConfigManager;
import com.oracle.weblogic.imagetool.util.Architecture;
import com.oracle.weblogic.imagetool.util.TestSetup;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("unit")
class InstallerSelectionTest {
    @TempDir
    Path tempDir;
    private ConfigManager config;
    private Path installer;

    @BeforeEach
    void setup() throws Exception {
        TestSetup.setup(tempDir);
        config = ConfigManager.getInstance();
        installer = ResourceUtils.resourcePath("/dummyInstallers/test-installer.zip");
    }

    @Test
    void everyCompositeHasAPrimaryInstaller() {
        for (FmwInstallerType type : FmwInstallerType.values()) {
            assertNotNull(type.primaryInstaller());
            assertTrue(type.installerList("12.2.1.4.0").contains(type.primaryInstaller()));
        }
    }

    @Test
    void resolvesCompositeAliasAndDifferentInfrastructureVersion() throws Exception {
        config.addInstaller(InstallerType.FMW, "12.2.1.4.0",
            new InstallerMetaData("linux/amd64", installer.toString(), "12.2.1.4.0", "12.2.1.4.0"));
        config.addInstaller(InstallerType.SOA, "my-stack",
            new InstallerMetaData("linux/amd64", installer.toString(), "14.1.2.0.0", "12.2.1.4.0"));
        config.addInstaller(InstallerType.OSB, "14.1.2.0.0",
            new InstallerMetaData("linux/amd64", installer.toString(), "14.1.2.0.0", "12.2.1.4.0"));
        Map<InstallerType, InstallerMetaData> selected = MiddlewareInstall.resolveInstallers(
            FmwInstallerType.SOA_OSB, "14.1.2.0.0", Architecture.AMD64, "my-stack");
        assertEquals(Arrays.asList(InstallerType.FMW, InstallerType.SOA, InstallerType.OSB),
            Arrays.asList(selected.keySet().toArray()));
        assertEquals("12.2.1.4.0", selected.get(InstallerType.FMW).getProductVersion());
        assertEquals(3, new MiddlewareInstall(FmwInstallerType.SOA_OSB, "14.1.2.0.0", null,
            Collections.singletonList("linux/amd64"), "docker", "my-stack").getInstallers().size());
    }

    @Test
    void preparationCopiesTheNamedInstallerAndCreatesPlatformDirectory() throws Exception {
        config.addInstaller(InstallerType.WLS, "my-wls",
            new InstallerMetaData("linux/amd64", installer.toString(), "12.2.1.4.0", "12.2.1.4.0"));
        MiddlewareInstall selected = new MiddlewareInstall(FmwInstallerType.WLS, "12.2.1.4.0", null,
            Collections.singletonList("linux/amd64"), "docker", "my-wls");
        selected.copyFiles(tempDir.resolve("build").toString());
        assertTrue(Files.exists(tempDir.resolve("build/fmw/linux/amd64/test-installer.zip")));
        assertEquals(installer, selected.getInstallers().get(0).installerPath);
    }

    @Test
    void explicitArchitectureCannotFallBackToHostInstaller() throws Exception {
        Architecture host = Architecture.getLocalArchitecture();
        Architecture target = host == Architecture.AMD64 ? Architecture.ARM64 : Architecture.AMD64;
        config.addInstaller(InstallerType.JDK, "17.0.14",
            new InstallerMetaData(host.toString(), installer.toString(), "17.0.14", null));
        assertThrows(java.io.FileNotFoundException.class,
            () -> new CachedFile(InstallerType.JDK, "17.0.14", target).resolve());
    }
}
