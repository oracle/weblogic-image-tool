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
import java.util.List;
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
    void podmanAssemblesManifestWithoutManualCommandsOrImplicitPush() {
        List<AbstractCommand> commands = buildCommand("--builder", "/usr/bin/podman", "--platform", "linux/arm64")
            .getBuildCommands("/context");
        assertEquals(1, commands.size());
        List<String> build = commands.get(0).getCommand(false);
        assertTrue(build.contains("--manifest"));
        assertTrue(build.contains("linux/amd64,linux/arm64"));
        assertFalse(build.contains("--tag"));
        assertFalse(build.contains("buildx"));
        assertFalse(build.contains("--progress=plain"));
    }

    @Test
    void podmanPushesAllManifestImagesOnlyWhenRequested() {
        List<AbstractCommand> commands = buildCommand("--builder", "podman", "--platform", "linux/arm64", "--push")
            .getBuildCommands("/context");
        assertEquals(2, commands.size());
        assertEquals("podman manifest push --all test:build", commands.get(1).toString());
        assertFalse(commands.get(0).getCommand(false).contains("--push"));
        assertEquals("podman push test:build", buildCommand("--builder", "podman", "--push")
            .getBuildCommands("/context").get(1).toString());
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
     * Test resolving options in a list of input files.
     *
     * @throws Exception if in error or IOException
     */
    @Test
    void testResolveOptions() throws Exception {
        final String IMG_NAME = "mydomain:latest";
        final String DOMAIN_HOME = "/u01/domains/xxxx";
        final String DOMAIN_SOURCE = "PersistentVolume";

        WdtFullOptions wdtOptions = new WdtFullOptions();

        // accessing private fields normally set by the command line
        Field resourceTemplatesField = WdtFullOptions.class.getDeclaredField("resourceTemplates");
        resourceTemplatesField.setAccessible(true);
        List<Path> resolveFiles =
            Arrays.asList(new File("target/test-classes/templates/resolver.yml").toPath(),
                new File("target/test-classes/templates/verrazzano.yml").toPath());
        resourceTemplatesField.set(wdtOptions, resolveFiles);

        Field imageTagField = WdtFullOptions.class.getDeclaredField("wdtDomainHome");
        imageTagField.setAccessible(true);
        imageTagField.set(wdtOptions, DOMAIN_HOME);

        wdtOptions.handleResourceTemplates(IMG_NAME);

        List<String> linesRead =
            Files.readAllLines(new File("target/test-classes/templates/resolver.yml").toPath());
        assertEquals(3, linesRead.size(), "Number of lines read from the file was unexpected");
        for (String line : linesRead) {
            String[] linePart = line.split(" ");
            if (linePart.length != 2) {
                fail("Resolving template file, resolver.yml, failed to resolve line: " + line);
            }
            switch (linePart[0]) {
                case "domainHome:":
                    assertEquals(DOMAIN_HOME, linePart[1], "Invalid domain home value: " + line);
                    break;
                case "image:":
                    assertEquals(IMG_NAME, linePart[1], "Invalid image name value: " + line);
                    break;
                case "domainHomeSourceType:":
                    assertEquals(DOMAIN_SOURCE, linePart[1], "Invalid domain home source type: " + line);
                    break;
                default:
                    fail("Unexpected line in resolver.yml: " + line);
            }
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
