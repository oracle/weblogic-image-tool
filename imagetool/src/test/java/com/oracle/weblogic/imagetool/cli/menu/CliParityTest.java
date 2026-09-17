// Copyright (c) 2026, Oracle and/or its affiliates.
// Licensed under the Universal Permissive License v 1.0 as shown at https://oss.oracle.com/licenses/upl.

package com.oracle.weblogic.imagetool.cli.menu;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import com.oracle.weblogic.imagetool.api.model.CommandResponse;
import com.oracle.weblogic.imagetool.cli.ImageTool;
import com.oracle.weblogic.imagetool.cli.cache.AddInstallerEntry;
import com.oracle.weblogic.imagetool.cli.cache.AddPatchEntry;
import com.oracle.weblogic.imagetool.cli.cache.DeleteInstaller;
import com.oracle.weblogic.imagetool.cli.cache.DeletePatch;
import com.oracle.weblogic.imagetool.cli.cache.ListInstallers;
import com.oracle.weblogic.imagetool.cli.cache.ListPatches;
import com.oracle.weblogic.imagetool.installer.InstallerMetaData;
import com.oracle.weblogic.imagetool.installer.InstallerType;
import com.oracle.weblogic.imagetool.settings.ConfigManager;
import com.oracle.weblogic.imagetool.settings.UserSettingsFile;
import com.oracle.weblogic.imagetool.util.Architecture;
import com.oracle.weblogic.imagetool.util.Constants;
import com.oracle.weblogic.imagetool.util.DockerfileOptions;
import com.oracle.weblogic.imagetool.util.TestSetup;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import picocli.CommandLine;
import uk.org.webcompere.systemstubs.environment.EnvironmentVariables;
import uk.org.webcompere.systemstubs.jupiter.SystemStub;
import uk.org.webcompere.systemstubs.jupiter.SystemStubsExtension;
import uk.org.webcompere.systemstubs.properties.SystemProperties;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("unit")
@ExtendWith(SystemStubsExtension.class)
class CliParityTest {
    @TempDir
    Path tempDir;

    @SystemStub
    private EnvironmentVariables environment;

    @SystemStub
    private SystemProperties properties;

    private UserSettingsFile settings;
    private Field configInstance;
    private Object previousConfig;

    @BeforeEach
    void setup() throws Exception {
        configInstance = ConfigManager.class.getDeclaredField("instance");
        configInstance.setAccessible(true);
        previousConfig = configInstance.get(null);
        environment.set("WLSIMG_BUILDER", null);
        properties.set("WLSIMG_BUILDER", "");
        environment.set("WLSIMG_BLDDIR", tempDir.toString());
        TestSetup.setup(tempDir);
        settings = new UserSettingsFile(tempDir.resolve("settings.yaml"));
    }

    @AfterEach
    void restoreConfiguration() throws Exception {
        configInstance.set(null, previousConfig);
    }

    private ConfigManager saveSettings() throws Exception {
        settings.save();
        return ConfigManager.getInstance(tempDir.resolve("settings.yaml"));
    }

    private CreateImage create(String... options) {
        CreateImage command = new CreateImage();
        new CommandLine(command).parseArgs(options);
        return command;
    }

    @Test
    void enginePrecedence() throws Exception {
        ConfigManager config = saveSettings();
        assertEquals("docker", config.resolveBuildEngine(null));
        assertEquals("docker", config.resolveContainerEngine(null));
        settings.setBuildEngine("/configured/podman");
        config = saveSettings();
        assertEquals("/configured/podman", config.resolveBuildEngine(null));
        assertEquals("/configured/podman", config.resolveContainerEngine(null));
        settings.setContainerEngine("/configured/runtime");
        config = saveSettings();
        assertEquals("/configured/podman", config.resolveBuildEngine(null));
        assertEquals("/configured/runtime", config.resolveContainerEngine(null));
        properties.set("WLSIMG_BUILDER", "/property/engine");
        assertEquals("/property/engine", config.resolveBuildEngine(null));
        assertEquals("/property/engine", config.resolveContainerEngine(null));
        environment.set("WLSIMG_BUILDER", "/environment/engine");
        assertEquals("/environment/engine", config.resolveBuildEngine(null));
        assertEquals("/environment/engine", config.resolveContainerEngine(null));
        assertEquals("/explicit/engine", config.resolveBuildEngine("/explicit/engine"));
        assertEquals("/explicit/engine", config.resolveContainerEngine("/explicit/engine"));
    }

    @Test
    void configuredBuilderIsUsedForBuildAndPush() throws Exception {
        settings.setBuildEngine("/configured/podman");
        settings.setContainerEngine("/configured/runtime");
        saveSettings();
        CreateImage command = create("--tag", "test:build", "--platform", "linux/amd64,linux/arm64", "--push");
        assertEquals("/configured/podman", command.getBuildCommands("/context").get(0).getCommand(false).get(0));
        assertEquals("/configured/podman manifest push --all test:build",
            command.getBuildCommands("/context").get(3).toString());
        assertEquals("/explicit/docker", create("--tag", "test:build", "--builder", "/explicit/docker")
            .getInitialBuildCmd("/context").getExecutable());
    }

    @Test
    void explicitVersionsOverrideSavedDefaults() throws Exception {
        checkVersions(true);
    }

    @Test
    void omittedVersionsUseSavedDefaults() throws Exception {
        checkVersions(false);
    }

    private void checkVersions(boolean explicit) throws Exception {
        settings.setDefaultWLSVersion("14.1.2.0.0");
        settings.setDefaultJDKVersion("21.0.8");
        saveSettings();
        CreateImage command = explicit
            ? create("--tag", "test:versions", "--version", Constants.DEFAULT_WLS_VERSION,
                "--jdkVersion", Constants.DEFAULT_JDK_VERSION)
            : create("--tag", "test:versions");
        Method resolver = CommonCreateOptions.class.getDeclaredMethod("resetInstallerVersion",
            InstallerType.class, String.class);
        resolver.setAccessible(true);
        assertEquals(explicit ? Constants.DEFAULT_WLS_VERSION : "14.1.2.0.0",
            resolver.invoke(command, InstallerType.WLS, Constants.DEFAULT_WLS_VERSION));
        assertEquals(explicit ? Constants.DEFAULT_JDK_VERSION : "21.0.8",
            resolver.invoke(command, InstallerType.JDK, Constants.DEFAULT_JDK_VERSION));
    }

