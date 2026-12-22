#!/bin/sh
# ******************************************************************************
#
# Pentaho
#
# Copyright (C) 2024 - 2026 by Pentaho Canada Inc. : http://www.pentaho.com
#
# Use of this software is governed by the Business Source License included
# in the LICENSE.TXT file.
#
# Change Date: 2030-06-15
# ******************************************************************************
#
# The Plugin Manager's command line for this server, offline mode (CWBA-564): it works on this server's
# pentaho-solutions/system, so run install, upgrade, remove and rollback with the server stopped (they apply at the
# next start); apply only while the server is stopped.
#
#   ./helix-plugins.sh list
#   ./helix-plugins.sh install my-plugin-1.0.0.hpk
#   ./helix-plugins.sh plan
#   ./helix-plugins.sh --help
#
# Exit codes: 0 done, 1 error, 2 nothing to do, 3 restart needed, 4 requirement not met, 5 signature or checksum
# failed, 6 refused by a safety rule (a plugin that takes part in signing in: use the console's Plugins page).

DIR_REL=`dirname "$0"`
cd "$DIR_REL"
DIR=`pwd`

. "$DIR/set-pentaho-env.sh"
setPentahoEnv >&2  # its DEBUG lines to stderr, so --json output stays clean

if [ ! -f "$DIR/plugin-manager/lib/helix-plugins.jar" ]; then
  echo "No plugin-manager/lib/helix-plugins.jar in $DIR: this server build does not include the Plugin Manager's command line." >&2
  exit 1
fi

"$_PENTAHO_JAVA" -jar "$DIR/plugin-manager/lib/helix-plugins.jar" --server "$DIR/pentaho-solutions/system" ${1+"$@"}
