// Copyright (c) 2020, 2026, Oracle and/or its affiliates.
// Licensed under the Universal Permissive License v 1.0 as shown at https://oss.oracle.com/licenses/upl.

package com.oracle.weblogic.imagetool.cli.menu;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import com.oracle.weblogic.imagetool.api.model.CachedFile;
import com.oracle.weblogic.imagetool.builder.AbstractCommand;
import com.oracle.weblogic.imagetool.logging.LoggingFacade;
import com.oracle.weblogic.imagetool.logging.LoggingFactory;
import com.oracle.weblogic.imagetool.test.annotations.ReduceTestLogging;
import com.oracle.weblogic.imagetool.util.DockerfileOptions;
import com.oracle.weblogic.imagetool.util.TestSetup;
import com.oracle.weblogic.imagetool.util.UnitTestLogHandler;
import com.oracle.weblogic.imagetool.util.Utils;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import picocli.CommandLine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

@ReduceTestLogging(loggerClass = CommonOptions.class)
@Tag("unit")
class CommonOptionsTest {
    private CreateImage buildCommand(String... options) {
        CreateImage image = new CreateImage();
        List<String> args = new ArrayList<>(Arrays.asList("--tag", "test:build", "--platform", "linux/amd64"));
        args.addAll(Arrays.asList(options));
        new CommandLine(image).parseArgs(args.toArray(new String[0]));
        return image;
    }

    @Test
    void dockerBuildxLoadsSinglePlatformByDefault() {
        List<String> command = buildCommand().getInitialBuildCmd("/context").getCommand(false);
        assertEquals(Arrays.asList("docker", "buildx", "build"), command.subList(0, 3));
        assertTrue(command.contains("--load"));
        assertFalse(command.contains("--push"));
        assertFalse(command.contains("--force-rm"));
    }

    @Test
    void dockerMultiplePlatformsUseOneBuildAndExplicitPush() {
        List<AbstractCommand> commands = buildCommand("--platform", "linux/arm64", "--push",
            "--useBuildx=false").getBuildCommands("/context");
        assertEquals(1, commands.size());
        List<String> command = commands.get(0).getCommand(false);
        assertTrue(command.contains("buildx"));
        assertTrue(command.contains("linux/amd64,linux/arm64"));
        assertTrue(command.contains("--push"));
        assertFalse(command.contains("--load"));
    }

    @Test
    void dockerMultiplePlatformsRequireOutputChoice() {
        assertThrows(IllegalArgumentException.class,
            () -> buildCommand("--platform", "linux/arm64").getBuildCommands("/context"));
        assertThrows(IllegalArgumentException.class,
            () -> buildCommand("--push", "--load").getBuildCommands("/context"));
        assertThrows(IllegalArgumentException.class,
            () -> buildCommand("--useBuildx=false", "--push").getBuildCommands("/context"));
    }

    @Test
    void dockerMultiLoadAndCustomExporterAreExplicitChoices() {
        List<String> loadCommand = buildCommand("--platform", "linux/arm64", "--load")
            .getInitialBuildCmd("/context").getCommand(false);
        assertTrue(loadCommand.contains("--load"));
        List<String> exportCommand = buildCommand("--platform", "linux/arm64", "--",
            "--output=type=oci,dest=image.tar").getInitialBuildCmd("/context").getCommand(false);
        assertTrue(exportCommand.contains("--output=type=oci,dest=image.tar"));
        assertFalse(exportCommand.contains("--push"));
        assertFalse(exportCommand.contains("--load"));
    }

    @Test
    void duplicatePlatformsDoNotTriggerMultiPlatformOutputRequirement() {
        List<String> command = buildCommand("--platform", "amd64").getInitialBuildCmd("/context").getCommand(false);
        assertEquals("linux/amd64", command.get(command.indexOf("--platform") + 1));
        assertTrue(command.contains("--load"));
    }

    @Test
    void podmanBuildsFreshManifestAndTagsItWithoutImplicitPush() {
        List<AbstractCommand> commands = buildCommand("--builder", "/usr/bin/podman", "--platform", "linux/arm64")
            .getBuildCommands("/context");
        assertEquals(3, commands.size());
        List<String> build = commands.get(0).getCommand(false);
        assertTrue(build.contains("--manifest"));
        String staging = build.get(build.indexOf("--manifest") + 1);
        assertTrue(staging.startsWith("localhost/imagetool-build:"));
        assertEquals("/usr/bin/podman tag " + staging + " test:build", commands.get(1).toString());
        assertEquals("/usr/bin/podman manifest rm " + staging, commands.get(2).toString());
        assertTrue(build.contains("linux/amd64,linux/arm64"));
        assertFalse(build.contains("--tag"));
        assertFalse(build.contains("buildx"));
        assertFalse(build.contains("--progress=plain"));
    }