    private Path fakeEngine() throws Exception {
        Path engine = tempDir.resolve("fake engine");
        Files.write(engine, Arrays.asList("#!/bin/sh", "printf '%s\\n' \"$@\" > \"$0.args\"",
            "echo javaHome=/test/java", "echo oracleHome=/test/oracle"));
        assertTrue(engine.toFile().setExecutable(true));
        return engine;
    }

    @Test
    void inspectionFailureReturnsNonzeroCliStatus() throws Exception {
        Path engine = fakeEngine();
        Files.write(engine, Arrays.asList("#!/bin/sh", "echo 'simulated inspection failure' >&2", "exit 1"));
        StringWriter output = new StringWriter();
        PrintWriter writer = new PrintWriter(output);
        assertNotEquals(0, ImageTool.run(ImageTool.class, writer, writer,
            "inspect", "--image", "test:image", "--builder", engine.toString()).getStatus());
        assertTrue(output.toString().contains("simulated inspection failure"));
    }

    @Test
    void missingCommandCannotBeMistakenForToolVersionRequest() {
        StringWriter output = new StringWriter();
        StringWriter error = new StringWriter();
        int status = ImageTool.run(ImageTool.class, new PrintWriter(output), new PrintWriter(error),
            "--image", "test:image", "--version", "14.1.2.0.0", "--jdkVersion", "21.0.8",
            "--platform", "linux/arm64,linux/amd64", "--push").getStatus();
        assertEquals(2, status, output.toString() + error);
        assertTrue(error.toString().contains("Missing command"), error.toString());
        assertTrue(error.toString().contains("Usage: imagetool"), error.toString());
        assertTrue(error.toString().contains("create"), error.toString());
        assertEquals("", output.toString());
    }

    @Test
    void standaloneRootHelpAndVersionStillSucceed() {
        for (String option : Arrays.asList("--help", "-h", "--version", "-V")) {
            StringWriter output = new StringWriter();
            StringWriter error = new StringWriter();
            assertEquals(0, ImageTool.run(ImageTool.class, new PrintWriter(output), new PrintWriter(error),
                option).getStatus());
            assertTrue(output.toString().contains(option.equals("--help") || option.equals("-h")
                ? "Usage: imagetool" : "imagetool:"), output.toString());
            assertEquals("", error.toString());
        }
    }

    @Test
    void rootHelpCannotHideMisplacedCommandOptions() {
        for (String[] args : Arrays.asList(
            new String[] {"--version", "14.1.2.0.0"},
            new String[] {"--help", "--image", "test:image"},
            new String[] {"--version", "14.1.2.0.0", "create", "--help"},
            new String[] {"--version=14.1.2.0.0"},
            new String[] {"--image", "test:image"},
            new String[] {})) {
            StringWriter error = new StringWriter();
            assertEquals(2, ImageTool.run(ImageTool.class, new PrintWriter(new StringWriter()),
                new PrintWriter(error), args).getStatus(), Arrays.toString(args));
            assertTrue(error.toString().contains("Usage: imagetool"), error.toString());
        }
    }

    @Test
    void inspectUsesConfiguredEngineAndRestoredOptions() throws Exception {
        checkInspect(false);
    }

    @Test
    void inspectExplicitEngineOverridesConfiguration() throws Exception {
        checkInspect(true);
    }

    private void checkInspect(boolean explicit) throws Exception {
        Path engine = fakeEngine();
        settings.setBuildEngine("/unused/build-engine");
        settings.setContainerEngine(explicit ? "/unused/runtime" : engine.toString());
        saveSettings();
        InspectImage command = new InspectImage();
        CommandLine cli = new CommandLine(command);
        if (explicit) {
            cli.parseArgs("-i", "test:image", "-p", "-f", "JSON", "--platform", "linux/arm64",
                "--builder", engine.toString());
        } else {
            cli.parseArgs("-i", "test:image", "-p", "-f", "JSON", "--platform", "arm64");
        }
        assertEquals(0, command.call().getStatus());
        List<String> args = Files.readAllLines(Paths.get(engine + ".args"));
        assertEquals(Arrays.asList("run", "--rm", "--platform", "linux/arm64", "test:image", "/bin/sh", "-c"),
            args.subList(0, 7));
        String script = new String(Base64.getDecoder().decode(args.get(7).split(" ")[1]), StandardCharsets.UTF_8);
        assertTrue(script.contains("OPatch/opatch lsinventory"));
    }

    @Test
    void createInspectsWithConfiguredRuntime() throws Exception {
        Path engine = fakeEngine();
        settings.setBuildEngine("/unused/build-engine");
        settings.setContainerEngine(engine.toString());
        saveSettings();
        CreateImage command = create("--tag", "test:build", "--fromImage", "test:base");
        command.setBuildDirectory(Files.createDirectory(tempDir.resolve("build")).toString());
        command.initializeOptions();
        command.prepareNewImage();
        assertEquals("/test/java", command.dockerfileOptions.java_home());
        assertEquals("/test/oracle", command.dockerfileOptions.oracle_home());
        assertFalse(Files.readAllLines(Paths.get(engine + ".args")).contains("--platform"));
    }

