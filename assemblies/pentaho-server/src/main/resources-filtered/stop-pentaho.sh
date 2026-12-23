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



### ====================================================================== ###
##                                                                          ##
##  Pentaho Stop Script                                                     ##
##                                                                          ##
### ====================================================================== ###

DIR_REL=`dirname "$0"`
cd "$DIR_REL"
DIR=`pwd`
#cd -

. "$DIR/set-pentaho-env.sh"

setPentahoEnv "$DIR/jre"

# CWDI-330: the bundled worker stops first, so the pipelines it runs can finish while the server still answers it
TRAY_LAUNCHER="$DIR/tray/lib/helix-tray-launcher.jar"
if [ -f "$TRAY_LAUNCHER" ]; then
  "$_PENTAHO_JAVA" -jar "$TRAY_LAUNCHER" stop-worker "$DIR"
fi

cd "$DIR/tomcat/bin"
JAVA_HOME=$_PENTAHO_JAVA_HOME
sh shutdown.sh

# then Tray, and the launcher that watched both
if [ -f "$TRAY_LAUNCHER" ]; then
  "$_PENTAHO_JAVA" -jar "$TRAY_LAUNCHER" stop "$DIR"
fi
