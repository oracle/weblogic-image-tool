// Copyright (c) 2024, 2026, Oracle and/or its affiliates.
// Licensed under the Universal Permissive License v 1.0 as shown at https://oss.oracle.com/licenses/upl.

package com.oracle.weblogic.imagetool.cli.cache;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import com.oracle.weblogic.imagetool.api.model.CommandResponse;
import com.oracle.weblogic.imagetool.cli.PlatformConverter;
import com.oracle.weblogic.imagetool.patch.PatchMetaData;
import com.oracle.weblogic.imagetool.settings.ConfigManager;
import com.oracle.weblogic.imagetool.util.Architecture;
import com.oracle.weblogic.imagetool.util.Utils;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;


@Command(
        name = "listPatches",
        description = "List patches"
)
public class ListPatches extends CacheOperation {

    @Override
    public CommandResponse call() {

        ConfigManager configManager = ConfigManager.getInstance();
        Map<String, List<PatchMetaData>> data = configManager.getAllPatches();
        verifyInput();

        if (!data.isEmpty() && patchId != null && !data.containsKey(patchId)) {
            printLine(Utils.getMessage("IMG-0160", patchId));
        } else {
            for (String bug : data.keySet()) {
                if (patchId != null && !patchId.equalsIgnoreCase(bug)) {
                    continue;
                }
                Map<String, List<PatchMetaData>> groupByArchitecture = data.get(bug).stream()
                    .filter(meta -> architecture == null || architecture.getAcceptableNames().stream()
                        .anyMatch(name -> name.equalsIgnoreCase(meta.getArchitecture())))
                    .filter(meta -> version == null || meta.getPatchVersion().equalsIgnoreCase(version))
                    .collect(Collectors.groupingBy(PatchMetaData::getArchitecture));
                if (groupByArchitecture.isEmpty()) {
                    continue;
                }
                System.out.println(bug + ":");

                groupByArchitecture.forEach((platform, metaDatas) -> {
                    printLine("  " + platform + ":");

                    metaDatas.forEach(metaData -> {
                        printLine("     - version: " + metaData.getPatchVersion());
                        printLine("       location: " + metaData.getLocation());
                        if (details) {
                            printLine("        digest: " + metaData.getDigest());
                            printLine("        description: " + metaData.getDescription());
                            printLine("        dateAdded: " + metaData.getDateAdded());
                        }

                    });

                });
            }
        }

        return CommandResponse.success(null);

    }

    private void printLine(String line) {
        System.out.println(line);
    }

    private void verifyInput() {
        if (version != null && !version.isEmpty() && patchId == null) {
            printLine(Utils.getMessage("IMG-0158"));
            System.exit(2);
        }
    }

    @Option(
        names = {"--patchId"},
        description = "Patch id"
    )
    private String patchId;

    @Option(
        names = {"--version"},
        description = "List only the patch version"
    )
    private String version;

    @Option(
        names = {"--platform", "--architecture", "-a"},
        paramLabel = "<platform>",
        converter = PlatformConverter.class,
        description = "Filter by one platform: linux/amd64, linux/arm64, or Generic."
            + " Accepts architecture shorthand. --architecture and -a are compatibility aliases."
    )
    private Architecture architecture;

    @Option(
        names = {"--details"},
        description = "List all details about the patch"
    )
    private boolean details = false;
}
