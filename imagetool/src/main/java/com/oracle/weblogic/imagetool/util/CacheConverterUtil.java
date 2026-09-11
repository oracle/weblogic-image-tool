// Copyright (c) 2025, Oracle and/or its affiliates.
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
import java.util.Properties;
import java.util.regex.Pattern;

import com.oracle.weblogic.imagetool.cachestore.OPatchFile;
import com.oracle.weblogic.imagetool.installer.InstallerMetaData;
import com.oracle.weblogic.imagetool.installer.InstallerType;
import com.oracle.weblogic.imagetool.logging.LoggingFacade;
import com.oracle.weblogic.imagetool.logging.LoggingFactory;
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
     * @throws IOException when error
     */
    public static void convert(String inputFile) throws IOException {
        Properties entries = new Properties();
        try (InputStream input = Files.newInputStream(Paths.get(inputFile))) {
            entries.load(input);
        }
        Pattern installerPattern = Pattern.compile(INSTALLER_PATTERN);
        for (String key : new java.util.TreeSet<>(entries.stringPropertyNames())) {
            String value = entries.getProperty(key);
            ParsedInfo info;
            if (!key.isEmpty() && Character.isDigit(key.charAt(0))) {
                info = parseEntry(key, value, null, true);
                if (info != null) {
                    ConfigManager.getInstance().addPatch(info.getKey(), info.getArchitecture(),
                        info.getFilePath(), info.getVersion(), "Converted from v1", info.getFileDate());
                }
            } else {
                info = parseEntry(key, value, installerPattern, false);
                if (info == null) {
                    continue;
                }
                InstallerMetaData metadata = new InstallerMetaData(info.getArchitecture(), info.getFilePath(),
                    Utils.getSha256Hash(info.getFilePath()), info.getFileDate(), info.getVersion(), null);
                // The legacy cache did not record dependencies. Resolve them when preparing a build,
                // not while migrating records whose order is unrelated to installation order.
                ConfigManager.getInstance().addInstaller(InstallerType.fromString(info.getKey()), info.getVersion(),
                    metadata);
            }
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
        if ("wdt".equalsIgnoreCase(key) || OPatchFile.isOPatchPatch(key)) {
            architecture = Architecture.GENERIC.toString();
        } else if (architecture == null) {
            architecture = Utils.standardPlatform(Architecture.getLocalArchitecture().toString());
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
            if (Files.exists(path)) {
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
