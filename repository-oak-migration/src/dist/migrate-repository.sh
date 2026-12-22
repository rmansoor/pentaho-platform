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
# Moves this server's repository from Jackrabbit 2 to Oak (CWBA-282). Run it with the server stopped, after a
# backup of pentaho-solutions/system/jackrabbit and the Jackrabbit 2 database (bundled server: tomcat/bin/data/hsqldb).
#
# The tool is a separate download, not part of the server zip (CWBA-661): unzip helix-repository-migration-<version>.zip
# into the server folder (the one with start-pentaho.sh), so this script sits next to set-pentaho-env.sh.
#
# Everything is read from this server folder: the source (pentaho-solutions/system/jackrabbit and jdbc/jackrabbit in
# tomcat/webapps/pentaho/META-INF/context.xml) and the target (oak.store in
# pentaho-solutions/system/repository.spring.properties). Passwords come from context.xml or are asked for.
#
#   ./migrate-repository.sh            checks, asks, migrates and verifies
#   ./migrate-repository.sh --check    the pre-flight checks only; nothing is written
#   ./migrate-repository.sh --yes      without asking (scripts)
#
# Any option of the tool can be added to override what is read here, e.g. --target-segment <dir> or
# --target-url <jdbc url> --target-user <user> (repository-oak-migration/README.md). Heap: PENTAHO_MIGRATION_XMX
# (default 4g); a repository of millions of nodes may need more.

DIR_REL=`dirname "$0"`
cd "$DIR_REL"
DIR=`pwd`

. "$DIR/set-pentaho-env.sh"
setPentahoEnv

if [ ! -d "$DIR/migrate-repository/lib" ]; then
  echo "No migrate-repository/lib in $DIR: unzip all of helix-repository-migration-<version>.zip into the server folder." >&2
  exit 2
fi
if [ ! -d "$DIR/tomcat/webapps/pentaho/WEB-INF/lib" ]; then
  echo "No tomcat/webapps/pentaho/WEB-INF/lib in $DIR: unzip helix-repository-migration-<version>.zip into the Pentaho server folder." >&2
  exit 2
fi

# the tool, then the server's own libraries (same Oak and Jackrabbit 2 as the server), then the JDBC drivers
CP="$DIR/migrate-repository/lib/*:$DIR/tomcat/webapps/pentaho/WEB-INF/lib/*:$DIR/tomcat/lib/*"

"$_PENTAHO_JAVA" -Xmx${PENTAHO_MIGRATION_XMX:-4g} -Dfile.encoding=utf8 \
  -DDI_HOME="$DIR/pentaho-solutions/system/kettle" \
  -Dlog4j2.configurationFile="$DIR/migrate-repository/log4j2.xml" \
  -classpath "$CP" \
  org.pentaho.platform.repository2.unified.jcr.backend.oak.migration.JackrabbitToOakMigration \
  --install "$DIR" ${1+"$@"}
