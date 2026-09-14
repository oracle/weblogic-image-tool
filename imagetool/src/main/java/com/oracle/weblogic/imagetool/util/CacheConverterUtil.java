// Copyright (c) 2025, 2026, Oracle and/or its affiliates.
// Licensed under the Universal Permissive License v 1.0 as shown at https://oss.oracle.com/licenses/upl.

package com.oracle.weblogic.imagetool.util;

import java.io.IOException;
import java.io.InputStream;
import java.io.StringReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.attribute.FileTime;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Collections;
import java.util.List;
import java.util.Properties;
import java.util.regex.Pattern;

import com.oracle.weblogic.imagetool.installer.InstallerMetaData;
import com.oracle.weblogic.imagetool.installer.InstallerType;
import com.oracle.weblogic.imagetool.logging.LoggingFacade;
import com.oracle.weblogic.imagetool.logging.LoggingFactory;
import com.oracle.weblogic.imagetool.patch.PatchMetaData;
import com.oracle.weblogic.imagetool.settings.ConfigManager;


public class CacheConverterUtil {

    private static final LoggingFacade logger = LoggingFactory.getLogger(CacheConverterUtil.class);
    public static final String INSTALLER_PATTERN = "^(wls|fmw|ohs|wlsdev|wlsslim|soa|osb|b2b|mft|idm|db19|"
            + "oud|oid|oam|wcc|wcp|wcs|jdk|odi|wdt)$";
    public static final String IMG_0128 = "IMG-0128";
    public static final String IMG_0129 = "IMG-0129";

    /**
     * convert cache file to new format.
     * @param inputFile input cache file
     * @return counts of imported, unchanged, ignored and failed entries
     * @throws IOException when the source cannot be read
     */
    public static ConversionResult convert(String inputFile) throws IOException {
        Properties entries = new Properties();
        try (InputStream input = Files.newInputStream(Paths.get(inputFile))) {
            entries.load(input);
        }
        Pattern installerPattern = Pattern.compile(INSTALLER_PATTERN);
        ConversionResult result = new ConversionResult();
        for (String key : new java.util.TreeSet<>(entries.stringPropertyNames())) {
            String value = entries.getProperty(key);
            if ("cache.dir".equals(key)) {
                logger.info("Ignoring legacy cache.dir setting: {0}; artifact paths are retained.", value);
                result.ignored++;
                continue;
            }
            try {
                boolean patch = !key.isEmpty() && Character.isDigit(key.charAt(0));
                ParsedInfo info = parseEntry(key, value, installerPattern, patch);
                if (info == null) {
                    throw new IOException("Invalid entry or inaccessible artifact");
                }
                String digest = Utils.getSha256Hash(info.getFilePath());
                if (digest.isEmpty()) {
                    throw new IOException("Cannot read artifact to compute SHA-256");
                }
                if (importEntry(info, digest, patch)) {
                    result.imported++;
                } else {
                    result.unchanged++;
                }
            } catch (IOException | RuntimeException failure) {
                result.failed++;
                logger.severe("IMG-0173", key, value, failure.getMessage());
            }
        }
        logger.info("IMG-0172", inputFile, result.imported, result.unchanged, result.ignored, result.failed);
        return result;
    }

    private static boolean importEntry(ParsedInfo info, String digest, boolean patch) throws IOException {
        ConfigManager config = ConfigManager.getInstance();
        String platform = Utils.standardPlatform(info.getArchitecture());
        if (patch) {
            List<PatchMetaData> existing = config.getAllPatches().getOrDefault(info.getKey(), Collections.emptyList());
            for (PatchMetaData entry : existing) {
                if (platform.equals(entry.getArchitecture()) && info.getVersion().equals(entry.getPatchVersion())) {
                    checkExisting(info, digest, entry.getLocation(), entry.getDigest());
                    return false;
                }
            }
            config.addPatch(info.getKey(), platform, info.getFilePath(), info.getVersion(),
                "Converted from v1", info.getFileDate());
        } else {
            InstallerType type = InstallerType.fromString(info.getKey());
            List<InstallerMetaData> existing = config.getInstallers()
                .getOrDefault(type.name(), Collections.emptyMap())
                .getOrDefault(info.getVersion(), Collections.emptyList());
            for (InstallerMetaData entry : existing) {
                if (platform.equals(entry.getArchitecture()) && info.getVersion().equals(entry.getProductVersion())) {
                    checkExisting(info, digest, entry.getLocation(), entry.getDigest());
                    return false;
                }
            }
            // v1 dependencies use the product version and are resolved when preparing the build.
            config.addInstaller(type, info.getVersion(), new InstallerMetaData(platform, info.getFilePath(),
                digest, info.getFileDate(), info.getVersion(), null));
        }
        return true;
    }

