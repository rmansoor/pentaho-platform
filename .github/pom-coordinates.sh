#!/bin/bash
# SPDX-FileCopyrightText: 2026 CrossWalk Data
# SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary
# Prints one coordinate (groupId, artifactId or version) of a POM without a parent, such as the plugin zip POMs that
# pentaho-kettle's server-jars build writes (CWBA-1133).   .github/pom-coordinates.sh <pom.xml> <groupId|artifactId|version>
set -euo pipefail
pom="${1:?pom}"; what="${2:?groupId, artifactId or version}"
case "$what" in groupId|artifactId|version) ;; *) echo "pom-coordinates.sh: unknown coordinate '$what'" >&2; exit 2 ;; esac
grep -q '<parent>' "$pom" && { echo "pom-coordinates.sh: $pom has a parent; only POMs without one are read" >&2; exit 2; }
# the project's own element: the first of its name (a POM without a parent has its coordinates before anything else)
sed -n "s:.*<$what>\([^<]*\)</$what>.*:\1:p" "$pom" | head -1
