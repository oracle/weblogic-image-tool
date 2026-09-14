// Copyright (c) 2026, Oracle and/or its affiliates.
// Licensed under the Universal Permissive License v 1.0 as shown at https://oss.oracle.com/licenses/upl.

package com.oracle.weblogic.imagetool.cli;

import com.oracle.weblogic.imagetool.util.Architecture;
import com.oracle.weblogic.imagetool.util.Utils;
import picocli.CommandLine.ITypeConverter;
import picocli.CommandLine.TypeConversionException;

/**
 * Strict CLI conversion of cache platforms, including legacy architecture spellings.
 */
public class PlatformConverter implements ITypeConverter<Architecture> {
    @Override
    public Architecture convert(String value) {
        for (Architecture architecture : Architecture.values()) {
            if (architecture.getAcceptableNames().stream().anyMatch(name -> name.equalsIgnoreCase(value))) {
                return architecture;
            }
        }
        throw new TypeConversionException("Unsupported platform: " + value
            + ". Expected linux/amd64, linux/arm64, or Generic (cache artifacts only).");
    }

    /**
     * Image targets must be concrete platforms, never Generic.
     */
    public static class ImagePlatform implements ITypeConverter<String> {
        @Override
        public String convert(String value) {
            Architecture architecture = new PlatformConverter().convert(value);
            if (architecture == Architecture.GENERIC) {
                throw new TypeConversionException("Generic is only valid for cached artifacts, not image targets."
                    + " Expected linux/amd64 or linux/arm64.");
            }
            return Utils.standardPlatform(architecture.toString());
        }
    }
}