    @Test
    void incompleteCacheDeletionFailsWithoutChangingMetadata() throws Exception {
        byte[] installers = Files.readAllBytes(tempDir.resolve("installers.yaml"));
        byte[] patches = Files.readAllBytes(tempDir.resolve("patches.yaml"));
        assertThrows(CommandLine.MissingParameterException.class, () -> new CommandLine(new DeleteInstaller())
            .parseArgs("--version", "12.2.1.4.0", "--architecture", "amd64"));
        assertThrows(CommandLine.MissingParameterException.class, () -> new CommandLine(new DeleteInstaller())
            .parseArgs("--type", "wls", "--version", "12.2.1.4.0"));
        assertNotEquals(0, new DeleteInstaller().call().getStatus());
        DeleteInstaller installer = new DeleteInstaller();
        new CommandLine(installer).parseArgs("--type", "wls", "--architecture", "amd64");
        assertNotEquals(0, installer.call().getStatus());
        assertThrows(CommandLine.MissingParameterException.class, () -> new CommandLine(new DeletePatch())
            .parseArgs("--patchId", "12345678", "--version", "12.2.1.4.0"));
        assertNotEquals(0, new DeletePatch().call().getStatus());
        DeletePatch patch = new DeletePatch();
        new CommandLine(patch).parseArgs("--patchId", "12345678", "--version", "", "--architecture", "amd64");
        assertNotEquals(0, patch.call().getStatus());
        assertArrayEquals(installers, Files.readAllBytes(tempDir.resolve("installers.yaml")));
        assertArrayEquals(patches, Files.readAllBytes(tempDir.resolve("patches.yaml")));
    }

    @Test
    void validCacheDeletionByVersionStillWorks() throws Exception {
        checkCacheDeletion("--version");
    }

    @Test
    void validCacheDeletionByCommonNameStillWorks() throws Exception {
        checkCacheDeletion("--commonName");
    }

    private void checkCacheDeletion(String selector) throws Exception {
        Files.copy(Paths.get("src/test/resources/settings/installers.yaml"), tempDir.resolve("installers.yaml"),
            StandardCopyOption.REPLACE_EXISTING);
        Files.copy(Paths.get("src/test/resources/settings/patches.yaml"), tempDir.resolve("patches.yaml"),
            StandardCopyOption.REPLACE_EXISTING);
        saveSettings();
        DeleteInstaller installer = new DeleteInstaller();
        new CommandLine(installer).parseArgs("--type", "wls", selector, "12.2.1.4.0", "--architecture", "amd64");
        assertEquals(0, installer.call().getStatus());
        DeletePatch patch = new DeletePatch();
        new CommandLine(patch).parseArgs("--patchId", "37297691", "--version", "12.2.1.4.0",
            "--architecture", "arm64");
        assertEquals(0, patch.call().getStatus());
        ConfigManager config = ConfigManager.getInstance(tempDir.resolve("settings.yaml"));
        assertNull(config.getInstallerForPlatform(InstallerType.WLS, Architecture.AMD64, "12.2.1.4.0"));
        assertNotNull(config.getInstallerForPlatform(InstallerType.WLS, Architecture.ARM64, "12.2.1.4.0"));
        assertFalse(config.getAllPatches().containsKey("37297691"));
        assertTrue(config.getAllPatches().containsKey("37258699"));
    }

    @Test
    void cachePlatformAliasesAcceptLegacyAndCanonicalValues() {
        for (String option : Arrays.asList("--platform", "--architecture", "-a")) {
            for (String value : Arrays.asList("amd64", "AMD64", "linux/amd64", "x86_64")) {
                AddInstallerEntry installer = new AddInstallerEntry();
                new CommandLine(installer).parseArgs("--type", "jdk", "--version", "8u401", "--path", "jdk.tar.gz",
                    option, value);
                assertEquals(Architecture.AMD64, installer.getArchitecture());
            }
            for (String value : Arrays.asList("arm64", "ARM64", "linux/arm64", "aarch64", "Generic", "generic")) {
                AddPatchEntry patch = new AddPatchEntry();
                new CommandLine(patch).parseArgs("--patchId", "12345678", "--version", "12.2.1.4.0",
                    "--path", "patch.zip", option, value);
                assertEquals(value.equalsIgnoreCase("generic") ? Architecture.GENERIC : Architecture.ARM64,
                    patch.getArchitecture());
            }
        }
    }

    @Test
    void cacheCommandsRejectConflictingAliasesAndPlatformLists() {
        Object[] commands = {new AddInstallerEntry(), new AddPatchEntry(), new DeleteInstaller(), new DeletePatch(),
            new ListInstallers(), new ListPatches()};
        String[][] required = {
            {"--type", "jdk", "--version", "8u401", "--path", "jdk.tar.gz"},
            {"--patchId", "12345678", "--version", "12.2.1.4.0", "--path", "patch.zip"},
            {"--type", "jdk", "--version", "8u401"},
            {"--patchId", "12345678", "--version", "12.2.1.4.0"}, {}, {}};
        for (int i = 0; i < commands.length; i++) {
            CommandLine cli = new CommandLine(commands[i]);
            for (String invalid : Arrays.asList("linux/amd64,linux/arm64", "windows/amd64", "linux/am64")) {
                List<String> args = new java.util.ArrayList<>(Arrays.asList(required[i]));
                args.addAll(Arrays.asList("--platform", invalid));
                assertThrows(CommandLine.ParameterException.class, () -> cli.parseArgs(args.toArray(new String[0])));
            }
            List<String> args = new java.util.ArrayList<>(Arrays.asList(required[i]));
            args.addAll(Arrays.asList("--platform", "amd64", "--architecture", "arm64"));
            assertThrows(CommandLine.ParameterException.class, () -> cli.parseArgs(args.toArray(new String[0])));
        }
    }

