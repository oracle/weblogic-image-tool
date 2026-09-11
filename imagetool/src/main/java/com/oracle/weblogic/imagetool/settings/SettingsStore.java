// Copyright (c) 2023, 2026, Oracle and/or its affiliates.
// Licensed under the Universal Permissive License v 1.0 as shown at https://oss.oracle.com/licenses/upl.

package com.oracle.weblogic.imagetool.settings;

import java.nio.file.Path;

/**
 * Compatibility name for the shared, safe YAML settings implementation.
 */
public class SettingsStore extends SettingsFile {
    public SettingsStore(Path pathToFile) {
        super(pathToFile);
    }
}