    @Test
    void podmanPushesAllManifestImagesOnlyWhenRequested() {
        List<AbstractCommand> commands = buildCommand("--builder", "podman", "--platform", "linux/arm64", "--push")
            .getBuildCommands("/context");
        assertEquals(4, commands.size());
        assertEquals("podman manifest push --all test:build", commands.get(3).toString());
        assertFalse(commands.get(0).getCommand(false).contains("--push"));
        assertEquals("podman push test:build", buildCommand("--builder", "podman", "--push")
            .getBuildCommands("/context").get(1).toString());
    }

    @Test
    void podmanRebuildThenPushPublishesOnlyCurrentPlatforms(@TempDir Path tempDir) throws Exception {
        Map<String, List<String>> manifests = new HashMap<>();
        List<String> published = new ArrayList<>();
        manifests.put("unrelated:keep", Arrays.asList("existing"));
        CreateImage first = simulatedPodman(manifests, published, "first", false, false);
        first.setBuildDirectory(tempDir.toString());
        first.runImageBuild("FROM scratch");
        assertTrue(published.isEmpty());
        assertEquals(Arrays.asList("first:linux/amd64", "first:linux/arm64"), manifests.get("test:build"));

        CreateImage second = simulatedPodman(manifests, published, "second", true, false);
        second.setBuildDirectory(tempDir.toString());
        second.runImageBuild("FROM scratch");
        assertEquals(Arrays.asList("second:linux/amd64", "second:linux/arm64"), manifests.get("test:build"));
        assertEquals(manifests.get("test:build"), published);
        assertEquals(Arrays.asList("existing"), manifests.get("unrelated:keep"));
        assertEquals(2, manifests.size(), "Successful builds remove their temporary names only");
    }

    @Test
    void failedPodmanRebuildPreservesPreviousManifestAndDoesNotPush(@TempDir Path tempDir) throws Exception {
        Map<String, List<String>> manifests = new HashMap<>();
        manifests.put("test:build", Arrays.asList("previous:linux/amd64", "previous:linux/arm64"));
        List<String> published = new ArrayList<>();
        CreateImage image = simulatedPodman(manifests, published, "failed", true, true);
        image.setBuildDirectory(tempDir.toString());
        assertThrows(IOException.class, () -> image.runImageBuild("FROM scratch"));
        assertEquals(Arrays.asList("previous:linux/amd64", "previous:linux/arm64"), manifests.get("test:build"));
        assertTrue(published.isEmpty());
    }

    private CreateImage simulatedPodman(Map<String, List<String>> manifests, List<String> published,
                                       String generation, boolean push, boolean fail) {
        CreateImage image = new CreateImage() {
            @Override
            void runDockerCommand(String dockerfile, AbstractCommand command) throws IOException {
                List<String> args = command.getCommand(false);
                switch (args.get(1)) {
                    case "build":
                        String name = args.get(args.indexOf("--manifest") + 1);
                        assertNotEquals("test:build", name);
                        // Model Podman's append behavior, including a partial build before a failure.
                        List<String> entries = manifests.computeIfAbsent(name, key -> new ArrayList<>());
                        entries.add(generation + ":linux/amd64");
                        if (fail) {
                            throw new IOException("simulated failure of second platform");
                        }
                        entries.add(generation + ":linux/arm64");
                        break;
                    case "tag":
                        manifests.put(args.get(3), manifests.get(args.get(2)));
                        break;
                    case "manifest":
                        if ("rm".equals(args.get(2))) {
                            assertNotEquals("test:build", args.get(3));
                            assertEquals(manifests.get("test:build"), manifests.get(args.get(3)));
                            manifests.remove(args.get(3));
                        } else {
                            assertEquals(Arrays.asList("manifest", "push", "--all", "test:build"), args.subList(1, 5));
                            published.addAll(manifests.get("test:build"));
                        }
                        break;
                    default:
                        fail("Unexpected command: " + command);
                }
            }
        };
        new CommandLine(image).parseArgs("--tag", "test:build", "--builder", "podman",
            "--platform", "linux/amd64,linux/arm64", "--push=" + push);
        return image;
    }

