#
#Copyright (c) 2019, 2026, Oracle and/or its affiliates.
#
#Licensed under the Universal Permissive License v 1.0 as shown at https://oss.oracle.com/licenses/upl.
#
# source setup.sh
umask 27
#
# Make sure that the JAVA_HOME environment variable is set to point to a
# JDK 11 or higher JVM.
#
if [ -z "${JAVA_HOME}" ]; then
  echo "Please set the JAVA_HOME environment variable to match the location of your Java installation. Java 11 or newer is required." >&2
  return
elif [ ! -d "${JAVA_HOME}" ]; then
  echo "Your JAVA_HOME environment variable points to a non-existent directory: ${JAVA_HOME}" >&2
  return
fi

if [ -x "${JAVA_HOME}/bin/java" ]; then
  JAVA_EXE=${JAVA_HOME}/bin/java
else
  echo "Java executable at ${JAVA_HOME}/bin/java either does not exist or is not executable" >&2
  return
fi

imagetool_java_version=$("${JAVA_EXE}" -version 2>&1 | sed -n 's/.*version "\([^"]*\)".*/\1/p' | head -n 1)
imagetool_java_major=${imagetool_java_version%%[.\-+]*}
if [[ ! ${imagetool_java_major} =~ ^[0-9]+$ ]] || (( imagetool_java_major < 11 )); then
  echo "Image Tool requires Java 11 or newer. JAVA_HOME reports Java ${imagetool_java_version:-unknown}." >&2
  return 1
fi

unalias imagetool 2> /dev/null
script_dir=$(dirname "${BASH_SOURCE[0]}")
IMAGETOOL_HOME=$(cd "${script_dir}/.." ; pwd)
export IMAGETOOL_HOME
alias imagetool="\"${JAVA_EXE}\" -cp \"${IMAGETOOL_HOME}/lib/*\" -Djava.util.logging.config.file=\"${IMAGETOOL_HOME}/bin/logging.properties\" com.oracle.weblogic.imagetool.cli.ImageTool"
source "${IMAGETOOL_HOME}"/lib/imagetool_completion.sh
