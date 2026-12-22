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
REM The Plugin Manager's command line for this server, offline mode (CWBA-564): it works on this server's
REM pentaho-solutions\system, so run install, upgrade, remove and rollback with the server stopped (they apply at the
REM next start); apply only while the server is stopped.
REM
REM   helix-plugins.bat list
REM   helix-plugins.bat install my-plugin-1.0.0.hpk
REM   helix-plugins.bat plan
REM   helix-plugins.bat --help
REM
REM Exit codes: 0 done, 1 error, 2 nothing to do, 3 restart needed, 4 requirement not met, 5 signature or checksum
REM failed, 6 refused by a safety rule (a plugin that takes part in signing in: use the console's Plugins page).
setlocal
cd /D "%~dp0"
call "%~dp0set-pentaho-env.bat" 1>&2

if not exist "%~dp0plugin-manager\lib\helix-plugins.jar" (
  echo No plugin-manager\lib\helix-plugins.jar in %~dp0: this server build does not include the Plugin Manager's command line. 1>&2
  exit /b 1
)
"%_PENTAHO_JAVA%" -jar "%~dp0plugin-manager\lib\helix-plugins.jar" --server "%~dp0pentaho-solutions\system" %*
exit /b %ERRORLEVEL%
