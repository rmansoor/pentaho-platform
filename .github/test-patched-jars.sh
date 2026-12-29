#!/bin/bash
# SPDX-FileCopyrightText: 2026 CrossWalk Data
# SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary
# Test only: puts a patched library from a pull request's build into this server build, so the change gets a full
# helix-e2e run before it merges (CWBA-1013). Never for a published zip.
#
#   test-patched-jars.sh install   before the Maven build: fetch each jar, install it in the local Maven repository
#   test-patched-jars.sh check <zip>  after it: every copy in the zip is that jar; prints the zip name suffix
#
# PATCHED_JAR_RUNS is "name=run id[,name=run id]". A jar comes only from a green run of the repository's own server-jars
# workflow, checked by repository and workflow (never a URL). Needs GH_TOKEN, EVENT_NAME, PUBLISH; writes
# $RUNNER_TEMP/test-patched-jars.txt ("name sha256 label sha7" per jar) for the check.
set -euo pipefail

# name -> "repository Maven-group label" (the label goes in the zip name); add a library here to allow it
known() {
  case "$1" in
    pentaho-scheduler-core) echo "rmansoor/pentaho-scheduler-plugin pentaho scheduler" ;;
    *) return 1 ;;
  esac
}
KNOWN_NAMES=pentaho-scheduler-core
WORKFLOW=.github/workflows/server-jars.yml
LIST="$RUNNER_TEMP/test-patched-jars.txt"

install() {
  if [ "${EVENT_NAME:-}" != workflow_dispatch ]; then
    echo "::error title=patched_jar_runs refused::Test jars only in a run started by hand (workflow_dispatch), never on a push."
    exit 1
  fi
  if [ "${PUBLISH:-false}" = true ]; then
    echo "::error title=patched_jar_runs refused::A published build takes its libraries from the registry. Run with publish off."
    exit 1
  fi
  version=$(python3 -c "import xml.etree.ElementTree as E; r = E.parse('pom.xml').getroot(); print(r.find('{http://maven.apache.org/POM/4.0.0}version').text)")
  : > "$LIST"
  {
    echo "### Test only: patched libraries from pull request builds"
    echo "This zip is not a release: it has jars that have not been merged."
  } >> "$GITHUB_STEP_SUMMARY"
  IFS=',' read -ra pairs <<< "$PATCHED_JAR_RUNS"
  for pair in "${pairs[@]}"; do
    pair=$(echo "$pair" | tr -d '[:space:]')
    [ -n "$pair" ] || continue
    name=${pair%%=*}
    id=${pair#*=}
    if [ "$name" = "$pair" ] || ! entry=$(known "$name"); then
      echo "::error title=patched_jar_runs::'$pair' is not name=run id with a known name ($KNOWN_NAMES)"
      exit 1
    fi
    read -r repo group label <<< "$entry"
    if ! [[ "$id" =~ ^[0-9]+$ ]]; then
      echo "::error title=patched_jar_runs::'$id' is not a run id"
      exit 1
    fi
    run=$(gh api "repos/$repo/actions/runs/$id" --jq '[.repository.full_name, .path, .conclusion, .head_sha, .head_branch, (.head_repository.full_name // "-")] | @tsv')
    IFS=$'\t' read -r runrepo path conclusion sha branch headrepo <<< "$run"
    if [ "$runrepo" != "$repo" ] || [ "$path" != "$WORKFLOW" ]; then
      echo "::error title=patched_jar_runs::Run $id is $runrepo $path, not $repo $WORKFLOW"
      exit 1
    fi
    # a pull request from a fork builds the fork's code in our repository's run: only our own branches
    if [ "$headrepo" != "$repo" ]; then
      echo "::error title=patched_jar_runs::Run $id built $headrepo, not $repo: no jars from forks"
      exit 1
    fi
    if [ "$conclusion" != success ]; then
      echo "::error title=patched_jar_runs::Run $id of $repo did not succeed ($conclusion)"
      exit 1
    fi
    dir="$RUNNER_TEMP/test-jars/$name"
    rm -rf "$dir"
    gh run download "$id" -R "$repo" -n server-jars -D "$dir"
    jar="$dir/$name.jar"
    [ -s "$jar" ] || { echo "::error title=patched_jar_runs::Run $id has no $name.jar"; exit 1; }
    sum=$(sha256sum "$jar" | cut -d' ' -f1)
    echo "Test jar $name from $repo run $id ($branch, ${sha:0:7}): sha256 $sum"
    .github/ci-mvn.sh -B -ntp -q org.apache.maven.plugins:maven-install-plugin:3.1.3:install-file \
      -Dfile="$jar" -DgroupId="$group" -DartifactId="$name" -Dversion="$version" -Dpackaging=jar -DgeneratePom=true
    echo "$name $sum $label ${sha:0:7}" >> "$LIST"
    echo "- $name from $repo run $id ($branch, ${sha:0:7}), sha256 \`$sum\`" >> "$GITHUB_STEP_SUMMARY"
  done
  [ -s "$LIST" ] || { echo "::error title=patched_jar_runs::No jar named"; exit 1; }
}

check() {
  zip=$1
  suffix=''
  while read -r name sum label sha7; do
    found=0
    while read -r entry; do
      got=$(unzip -p "$zip" "$entry" | sha256sum | cut -d' ' -f1)
      if [ "$got" != "$sum" ]; then
        echo "::error title=patched_jar_runs::$entry in the zip is not the test jar ($got, expected $sum)" >&2
        exit 1
      fi
      found=$((found + 1))
    done < <(unzip -Z1 "$zip" | grep -E "/$name-[0-9][^/]*\.jar$")
    [ "$found" -gt 0 ] || { echo "::error title=patched_jar_runs::The zip has no $name jar" >&2; exit 1; }
    echo "- $name: $found copies in the zip are the test jar" >> "$GITHUB_STEP_SUMMARY"
    suffix="$suffix-test-$label-$sha7"
  done < "$LIST"
  echo "$suffix"
}

case "${1:-}" in
  install) install ;;
  check) check "$2" ;;
  *) echo "usage: $0 install | check <zip>" >&2; exit 2 ;;
esac
