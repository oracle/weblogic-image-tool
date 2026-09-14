// Copyright (c) 2026, Oracle and/or its affiliates.
// Licensed under the Universal Permissive License v 1.0 as shown at https://oss.oracle.com/licenses/upl.

package com.oracle.weblogic.imagetool.settings;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.yaml.snakeyaml.error.YAMLException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("unit")
class SettingsSafetyTest {
    @TempDir
    Path tempDir;

    private Path yaml(String text) throws IOException {
        return Files.write(tempDir.resolve("settings.yaml"), text.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void rejectsJavaObjectTags() throws IOException {
        Path file = yaml("value: !!java.net.URL [https://example.invalid/]\n");
        assertThrows(YAMLException.class, () -> new SettingsFile(file).load());
        assertThrows(YAMLException.class, () -> new SettingsStore(file).load());
    }

    @Test
    void rejectsDuplicateKeysAndNonMappings() throws IOException {
        Path file = yaml("aruRetryMax: 1\naruRetryMax: 2\n");
        assertThrows(YAMLException.class, () -> new SettingsFile(file).load());
        yaml("not a mapping\n");
        assertThrows(IllegalArgumentException.class, () -> new SettingsFile(file).load());
    }

    @Test
    void missingAndEmptyFilesAreAllowedButReadErrorsAreReported() throws IOException {
        assertTrue(new SettingsFile(tempDir.resolve("missing.yaml")).load().isEmpty());
        assertTrue(new SettingsFile(yaml("# empty\n")).load().isEmpty());
        assertThrows(RuntimeException.class, () -> new SettingsFile(tempDir).load());
    }

    @Test
    void preservesExplicitMetadataPathsAndRoundTripsSettings() throws IOException {
        Path file = yaml("installerSettingsFile: /custom/installers.yaml\n"
            + "patchSettingsFile: /custom/patches.yaml\naruRetryMax: 3\n");
        UserSettingsFile settings = new UserSettingsFile(file);
        settings.save();
        ConfigManager config = ConfigManager.getInstance(file);
        assertEquals("/custom/installers.yaml", config.getInstallerDetailsFile());
        assertEquals("/custom/patches.yaml", config.getPatchDetailsFile());
        assertEquals(3, config.getAruRetryMax());
        assertSame(config, ConfigManager.getInstance());
    }

    @Test
    void mapsRemainReadableWithSafeConstructor() throws IOException {
        Path file = yaml("");
        new SettingsFile(file).save(Collections.singletonMap("quoted:key", "path with = and spaces"));
        assertEquals("path with = and spaces", new SettingsFile(file).load().get("quoted:key"));
    }

    @Test
    void serializationFailureDoesNotTruncateExistingMetadata() throws IOException {
        Path file = yaml("existing: preserved\n");
        Object invalid = new Object() {
            public String getValue() {
                throw new IllegalStateException("Cannot serialize");
            }
        };
        assertThrows(RuntimeException.class, () -> new SettingsFile(file).save(invalid));
        assertEquals("existing: preserved\n", new String(Files.readAllBytes(file), StandardCharsets.UTF_8));
    }

    @Test
    void failedReplacementPreservesDestinationAndRemovesTemporaryFile() throws IOException {
        Path directory = Files.createDirectory(tempDir.resolve("installers.yaml"));
        Path existing = Files.write(directory.resolve("keep"), Collections.singletonList("preserved"));
        assertThrows(IOException.class,
            () -> new SettingsFile(directory).save(Collections.singletonMap("key", "value")));
        assertEquals(Collections.singletonList("preserved"), Files.readAllLines(existing));
        try (java.util.stream.Stream<Path> files = Files.list(tempDir)) {
            assertEquals(1, files.count());
        }
    }
}