    @Test
    void eachPodmanBuildUsesDifferentStagingManifest() {
        CreateImage image = buildCommand("--builder", "podman", "--platform", "linux/arm64");
        List<String> first = image.getBuildCommands("/context").get(0).getCommand(false);
        List<String> second = image.getBuildCommands("/context").get(0).getCommand(false);
        assertNotEquals(first.get(first.indexOf("--manifest") + 1), second.get(second.indexOf("--manifest") + 1));
    }

    @Test
    void podmanDryRunDoesNotExecuteTagOrRemoval(@TempDir Path tempDir) throws Exception {
        CreateImage image = buildCommand("--builder", "/nonexistent/podman", "--platform", "linux/arm64",
            "--push", "--dryRun");
        image.setBuildDirectory(tempDir.toString());
        image.runImageBuild("FROM scratch");
    }

    @Test
    void failedManifestTagCleanupOrPushStopsRemainingCommands(@TempDir Path tempDir) throws Exception {
        for (int failureStep : Arrays.asList(2, 3, 4)) {
            List<String> attempted = new ArrayList<>();
            CreateImage image = new CreateImage() {
                @Override
                void runDockerCommand(String dockerfile, AbstractCommand command) throws IOException {
                    attempted.add(command.toString());
                    if (attempted.size() == failureStep) {
                        throw new IOException("simulated command failure");
                    }
                }
            };
            new CommandLine(image).parseArgs("--tag", "test:build", "--builder", "podman",
                "--platform", "linux/amd64,linux/arm64", "--push");
            image.setBuildDirectory(tempDir.toString());
            assertThrows(IOException.class, () -> image.runImageBuild("FROM scratch"));
            assertEquals(failureStep, attempted.size());
        }
    }

    @Test
    void failedBuildDoesNotPublish(@TempDir Path tempDir) throws Exception {
        List<String> attempted = new ArrayList<>();
        CreateImage image = new CreateImage() {
            @Override
            void runDockerCommand(String dockerfile, AbstractCommand command) throws IOException {
                attempted.add(command.toString());
                throw new IOException("simulated build failure");
            }
        };
        new CommandLine(image).parseArgs("--tag", "test:build", "--builder", "podman",
            "--platform", "linux/amd64,linux/arm64", "--push");
        image.setBuildDirectory(tempDir.toString());
        assertThrows(IOException.class, () -> image.runImageBuild("FROM scratch"));
        assertEquals(1, attempted.size());
        assertTrue(attempted.get(0).startsWith("podman build "));
    }

    @Test
    void emulationWarningCoversInstallationAndPatchOnlyBuilds(@TempDir Path tempDir) throws Exception {
        LoggingFacade logger = LoggingFactory.getLogger(CommonOptions.class);
        Level originalLevel = logger.getLevel();
        UnitTestLogHandler handler = new UnitTestLogHandler();
        Logger root = Logger.getLogger("");
        root.addHandler(handler);
        logger.setLevel(Level.WARNING);
        try {
            for (String builder : Arrays.asList("docker", "podman")) {
                for (String operation : Arrays.asList("install", "patch", "opatch", "none")) {
                    CommonOptions image;
                    if ("install".equals(operation)) {
                        image = new CreateImage() {
                            @Override
                            void runDockerCommand(String dockerfile, AbstractCommand command) {
                                // Verify warning behavior without executing a container builder.
                            }
                        };
                    } else {
                        image = new UpdateImage() {
                            @Override
                            void runDockerCommand(String dockerfile, AbstractCommand command) {
                                // A patch-only update must receive the same guidance as installation.
                            }
                        };
                    }
                    new CommandLine(image).parseArgs("--tag", "test:warning", "--builder", builder,
                        "--platform", "linux/amd64,linux/arm64", "--push", "--dryRun");
                    image.setBuildDirectory(tempDir.toString());
                    image.dockerfileOptions = new DockerfileOptions("warning-test");
                    if (!"install".equals(operation)) {
                        image.dockerfileOptions.disableMiddlewareInstall("/u01/oracle");
                    }
                    if ("patch".equals(operation)) {
                        image.dockerfileOptions.setPatchingEnabled();
                    } else if ("opatch".equals(operation)) {
                        image.dockerfileOptions.setOPatchPatchingEnabled();
                    }
                    handler.clear();
                    image.runImageBuild("FROM scratch");
                    assertEquals("none".equals(operation) ? 0L : 1L, handler.getRecords().stream()
                        .filter(record -> "IMG-0146".equals(record.getMessage())
                            && Level.WARNING.equals(record.getLevel())).count(), builder + ": " + operation);
                }
            }
        } finally {
            root.removeHandler(handler);
            logger.setLevel(originalLevel);
        }
    }

