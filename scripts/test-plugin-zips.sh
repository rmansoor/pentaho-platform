#!/usr/bin/env bash
# SPDX-FileCopyrightText: 2027 CrossWalk Data
# SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary
# Self-test of scripts/plugin-zips.sh check (CWBA-933): the lock file and the assemblies' version properties agree, in
# this checkout and in broken copies. No network, no Maven.
set -euo pipefail
here="$(cd "$(dirname "$0")/.." && pwd)"
t="$(mktemp -d)"; trap 'rm -rf "$t"' EXIT
check() { PLUGIN_ZIPS_ROOT="$1" "$here/scripts/plugin-zips.sh" check >/dev/null 2>&1; }
expect_fail() { if check "$1"; then echo "expected a failure: $2"; exit 1; fi; }
check "$here" || { echo "this checkout fails the check"; PLUGIN_ZIPS_ROOT="$here" "$here/scripts/plugin-zips.sh" check; exit 1; }
fresh() { rm -rf "$t/r"; mkdir -p "$t/r/assemblies"; cp "$here/assemblies/plugin-sources.lock" "$here/assemblies/pom.xml" "$t/r/assemblies/"; }
fresh; perl -pi -e 's/\t[0-9a-f]{40}\t/\tmain\t/ if !/^#/' "$t/r/assemblies/plugin-sources.lock"
expect_fail "$t/r" "a branch name instead of a commit"
fresh; perl -pi -e 's/\t([0-9a-f]{39})[0-9a-f]\t/\t$1\t/ if !/^#/ && !$done++' "$t/r/assemblies/plugin-sources.lock"
expect_fail "$t/r" "a short commit"
fresh; perl -pi -e 's/helix\.scheduler-plugin\.version/helix.other.version/g' "$t/r/assemblies/pom.xml"
expect_fail "$t/r" "no version property for a plugin"
fresh; printf 'bad line\n' >> "$t/r/assemblies/plugin-sources.lock"
expect_fail "$t/r" "a line without five fields"
fresh; perl -pi -e 's#\trmansoor/data-access\t#\trmansoor/data-access;x\t# if !/^#/' "$t/r/assemblies/plugin-sources.lock"
expect_fail "$t/r" "a repository that is not owner/name"
echo "plugin-zips self-test ok"
