// Copyright (c) 2026, Oracle and/or its affiliates.
// Licensed under the Universal Permissive License v 1.0 as shown at https://oss.oracle.com/licenses/upl.

package com.oracle.weblogic.imagetool.util;

import java.io.File;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import com.github.mustachejava.DefaultMustacheFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("unit")
class GeneratedShellTest {
    @TempDir
    Path tempDir;
    private final Map<String, Object> options = new HashMap<>();
    private Path calls;
    private Path bin;

    @BeforeEach
    void setup() throws Exception {
        calls = tempDir.resolve("calls");
        bin = Files.createDirectories(tempDir.resolve("bin"));
        Files.createDirectories(tempDir.resolve("oracle/OPatch"));
        Files.createDirectories(tempDir.resolve("stage/wls/linux/amd64"));
        Files.createFile(tempDir.resolve("stage/wls/linux/amd64/install.jar"));
        options.put("oracle_home", tempDir.resolve("oracle").toString());
        options.put("java_home", tempDir.toString());
        options.put("tempDir", tempDir.resolve("stage").toString());
        options.put("inv_loc", tempDir.toString());
    }

    private void executable(Path path, String body) throws Exception {
        Files.write(path, ("#!/bin/sh\n" + body + "\n").getBytes(StandardCharsets.UTF_8));
        assertTrue(path.toFile().setExecutable(true));
    }

    private List<String> commands(String template) throws Exception {
        StringWriter rendered = new StringWriter();
        new DefaultMustacheFactory(new File("src/main/resources/docker-files"))
            .compile(template).execute(rendered, options).flush();
        // Docker ignores blank lines within continued instructions.
        return Arrays.stream(rendered.toString().replaceAll("(?m)^[\\t ]*\\r?\\n", "")
            .replace("\\\n", "").split("\n"))
            .map(String::trim).filter(line -> line.startsWith("RUN "))
            .map(line -> line.substring(4)).collect(Collectors.toList());
    }

    private int shell(String command, boolean syntaxOnly) throws Exception {
        ProcessBuilder builder = new ProcessBuilder("/bin/sh", syntaxOnly ? "-n" : "-c", command);
        // -n requires script input; -c makes the argument a command in both modes.
        if (syntaxOnly) {
            builder.command("/bin/sh", "-n", "-c", command);
        }
        builder.environment().put("TARGETPLATFORM", "linux/amd64");
        builder.environment().put("PATH", bin + File.pathSeparator + System.getenv("PATH"));
        builder.redirectErrorStream(true).redirectOutput(tempDir.resolve("shell.log").toFile());
        Process process = builder.start();
        if (!process.waitFor(10, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            throw new AssertionError("Generated shell did not terminate");
        }
        if (syntaxOnly && process.exitValue() != 0) {
            throw new AssertionError(command + "\n" + Files.readAllLines(tempDir.resolve("shell.log")));
        }
        return process.exitValue();
    }

    private String middleware(boolean zip, boolean binary) throws Exception {
        Map<String, Object> pkg = new HashMap<>();
        pkg.put("type", "wls");
        pkg.put("installerFilename", "install.jar");
        pkg.put("jarName", "install.jar");
        pkg.put("isZip", zip);
        pkg.put("isBin", binary);
        pkg.put("responseFile", Collections.singletonMap("name", "wls.rsp"));
        options.put("installPackagesForAMD", Arrays.asList(pkg, pkg));
        return commands("install-middleware.mustache").stream()
            .filter(command -> command.startsWith("case ")).findFirst().get();
    }

    @Test
    void jarInstallerFailureStopsCompositeAndFailsBuild() throws Exception {
        executable(bin.resolve("java"), "echo java >> '" + calls + "'; exit 7");
        String command = middleware(false, false);
        assertEquals(0, shell(command, true));
        assertEquals(7, shell(command, false));
        assertEquals(Collections.singletonList("java"), Files.readAllLines(calls));
    }

    @Test
    void unzipFailureDoesNotRunInstaller() throws Exception {
        executable(bin.resolve("unzip"), "exit 8");
        executable(bin.resolve("java"), "echo java >> '" + calls + "'; exit 0");
        assertEquals(8, shell(middleware(true, false), false));
        assertFalse(Files.exists(calls));
    }

    @Test
    void binaryInstallerFailureIsPreserved() throws Exception {
        executable(tempDir.resolve("stage/wls/linux/amd64/install.jar"), "exit 6");
        String command = middleware(false, true);
        assertEquals(0, shell(command, true));
        assertEquals(6, shell(command, false));
    }

    @Test
    void strictPatchesUseCorrectPathsAndSkipOtherArchitectures() throws Exception {
        options.put("isPatchingEnabled", true);
        options.put("strictPatchOrdering", true);
        Map<String, String> amd = new HashMap<>();
        amd.put("filename", "amd.zip");
        amd.put("platform", "linux/amd64");
        Map<String, String> arm = new HashMap<>();
        arm.put("filename", "arm.zip");
        arm.put("platform", "linux/arm64");
        Map<String, String> generic = new HashMap<>();
        generic.put("filename", "generic.zip");
        generic.put("platform", "Generic");
        options.put("orderedPatches", Arrays.asList(amd, arm, generic));
        executable(tempDir.resolve("oracle/OPatch/opatch"), "echo \"$*\" >> '" + calls + "'; exit 0");
        for (String command : commands("fmw-patching.mustache")) {
            assertEquals(0, shell(command, true));
            assertEquals(0, shell(command, false));
        }
        List<String> invocations = Files.readAllLines(calls);
        assertEquals(3, invocations.size());
        assertTrue(invocations.get(0).endsWith("/patches/linux/amd64/amd.zip"));
        assertTrue(invocations.get(1).endsWith("/patches/linux/amd64/generic.zip"));
        assertTrue(invocations.get(2).startsWith("util cleanup"));
        executable(tempDir.resolve("oracle/OPatch/opatch"), "exit 9");
        assertEquals(9, shell(commands("fmw-patching.mustache").get(0), false));
    }

    @Test
    void napplyFailureSurvivesMissingLogsAndDoesNotRunCleanup() throws Exception {
        options.put("isPatchingEnabled", true);
        Path patches = Files.createDirectories(tempDir.resolve("stage/patches/linux/amd64"));
        Files.createFile(patches.resolve("test.zip"));
        executable(tempDir.resolve("oracle/OPatch/opatch"), "echo \"$1\" >> '" + calls + "'; exit 5");
        String command = commands("fmw-patching.mustache").get(0);
        assertEquals(0, shell(command, true));
        assertEquals(5, shell(command, false));
        assertEquals(Collections.singletonList("napply"), Files.readAllLines(calls));
    }
}
