#!/bin/bash
# SPDX-FileCopyrightText: 2026 CrossWalk Data
# SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary
# Downloads the green server-jars push build of each helix/11.1 head into ./jars and checks that every jar and zip the
# patched-libraries workflow publishes is there. Used by its publish and dry-run jobs; needs GH_TOKEN, PLUGIN_ZIPS and
# OWN_PLUGIN_ZIPS.
set -euo pipefail
for repo in pentaho-reporting pentaho-metadata mondrian pentaho-kettle pentaho-scheduler-plugin pentaho-platform-plugin-reporting; do
  head=$(gh api "repos/rmansoor/$repo/commits/helix%2F11.1" --jq .sha)
  # event=push: a pull request's build is not published, whatever its branch is called
  id=$(gh api "repos/rmansoor/$repo/actions/workflows/server-jars.yml/runs?event=push&status=success&head_sha=$head" \
    --jq '[.workflow_runs[] | select(.head_branch == "helix/11.1")][0].id // empty')
  [ -n "$id" ] || { echo "::error::rmansoor/$repo has no green server-jars build of helix/11.1 at $head"; exit 1; }
  gh run download "$id" -R "rmansoor/$repo" -n server-jars -D jars
  echo "- rmansoor/$repo $head (run $id)" >> "$GITHUB_STEP_SUMMARY"
done
ls -l jars
# CWBA-1203: kettle-core's tests jar, published with it (pentaho-platform-repository tests with it)
[ -s jars/kettle-core-tests.jar ] || { echo "::error::kettle-core-tests.jar is missing from pentaho-kettle's server-jars build"; exit 1; }
for a in classic-core classic-extensions-olap4j classic-extensions-xpath classic-extensions-kettle legacy-charts libdocbundle pentaho-metadata mondrian kettle-core kettle-engine kettle-ui-swt pdi-pur-plugin-core pentaho-scheduler-core classic-core-platform-plugin; do
  [ -s "jars/$a.jar" ] && [ -s "jars/$a.pom" ] || { echo "::error::$a is missing from the builds"; exit 1; }
done
for z in $PLUGIN_ZIPS; do
  [ -s "jars/$z.zip" ] && [ -s "jars/$z.pom" ] || { echo "::error::$z is missing from the builds"; exit 1; }
done
# CWBA-1133: our own plugin zips, whose pom carries their group and version (checked here, so a bad pom fails before
# anything is published)
for z in ${OWN_PLUGIN_ZIPS:-}; do
  [ -s "jars/$z.zip" ] && [ -s "jars/$z.pom" ] || { echo "::error::$z is missing from the builds"; exit 1; }
  g=$(bash "$(dirname "$0")/pom-coordinates.sh" "jars/$z.pom" groupId)
  v=$(bash "$(dirname "$0")/pom-coordinates.sh" "jars/$z.pom" version)
  a=$(bash "$(dirname "$0")/pom-coordinates.sh" "jars/$z.pom" artifactId)
  [ "$a" = "$z" ] || { echo "::error::jars/$z.pom names artifact '$a'"; exit 1; }
  [ -n "$g" ] && [ -n "$v" ] || { echo "::error::jars/$z.pom has no groupId or version"; exit 1; }
  echo "- $z: $g:$z:$v" >> "$GITHUB_STEP_SUMMARY"
done
# CWBA-1401: the scheduler plugin zip (system/scheduler-plugin), from pentaho-scheduler-plugin's build
[ -s jars/pentaho-scheduler-plugin.zip ] && [ -s jars/pentaho-scheduler-plugin.pom ] || {
  echo "::error::pentaho-scheduler-plugin (the plugin zip) is missing from pentaho-scheduler-plugin's server-jars build"; exit 1; }
# CWBA-749: the reporting plugin's web package (system/reporting), from pentaho-platform-plugin-reporting's build
[ -s jars/classic-core-platform-plugin-package.zip ] && [ -s jars/classic-core-platform-plugin-package.pom ] || {
  echo "::error::classic-core-platform-plugin-package is missing from the builds"; exit 1; }
