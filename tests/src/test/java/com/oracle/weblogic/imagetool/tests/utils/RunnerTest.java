// Copyright (c) 2026, Oracle and/or its affiliates.
// Licensed under the Universal Permissive License v 1.0 as shown at https://oss.oracle.com/licenses/upl.

package com.oracle.weblogic.imagetool.tests.utils;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("unit")
class RunnerTest {
    @Test
    void selectsDockerDriverForDefaultAndNamedContextsWithoutChangingUserSelection() throws Exception {
        for (String context : Arrays.asList("default", "colima-k8s")) {
            List<String> commands = new ArrayList<>();
            String builder = Runner.findLocalImageBuilder(command -> {
                commands.add(command);
                return new CommandResult(0, command.equals("docker context show") ? context + "\n"
                    : "Name: " + context + "\nDriver:        docker\n\nNodes:\nName: " + context + "\n");
            });
            assertEquals(context, builder);
            assertEquals(Arrays.asList("docker context show",
                "docker buildx inspect '" + context + "'"), commands);
        }
    }

    @Test
    void rejectsMissingContextBeforeInspectingBuilder() {
        for (CommandResult result : Arrays.asList(new CommandResult(1, "docker unavailable"),
            new CommandResult(0, ""))) {
            IOException error = assertThrows(IOException.class, () -> Runner.findLocalImageBuilder(command -> {
                assertEquals("docker context show", command);
                return result;
            }));
            assertTrue(error.getMessage().contains("Cannot determine Docker context"));
        }
    }

    @Test
    void rejectsIsolatedOrUnavailableBuilderWithUsefulError() {
        for (CommandResult result : Arrays.asList(
            new CommandResult(0, "Name: test-context\nDriver: docker-container\n"),
            new CommandResult(1, "builder unavailable"), new CommandResult(0, "unexpected output"))) {
            IOException error = assertThrows(IOException.class, () -> Runner.findLocalImageBuilder(command ->
                command.equals("docker context show") ? new CommandResult(0, "test-context") : result));
            assertTrue(error.getMessage().contains("test-context"));
            assertTrue(error.getMessage().contains("local images"));
            assertTrue(error.getMessage().contains(result.stdout()));
        }
    }

    @Test
    void childProcessesOverrideInheritedBuildxSelectionWithoutChangingDockerEndpoint() {
        Map<String, String> parent = new HashMap<>();
        parent.put("BUILDX_BUILDER", "mybuilder");
        parent.put("DOCKER_CONTEXT", "colima-k8s");
        parent.put("DOCKER_HOST", "unix:///test/docker.sock");
        Map<String, String> child = new HashMap<>(parent);
        Runner.applyBuilderEnvironment(child, "colima-k8s");
        assertEquals("colima-k8s", child.get("BUILDX_BUILDER"));
        assertEquals(parent.get("DOCKER_CONTEXT"), child.get("DOCKER_CONTEXT"));
        assertEquals(parent.get("DOCKER_HOST"), child.get("DOCKER_HOST"));
        assertEquals("mybuilder", parent.get("BUILDX_BUILDER"));
    }
}
