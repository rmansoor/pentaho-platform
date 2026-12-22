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
REM
REM Moves this server's repository from Jackrabbit 2 to Oak (CWBA-282). Run it with the server stopped, after a
REM backup of pentaho-solutions\system\jackrabbit and the Jackrabbit 2 database (bundled server: tomcat\bin\data\hsqldb).
REM Everything is read from this server folder; passwords come from context.xml or are asked for.
REM
REM The tool is a separate download, not part of the server zip (CWBA-661): unzip helix-repository-migration-<version>.zip
REM into the server folder (the one with start-pentaho.bat), so this script sits next to set-pentaho-env.bat.
REM
REM   migrate-repository.bat           checks, asks, migrates and verifies
REM   migrate-repository.bat --check   the pre-flight checks only; nothing is written
REM   migrate-repository.bat --yes     without asking (scripts)
REM
REM Heap: PENTAHO_MIGRATION_XMX (default 4g).
setlocal
cd /D "%~dp0"
call "%~dp0set-pentaho-env.bat"

if not exist "%~dp0migrate-repository\lib" (
  echo No migrate-repository\lib in %~dp0: unzip all of helix-repository-migration-^<version^>.zip into the server folder. 1>&2
  exit /b 2
)
if not exist "%~dp0tomcat\webapps\pentaho\WEB-INF\lib" (
  echo No tomcat\webapps\pentaho\WEB-INF\lib in %~dp0: unzip helix-repository-migration-^<version^>.zip into the Pentaho server folder. 1>&2
  exit /b 2
)
if "%PENTAHO_MIGRATION_XMX%"=="" set "PENTAHO_MIGRATION_XMX=4g"

REM the tool, then the server's own libraries (same Oak and Jackrabbit 2 as the server), then the JDBC drivers
"%_PENTAHO_JAVA%" -Xmx%PENTAHO_MIGRATION_XMX% -Dfile.encoding=utf8 "-DDI_HOME=%~dp0pentaho-solutions\system\kettle" "-Dlog4j2.configurationFile=%~dp0migrate-repository\log4j2.xml" -classpath "%~dp0migrate-repository\lib\*;%~dp0tomcat\webapps\pentaho\WEB-INF\lib\*;%~dp0tomcat\lib\*" org.pentaho.platform.repository2.unified.jcr.backend.oak.migration.JackrabbitToOakMigration --install "%~dp0." %*
exit /b %ERRORLEVEL%