    private static void checkExisting(ParsedInfo info, String digest, String location, String existingDigest)
        throws IOException {
        if (!info.getFilePath().equals(location) || !digest.equals(existingDigest)) {
            throw new IOException("Conflicting v2 entry for " + info.getKey() + " " + info.getVersion()
                + " " + info.getArchitecture() + "; existing artifact: " + location
                + ". Existing metadata retained; resolve the conflict before retrying.");
        }
    }

    public static class ConversionResult {
        private int imported;
        private int unchanged;
        private int ignored;
        private int failed;

        public int getImported() {
            return imported;
        }

        public int getUnchanged() {
            return unchanged;
        }

        public int getIgnored() {
            return ignored;
        }

        public int getFailed() {
            return failed;
        }
    }

    public static class ParsedInfo {
        private final String filePath;
        private final String key;
        private final String version;
        private final String architecture;
        private final String fileDate;

        /**
         * Constructor.
         * @param filePath File Path
         * @param key  Installer type
         * @param version Version
         * @param architecture Architecture
         * @param fileDate File date
         */
        public ParsedInfo(String filePath, String key, String version, String architecture, String fileDate) {
            this.filePath = filePath;
            this.key = key;
            this.version = version;
            this.architecture = architecture;
            this.fileDate = fileDate;
        }

        public String getFilePath() {
            return filePath;
        }

        public String getKey() {
            return key;
        }

        public String getVersion() {
            return version;
        }

        public String getArchitecture() {
            return architecture;
        }

        public String getFileDate() {
            return fileDate;
        }

    }

    /**
     * Convert installer line v1 to v2.
     * @param installerPattern Installer pattern
     * @param line  input line
     * @return ParsedInfo for temporary holder
     */
    public static ParsedInfo convertInstallerEntry(Pattern installerPattern, String line) {
        return parseLine(line, installerPattern, false);
    }

    /**
     * Convert patch line v1 to v2.
     * @param line input line
     * @return ParsedInfo for temporary holder
     */
    public static ParsedInfo convertPatchEntry(String line) {
        return parseLine(line, null, true);
    }

    private static ParsedInfo parseLine(String line, Pattern installerPattern, boolean patch) {
        Properties entry = new Properties();
        try {
            entry.load(new StringReader(line));
        } catch (IOException | IllegalArgumentException invalid) {
            logger.warning(IMG_0128, line);
            return null;
        }
        if (entry.size() != 1) {
            logger.warning(IMG_0128, line);
            return null;
        }
        String key = entry.stringPropertyNames().iterator().next();
        return parseEntry(key, entry.getProperty(key), installerPattern, patch);
    }

    private static ParsedInfo parseEntry(String cacheKey, String filepath, Pattern installerPattern, boolean patch) {
        int separator = cacheKey.indexOf('_');
        if (separator <= 0 || separator == cacheKey.length() - 1 || Utils.isEmptyString(filepath)) {
            logger.warning(IMG_0128, cacheKey);
            return null;
        }
        String key = cacheKey.substring(0, separator);
        if (!patch && !installerPattern.matcher(key).matches()) {
            logger.warning(IMG_0129, key, cacheKey + "=" + filepath);
            return null;
        }
        String version = cacheKey.substring(separator + 1);
        String architecture = null;
        for (Architecture candidate : Architecture.values()) {
            for (String name : candidate.getAcceptableNames()) {
                String suffix = "_" + name;
                int start = version.length() - suffix.length();
                if (start > 0 && version.regionMatches(true, start, suffix, 0, suffix.length())) {
                    architecture = candidate.toString();
                    version = version.substring(0, start);
                    break;
                }
            }
            if (architecture != null) {
                break;
            }
        }
        version = convertVersionString(version);
        if (architecture == null) {
            architecture = Architecture.GENERIC.toString();
        }
        String fileDate = getFileDate(filepath);
        return fileDate == null ? null : new ParsedInfo(filepath, key, version, architecture, fileDate);
    }

    /**
     * Convert a version string to standard format.
     * @param version input string
     * @return converted version format string
     */
    public static String convertVersionString(String version) {
        if (version != null && version.matches("\\d{6}")) {
            // e.g. 122140 141100
            return String.format("%s.%s.%s.%s.%s",
                version.substring(0,2),
                version.substring(2,3),
                version.substring(3,4),
                version.substring(4,5),
                version.substring(5));
        } else {
            return version;
        }
    }

    private static String getFileDate(String filepath) {
        try {
            Path path = Paths.get(filepath);
            if (Files.isRegularFile(path)) {
                FileTime modifiedTime = Files.getLastModifiedTime(path);
                LocalDate today = modifiedTime.toInstant()
                    .atZone(ZoneId.systemDefault())
                    .toLocalDate();
                return today.format(DateTimeFormatter.ISO_LOCAL_DATE);
            } else {
                logger.warning("IMG-0131", filepath);
                return null;
            }
        } catch (IOException ioe) {
            logger.warning("IMG-0132", filepath, ioe.getLocalizedMessage());
            return null;
        }
    }


}
