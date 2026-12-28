#!/bin/bash
# SPDX-FileCopyrightText: 2026 CrossWalk Data
# SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary
# CWBA-692 (decision N1): a server zip with Helix plugin packages installed in it, the way an administrator installs
# them: with the zip's own Plugin Manager command line (CWBA-564), the server stopped, install and then apply. The Plugin Manager writes
# state.json, installed/<id>/helix-plugin.json and its history as for any install, so the plugins can be upgraded,
# rolled back or removed later. A broken package fails here, not at the first start.
#
#   bundle-helix-plugins.sh <pentaho-server-ce zip> <folder of .hpk files> <output zip>
#
# Copies of the packages go to pentaho-solutions/system/.plugin-manager/bundled/, with bundled/bundled.json listing
# each one (id, version, file, sha256), so a site without internet can reinstall or roll back without a download.
# provides.json is not changed: it states the server, not its plugins.
#
# SWITCHED OFF for public builds. The public zip ships no bundled plugins until packages are signed (CWBA-615) and
# the license lock exists: the server-ce publish job refuses to run with a non-empty HELIX_BUNDLED_PLUGINS, and
# check-public-zip.py fails a zip that has a bundled folder.
#
# Unsigned or untrusted packages are refused by the Plugin Manager, as on any server. HELIX_ALLOW_UNSIGNED=true lets
# them in for a test build only: the script then prints a banner, sets allow-unsigned=true just for the install, and
# removes it again, so the output zip refuses unsigned packages like any other.
set -uo pipefail

ZIP=$1
PACKAGES=$2
OUT=$3
ALLOW_UNSIGNED=${HELIX_ALLOW_UNSIGNED:-false}

fail() { echo "::error title=Bundled plugins::$*"; exit 1; }