    @Test
    void buildCommandsNormalizeMultiplePlatformsAndRejectGeneric() {
        for (CommonOptions command : Arrays.asList(new CreateImage(), new CreateAuxImage(), new UpdateImage())) {
            CommandLine cli = new CommandLine(command);
            List<String> args = new java.util.ArrayList<>(Arrays.asList("--tag", "test:platform"));
            if (command instanceof UpdateImage) {
                args.addAll(Arrays.asList("--fromImage", "test:base"));
            }
            List<String> valid = new java.util.ArrayList<>(args);
            valid.addAll(Arrays.asList("--platform", "AMD64,arm64,linux/amd64"));
            cli.parseArgs(valid.toArray(new String[0]));
            assertEquals(Arrays.asList("linux/amd64", "linux/arm64"), command.getBuildPlatform());
            for (String invalid : Arrays.asList("Generic", "windows/amd64", "linux/arm65")) {
                List<String> bad = new java.util.ArrayList<>(args);
                bad.addAll(Arrays.asList("--platform", invalid));
                assertThrows(CommandLine.ParameterException.class, () -> cli.parseArgs(bad.toArray(new String[0])));
            }
        }
    }

    @Test
    void inspectRejectsGenericAndMultipleTargetsBeforeRunningEngine() {
        for (String invalid : Arrays.asList("Generic", "amd64,arm64", "linux/amd65")) {
            assertThrows(CommandLine.ParameterException.class, () -> new CommandLine(new InspectImage())
                .parseArgs("--image", "test:image", "--platform", invalid));
        }
    }

    @Test
    void canonicalCachePlatformRoundTripsWithoutChangingStoredSchema() throws Exception {
        Path artifact = Files.createFile(tempDir.resolve("jdk.tar.gz"));
        for (String platform : Arrays.asList("linux/amd64", "linux/arm64")) {
            AddInstallerEntry installer = new AddInstallerEntry();
            new CommandLine(installer).parseArgs("--type", "jdk", "--version", "8u401", "--platform", platform,
                "--path", artifact.toString());
            assertEquals(0, installer.call().getStatus());
        }
        String yaml = new String(Files.readAllBytes(tempDir.resolve("installers.yaml")), StandardCharsets.UTF_8);
        assertTrue(yaml.contains("architecture:"));
        assertFalse(yaml.contains("platform:"));
        DeleteInstaller delete = new DeleteInstaller();
        new CommandLine(delete).parseArgs("--type", "jdk", "--version", "8u401", "--platform", "linux/amd64");
        assertEquals(0, delete.call().getStatus());
        assertTrue(Files.exists(artifact));
        assertNull(ConfigManager.getInstance().getInstallerForPlatform(InstallerType.JDK, Architecture.AMD64, "8u401"));
        assertNotNull(ConfigManager.getInstance().getInstallerForPlatform(
            InstallerType.JDK, Architecture.ARM64, "8u401"));
    }

    @Test
    void genericCacheArtifactsRemainSupported() throws Exception {
        Path artifact = Files.createFile(tempDir.resolve("generic.zip"));
        AddInstallerEntry installer = new AddInstallerEntry();
        new CommandLine(installer).parseArgs("--type", "wdt", "--version", "latest", "--platform", "Generic",
            "--path", artifact.toString());
        assertEquals(0, installer.call().getStatus());
        AddPatchEntry patch = new AddPatchEntry();
        new CommandLine(patch).parseArgs("--patchId", "12345678", "--version", "12.2.1.4.0", "--platform", "Generic",
            "--path", artifact.toString());
        assertEquals(0, patch.call().getStatus());
        assertNotNull(ConfigManager.getInstance().getPatchForPlatform("Generic", "12345678", "12.2.1.4.0"));
        DeletePatch delete = new DeletePatch();
        new CommandLine(delete).parseArgs("--patchId", "12345678", "--version", "12.2.1.4.0", "--platform", "generic");
        assertEquals(0, delete.call().getStatus());
        assertTrue(Files.exists(artifact));
    }

    @Test
    void cacheListingFiltersPlatformsExactly() throws Exception {
        Files.copy(Paths.get("src/test/resources/settings/installers.yaml"), tempDir.resolve("installers.yaml"),
            StandardCopyOption.REPLACE_EXISTING);
        Files.copy(Paths.get("src/test/resources/settings/patches.yaml"), tempDir.resolve("patches.yaml"),
            StandardCopyOption.REPLACE_EXISTING);
        saveSettings();
        String installers = cacheOutput("listInstallers", "--platform", "amd64");
        assertTrue(installers.contains("linux/amd64"));
        assertFalse(installers.contains("linux/arm64"));
        assertFalse(installers.contains("Generic"));
        String patches = cacheOutput("listPatches", "--platform", "arm64");
        assertTrue(patches.contains("37297691"));
        assertFalse(patches.contains("37258699"));
        String generic = cacheOutput("listPatches", "--platform", "Generic");
        assertTrue(generic.contains("37258699"));
        assertFalse(generic.contains("37297691"));
        assertEquals(patches, cacheOutput("listPatches", "--architecture", "linux/arm64"));
    }

