// Copyright (c) 2026, Oracle and/or its affiliates.
// Licensed under the Universal Permissive License v 1.0 as shown at https://oss.oracle.com/licenses/upl.

package com.oracle.weblogic.imagetool.settings;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.concurrent.TimeUnit;

import com.oracle.weblogic.imagetool.cli.config.SetCommand;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import picocli.CommandLine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("unit")
class ConfigLocationTest {
    @Test
    void configAndCacheShareEnvironmentOverrideAndPreserveExistingMetadata(@TempDir Path tempDir) throws Exception {
        Path cache = Files.createDirectories(tempDir.resolve("custom-cache"));
        Path installers = cache.resolve("installers.yaml");
        Files.write(installers, "# existing installers\n".getBytes(StandardCharsets.UTF_8));
        Path output = tempDir.resolve("probe.log");
        ProcessBuilder builder = new ProcessBuilder(Paths.get(System.getProperty("java.home"), "bin", "java")
            .toString(), "-Duser.home=" + tempDir, "-cp",
            System.getProperty("surefire.test.class.path", System.getProperty("java.class.path")),
            Probe.class.getName());
        builder.environment().put("WLSIMG_CACHEDIR", cache.toString());
        builder.redirectErrorStream(true).redirectOutput(output.toFile());
        Process process = builder.start();
        if (!process.waitFor(20, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            throw new AssertionError("Configuration probe did not terminate");
        }
        assertEquals(0, process.exitValue(), Files.readAllLines(output).toString());
        assertTrue(Files.exists(cache.resolve("settings.yaml")));
        assertTrue(Files.exists(cache.resolve("patches.yaml")));
        assertFalse(Files.exists(cache.resolve("installer.yaml")));
        assertFalse(Files.exists(tempDir.resolve(".imagetool")));
        assertEquals("# existing installers\n", new String(Files.readAllBytes(installers), StandardCharsets.UTF_8));
        assertEquals("podman", new SettingsFile(cache.resolve("settings.yaml")).load().get("containerEngine"));
    }

    public static class Probe {
        /**
         * Exercise the singleton and CLI in a fresh process with a real environment override.
         * @param args unused
         */
        public static void main(String[] args) throws Exception {
            ConfigManager config = ConfigManager.getInstance();
            if (config != ConfigManager.getInstance()) {
                throw new AssertionError("Config manager was not retained");
            }
            SetCommand command = new SetCommand();
            new CommandLine(command).parseArgs("--name", "containerEngine", "podman");
            if (command.call().getStatus() != 0
                || !"podman".equals(new UserSettingsFile().getContainerEngine())) {
                throw new AssertionError("Config command did not persist the engine");
            }
        }
    }
}
