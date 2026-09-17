// Copyright (c) 2021, 2026, Oracle and/or its affiliates.
// Licensed under the Universal Permissive License v 1.0 as shown at https://oss.oracle.com/licenses/upl.

package com.oracle.weblogic.imagetool.builder;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("unit")
class BuilderTest {
    private static final String BUILD_CONTEXT = "/some/context";
    private static final String BUILD_ENGINE = "docker";

    private String expected(String options) {
        return String.format("%s buildx build %s %s --progress=plain", BUILD_ENGINE, options, BUILD_CONTEXT);
    }

    @Test
    void testSimpleCommand() {
        BuildCommand cmd = new BuildCommand(BUILD_ENGINE, BUILD_CONTEXT);
        cmd.tag("img:1");
        assertEquals(expected("--tag img:1"), cmd.toString());
    }

    @Test
    void testBuildWithOptions() {
        BuildCommand cmd = new BuildCommand(BUILD_ENGINE, BUILD_CONTEXT)
            .tag("img:2")
            .pull(true)
            .forceRm(true)
            .network("private-net")
            .buildArg("http_proxy", "http://blah/blah");
        assertEquals(
            expected("--tag img:2 --pull --network private-net --build-arg http_proxy=http://blah/blah"),
            cmd.toString());
    }

    @Test
    void testBuildArgsInMap() {
        Map<String,String> argMap = new LinkedHashMap<>();
        argMap.put("something", "else");
        argMap.put("random", "data");

        BuildCommand cmd = new BuildCommand(BUILD_ENGINE, BUILD_CONTEXT)
            .tag("img:2")
            .pull(true)
            .forceRm(true)
            .network("private-net")
            .buildArg(argMap);
        assertEquals(
            expected("--tag img:2 --pull --network private-net "
                + "--build-arg something=else --build-arg random=data"),
            cmd.toString());
    }

    @Test
    void testBuildArgsInMap2() {
        Map<String,String> argMap = null;

        BuildCommand cmd = new BuildCommand(BUILD_ENGINE, BUILD_CONTEXT)
            .tag("img:2")
            .pull(true)
            .forceRm(true)
            .network("private-net")
            .buildArg(argMap);
        assertEquals(
            expected("--tag img:2 --pull --network private-net"),
            cmd.toString());
    }

    @Test
    void testBuildWithProxyPass() {
        BuildCommand cmd = new BuildCommand(BUILD_ENGINE, BUILD_CONTEXT);
        cmd.tag("img:3").buildArg("http_proxy", "http://user:pass@blah/blah", true);
        assertEquals(expected("--tag img:3 --build-arg http_proxy=********"), cmd.toString());
    }

    @Test
    void plainDockerRetainsForceRm() {
        assertEquals("docker build --force-rm /some/context --progress=plain",
            new BuildCommand(BUILD_ENGINE, BUILD_CONTEXT).forceRm(true).useBuildx(false).toString());
    }

    @Test
    void multiplePlatformsSelectBuildxRegardlessOfOptionOrder() {
        BuildCommand cmd = new BuildCommand(BUILD_ENGINE, BUILD_CONTEXT).forceRm(true)
            .platform(Arrays.asList("linux/amd64", "linux/arm64")).useBuildx(false);
        assertTrue(cmd.usesBuildx());
        assertFalse(cmd.getCommand(false).contains("--force-rm"));
    }

    @Test
    void podmanBuildsManifestWithoutDockerOptions() {
        BuildCommand cmd = new BuildCommand("/usr/bin/podman", BUILD_CONTEXT).tag("test:multi")
            .platform(Arrays.asList("linux/amd64", "linux/arm64")).useBuildx(true);
        assertEquals("/usr/bin/podman build --manifest test:multi --platform linux/amd64,linux/arm64 /some/context",
            cmd.toString());
        assertFalse(cmd.usesBuildx());
    }

    @Test
    void podmanSinglePlatformRetainsTag() {
        assertEquals("podman build --tag test:single --platform linux/arm64 /some/context",
            new BuildCommand("podman", BUILD_CONTEXT).tag("test:single")
                .platform(Collections.singletonList("linux/arm64")).toString());
    }