    @Test
    void emulationWarningIsConditionalAndVersionIndependent() {
        String warning = Utils.getMessage("IMG-0146");
        assertTrue(warning.startsWith("If the target architecture is emulated"));
        assertTrue(warning.contains("middleware installation or OPatch operations"));
        assertTrue(warning.contains("not version-specific"));
        assertTrue(warning.contains("Docker or Podman"));
        assertTrue(warning.contains("latest stable QEMU release supported"));
        assertTrue(warning.contains("verify the emulator used by the build worker"));
        assertTrue(warning.contains("an update does not guarantee a fix"));
        assertTrue(warning.contains("native builder"));
        assertTrue(warning.contains("root cause is unconfirmed"));
    }

    @Test
    void suppliedImagePropertiesAvoidContainerInspection(@TempDir Path tempDir) throws Exception {
        TestSetup.setup(tempDir);
        Path properties = tempDir.resolve("base.properties");
        Files.write(properties, Arrays.asList("javaHome=/opt/java", "oracleHome=/opt/oracle",
            "packageManager=YUM", "__OS__ID=ol", "__OS__VERSION=8.10"));
        CreateImage image = new CreateImage();
        new CommandLine(image).parseArgs("--tag", "test:properties", "--fromImage", "test:base",
            "--builder", "/no/such/container-builder", "--fromImageProperties", properties.toString());
        image.setBuildDirectory(Files.createDirectory(tempDir.resolve("build")).toString());
        image.initializeOptions();
        image.prepareNewImage();
        assertFalse(image.dockerfileOptions.installJava());
        assertFalse(image.dockerfileOptions.installMiddleware());
        assertEquals("/opt/java", image.dockerfileOptions.java_home());
        assertEquals("/opt/oracle", image.dockerfileOptions.oracle_home());
    }

    private static void setPrivateField(String fieldname, Object target, Object value)
        throws NoSuchFieldException, IllegalAccessException {

        Field optionsField = CommonOptions.class.getDeclaredField(fieldname);
        optionsField.setAccessible(true);
        optionsField.set(target, value);
    }

    /**
     * handleChown() should set the Dockerfile userid and groupid.
     * use case: user provides derek:data.  Result should be "derek" for user and "data" for group.
     *
     * @throws Exception if reflection fails (developer error)
     */
    @Test
    void handleChown() throws Exception {
        CreateImage createImage = new CreateImage();
        new CommandLine(createImage).parseArgs("--tag", "tag:1", "--chown", "derek:data");

        DockerfileOptions dockerfile = new DockerfileOptions("testbuildid");
        // accessing private fields normally set by the command line
        setPrivateField("dockerfileOptions", createImage, dockerfile);

        Method chownMethod = CommonOptions.class.getDeclaredMethod("handleChown");
        chownMethod.setAccessible(true);
        chownMethod.invoke(createImage);

        assertEquals("derek", dockerfile.userid(), "CommonOptions handleChown failed to process user");
        assertEquals("data", dockerfile.groupid(), "CommonOptions handleChown failed to process group");
    }

    /**
     * handleChown() should set the Dockerfile userid and groupid.
     * use case: default, no input.  Result should be "oracle" for both.
     *
     * @throws Exception if reflection fails (developer error)
     */
    @Test
    void handleChownDefault() throws Exception {
        CreateImage createImage = new CreateImage();
        new CommandLine(createImage).parseArgs("--tag", "tag:1");

        DockerfileOptions dockerfile = new DockerfileOptions("testbuildid");
        // accessing private fields normally set by the command line
        setPrivateField("dockerfileOptions", createImage, dockerfile);

        Method chownMethod = CommonOptions.class.getDeclaredMethod("handleChown");
        chownMethod.setAccessible(true);
        chownMethod.invoke(createImage);

        assertEquals("oracle", dockerfile.userid(), "CommonOptions handleChown failed to process user");
        assertEquals("oracle", dockerfile.groupid(), "CommonOptions handleChown failed to process group");
    }

