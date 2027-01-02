#!/usr/bin/env bash
# SPDX-FileCopyrightText: 2027 CrossWalk Data
# SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary
#
# The plugins the server zip takes that no Maven repository publishes (CWBA-933), built from pinned source into the local
# Maven repository before the platform build. Nothing is deployed.
#
#   scripts/plugin-zips.sh check                      the lock file (assemblies/plugin-sources.lock) is well formed, and each
#                                                     plugin has its version property helix.<name>.version in assemblies/pom.xml
#   scripts/plugin-zips.sh install [-- MAVEN ARGS]    check, then for each plugin: clone its repository, check out the pinned
#                                                     commit, build `-pl <modules> -am install` without tests, and verify that
#                                                     <groupId>:<artifactId>:<type> is now in the local Maven repository at the
#                                                     version the assemblies ask for. Maven args go to every mvn call, for
#                                                     example -- -s .github/ci/settings.xml -Dmaven.repo.local=/path/m2
#
# Run it after scripts/helix-bom.sh install and before the reactor build. PLUGIN_ZIPS_ROOT overrides the checkout (self-test);
# PLUGIN_ZIPS_WORK is where the sources are cloned (default target/plugin-zips).
set -euo pipefail

ROOT="${PLUGIN_ZIPS_ROOT:-$(cd "$(dirname "$0")/.." && pwd)}"
LOCK="$ROOT/assemblies/plugin-sources.lock"
die() { echo "plugin-zips: $*" >&2; exit 1; }

# the lock's plugin lines: name repository commit modules coordinates (tab-separated)
lines() { grep -v -E '^[[:space:]]*(#|$)' "$LOCK"; }

property() {   # the value of helix.<name>.version in assemblies/pom.xml, or nothing
  perl -0ne "print \$1 if m{<helix\\.\\Q$1\\E\\.version>\\s*([^<\\s]+)\\s*</helix\\.\\Q$1\\E\\.version>}" "$ROOT/assemblies/pom.xml"
}

check() {
  [ -f "$LOCK" ] || die "no $LOCK"
  local bad=0 n=0 name repo commit modules coords extra
  while IFS=$'\t' read -r name repo commit modules coords extra; do
    n=$((n + 1))
    if [ -z "$coords" ] || [ -n "${extra:-}" ]; then echo "plugin-zips: line '$name': five tab-separated fields expected" >&2; bad=1; continue; fi
    [[ "$name" =~ ^[a-z0-9][a-z0-9-]*$ ]] || { echo "plugin-zips: bad name '$name'" >&2; bad=1; }
    [[ "$repo" =~ ^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+$ ]] || { echo "plugin-zips: $name: repository '$repo' is not owner/name" >&2; bad=1; }
    [[ "$commit" =~ ^[0-9a-f]{40}$ ]] || { echo "plugin-zips: $name: '$commit' is not a full commit hash" >&2; bad=1; }
    [[ "$modules" =~ ^[A-Za-z0-9_.,/:-]+$ ]] || { echo "plugin-zips: $name: bad module list '$modules'" >&2; bad=1; }
    [[ "$coords" =~ ^[A-Za-z0-9_.-]+:[A-Za-z0-9_.-]+:[a-z]+$ ]] || { echo "plugin-zips: $name: '$coords' is not groupId:artifactId:type" >&2; bad=1; }
    [ -n "$(property "$name")" ] || { echo "plugin-zips: $name: no <helix.$name.version> in assemblies/pom.xml" >&2; bad=1; }
  done < <(lines)
  [ "$n" -gt 0 ] || die "no plugin in $LOCK"
  [ "$bad" -eq 0 ] || exit 1
  echo "plugin-zips: $n pinned plugin(s), each with its version property"
}

install() {
  check
  local work="${PLUGIN_ZIPS_WORK:-$ROOT/target/plugin-zips}" name repo commit modules coords g a t v repo_dir m2
  mkdir -p "$work"
  m2=""
  for arg in "$@"; do case "$arg" in -Dmaven.repo.local=*) m2="${arg#-Dmaven.repo.local=}" ;; esac; done
  m2="${m2:-$HOME/.m2/repository}"
  while IFS=$'\t' read -r name repo commit modules coords; do
    IFS=: read -r g a t <<< "$coords"
    v="$(property "$name")"
    repo_dir="$work/$name"
    rm -rf "$repo_dir"
    git init -q "$repo_dir"
    git -C "$repo_dir" fetch -q --depth 1 "https://github.com/$repo.git" "$commit"
    git -C "$repo_dir" checkout -q --detach FETCH_HEAD
    [ "$(git -C "$repo_dir" rev-parse HEAD)" = "$commit" ] || die "$name: fetched $(git -C "$repo_dir" rev-parse HEAD), not $commit"
    echo "plugin-zips: $name from $repo at $commit"
    mvn -B -ntp -f "$repo_dir/pom.xml" "$@" -Dhelix.ci -DskipTests -Djacoco.skip=true -pl "$modules" -am install
    local file="$m2/${g//.//}/$a/$v/$a-$v.$t"
    [ -f "$file" ] || die "$name: $g:$a:$t:$v is not in $m2 after the build (is $v the version commit $commit builds?)"
    echo "plugin-zips: $g:$a:$t:$v installed, sha256 $(shasum -a 256 "$file" | cut -d' ' -f1)"
  done < <(lines)
}

cmd="${1:-}"; shift || true
case "$cmd" in
  check) check ;;
  install) [ "${1:-}" = "--" ] && shift; install "$@" ;;
  *) die "usage: plugin-zips.sh check | install [-- MAVEN ARGS]" ;;
esac
