@echo off
REM SPDX-FileCopyrightText: 2026 CrossWalk Data
REM SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary
REM
REM Install and renew this server's Helix license from the command line (CWBA-575): the same two steps as
REM Administration > License, on the same license file, so a running server reads the result within seconds
REM (no restart).
REM
REM   helix-license.bat activate                       both steps, asking for what it needs
REM   helix-license.bat request <license key or file>  step 1: prints this server's request code
REM   helix-license.bat install <activation code or file>
REM                                                    step 2, or a renewal on its own
REM   helix-license.bat status
REM   helix-license.bat deactivate
REM
REM The license file is pentaho-solutions\system\helix-license\.helix-license unless HELIX_LICENSE_FILE names another;
REM the trusted key is license-public-key.der in that folder unless CROSSWALK_LICENSE_PUBLIC_KEY_FILE names another.
REM If the server is started with another -Dhelix.license.file, set HELIX_LICENSE_FILE to it here as well.
REM Run it as the user the server runs as, so the server can read what it writes.
REM Its messages name Helix and this script (crosswalk.license.* below), not PDI and license.sh.
setlocal
cd /D "%~dp0"
call "%~dp0set-pentaho-env.bat" 1>&2

set "JAR="
for %%f in ("%~dp0tomcat\webapps\pentaho\WEB-INF\lib\crosswalk-license-*.jar") do if not defined JAR set "JAR=%%~ff"
if not defined JAR (
  echo No crosswalk-license jar in %~dp0tomcat\webapps\pentaho\WEB-INF\lib: this server build has no license library. 1>&2
  exit /b 1
)

set "FOLDER=%~dp0pentaho-solutions\system\helix-license"
set "LICENSE_FILE_OPT="
if not defined HELIX_LICENSE_FILE set "LICENSE_FILE_OPT=-Dhelix.license.file=%FOLDER%\.helix-license"
set "KEY_FILE_OPT="
if not defined CROSSWALK_LICENSE_PUBLIC_KEY_FILE if exist "%FOLDER%\license-public-key.der" set "KEY_FILE_OPT=-Dcrosswalk.license.publicKeyFile=%FOLDER%\license-public-key.der"

if defined LICENSE_FILE_OPT if defined KEY_FILE_OPT (
  "%_PENTAHO_JAVA%" "%LICENSE_FILE_OPT%" "%KEY_FILE_OPT%" "-Dcrosswalk.license.product.name=Helix" "-Dcrosswalk.license.cli.name=helix-license.bat" "-Dcrosswalk.license.cli.windowsName=" "-Dcrosswalk.license.activationWindow=Administration > License in the console" "-Dcrosswalk.license.afterEnd=it is no longer licensed" -cp "%JAR%" com.crosswalkdata.license.cli.LicenseCli %*
  exit /b %ERRORLEVEL%
)
if defined LICENSE_FILE_OPT (
  "%_PENTAHO_JAVA%" "%LICENSE_FILE_OPT%" "-Dcrosswalk.license.product.name=Helix" "-Dcrosswalk.license.cli.name=helix-license.bat" "-Dcrosswalk.license.cli.windowsName=" "-Dcrosswalk.license.activationWindow=Administration > License in the console" "-Dcrosswalk.license.afterEnd=it is no longer licensed" -cp "%JAR%" com.crosswalkdata.license.cli.LicenseCli %*
  exit /b %ERRORLEVEL%
)
if defined KEY_FILE_OPT (
  "%_PENTAHO_JAVA%" "%KEY_FILE_OPT%" "-Dcrosswalk.license.product.name=Helix" "-Dcrosswalk.license.cli.name=helix-license.bat" "-Dcrosswalk.license.cli.windowsName=" "-Dcrosswalk.license.activationWindow=Administration > License in the console" "-Dcrosswalk.license.afterEnd=it is no longer licensed" -cp "%JAR%" com.crosswalkdata.license.cli.LicenseCli %*
  exit /b %ERRORLEVEL%
)
"%_PENTAHO_JAVA%" "-Dcrosswalk.license.product.name=Helix" "-Dcrosswalk.license.cli.name=helix-license.bat" "-Dcrosswalk.license.cli.windowsName=" "-Dcrosswalk.license.activationWindow=Administration > License in the console" "-Dcrosswalk.license.afterEnd=it is no longer licensed" -cp "%JAR%" com.crosswalkdata.license.cli.LicenseCli %*
exit /b %ERRORLEVEL%