[ -f "$ZIP" ] || fail "no server zip at $ZIP"
compgen -G "$PACKAGES/*.hpk" >/dev/null || fail "no .hpk files in $PACKAGES"
case "$OUT" in /*) ;; *) OUT="$PWD/$OUT" ;; esac
[ ! -e "$OUT" ] || fail "$OUT already exists"

if [ "$ALLOW_UNSIGNED" = true ]; then
  cat <<'EOF'
::warning title=UNSIGNED TEST BUILD::Unsigned plugin packages are allowed into this zip. It is for tests only and must never be published.
##########################################################################################
##                                                                                      ##
##   UNSIGNED TEST BUILD: the bundled plugin packages are NOT signed.                   ##
##   This zip is for tests only. It must never be published or given to anyone.        ##
##                                                                                      ##
##########################################################################################
EOF
elif [ "$ALLOW_UNSIGNED" != false ]; then
  fail "HELIX_ALLOW_UNSIGNED must be true or false, not '$ALLOW_UNSIGNED'"
fi

WORK=$(mktemp -d) || fail "cannot make a work folder"
trap 'rm -rf "$WORK"' EXIT
unzip -q "$ZIP" -d "$WORK" || fail "cannot unzip $ZIP"
SRV="$WORK/pentaho-server"
SYSTEM="$SRV/pentaho-solutions/system"
PM="$SYSTEM/.plugin-manager"
[ -f "$SRV/plugin-manager/lib/helix-plugins.jar" ] || fail "the zip has no plugin-manager/lib/helix-plugins.jar (CWBA-564)"
[ -f "$PM/provides.json" ] || fail "the zip has no .plugin-manager/provides.json (CWBA-554)"
[ ! -e "$PM/bundled" ] || fail "the zip already has a .plugin-manager/bundled folder"
PROVIDES_BEFORE=$(sha256sum "$PM/provides.json" | cut -d' ' -f1)
PROPS="$PM/plugin-manager.properties"
[ ! -e "$PROPS" ] || fail "the zip already has a plugin-manager.properties; this script would overwrite it"

if [ "$ALLOW_UNSIGNED" = true ]; then
  printf '# bundle-helix-plugins.sh, an unsigned test build only: removed again before the zip is written\nallow-unsigned=true\n' \
    > "$PROPS" || fail "cannot write $PROPS"
fi

# The zip's command line, called as helix-plugins.sh calls it. Not through helix-plugins.sh itself: apply refuses while
# any process names the server folder on its command line, and the wrapper script's own does.
JAVA=${JAVA:-java}
cli() {  # prints the command line's output, returns its exit code
  local out code
  out=$("$JAVA" -jar "$SRV/plugin-manager/lib/helix-plugins.jar" --server "$SYSTEM" "$@" 2>&1); code=$?
  grep -v DEBUG <<< "$out"
  return $code
}

# install: 0 done, 3 staged (applied below); anything else is a refused package
mkdir -p "$PM/bundled" || fail "cannot make $PM/bundled"
entries=()
for p in "$PACKAGES"/*.hpk; do
  file=$(basename "$p")
  abs="$(cd "$(dirname "$p")" && pwd)/$file"
  manifest=$(unzip -p "$abs" helix-plugin.json) || fail "$file has no helix-plugin.json"
  id=$(jq -er .id <<< "$manifest") || fail "$file: no id in helix-plugin.json"
  version=$(jq -er .version <<< "$manifest") || fail "$file: no version in helix-plugin.json"
  [[ "$id" =~ ^[a-z0-9][a-z0-9.-]*$ && "$version" =~ ^[A-Za-z0-9][A-Za-z0-9.+-]*$ ]] \
    || fail "$file: unexpected id or version ($id $version)"
  echo "Bundling $id $version ($file)"
  cli install --yes "$abs"; code=$?
  [ "$code" = 0 ] || [ "$code" = 3 ] || fail "helix-plugins.sh install $file exited $code: see above"
  copy="$id-$version.hpk"
  [ ! -e "$PM/bundled/$copy" ] || fail "two packages for $id $version"
  cp "$abs" "$PM/bundled/$copy" || fail "cannot copy $file"
  entries+=( "$(jq -cn --arg id "$id" --arg v "$version" --arg f "$copy" --arg s "$(sha256sum "$abs" | cut -d' ' -f1)" \
    '{id: $id, version: $v, file: $f, sha256: $s}')" )
done

# apply with the server stopped: 0 done, 2 nothing to do, 3 restart needed (the zip has never started); 4, 5, 6 fail
cli apply; code=$?
case "$code" in 0|2|3) ;; *) fail "helix-plugins.sh apply exited $code: see above" ;; esac
cli status; code=$?
[ "$code" = 2 ] || fail "after apply, helix-plugins.sh status exited $code, not 2 (nothing waiting): see above"

for e in "${entries[@]}"; do
  id=$(jq -r .id <<< "$e"); version=$(jq -r .version <<< "$e")
  got=$(jq -r --arg id "$id" '.plugins[$id].version // empty' "$PM/state.json") || fail "cannot read state.json"
  [ "$got" = "$version" ] || fail "state.json has $id ${got:-missing}, expected $version"
done
# The install recorded the build machine's file path and user; the zip says where its packages came from instead:
# source bundled:<copy in bundled/>, by and installedBy "bundled"
files=$(printf '%s\n' "${entries[@]}" | jq -s 'map({(.id): ("bundled:" + .file)}) | add')
jq --argjson files "$files" '
  .plugins |= with_entries(if $files[.key] then .value += {source: $files[.key], installedBy: "bundled"} else . end)
  | .history |= map(if $files[.id] then . + {source: $files[.id], by: "bundled"} else . end)' \
  "$PM/state.json" > "$WORK/state.json" && mv "$WORK/state.json" "$PM/state.json" || fail "cannot rewrite state.json"
! grep -q 'file:' "$PM/state.json" || fail "state.json still names a build file path"

printf '%s\n' "${entries[@]}" | jq -s --arg made "$(date -u +%Y-%m-%dT%H:%M:%SZ)" \
  '{schema: 1, made: $made, note: "Copies of the plugin packages installed in this zip (CWBA-692), for reinstalling or rolling back without a download.", packages: .}' \
  > "$PM/bundled/bundled.json" || fail "cannot write bundled.json"

# leave nothing a fresh server must not have: no test setting, no lock, no leftovers of the install
rm -f "$PROPS" "$PM/lock"
rm -rf "$PM/work" "$PM/uploads"
[ -z "$(ls -A "$PM/pending" 2>/dev/null)" ] || fail "something is still pending in .plugin-manager/pending"
[ -z "$(ls -A "$PM/failed" 2>/dev/null)" ] || fail "something failed: see .plugin-manager/failed"
[ "$(sha256sum "$PM/provides.json" | cut -d' ' -f1)" = "$PROVIDES_BEFORE" ] || fail "provides.json changed"

(cd "$WORK" && zip -q -r -X "$OUT" pentaho-server) || fail "cannot write $OUT"
echo "Wrote $OUT with: $(jq -r '[.packages[] | "\(.id) \(.version)"] | join(", ")' "$PM/bundled/bundled.json")"
