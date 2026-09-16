// Copyright (c) 2019, 2024, Oracle and/or its affiliates.
// Licensed under the Universal Permissive License v 1.0 as shown at https://oss.oracle.com/licenses/upl.

package com.oracle.weblogic.imagetool.util;

import java.io.File;
import java.io.IOException;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;

import com.github.mustachejava.DefaultMustacheFactory;
import com.github.mustachejava.Mustache;
import com.github.mustachejava.MustacheFactory;
import com.oracle.weblogic.imagetool.ResourceUtils;
import com.oracle.weblogic.imagetool.cli.menu.PackageManagerType;
import com.oracle.weblogic.imagetool.installer.FmwInstallerType;
import com.oracle.weblogic.imagetool.installer.InstallerMetaData;
import com.oracle.weblogic.imagetool.installer.InstallerType;
import com.oracle.weblogic.imagetool.installer.MiddlewareInstall;
import com.oracle.weblogic.imagetool.settings.ConfigManager;
import com.oracle.weblogic.imagetool.test.annotations.ReduceTestLogging;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@ReduceTestLogging(loggerClass = MiddlewareInstall.class)
@Tag("unit")
class DockerfileBuilderTest {

    @BeforeAll
    static void setup(@TempDir Path cacheDir) throws IOException {

        Path path12214 = ResourceUtils.resourcePath("/dummyInstallers/test-installer.zip");

        Path settingsFileName = cacheDir.resolve("settings.yaml");
        Path installerFile = cacheDir.resolve("installers.yaml");
        Path patchFile = cacheDir.resolve("patches.yaml");
        Files.createFile(settingsFileName);
        Files.createFile(installerFile);
        Files.createFile(patchFile);

        List<String> lines = Arrays.asList(
            "installerSettingsFile: " + installerFile.toAbsolutePath().toString(),
            "patchSettingsFile: " + patchFile.toAbsolutePath().toString(),
            "installerDirectory: " + cacheDir.toAbsolutePath().toString(),
            "patchDirectory: " + cacheDir.toAbsolutePath().toString()
        );
        Files.write(settingsFileName, lines);
        ConfigManager configManager = ConfigManager.getInstance(settingsFileName);
        InstallerMetaData installer2 = new InstallerMetaData("Generic",
            path12214.toString(),
            "12.2.1.4.0", "12.2.1.4.0");

        configManager.addInstaller(InstallerType.WLS, "12.2.1.4.0", installer2);
    }

    /**
     * Catch mismatched start/end tags and missing mustache braces.
     * @throws IOException if file read fails for mustache file.
     */
    @Test
    void validateMustacheAliases() throws IOException {
        MiddlewareInstall install = new MiddlewareInstall(FmwInstallerType.WLS, "12.2.1.4.0",
            null, null, "docker", null);

        DockerfileOptions dockerfileOptions = new DockerfileOptions("123")
            .setPatchingEnabled()
            .setOPatchPatchingEnabled()
            .setWdtModels(Arrays.asList("model1.yaml", "model2.yaml"))
            .setPackageInstaller(PackageManagerType.YUM)
            .setWdtInstallerFilename("weblogic-deploy.zip")
            .setMiddlewareInstall(install);

        MustacheFactory mf = new DefaultMustacheFactory(new File("src/main/resources/docker-files"));
        for (String template : Arrays.asList("Create_Image.mustache", "Update_Image.mustache")) {
            Mustache mustache = mf.compile(template);
            StringWriter writer = new StringWriter();
            mustache.execute(writer, dockerfileOptions).flush();
            String dockerfile = writer.toString();
            assertFalse(dockerfile.contains("wdt_build"), template);
            assertFalse(dockerfile.contains("DOMAIN_HOME"), template);
            assertFalse(dockerfile.contains("WDT_HOME"), template);
            assertFalse(dockerfile.contains("weblogic-deploy"), template);
            assertTrue(dockerfile.contains("OPatch"), template);
        }
    }

    @Test
    void auxiliaryTemplateStillPackagesWdtAndModelsWithoutRunningDomainScripts() {
        for (String installer : Arrays.asList("weblogic-deploy.zip", "weblogic-deploy.tar.gz", null)) {
            DockerfileOptions options = new DockerfileOptions("aux-test")
                .setWdtHome("/auxiliary").setWdtModelHome("/models")
                .setWdtModels(Arrays.asList("model1.yaml", "model2.yaml"))
                .setWdtArchives(Arrays.asList("archive.zip"))
                .setWdtVariables(Arrays.asList("variables.properties"))
                .setWdtInstallerFilename(installer);
            StringWriter writer = new StringWriter();
            new DefaultMustacheFactory("docker-files").compile("aux-image.mustache").execute(writer, options);
            String dockerfile = writer.toString();
            assertTrue(dockerfile.contains("AUXILIARY_IMAGE_PATH=/auxiliary"));
            assertTrue(dockerfile.contains("WDT_MODEL_HOME=/models"));
            for (String filename : Arrays.asList("model1.yaml", "model2.yaml", "archive.zip", "variables.properties")) {
                assertTrue(dockerfile.contains(filename));
            }
            if (installer != null) {
                assertTrue(dockerfile.contains(installer));
                assertTrue(dockerfile.contains(installer.endsWith(".zip") ? "unzip -q" : "tar zxf"));
            } else {
                assertFalse(dockerfile.contains("weblogic-deploy"));
            }
            assertFalse(dockerfile.contains("createDomain.sh"));
            assertFalse(dockerfile.contains("validateModel.sh"));
        }
    }

    @Test
    void setPackageInstaller() {
        DockerfileOptions options = new DockerfileOptions("123").setPackageInstaller(PackageManagerType.YUM);
        assertTrue(options.useYum(), "Failed to set YUM installer");

        options = new DockerfileOptions("123").setPackageInstaller(PackageManagerType.APTGET);
        assertTrue(options.useAptGet(), "Failed to set 'APTGET' installer");

        options = new DockerfileOptions("123").setPackageInstaller(PackageManagerType.ZYPPER);
        assertTrue(options.useZypper(), "Failed to set 'ZYPPER' installer");
    }
}
