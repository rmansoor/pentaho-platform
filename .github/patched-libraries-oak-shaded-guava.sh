#!/bin/bash
# SPDX-FileCopyrightText: 2026 CrossWalk Data
# SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary
# Builds Oak's oak-shaded-guava 2.8.0 with Guava 33.7.2 (CWBA-666) into ./jars/oak-shaded-guava.jar and .pom, the pom
# carrying the Helix-owned groupId org.pentaho.helix.patched (artifactId, version and the jar are Oak's). Used by the
# patched-libraries publish and dry-run jobs; run it from their working folder.
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
mkdir -p jars build-oak-shaded-guava
cp "$here/patched-libraries/oak-shaded-guava/pom.xml" build-oak-shaded-guava/
(cd build-oak-shaded-guava && "$here/ci-mvn.sh" -B -ntp -DskipTests package)
cp build-oak-shaded-guava/target/oak-shaded-guava-2.8.0.jar jars/oak-shaded-guava.jar
cp build-oak-shaded-guava/dependency-reduced-pom.xml jars/oak-shaded-guava.pom
perl -0pi -e 's{(\n\s*<artifactId>oak-shaded-guava</artifactId>)}{\n  <groupId>org.pentaho.helix.patched</groupId>$1}' jars/oak-shaded-guava.pom
grep -q '<groupId>org.pentaho.helix.patched</groupId>' jars/oak-shaded-guava.pom
guava=$(unzip -p jars/oak-shaded-guava.jar META-INF/maven/com.google.guava/guava/pom.properties | sed -n 's/^version=//p')
[ "$guava" = "33.7.2-jre" ] || { echo "::error::oak-shaded-guava bundles Guava $guava, not 33.7.2-jre"; exit 1; }
echo "- oak-shaded-guava 2.8.0 with Guava $guava \`$(sha256sum < jars/oak-shaded-guava.jar | cut -c1-16)\`" >> "${GITHUB_STEP_SUMMARY:-/dev/null}"