    @Test
    void podmanStagingManifestDoesNotChangeRequestedTag() {
        BuildCommand command = new BuildCommand("podman", BUILD_CONTEXT).tag("test:final")
            .platform(Arrays.asList("linux/amd64", "linux/arm64")).manifest("localhost/test:staging");
        assertEquals("podman build --manifest localhost/test:staging --platform linux/amd64,linux/arm64 /some/context",
            command.toString());
        assertEquals("test:final", command.getTagName());
    }

    @Test
    @EnabledOnOs({OS.LINUX, OS.MAC})
    void manifestFollowupCommandsPreserveBuildLog(@TempDir Path tempDir) throws Exception {
        Path engine = tempDir.resolve("podman");
        Files.write(engine, "#!/bin/sh\nprintf '%s\\n' \"$*\"\n".getBytes(StandardCharsets.UTF_8));
        assertTrue(engine.toFile().setExecutable(true));
        for (boolean directory : Arrays.asList(false, true)) {
            Path log = directory ? Files.createDirectory(tempDir.resolve("logs")) : tempDir.resolve("build.log");
            Path logFile = directory ? log.resolve("dockerbuild.log") : log;
            Files.writeString(logFile, "old build output\n");
            new BuildCommand(engine.toString(), BUILD_CONTEXT).tag("test:single").run(log);
            PodmanManifestCommand.tag(engine.toString(), "localhost/test:staging", "test:final").run(log);
            PodmanManifestCommand.removeStagingTag(engine.toString(), "localhost/test:staging").run(log);
            new PushCommand(engine.toString()).manifest(true).tag("test:final").run(log);
            assertEquals(Arrays.asList("build --tag test:single /some/context",
                "tag localhost/test:staging test:final", "manifest rm localhost/test:staging",
                "manifest push --all test:final"), Files.readAllLines(logFile));
        }
    }

    @Test
    void podmanVersionBaselineChecksClientAndServer() {
        assertTrue(BuildCommand.supportedPodmanVersions("5.0.0"));
        assertTrue(BuildCommand.supportedPodmanVersions("5.6.2 5.4.0"));
        assertFalse(BuildCommand.supportedPodmanVersions("5.6.2 4.9.0"));
        assertFalse(BuildCommand.supportedPodmanVersions("4.9.0 5.6.2"));
        assertFalse(BuildCommand.supportedPodmanVersions("5.0.0-rc1"));
        assertFalse(BuildCommand.supportedPodmanVersions(null));
        assertFalse(BuildCommand.supportedPodmanVersions("error"));
    }

    @Test
    @EnabledOnOs({OS.LINUX, OS.MAC})
    void oldPodmanServerStopsBeforeBuild(@TempDir Path tempDir) throws Exception {
        Path engine = tempDir.resolve("podman");
        Files.write(engine, ("#!/bin/sh\nif [ \"$1\" = version ]; then\n"
            + "  echo '5.6.0 4.9.0'\nelse\n  touch '" + tempDir.resolve("built") + "'\nfi\n")
            .getBytes(StandardCharsets.UTF_8));
        assertTrue(engine.toFile().setExecutable(true));
        BuildCommand command = new BuildCommand(engine.toString(), BUILD_CONTEXT)
            .platform(Arrays.asList("linux/amd64", "linux/arm64"));
        IOException error = assertThrows(IOException.class, () -> command.run(null));
        assertTrue(error.getMessage().contains("5.0+"));
        assertFalse(Files.exists(tempDir.resolve("built")));
    }

    @Test
    @EnabledOnOs({OS.LINUX, OS.MAC})
    void supportedPodmanRunsBuild(@TempDir Path tempDir) throws Exception {
        Path engine = tempDir.resolve("podman");
        Files.write(engine, ("#!/bin/sh\nif [ \"$1\" = version ]; then\n"
            + "  echo '5.6.0 5.4.0'\nelse\n  touch '" + tempDir.resolve("built") + "'\nfi\n")
            .getBytes(StandardCharsets.UTF_8));
        assertTrue(engine.toFile().setExecutable(true));
        new BuildCommand(engine.toString(), BUILD_CONTEXT)
            .platform(Arrays.asList("linux/amd64", "linux/arm64")).run(null);
        assertTrue(Files.exists(tempDir.resolve("built")));
    }
}
