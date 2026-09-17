// Copyright (c) 2024, 2026, Oracle and/or its affiliates.
// Licensed under the Universal Permissive License v 1.0 as shown at https://oss.oracle.com/licenses/upl.

package com.oracle.weblogic.imagetool.builder;

import java.util.ArrayList;
import java.util.List;

import com.oracle.weblogic.imagetool.util.Utils;

public class PushCommand extends AbstractCommand {
    private final String executable;
    private final List<String> command;
    private boolean manifest;

    /**
     * Create a Podman publishing command.
     * @param buildEngine container engine executable
     */
    public PushCommand(String buildEngine) {
        executable = buildEngine;
        command = new ArrayList<>();
    }

    /**
     * Publish a manifest list and all referenced images instead of a single image.
     * @param value true for a multi-platform result
     * @return this
     */
    public PushCommand manifest(boolean value) {
        manifest = value;
        return this;
    }


    /**
     * Add Docker image tag name for this build command.
     * @param value name to be used as the image tag.
     * @return this
     */
    public PushCommand tag(String value) {
        if (Utils.isEmptyString(value)) {
            return this;
        }
        command.add(value);
        return this;
    }


    @Override
    protected boolean appendLog() {
        return true;
    }

    @Override
    public List<String> getCommand(boolean showPasswords) {
        List<String> result = new ArrayList<>();
        result.add(executable);
        if (manifest) {
            result.add("manifest");
        }
        result.add("push");
        if (manifest) {
            result.add("--all");
        }
        result.addAll(command);
        return result;
    }

    @Override
    public String toString() {
        return String.join(" ", getCommand(false));
    }

}