    private String cacheOutput(String... options) throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        PrintStream original = System.out;
        try (PrintStream capture = new PrintStream(bytes, true, "UTF-8")) {
            System.setOut(capture);
            List<String> args = new java.util.ArrayList<>();
            args.add("cache");
            args.addAll(Arrays.asList(options));
            PrintWriter writer = new PrintWriter(capture, true);
            assertEquals(0, ImageTool.run(ImageTool.class, writer, writer, args.toArray(new String[0])).getStatus());
        } finally {
            System.setOut(original);
        }
        return bytes.toString("UTF-8");
    }

    @Test
    void omittedPlatformUsesHostWhenNoDefaultIsSaved() throws Exception {
        for (String host : Arrays.asList("amd64", "aarch64")) {
            properties.set("os.arch", host);
            assertEquals(Collections.singletonList(host.equals("amd64") ? "linux/amd64" : "linux/arm64"),
                create("--tag", "test:defaults").getBuildPlatform());
        }
    }

    @Test
    void savedPlatformOverridesHostAndExplicitPlatformOverridesSaved() throws Exception {
        properties.set("os.arch", "amd64");
        settings.setDefaultBuildPlatform("aarch64");
        saveSettings();
        assertEquals(Collections.singletonList("linux/arm64"), create("--tag", "test:defaults").getBuildPlatform());
        assertEquals(Collections.singletonList("linux/amd64"),
            create("--tag", "test:defaults", "--platform", "amd64").getBuildPlatform());
    }

    @Test
    void invalidSavedPlatformsFailUnlessExplicitlyOverridden() throws Exception {
        for (String invalid : Arrays.asList("", "Generic", "linux/am64", "amd64,arm64")) {
            settings.setDefaultBuildPlatform(invalid);
            saveSettings();
            assertThrows(CommandLine.TypeConversionException.class,
                () -> create("--tag", "test:defaults").getBuildPlatform());
            assertEquals(Collections.singletonList("linux/amd64"),
                create("--tag", "test:defaults", "--platform", "amd64").getBuildPlatform());
        }
    }

    @Test
    void invalidCachePlatformsFailAtCliBoundaryWithoutMutatingMetadata() throws Exception {
        seedMixedCache();
        byte[] installers = Files.readAllBytes(tempDir.resolve("installers.yaml"));
        byte[] patches = Files.readAllBytes(tempDir.resolve("patches.yaml"));
        String[][] commands = {
            {"addInstaller", "--type", "jdk", "--version", "8u401", "--path", tempDir.toString()},
            {"addPatch", "--patchId", "12345678", "--version", "12.2.1.4.0", "--path", tempDir.toString()},
            {"deleteInstaller", "--type", "wls", "--version", "12.2.1.3.0"},
            {"deletePatch", "--patchId", "12345678", "--version", "12.2.1.3.0"},
            {"listInstallers"}, {"listPatches"}};
        List<List<String>> invalidOptions = Arrays.asList(
            Arrays.asList("--platform", ""),
            Arrays.asList("--platform", " "),
            Arrays.asList("--platform", "amd64,,arm64"),
            Arrays.asList("--platform", "amd64", "--architecture", "amd64"),
            Arrays.asList("--architecture", "arm64", "--platform", "amd64"),
            Arrays.asList("-a", "amd64", "--platform", "arm64"));
        for (String[] command : commands) {
            for (List<String> invalid : invalidOptions) {
                List<String> args = new java.util.ArrayList<>(Collections.singletonList("cache"));
                args.addAll(Arrays.asList(command));
                args.addAll(invalid);
                PrintWriter sink = new PrintWriter(new StringWriter());
                assertEquals(2, ImageTool.run(ImageTool.class, sink, sink, args.toArray(new String[0])).getStatus(),
                    args.toString());
                assertArrayEquals(installers, Files.readAllBytes(tempDir.resolve("installers.yaml")));
                assertArrayEquals(patches, Files.readAllBytes(tempDir.resolve("patches.yaml")));
            }
        }
    }

    @Test
    void malformedImagePlatformListsAreRejected() {
        for (String invalid : Arrays.asList("", " ", ",amd64", "amd64,,arm64", "amd64, ")) {
            assertThrows(CommandLine.ParameterException.class,
                () -> create("--tag", "test:invalid", "--platform", invalid), invalid);
            assertThrows(CommandLine.ParameterException.class,
                () -> new CommandLine(new InspectImage()).parseArgs("--image", "test:image", "--platform", invalid),
                invalid);
        }
    }

    @Test
    void trailingCommaInInspectPlatformIsRejected() {
        assertThrows(CommandLine.ParameterException.class,
            () -> new CommandLine(new InspectImage()).parseArgs("--image", "test:image", "--platform", "amd64,"));
    }

    private Path installerArtifact(String type, String name, String version, String platform) throws Exception {
        Path file = tempDir.resolve(type + "-" + name + "-" + platform + (type.equals("jdk") ? ".tar.gz" : ".jar"));
        Files.write(file, Collections.singletonList(type + ":" + version + ":" + platform));
        ConfigManager.getInstance().addInstaller(InstallerType.fromString(type), name,
            new InstallerMetaData(platform, file.toString(), version, null));
        return file;
    }

    private Path patchArtifact(String id, String version, String platform) throws Exception {
        Path file = tempDir.resolve(id + "-" + version + "-" + platform + ".zip");
        Files.write(file, Collections.singletonList(id + ":" + version + ":" + platform));
        ConfigManager.getInstance().addPatch(id, platform, file.toString(), version, "test patch");
        return file;
    }

    private void seedMixedCache() throws Exception {
        for (String version : Arrays.asList("12.2.1.3.0", "14.1.2.0.0")) {
            for (String platform : Arrays.asList("amd64", "arm64", "Generic")) {
                installerArtifact("wls", version, version, platform);
                patchArtifact("12345678", version, platform);
            }
        }
        installerArtifact("wls", "release-alias", "14.1.2.0.0", "amd64");
        installerArtifact("jdk", "8u401", "8u401", "amd64");
        patchArtifact("87654321", "12.2.1.3.0", "amd64");
    }

    private List<String> listedLocations(String... options) throws Exception {
        return Arrays.stream(cacheOutput(options).split("\\R"))
            .map(String::trim)
            .filter(line -> line.startsWith("location: "))
            .map(line -> line.substring("location: ".length()))
            .sorted().collect(Collectors.toList());
    }

    @Test
    void installerDeletionPreservesOtherPlatformsVersionsAliasesAndTypes() throws Exception {
        seedMixedCache();
        List<String> expected = listedLocations("listInstallers");
        assertEquals(8, expected.size());
        List<String> originalFiles = new java.util.ArrayList<>(expected);
        byte[] untouchedPatches = Files.readAllBytes(tempDir.resolve("patches.yaml"));
        for (String platform : Arrays.asList("amd64", "Generic", "arm64")) {
            cacheOutput("deleteInstaller", "--type", "wls", "--version", "12.2.1.3.0", "--platform", platform);
            assertTrue(expected.remove(tempDir.resolve("wls-12.2.1.3.0-" + platform + ".jar").toString()));
            ConfigManager.getInstance(tempDir.resolve("settings.yaml"));
            assertEquals(expected, listedLocations("listInstallers"));
            assertArrayEquals(untouchedPatches, Files.readAllBytes(tempDir.resolve("patches.yaml")));
        }
        cacheOutput("deleteInstaller", "--type", "wls", "--commonName", "release-alias", "--platform", "amd64");
        assertTrue(expected.remove(tempDir.resolve("wls-release-alias-amd64.jar").toString()));
        assertEquals(expected, listedLocations("listInstallers"));
        for (String file : originalFiles) {
            assertTrue(Files.isRegularFile(Paths.get(file)), file);
        }
    }

    @Test
    void patchDeletionPreservesOtherPlatformsVersionsAndPatchIds() throws Exception {
        seedMixedCache();
        List<String> expected = listedLocations("listPatches");
        assertEquals(7, expected.size());
        List<String> originalFiles = new java.util.ArrayList<>(expected);
        byte[] untouchedInstallers = Files.readAllBytes(tempDir.resolve("installers.yaml"));
        for (String platform : Arrays.asList("amd64", "Generic", "arm64")) {
            cacheOutput("deletePatch", "--patchId", "12345678", "--version", "12.2.1.3.0", "--platform", platform);
            assertTrue(expected.remove(tempDir.resolve("12345678-12.2.1.3.0-" + platform + ".zip").toString()));
            ConfigManager.getInstance(tempDir.resolve("settings.yaml"));
            assertEquals(expected, listedLocations("listPatches"));
            assertArrayEquals(untouchedInstallers, Files.readAllBytes(tempDir.resolve("installers.yaml")));
        }
        for (String file : originalFiles) {
            assertTrue(Files.isRegularFile(Paths.get(file)), file);
        }
    }

    @Test
    void installerListingCombinesTypeVersionAliasAndPlatformFilters() throws Exception {
        seedMixedCache();
        assertEquals(8, listedLocations("listInstallers").size());
        assertEquals(3, listedLocations("listInstallers", "--type", "wls", "--version", "12.2.1.3.0").size());
        assertEquals(Collections.singletonList(tempDir.resolve("wls-12.2.1.3.0-arm64.jar").toString()),
            listedLocations("listInstallers", "--type", "wls", "--version", "12.2.1.3.0", "--platform", "arm64"));
        assertEquals(Collections.singletonList(tempDir.resolve("wls-release-alias-amd64.jar").toString()),
            listedLocations("listInstallers", "--type", "wls", "--commonName", "release-alias",
                "--version", "14.1.2.0.0", "--platform", "amd64"));
        assertTrue(listedLocations("listInstallers", "--type", "wls", "--commonName", "release-alias",
            "--version", "12.2.1.3.0", "--platform", "amd64").isEmpty());
        assertTrue(listedLocations("listInstallers", "--type", "jdk", "--platform", "Generic").isEmpty());
    }

    @Test
    void patchListingCombinesIdVersionAndPlatformFilters() throws Exception {
        seedMixedCache();
        assertEquals(7, listedLocations("listPatches").size());
        assertEquals(3, listedLocations("listPatches", "--patchId", "12345678", "--version", "12.2.1.3.0").size());
        assertEquals(Collections.singletonList(tempDir.resolve("12345678-14.1.2.0.0-Generic.zip").toString()),
            listedLocations("listPatches", "--patchId", "12345678", "--version", "14.1.2.0.0",
                "--platform", "Generic"));
        assertTrue(listedLocations("listPatches", "--patchId", "87654321", "--platform", "arm64").isEmpty());
        assertTrue(listedLocations("listPatches", "--patchId", "12345678", "--version", "missing",
            "--platform", "amd64").isEmpty());
    }

    @Test
    void emptyCacheListingsSucceedWithAndWithoutPlatformFilters() throws Exception {
        for (String command : Arrays.asList("listInstallers", "listPatches")) {
            assertTrue(listedLocations(command).isEmpty());
            assertTrue(listedLocations(command, "--platform", "amd64").isEmpty());
        }
    }

    @Test
    void preparationSelectsSavedInstallerVersionsWhenOptionsAreOmitted() throws Exception {
        checkPreparedInstallers(false, "14.1.2.0.0", "21.0.8");
    }

    @Test
    void preparationHonorsExplicitBuiltinInstallerVersionsOverSavedDefaults() throws Exception {
        checkPreparedInstallers(true, Constants.DEFAULT_WLS_VERSION, Constants.DEFAULT_JDK_VERSION);
    }

    @Test
    void preparationHonorsOtherExplicitInstallerVersionsOverSavedDefaults() throws Exception {
        checkPreparedInstallers(true, "12.2.1.4.0", "8u401");
    }

    private void checkPreparedInstallers(boolean explicit, String wlsVersion, String jdkVersion) throws Exception {
        settings.setDefaultWLSVersion("14.1.2.0.0");
        settings.setDefaultJDKVersion("21.0.8");
        saveSettings();
        for (String platform : Arrays.asList("amd64", "arm64")) {
            for (String version : Arrays.asList(Constants.DEFAULT_WLS_VERSION, "14.1.2.0.0", "12.2.1.4.0")) {
                installerArtifact("wls", version, version, platform);
            }
            for (String version : Arrays.asList(Constants.DEFAULT_JDK_VERSION, "21.0.8", "8u401")) {
                installerArtifact("jdk", version, version, platform);
            }
        }
        List<String> args = new java.util.ArrayList<>(Arrays.asList("--tag", "test:selection", "--platform",
            "amd64,arm64", "--load", "--dryRun", "--skipcleanup", "--builder", "/never/execute"));
        if (explicit) {
            args.addAll(Arrays.asList("--version", wlsVersion, "--jdkVersion", jdkVersion));
        }
        CreateImage command = create(args.toArray(new String[0]));
        command.initializeOptions();
        command.prepareNewImage();
        for (String platform : Arrays.asList("amd64", "arm64")) {
            Path context = Paths.get(command.buildDir());
            assertPreparedArtifact(context.resolve("jdk/linux/" + platform), "jdk-" + jdkVersion + "-" + platform
                + ".tar.gz");
            assertPreparedArtifact(context.resolve("fmw/linux/" + platform), "wls-" + wlsVersion + "-" + platform
                + ".jar");
        }
    }

    private void assertPreparedArtifact(Path directory, String filename) throws Exception {
        assertArrayEquals(Files.readAllBytes(tempDir.resolve(filename)),
            Files.readAllBytes(directory.resolve(filename)));
        try (Stream<Path> files = Files.list(directory)) {
            assertEquals(Collections.singletonList(filename), files.map(path -> path.getFileName().toString())
                .filter(name -> name.endsWith(".jar") || name.endsWith(".tar.gz")).collect(Collectors.toList()));
        }
    }

    @Test
    void defaultCreateUsesOl9ForBothBuildersAndAllPlatformSelections() throws Exception {
        saveSettings();
        for (String platform : Arrays.asList("amd64", "arm64")) {
            installerArtifact("wls", Constants.DEFAULT_WLS_VERSION, Constants.DEFAULT_WLS_VERSION, platform);
            installerArtifact("jdk", Constants.DEFAULT_JDK_VERSION, Constants.DEFAULT_JDK_VERSION, platform);
        }
        for (String builder : Arrays.asList("docker", "podman")) {
            for (String platforms : Arrays.asList("amd64", "arm64", "amd64,arm64")) {
                CreateImage command = create("--tag", "test:ol9", "--builder", builder, "--platform", platforms,
                    "--dryRun", "--skipcleanup", "--push");
                assertEquals("ghcr.io/oracle/oraclelinux:9-slim", command.fromImage());
                assertEquals(0, command.call().getStatus(), builder + " " + platforms);
                String dockerfile = Files.readString(Paths.get(command.buildDir(), "Dockerfile"));
                assertTrue(dockerfile.contains("FROM ghcr.io/oracle/oraclelinux:9-slim AS os_update"));
                assertTrue(dockerfile.contains("microdnf -y update"));
                assertTrue(dockerfile.contains("microdnf -y install"));
                assertFalse(dockerfile.contains("microdnf update"));
                assertFalse(dockerfile.contains("wdt_build"));
                assertFalse(dockerfile.contains("DOMAIN_HOME"));
                assertFalse(dockerfile.contains("weblogic-deploy"));
            }
        }
    }

    @Test
    void explicitOracleLinuxBasesRetainTheirPackageManagerSyntax() throws Exception {
        saveSettings();
        for (String version : Arrays.asList("8.10", "9.6")) {
            Path propertiesFile = Files.write(tempDir.resolve("ol-" + version + ".properties"), Arrays.asList(
                "packageManager=MICRODNF", "__OS__ID=ol", "__OS__NAME=Oracle Linux", "__OS__VERSION=" + version));
            String image = "ghcr.io/oracle/oraclelinux:" + version.charAt(0) + "-slim";
            CreateImage command = create("--tag", "test:override", "--fromImage", image,
                "--fromImageProperties", propertiesFile.toString(), "--dryRun");
            command.initializeOptions();
            command.copyOptionsFromImage();
            assertEquals(image, command.dockerfileOptions.baseImage());
            assertEquals(version.startsWith("9"), command.dockerfileOptions.useMicroDnf());
            assertEquals(version.startsWith("8"), command.dockerfileOptions.useMicroDnf8());
        }
    }

    @Test
    void auxiliaryDefaultRemainsBusyboxWithoutOracleLinuxPackageCommands() throws Exception {
        saveSettings();
        CreateAuxImage command = new CreateAuxImage();
        new CommandLine(command).parseArgs("--tag", "test:aux", "--dryRun");
        command.initializeOptions();
        command.dockerfileOptions.usingBusybox(true);
        command.copyOptionsFromImage();
        assertEquals(Constants.BUSYBOX, command.fromImage());
        assertFalse(command.dockerfileOptions.useMicroDnf());
        assertFalse(command.dockerfileOptions.useMicroDnf8());
    }

    @Test
    void removedWdtOptionsAreRejectedInArgumentFiles() throws Exception {
        for (String command : Arrays.asList("create", "update")) {
            Path arguments = Files.write(tempDir.resolve(command + ".args"), Arrays.asList(
                command, "--tag test:removed", "--wdtModelOnly", "--wdtModel model.yaml"));
            StringWriter error = new StringWriter();
            assertEquals(CommandLine.ExitCode.USAGE, ImageTool.run(ImageTool.class,
                new PrintWriter(new StringWriter()), new PrintWriter(error), "@" + arguments).getStatus());
            assertTrue(error.toString().contains("--wdtModelOnly"));
        }
    }

    @Test
    void removedWdtBuildSectionsFailBothCommandsWithAnActionableError() throws Exception {
        saveSettings();
        for (String command : Arrays.asList("create", "update")) {
            for (String section : Arrays.asList("before-wdt-command", "after-wdt-command")) {
                Path file = Files.writeString(tempDir.resolve(section + ".txt"), "[" + section + "]\nRUN true\n");
                CommandResponse response = ImageTool.run(ImageTool.class, new PrintWriter(new StringWriter()),
                    new PrintWriter(new StringWriter()), command, "--tag", "test:removed", "--dryRun",
                    "--additionalBuildCommands", file.toString());
                assertEquals(CommandLine.ExitCode.SOFTWARE, response.getStatus());
                assertTrue(response.getMessage().contains(section), response.getMessage());
                assertTrue(response.getMessage().contains("final-build-commands"), response.getMessage());
            }
        }
    }

    @Test
    void createAndUpdateRejectRemovedWdtOptionsBeforePreparingBuild() {
        List<String> removed = Arrays.asList("--wdtModel", "--wdtArchive", "--wdtVariables", "--wdtVersion",
            "--wdtModelHome", "--wdtHome", "--wdtDomainType", "--wdtRunRCU", "--wdtDomainHome",
            "--wdtJavaOptions", "--wdtModelOnly", "--wdtStrictValidation", "--wdtEncryptionKey",
            "--wdtEncryptionKeyEnv", "--wdtEncryptionKeyFile", "--wdtOperation", "--resourceTemplates");
        for (String command : Arrays.asList("create", "update")) {
            for (String option : removed) {
                for (String[] args : Arrays.asList(
                    new String[] {command, "--tag", "test:removed", option + "=unused"},
                    new String[] {command, "--tag", "test:removed", option, "unused"})) {
                    StringWriter out = new StringWriter();
                    StringWriter err = new StringWriter();
                    assertEquals(CommandLine.ExitCode.USAGE, ImageTool.run(ImageTool.class,
                        new PrintWriter(out), new PrintWriter(err), args).getStatus(), command + " " + option);
                    assertTrue(err.toString().contains(option), err.toString());
                    assertFalse(out.toString().contains("BEGIN DOCKERFILE"));
                }
            }
            CommandLine cli = new CommandLine(command.equals("create") ? new CreateImage() : new UpdateImage());
            assertFalse(cli.getUsageMessage().contains("--wdt"));
            assertFalse(cli.getUsageMessage().contains("--resourceTemplates"));
            assertTrue(cli.getUsageMessage().contains("--recommendedPatches"));
            assertTrue(cli.getUsageMessage().contains("--target"));
        }
    }

    @Test
    void auxiliaryImageRetainsAllWdtPackagingOptions() throws Exception {
        saveSettings();
        Path model = Files.writeString(tempDir.resolve("model.yaml"), "topology: {}");
        Path archive = Files.write(tempDir.resolve("archive.zip"), new byte[] {1, 2, 3});
        Path variables = Files.writeString(tempDir.resolve("model.properties"), "name=test");
        Path installer = Files.write(tempDir.resolve("weblogic-deploy.zip"), new byte[] {4, 5, 6});
        ConfigManager.getInstance().addInstaller(InstallerType.WDT, "test-version",
            new InstallerMetaData("Generic", installer.toString(), "test-version", "test-version"));

        CreateAuxImage command = new CreateAuxImage();
        CommandLine cli = new CommandLine(command);
        cli.parseArgs("--tag", "test:aux", "--wdtModel", model.toString(), "--wdtArchive", archive.toString(),
            "--wdtVariables", variables.toString(), "--wdtHome", "/custom/wdt", "--wdtModelHome", "/custom/models",
            "--wdtVersion", "test-version");
        Field field = CreateAuxImage.class.getDeclaredField("wdtOptions");
        field.setAccessible(true);
        WdtBaseOptions options = (WdtBaseOptions) field.get(command);
        DockerfileOptions dockerfile = new DockerfileOptions("aux-test");
        Path context = Files.createDirectory(tempDir.resolve("aux-context"));
        options.handleWdtArgs(dockerfile, context.toString());
        assertEquals("/custom/wdt", dockerfile.wdt_home());
        assertEquals("/custom/models", dockerfile.wdt_model_home());
        assertEquals(Collections.singletonList("model.yaml"), dockerfile.wdtModels());
        assertEquals(Collections.singletonList("archive.zip"), dockerfile.wdtArchives());
        assertEquals(Collections.singletonList("model.properties"), dockerfile.wdtVariables());
        assertTrue(dockerfile.installWdt());
        for (Path file : Arrays.asList(model, archive, variables, installer)) {
            assertArrayEquals(Files.readAllBytes(file), Files.readAllBytes(context.resolve(file.getFileName())));
        }
    }

    @Test
    void auxiliaryImageStillSupportsModelsWithoutWdtInstaller() throws Exception {
        Path model = Files.writeString(tempDir.resolve("model.yaml"), "topology: {}");
        CreateAuxImage command = new CreateAuxImage();
        new CommandLine(command).parseArgs("--tag", "test:aux", "--wdtModel", model.toString(),
            "--wdtVersion", "NONE");
        Field field = CreateAuxImage.class.getDeclaredField("wdtOptions");
        field.setAccessible(true);
        WdtBaseOptions options = (WdtBaseOptions) field.get(command);
        DockerfileOptions dockerfile = new DockerfileOptions("aux-test");
        options.handleWdtArgs(dockerfile, Files.createDirectory(tempDir.resolve("aux-context")).toString());
        assertFalse(dockerfile.installWdt());
        assertEquals("/auxiliary", dockerfile.wdt_home());
        assertEquals("/auxiliary/models", dockerfile.wdt_model_home());
        assertEquals(Collections.singletonList("model.yaml"), dockerfile.wdtModels());
    }

    @Test
    void updateAcceptsBaseImagesWithOrWithoutAnExistingDomain() throws Exception {
        Path engine = fakeEngine();
        saveSettings();
        for (boolean hasDomain : Arrays.asList(false, true)) {
            Files.write(engine, Arrays.asList("#!/bin/sh", "echo javaHome=/test/java",
                "echo oracleHome=/test/oracle", "echo oracleHomeUser=oracle", "echo oracleHomeGroup=oracle",
                "echo wlsVersion=14.1.2.0.0", hasDomain ? "echo domainHome=/existing/domain" : "true"));
            UpdateImage command = new UpdateImage();
            new CommandLine(command).parseArgs("--tag", "test:updated", "--fromImage", "test:existing",
                "--platform", "linux/amd64", "--builder", engine.toString(), "--dryRun", "--skipcleanup");
            assertEquals(0, command.call().getStatus());
            String dockerfile = Files.readString(Paths.get(command.buildDir(), "Dockerfile"));
            assertTrue(dockerfile.contains("FROM test:existing AS final_build"));
            assertFalse(dockerfile.contains("wdt_build"));
            assertFalse(dockerfile.contains("DOMAIN_HOME"));
            assertFalse(dockerfile.contains("/existing/domain"));
        }
    }
}
