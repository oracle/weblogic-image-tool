// Copyright (c) 2026, Oracle and/or its affiliates.
// Licensed under the Universal Permissive License v 1.0 as shown at https://oss.oracle.com/licenses/upl.

package com.oracle.weblogic.imagetool.aru;

import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import com.oracle.weblogic.imagetool.installer.FmwInstallerType;
import com.oracle.weblogic.imagetool.util.Architecture;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("unit")
class OwsmRecommendationsTest {
    @Test
    void skipOwsmQueriesForReleasesWithoutOwsm() throws Exception {
        for (String version : new String[] {"14.1.1.0.0", "15.1.1.0.0"}) {
            RecordingAru aru = new RecordingAru();
            aru.getRecommendedPatches(FmwInstallerType.WLS, version, Architecture.AMD64, null, "user", "password");
            assertTrue(aru.products.contains(AruProduct.WLS));
            assertFalse(aru.products.contains(AruProduct.OWSM));
            aru.products.clear();
            aru.getLatestPsu(FmwInstallerType.WLS, version, Architecture.AMD64, null, "user", "password");
            assertTrue(aru.products.contains(AruProduct.WLS));
            assertFalse(aru.products.contains(AruProduct.OWSM));
        }
    }

    @Test
    void includeOwsmForSupportedWlsReleases() throws Exception {
        RecordingAru aru = new RecordingAru();
        aru.getRecommendedPatches(FmwInstallerType.WLS, "12.2.1.4.0", Architecture.AMD64, null, "user", "password");
        assertTrue(aru.products.contains(AruProduct.OWSM));
        aru.products.clear();
        aru.getLatestPsu(FmwInstallerType.WLS, "12.2.1.4.0", Architecture.AMD64, null, "user", "password");
        assertTrue(aru.products.contains(AruProduct.OWSM));
    }

    private static class RecordingAru extends AruUtil {
        private final Set<AruProduct> products = EnumSet.noneOf(AruProduct.class);

        @Override
        List<AruPatch> getLatestPsu(AruProduct product, String version, Architecture architecture,
                                   String userId, String password) {
            products.add(product);
            return Collections.emptyList();
        }

        @Override
        List<AruPatch> getRecommendedPatches(FmwInstallerType type, AruProduct product, String version,
                                            Architecture architecture, String userId, String password) {
            products.add(product);
            return Collections.emptyList();
        }
    }
}
