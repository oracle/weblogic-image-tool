// Copyright (c) 2026, Oracle and/or its affiliates.
// Licensed under the Universal Permissive License v 1.0 as shown at https://oss.oracle.com/licenses/upl.

package com.oracle.weblogic.imagetool.aru;

import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import com.oracle.weblogic.imagetool.ResourceUtils;
import com.oracle.weblogic.imagetool.installer.FmwInstallerType;
import com.oracle.weblogic.imagetool.installer.InstallerMetaData;
import com.oracle.weblogic.imagetool.installer.InstallerType;
import com.oracle.weblogic.imagetool.settings.ConfigManager;
import com.oracle.weblogic.imagetool.util.Architecture;
import com.oracle.weblogic.imagetool.util.TestSetup;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("unit")
class ComponentMappingTest {
    @TempDir
    Path tempDir;

    @BeforeEach
    void setup() throws Exception {
        TestSetup.setup(tempDir);
    }

    @Test
    void umsMappingAppliesToBothPatchModesAndPlatforms() throws Exception {
        for (Architecture platform : Arrays.asList(Architecture.AMD64, Architecture.ARM64)) {
            for (FmwInstallerType type : FmwInstallerType.values()) {
                for (boolean latestPsu : Arrays.asList(false, true)) {
                    CapturingAruUtil aru = query(type, "12.2.1.4.0", platform, latestPsu);
                    assertEquals(type.products(), aru.versions.keySet(), type.toString());
                    for (AruProduct product : type.products()) {
                        assertEquals(product == AruProduct.UMS ? "12.2.1.3.0" : "12.2.1.4.0",
                            aru.versions.get(product), type + ": " + product);
                        assertEquals(platform, aru.platforms.get(product));
                    }
                }
            }
        }
    }

    @Test
    void otherVersionsKeepTheirOriginalComponentVersion() throws Exception {
        for (String version : Arrays.asList("12.2.1.3.0", "14.1.2.0.0")) {
            for (boolean latestPsu : Arrays.asList(false, true)) {
                CapturingAruUtil aru = query(FmwInstallerType.FMW, version, Architecture.AMD64, latestPsu);
                assertEquals(FmwInstallerType.FMW.products(), aru.versions.keySet());
                assertTrue(aru.versions.values().stream().allMatch(version::equals));
            }
        }
    }

    @Test
    void existingOwsmVersionExclusionsArePreserved() throws Exception {
        for (String version : Arrays.asList("14.1.1.0.0", "15.1.1.0.0")) {
            for (boolean latestPsu : Arrays.asList(false, true)) {
                CapturingAruUtil aru = query(FmwInstallerType.WLS, version, Architecture.ARM64, latestPsu);
                assertFalse(aru.versions.containsKey(AruProduct.OWSM));
                assertEquals(version, aru.versions.get(AruProduct.WLS));
            }
        }
    }

    @Test
    void existingIdmBaseFmwOverrideIsPreserved() throws Exception {
        String installer = ResourceUtils.resourcePath("/dummyInstallers/test-installer.zip").toString();
        ConfigManager config = ConfigManager.getInstance();
        config.addInstaller(InstallerType.FMW, "12.2.1.4.0",
            new InstallerMetaData("linux/amd64", installer, "12.2.1.4.0", null));
        config.addInstaller(InstallerType.IDM, "idm-stack",
            new InstallerMetaData("linux/amd64", installer, "14.1.2.0.0", "12.2.1.4.0"));
        for (boolean latestPsu : Arrays.asList(false, true)) {
            CapturingAruUtil aru = new CapturingAruUtil();
            if (latestPsu) {
                aru.getLatestPsu(FmwInstallerType.IDM, "14.1.2.0.0", Architecture.AMD64, "idm-stack", null, null);
            } else {
                aru.getRecommendedPatches(FmwInstallerType.IDM, "14.1.2.0.0",
                    Architecture.AMD64, "idm-stack", null, null);
            }
            assertEquals("12.2.1.4.0", aru.versions.get(AruProduct.FMW));
            for (AruProduct product : Arrays.asList(AruProduct.IDM, AruProduct.IMS,
                AruProduct.OAM, AruProduct.OAM_WG)) {
                assertEquals("14.1.2.0.0", aru.versions.get(product));
            }
        }
    }

    @Test
    void returnedPatchesKeepTheirComponentVersion() throws Exception {
        for (boolean latestPsu : Arrays.asList(false, true)) {
            CapturingAruUtil aru = new CapturingAruUtil();
            List<AruPatch> patches = latestPsu
                ? aru.getLatestPsu(FmwInstallerType.FMW, "12.2.1.4.0", Architecture.AMD64, "12.2.1.4.0", null, null)
                : aru.getRecommendedPatches(FmwInstallerType.FMW, "12.2.1.4.0",
                    Architecture.AMD64, "12.2.1.4.0", null, null);
            AruPatch ums = patches.stream().filter(patch -> "UMS".equals(patch.patchId())).findFirst().orElseThrow();
            assertEquals("12.2.1.3.0", ums.version());
            assertEquals(FmwInstallerType.FMW.products().size(), patches.size());
        }
    }

    private CapturingAruUtil query(FmwInstallerType type, String version, Architecture platform, boolean latestPsu)
            throws AruException {
        CapturingAruUtil aru = new CapturingAruUtil();
        if (latestPsu) {
            aru.getLatestPsu(type, version, platform, version, null, null);
        } else {
            aru.getRecommendedPatches(type, version, platform, version, null, null);
        }
        return aru;
    }

    private static class CapturingAruUtil extends AruUtil {
        private final Map<AruProduct, String> versions = new EnumMap<>(AruProduct.class);
        private final Map<AruProduct, Architecture> platforms = new EnumMap<>(AruProduct.class);

        @Override
        List<AruPatch> getRecommendedPatches(FmwInstallerType type, AruProduct product, String version,
                                            Architecture platform, String user, String password) {
            return capture(product, version, platform);
        }

        @Override
        List<AruPatch> getLatestPsu(AruProduct product, String version, Architecture platform,
                                   String user, String password) {
            return capture(product, version, platform);
        }

        private List<AruPatch> capture(AruProduct product, String version, Architecture platform) {
            versions.put(product, version);
            platforms.put(product, platform);
            return Collections.singletonList(new AruPatch().patchId(product.name()).version(version)
                .description("Test component patch"));
        }
    }
}
