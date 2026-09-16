#!/bin/bash
#
#Copyright (c) 2019, 2026, Oracle and/or its affiliates.
#
#Licensed under the Universal Permissive License v 1.0 as shown at https://oss.oracle.com/licenses/upl.
#
# imagetool.sh

set -e

#
# Make sure that the JAVA_HOME environment variable is set to point to a
# JDK 11 or higher JVM.
#
if [ -z "${JAVA_HOME}" ]; then
  echo "Please set the JAVA_HOME environment variable to match the location of your Java installation. Java 11 or newer is required." >&2
  exit 1
elif [ ! -d "${JAVA_HOME}" ]; then
  echo "Your JAVA_HOME environment variable points to a non-existent directory: ${JAVA_HOME}" >&2
  exit 1
fi

if [ -x "${JAVA_HOME}/bin/java" ]; then
  JAVA_EXE=${JAVA_HOME}/bin/java
else
  echo "Java executable at ${JAVA_HOME}/bin/java either does not exist or is not executable" >&2
  exit 1
fi

imagetool_java_version=$("${JAVA_EXE}" -version 2>&1 | sed -n 's/.*version "\([^"]*\)".*/\1/p' | head -n 1)
imagetool_java_major=${imagetool_java_version%%[.\-+]*}
if [[ ! ${imagetool_java_major} =~ ^[0-9]+$ ]] || (( imagetool_java_major < 11 )); then
  echo "Image Tool requires Java 11 or newer. JAVA_HOME reports Java ${imagetool_java_version:-unknown}." >&2
  exit 1
fi

script_dir=$(dirname "${BASH_SOURCE[0]}")
IMAGETOOL_HOME=$(cd "${script_dir}/.." ; pwd)
export IMAGETOOL_HOME
"${JAVA_EXE}" -cp "${IMAGETOOL_HOME}/lib/*" -Djava.util.logging.config.file="${IMAGETOOL_HOME}/bin/logging.properties" com.oracle.weblogic.imagetool.cli.ImageTool "$@"