    /**
     * Test CommonOptions handleChown method.
     *
     * @throws Exception if reflection fails (developer error)
     */
    @Test
    void handleAdditionalBuildCommands(@TempDir File buildDir) throws Exception {
        CreateImage createImage = new CreateImage();
        createImage.setBuildDirectory(buildDir.getAbsolutePath());

        // accessing private fields normally set by the command line
        Field optionsField = CommonOptions.class.getDeclaredField("dockerfileOptions");
        optionsField.setAccessible(true);
        DockerfileOptions dockerfile = new DockerfileOptions("testbuildid");
        optionsField.set(createImage, dockerfile);

        Field commandsField = CommonOptions.class.getDeclaredField("additionalBuildCommandsPath");
        commandsField.setAccessible(true);
        Path additionalBuildCommandsFile = Paths.get("./src/test/resources/additionalBuildCommands/two-sections.txt");
        commandsField.set(createImage, additionalBuildCommandsFile);

        Field buildFiles = CommonOptions.class.getDeclaredField("additionalBuildFiles");
        buildFiles.setAccessible(true);
        List<Path> buildFilesList = new ArrayList<>();
        buildFilesList.add(Paths.get("./src/test/resources/buildFilesDir"));
        buildFiles.set(createImage, buildFilesList);

        // disregard INFO level messages for the test
        LoggingFacade logger = LoggingFactory.getLogger(CachedFile.class);
        Level oldLevel = logger.getLevel();
        logger.setLevel(Level.WARNING);
        try {
            Method chownMethod = CommonOptions.class.getDeclaredMethod("handleAdditionalBuildCommands");
            chownMethod.setAccessible(true);
            chownMethod.invoke(createImage);
        } finally {
            logger.setLevel(oldLevel);
        }

        List<String> additionalCommands = dockerfile.beforeJdkInstall();
        assertEquals(2, additionalCommands.size(), "There should be 2 additional build commands");
        assertEquals("RUN ls -al /u01", additionalCommands.get(1),
            "The 2nd additional command that was loaded did not match expected value.");


        // get a list of files that was created in the build directory
        try (Stream<Path> walk = Files.walk(Paths.get(buildDir + "/files"))) {
            List<String> fileList = walk.filter(Files::isRegularFile)
                .map(Path::toString).collect(Collectors.toList());

            // should be 4 files, fileA, fileB, fileC, and fileD
            assertEquals(4, fileList.size(), "Should have copied 4 files: " + fileList);
        } catch (IOException e) {
            e.printStackTrace();
            fail(e.getLocalizedMessage());
        }

        // get a list of files that was created in the build directory
        try (Stream<Path> walk = Files.walk(Paths.get(buildDir + "/files"))) {
            List<String> dirList = walk.filter(Files::isDirectory)
                .map(Path::toString).collect(Collectors.toList());

            // should be 4 directories, files, buildFilesDir, subDirectory, and secondLevelDirectory
            assertEquals(4, dirList.size(), "There should be 4 directories: " + dirList);
        } catch (IOException e) {
            e.printStackTrace();
            fail(e.getLocalizedMessage());
        }
    }

    /**
     * isChownSet() true if the user provided a user:group on the CLI.
     */
    @Test
    void isChownSet() {
        CreateImage createImage = new CreateImage();
        new CommandLine(createImage).parseArgs("--tag", "x:1", "--chown", "oracle:root");
        assertTrue(createImage.isChownSet());
    }

    /**
     * isChownSet() returns false if the user did not provide a user:group on the CLI.
     */
    @Test
    void isChownNotSet() {
        CreateImage createImage = new CreateImage();
        new CommandLine(createImage).parseArgs("--tag", "x:1");
        assertFalse(createImage.isChownSet());
    }

    @Test
    void buildArgs() throws Exception {
        CreateImage createImage = new CreateImage();
        new CommandLine(createImage).parseArgs("--tag", "tag:1",
            "--build-arg", "something=else", "--build-arg", "fast=break");

        createImage.initializeOptions();
        // access the private field to view the dockerfile options that will be used at runtime
        Field options = CommonOptions.class.getDeclaredField("dockerfileOptions");
        options.setAccessible(true);
        DockerfileOptions dockerfile = (DockerfileOptions) options.get(createImage);
        assertEquals(2, dockerfile.buildArgs().size());
        assertEquals("something", dockerfile.buildArgs().get(0));
    }
}
