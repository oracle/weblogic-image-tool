// Copyright (c) 2026, Oracle and/or its affiliates.
// Licensed under the Universal Permissive License v 1.0 as shown at https://oss.oracle.com/licenses/upl.

package com.oracle.weblogic.imagetool.builder;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** Assign a finished Podman manifest to its final tag or remove only its temporary name. */
public class PodmanManifestCommand extends AbstractCommand {
    private final List<String> command;

    private PodmanManifestCommand(String... arguments) {
        command = Collections.unmodifiableList(Arrays.asList(arguments));
    }

    /**
     * Assign the requested tag to a successfully built manifest.
     * @param executable Podman executable
     * @param source temporary manifest name
     * @param target requested image tag
     * @return local tag command
     */
    public static PodmanManifestCommand tag(String executable, String source, String target) {
        return new PodmanManifestCommand(executable, "tag", source, target);
    }

    /**
     * Remove the staging name AFTER assigning the final tag. Podman retains the other named reference.
     * Use manifest rm, not untag: Podman 5.0 untag can resolve a list to a platform image.
     * @param executable Podman executable
     * @param temporary staging manifest name, never the final tag
     * @return command to remove the staging reference
     */
    public static PodmanManifestCommand removeStagingTag(String executable, String temporary) {
        return new PodmanManifestCommand(executable, "manifest", "rm", temporary);
    }

    @Override
    protected boolean appendLog() {
        return true;
    }

    @Override
    public List<String> getCommand(boolean showPasswords) {
        return command;
    }

    @Override
    public String toString() {
        return String.join(" ", command);
    }
}
