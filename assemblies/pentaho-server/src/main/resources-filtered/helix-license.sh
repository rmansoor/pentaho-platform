#!/bin/sh
# SPDX-FileCopyrightText: 2026 CrossWalk Data
# SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary
#
# Install and renew this server's Helix license from the command line (CWBA-575): the same two steps as
# Administration > License, on the same license file, so a running server reads the result within seconds
# (no restart).
#
#   ./helix-license.sh activate                       both steps, asking for what it needs
#   ./helix-license.sh request <license key or file>  step 1: prints this server's request code
#   ./helix-license.sh install <activation code or file>
#                                                     step 2, or a renewal on its own
#   ./helix-license.sh status
#   ./helix-license.sh deactivate
#
# The license file is pentaho-solutions/system/helix-license/.helix-license unless HELIX_LICENSE_FILE names another;
# the trusted key is license-public-key.der in that folder unless CROSSWALK_LICENSE_PUBLIC_KEY_FILE names another.
# If the server is started with another -Dhelix.license.file, set HELIX_LICENSE_FILE to it here as well.
# Run it as the user the server runs as, so the server can read what it writes.

DIR_REL=`dirname "$0"`
cd "$DIR_REL"
DIR=`pwd`

. "$DIR/set-pentaho-env.sh"
setPentahoEnv >&2  # its DEBUG lines to stderr, so a request code can be piped on

JAR=`ls "$DIR"/tomcat/webapps/pentaho/WEB-INF/lib/crosswalk-license-*.jar 2>/dev/null | head -n 1`
if [ -z "$JAR" ]; then
  echo "No crosswalk-license jar in $DIR/tomcat/webapps/pentaho/WEB-INF/lib: this server build has no license library." >&2
  exit 1
fi

FOLDER="$DIR/pentaho-solutions/system/helix-license"
set -- com.crosswalkdata.license.cli.LicenseCli ${1+"$@"}
# its messages name Helix and this script, not PDI and license.sh
set -- "-Dcrosswalk.license.product.name=Helix" "-Dcrosswalk.license.cli.name=./helix-license.sh" \
  "-Dcrosswalk.license.cli.windowsName=helix-license.bat" \
  "-Dcrosswalk.license.activationWindow=Administration > License in the console" \
  "-Dcrosswalk.license.afterEnd=it is no longer licensed" "$@"
if [ -z "$CROSSWALK_LICENSE_PUBLIC_KEY_FILE" ] && [ -f "$FOLDER/license-public-key.der" ]; then
  set -- "-Dcrosswalk.license.publicKeyFile=$FOLDER/license-public-key.der" "$@"
fi
if [ -z "$HELIX_LICENSE_FILE" ]; then
  set -- "-Dhelix.license.file=$FOLDER/.helix-license" "$@"
fi

"$_PENTAHO_JAVA" -cp "$JAR" "$@"
