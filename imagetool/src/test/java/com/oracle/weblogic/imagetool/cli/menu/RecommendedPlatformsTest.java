// Copyright (c) 2026, Oracle and/or its affiliates.
// Licensed under the Universal Permissive License v 1.0 as shown at https://oss.oracle.com/licenses/upl.

package com.oracle.weblogic.imagetool.cli.menu;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;

import com.oracle.weblogic.imagetool.aru.AruPatch;
import com.oracle.weblogic.imagetool.aru.AruUtil;
import com.oracle.weblogic.imagetool.aru.MockAruUtil;
import com.oracle.weblogic.imagetool.installer.FmwInstallerType;
import com.oracle.weblogic.imagetool.util.Architecture;
import com.oracle.weblogic.imagetool.util.TestSetup;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import picocli.CommandLine;

import static org.junit.jupiter.api.Assertions.assertEquals;

@Tag("unit")
class RecommendedPlatformsTest {
    @TempDir
    Path tempDir;
    private final PlatformAru aru = new PlatformAru();

    @BeforeEach
    void setup() throws Exception {
        TestSetup.setup(tempDir);
        MockAruUtil.insertMockAruInstance(aru);
    }

    @AfterEach
    void cleanup() throws Exception {
        MockAruUtil.removeMockAruInstance();
    }

    private CreateImage command(String option) throws Exception {
        CreateImage command = new CreateImage();
        new CommandLine(command).parseArgs(option, "--tag", "test:1", "--user", "test", "--password", "test",
            "--platform", "linux/amd64,linux/arm64", "--push");
        command.initializeOptions();
        return command;
    }

    @Test
    void combinesRecommendationsForBothPlatforms() throws Exception {
        assertEquals(Arrays.asList("amd64", "arm64"), command("--recommendedPatches")
            .getRecommendedPatchList().stream().map(AruPatch::patchId).collect(Collectors.toList()));
        assertEquals(Arrays.asList(Architecture.AMD64, Architecture.ARM64), aru.calls);
    }

    @Test
    void emptyFirstPlatformDoesNotSuppressSecondPlatformOrFutureLookups() throws Exception {
        aru.emptyAmd = true;
        CreateImage command = command("--recommendedPatches");
        assertEquals(1, command.getRecommendedPatchList().size());
        assertEquals(1, command.getRecommendedPatchList().size());
        assertEquals(4, aru.calls.size());
    }

    @Test
    void latestPsuContinuesAfterAnEmptyPlatform() throws Exception {
        aru.emptyAmd = true;
        assertEquals("arm64", command("--latestPSU").getRecommendedPatchList().get(0).patchId());
        assertEquals(Arrays.asList(Architecture.AMD64, Architecture.ARM64), aru.calls);
    }

    private static class PlatformAru extends AruUtil {
        private final List<Architecture> calls = new ArrayList<>();
        private boolean emptyAmd;

        @Override
        public boolean checkCredentials(String user, String password) {
            return true;
        }

        @Override
        public List<AruPatch> getRecommendedPatches(FmwInstallerType type, String version, Architecture architecture,
                                                   String commonName, String user, String password) {
            calls.add(architecture);
            return emptyAmd && architecture == Architecture.AMD64 ? Collections.emptyList()
                : Collections.singletonList(new AruPatch().patchId(architecture.toString()));
        }

        @Override
        public List<AruPatch> getLatestPsu(FmwInstallerType type, String version, Architecture architecture,
                                           String commonName, String user, String password) {
            return getRecommendedPatches(type, version, architecture, commonName, user, password);
        }
    }
}
