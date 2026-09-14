// Copyright (c) 2025, 2026, Oracle and/or its affiliates.
// Licensed under the Universal Permissive License v 1.0 as shown at https://oss.oracle.com/licenses/upl.

package com.oracle.weblogic.imagetool.util;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import com.oracle.weblogic.imagetool.api.model.CommandResponse;
import com.oracle.weblogic.imagetool.cachestore.CacheStore;
import com.oracle.weblogic.imagetool.cli.cache.CacheOperation;
import com.oracle.weblogic.imagetool.logging.LoggingFacade;
import com.oracle.weblogic.imagetool.logging.LoggingFactory;
import com.oracle.weblogic.imagetool.settings.ConfigManager;
import com.oracle.weblogic.imagetool.settings.UserSettingsFile;
import picocli.CommandLine;

/**
 * Utility to convert image tool 1.x cache store to 2.0 format.
 */
@CommandLine.Command(
    name = "convert",
    description = "Convert cache settings from v1 to v2",
    sortOptions = false
)
public class CacheConversion extends CacheOperation {
    private static final LoggingFacade logger = LoggingFactory.getLogger(CacheConversion.class);

    @Override
    public CommandResponse call() {
        String cacheEnv = System.getenv(CacheStore.CACHE_DIR_ENV);
        Path source = cacheEnv == null || cacheEnv.trim().isEmpty()
            ? Paths.get(System.getProperty("user.home"), "cache", ".metadata")
            : Paths.get(cacheEnv, ".metadata");
        if (!Files.isRegularFile(source)) {
            return CommandResponse.error("IMG-0133", source);
        }
        try {
            ConfigManager config = ConfigManager.getInstance();
            logger.info("IMG-0174", source, config.getInstallerDetailsFile(), config.getPatchDetailsFile());
            CacheConverterUtil.ConversionResult result = CacheConverterUtil.convert(source.toString());
            if (result.getFailed() != 0) {
                return CommandResponse.error("IMG-0175", result.getFailed());
            }
            return CommandResponse.success("IMG-0134");
        } catch (IOException | RuntimeException failure) {
            return CommandResponse.error("IMG-0176", source, UserSettingsFile.getSettingsFilePath(),
                failure.getMessage());
        }
    }
}
