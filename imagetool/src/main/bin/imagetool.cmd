@echo off
@rem **************************************************************************
@rem imagetool.cmd
@rem
@rem Copyright (c) 2019, 2026, Oracle and/or its affiliates.
@rem Licensed under the Universal Permissive License v 1.0 as shown at https://oss.oracle.com/licenses/upl.

IF "%JAVA_HOME%" == "" (
  ECHO Please set the JAVA_HOME environment variable to match the location of your Java installation. Java 11 or newer is required.
  EXIT /B 2
)
FOR %%i IN ("%JAVA_HOME%") DO SET JAVA_HOME=%%~fsi
IF %JAVA_HOME:~-1%==\ SET JAVA_HOME=%JAVA_HOME:~0,-1%
IF EXIST %JAVA_HOME%\bin\java.exe (
  FOR %%i IN ("%JAVA_HOME%\bin\java.exe") DO SET JAVA_EXE=%%~fsi
) ELSE (
  ECHO Java executable does not exist at %JAVA_HOME%\bin\java.exe does not exist >&2
  EXIT /B 2
)
SET "IMAGETOOL_JAVA_VERSION="
FOR /F "tokens=3" %%v IN ('"%JAVA_EXE%" -version 2^>^&1 ^| findstr /C:"version"') DO SET "IMAGETOOL_JAVA_VERSION=%%~v"
SET "IMAGETOOL_JAVA_MAJOR=0"
FOR /F "tokens=1 delims=.-+" %%v IN ("%IMAGETOOL_JAVA_VERSION%") DO SET "IMAGETOOL_JAVA_MAJOR=%%v"
IF %IMAGETOOL_JAVA_MAJOR% LSS 11 (
  ECHO Image Tool requires Java 11 or newer. JAVA_HOME reports Java %IMAGETOOL_JAVA_VERSION%. >&2
  EXIT /B 2
)
SET "IMAGETOOL_HOME=%~dp0%/.."
"%JAVA_HOME%\bin\java" -cp "%IMAGETOOL_HOME%\lib\*" "-Djava.util.logging.config.file=%IMAGETOOL_HOME%\bin\logging.properties" com.oracle.weblogic.imagetool.cli.ImageTool %*
