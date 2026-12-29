#!/bin/bash
# SPDX-FileCopyrightText: 2026 CrossWalk Data
# SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary
# CWBA-502: the server zip bundles pentaho:data-access-plugin (assemblies/pentaho-solutions). Its CI
# (rmansoor/data-access, data-access.yml) builds and tests the plugin on every push to master and keeps the zip as a
# build artifact, but publishes nothing to the Maven registry. The registry's copy was published by hand on 28 November,
# so without this the zip shipped that one, which the console of the same zip can't save datasets with.
#
#   .github/ci-data-access-plugin.sh install          before the build: the newest green build of data-access master,
#                                                      installed into the local Maven repository (newer than the
#                                                      registry's snapshot, so the assembly takes it)
#   .github/ci-data-access-plugin.sh check <zip>      after the build: the server zip holds exactly that build
#
# Needs gh with GH_TOKEN (the workflow's own token reads the public repository's artifacts), and the Maven settings of
# .github/actions/maven for install.
set -euo pipefail

REPO=rmansoor/data-access
WORKFLOW=data-access.yml
STATE="${RUNNER_TEMP:-/tmp}/ci-data-access-plugin"
JAR_IN_ZIP='data-access/lib/pentaho-bi-platform-data-access-*.jar'

jar_sum() { # <zip> <glob inside it>: sha256 of the one entry matching the glob
  local zip=$1 glob=$2 entry
  entry=$(unzip -Z1 "$zip" | grep -E "$(sed 's/\./\\./g; s/\*/.*/g' <<< "$glob")\$" | head -1)
  [ -n "$entry" ] || { echo "::error::No $glob in $zip" >&2; return 1; }
  unzip -p "$zip" "$entry" | sha256sum | cut -d' ' -f1
}

# sourced (for a test): only the functions above
[[ "${BASH_SOURCE[0]}" == "$0" ]] || return 0

case "${1:-}" in
  install)
    branch=$(gh repo view "$REPO" --json defaultBranchRef --jq .defaultBranchRef.name)
    read -r id sha < <(gh run list -R "$REPO" --workflow "$WORKFLOW" --branch "$branch" --status success --event push \
      --limit 1 --json databaseId,headSha --jq '.[0] | "\(.databaseId) \(.headSha)"')
    [ -n "${id:-}" ] || { echo "::error::No green $WORKFLOW build of $REPO@$branch"; exit 1; }
    rm -rf "$STATE" && mkdir -p "$STATE"
    gh run download "$id" -R "$REPO" -n "data-access-plugin-$sha" -D "$STATE/dl"
    zip=$(find "$STATE/dl" -name 'data-access-plugin-*.zip' | head -1)
    [ -f "$zip" ] || { echo "::error::No data-access-plugin zip in run $id"; exit 1; }
    # Maven prints its errors to stdout too: keep the output, so a failure here says why instead of exiting silently
    if ! .github/ci-mvn.sh -B -ntp -q -N help:evaluate -Dexpression=project.version -DforceStdout > "$STATE/version.out" 2>&1; then
      tail -60 "$STATE/version.out"
      echo "::error::Could not read the project version (help:evaluate failed, output above)"
      exit 1
    fi
    version=$(tail -1 "$STATE/version.out")
    .github/ci-mvn.sh -B -ntp -N install:install-file -Dfile="$zip" -DgroupId=pentaho -DartifactId=data-access-plugin \
      -Dversion="$version" -Dpackaging=zip -DgeneratePom=true
    jar_sum "$zip" "$JAR_IN_ZIP" > "$STATE/jar.sha256"
    echo "$REPO@$branch run $id ($sha)" > "$STATE/source"
    echo "data-access-plugin $version: $(cat "$STATE/source")" | tee -a "${GITHUB_STEP_SUMMARY:-/dev/null}"
    # the newest green build isn't always master's head: newer builds may have failed (even only at their upload)
    head=$(gh api "repos/$REPO/commits/$branch" --jq .sha)
    if [ "$head" != "$sha" ]; then
      note="The zip gets data-access ${sha:0:10}, the newest green build; $REPO@$branch is at ${head:0:10}, whose build failed or hasn't finished"
      echo "::warning title=Older data-access build::$note"
      echo "**Warning:** $note." >> "${GITHUB_STEP_SUMMARY:-/dev/null}"
    fi
    ;;
  check)
    server=${2:?usage: $0 check <server zip>}
    [ -f "$STATE/jar.sha256" ] || { echo "::error::Run '$0 install' before the build"; exit 1; }
    want=$(cat "$STATE/jar.sha256")
    got=$(jar_sum "$server" "pentaho-server/pentaho-solutions/system/$JAR_IN_ZIP")
    if [ "$got" != "$want" ]; then
      echo "::error title=Stale data-access plugin::The zip's data-access jar ($got) isn't the build from $(cat "$STATE/source") ($want)"
      exit 1
    fi
    echo "The zip's data-access plugin is $(cat "$STATE/source")"
    ;;
  *)
    echo "usage: $0 install | check <server zip>" >&2
    exit 2
    ;;
esac
