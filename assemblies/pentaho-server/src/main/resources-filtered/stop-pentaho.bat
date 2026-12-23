@echo off
REM ******************************************************************************
REM
REM Pentaho
REM
REM Copyright (C) 2024 - 2026 by Pentaho Canada Inc. : http://www.pentaho.com
REM
REM Use of this software is governed by the Business Source License included
REM in the LICENSE.TXT file.
REM
REM Change Date: 2030-06-15
REM ******************************************************************************
setlocal
cd /D "%~dp0"
call set-pentaho-env.bat "%~dp0jre"

REM CWDI-330: the bundled worker stops first, so the pipelines it runs can finish while the server still answers it
SET "TRAY_LAUNCHER=%~dp0tray\lib\helix-tray-launcher.jar"
IF EXIST "%TRAY_LAUNCHER%" "%_PENTAHO_JAVA%" -jar "%TRAY_LAUNCHER%" stop-worker "%~dp0."

cd tomcat\bin
SET "CATALINA_HOME=%~dp0tomcat"

REM Make sure we set the appropriate variable so Tomcat can start (e.g. JAVA_HOME iff. _PENTAHO_JAVA_HOME points to a JDK)
if not exist "%_PENTAHO_JAVA_HOME%\bin\jdb.exe" goto noJdk
if not exist "%_PENTAHO_JAVA_HOME%\bin\javac.exe" goto noJdk
SET "JAVA_HOME=%_PENTAHO_JAVA_HOME%"
SET "JRE_HOME="
goto start

:noJdk
REM If no JDK found at %_PENTAHO_JAVA_HOME% unset JAVA_HOME and set JRE_HOME so Tomcat doesn't misinterpret JAVA_HOME == JDK_HOME
SET "JAVA_HOME="
SET "JRE_HOME=%_PENTAHO_JAVA_HOME%"

:start
call shutdown.bat

REM then Tray, and the launcher that watched both
IF EXIST "%TRAY_LAUNCHER%" "%_PENTAHO_JAVA%" -jar "%TRAY_LAUNCHER%" stop "%~dp0."
endlocal
exit
