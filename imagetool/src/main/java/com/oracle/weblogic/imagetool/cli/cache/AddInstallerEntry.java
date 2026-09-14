// Copyright (c) 2019, 2026, Oracle and/or its affiliates.
// Licensed under the Universal Permissive License v 1.0 as shown at https://oss.oracle.com/licenses/upl.

package com.oracle.weblogic.imagetool.cli.cache;

import java.io.IOException;

import com.oracle.weblogic.imagetool.api.model.CommandResponse;
import com.oracle.weblogic.imagetool.cli.PlatformConverter;
import com.oracle.weblogic.imagetool.installer.InstallerType;
import com.oracle.weblogic.imagetool.util.Architecture;
import com.oracle.weblogic.imagetool.util.Utils;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;

@Command(
        name = "addInstaller",
        description = "Add cache entry for wls, fmw, jdk or wdt installer",
        sortOptions = false
)
public class AddInstallerEntry extends CacheAddOperation {

    @Override
    public CommandResponse call() throws IOException {
        if ("NONE".equalsIgnoreCase(version)) {
            throw new IllegalArgumentException("IMG-0105");
        }

        return addInstallerToCache();
    }

    @Override
    public String getKey() {
        return type.toString();
    }

    @Override
    public String getVersion() {
        return version;
    }

    @Override
    public String getCommonName() {
        if (commonName == null) {
            return version;
        }
        return commonName;
    }

    @Override
    public Architecture getArchitecture() {
        return architecture;
    }

    @Override
    public String getDescription() {
        return "";
    }

    @Override
    public String getBaseFMWVersion() {
        if (!Utils.isBaseInstallerType(type)) {
            return baseFMWVersion;
        } else {
            return null;
        }
    }

    @Option(
            names = {"-t", "--type"},
            description = "Type of installer. Valid values: ${COMPLETION-CANDIDATES}",
            required = true,
            defaultValue = "wls"
    )
    private InstallerType type;

    @Option(
            names = {"-v", "--version"},
            description = "Installer version. Ex: For WLS|FMW use 12.2.1.3.0 For jdk, use 8u201. The version for WLS, "
                + "FMW etc. will be used to obtain patches.",
            required = true
    )
    private String version;

    @Option(
        names = {"--platform", "--architecture", "-a"},
        paramLabel = "<platform>",
        converter = PlatformConverter.class,
        required = true,
        description = "One installer platform: linux/amd64, linux/arm64, or Generic."
            + " Accepts architecture shorthand. --architecture and -a are compatibility aliases."
    )
    private Architecture architecture;

    @Option(
        names = {"-c", "--commonName"},
        description = "(Optional) common name. Valid values:  Alphanumeric values with no special characters. "
            + "If not specified, default to the version value.  Use this if you want to use a special name for the "
            + "particular version of the installer."
    )
    private String commonName;

    @Option(
        names = {"-bv", "--baseFMWVersion"},
        description = "Base FMW version. Used by upper level product dependent on base WLS version different from the "
            + " stack installer.",
        required = false
    )
    private String baseFMWVersion;
}
