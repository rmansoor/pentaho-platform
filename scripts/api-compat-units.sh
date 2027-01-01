#!/usr/bin/env bash
# SPDX-FileCopyrightText: 2026 CrossWalk Data
# SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary
#
# API compatibility report for the platform's release units (CWBA-1307, report only). Compares the jars of two builds of
# the platform, the base branch (baseline) and the pull request, module by module with scripts/api-compat.sh (japicmp),
# and names the smallest version bump each unit needs. No unit has a release yet and no snapshot of the default branch is
# published, so the baseline is the base branch built from source; the report says so. Never fails: always exit 0.
#
#   scripts/api-compat-units.sh BASE_DIR NEW_DIR      both directories are checkouts built with `mvn package -DskipTests`
#   env: API_PR_LABEL (bump:major|minor|patch|none, optional), API_OUT (default api-compat-out), API_BASE_NAME (shown in the report)
# Units as in versions/README.md. mondrian-jakarta is left out: its classes are Mondrian's, moved to jakarta names, not ours.
set -uo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"
base=${1:?usage: api-compat-units.sh BASE_DIR NEW_DIR}; new=${2:?usage: api-compat-units.sh BASE_DIR NEW_DIR}
out=${API_OUT:-api-compat-out}; summary=${GITHUB_STEP_SUMMARY:-/dev/null}; mkdir -p "$out"

UNITS=(helix-platform-api helix-platform-server helix-security-web)
modules_of() {
  case "$1" in
    helix-platform-api) echo api:pentaho-platform-api ;;
    helix-platform-server) echo core:pentaho-platform-core repository:pentaho-platform-repository \
      repository-jackrabbit2:pentaho-platform-repository-jackrabbit2 repository-oak:pentaho-platform-repository-oak \
      repository-oak-upgrade:pentaho-platform-repository-oak-upgrade repository-oak-migration:pentaho-platform-repository-oak-migration \
      extensions:pentaho-platform-extensions ;;
    helix-security-web) echo helix-security-web:helix-security-web helix-security-web-plugin:helix-security-web-plugin ;;
  esac
}
rank() { case "$1" in MAJOR|major) echo 3;; MINOR|minor) echo 2;; PATCH|patch) echo 1;; *) echo 0;; esac; }
name_of_rank() { case "$1" in 3) echo MAJOR;; 2) echo MINOR;; 1) echo PATCH;; *) echo NONE;; esac; }
jar_in() { # dir module artifact
  ls "$1/$2/target/$3"-*.jar 2>/dev/null | grep -vE -- '-(sources|javadoc|tests|classes)\.jar$' | head -1
}

rows=""; overall=0
{
  echo "### API compatibility of the platform units (report only)"
  echo
  echo "Baseline: ${API_BASE_NAME:-the base branch}, built from source (no release of a unit exists and no default-branch snapshot is published). Compared with the jars of this pull request. Excluded: \`*.internal\` and \`*.impl\` packages; mondrian-jakarta (Mondrian's classes)."
  echo
  echo "| Unit | Module | Smallest version bump the difference needs |"
  echo "|---|---|---|"
} > "$out/summary.md"
for u in "${UNITS[@]}"; do
  urank=0
  for m in $(modules_of "$u"); do
    mod=${m%%:*}; art=${m##*:}
    oldj=$(jar_in "$base" "$mod" "$art"); newj=$(jar_in "$new" "$mod" "$art")
    if [ -z "$oldj" ] || [ -z "$newj" ]; then
      echo "| $u | $mod | not compared: no jar in the $([ -z "$oldj" ] && echo base || echo pull request) build |" >> "$out/summary.md"; continue
    fi
    # one download of japicmp for all modules
    mkdir -p "$out/$mod"; [ ! -f "$out/japicmp.jar" ] || cp "$out/japicmp.jar" "$out/$mod/japicmp-0.23.1.jar"
    line=$(API_OUT="$out/$mod" GITHUB_STEP_SUMMARY=/dev/null API_NAME="$mod" API_BASELINE_JAR="$oldj" API_NEW_JAR="$newj" \
           API_PR_LABEL="" bash "$HERE/api-compat.sh" 2>&1 | tee -a "$out/log.txt" | grep '^api-compat ' | head -1)
    [ -f "$out/japicmp.jar" ] || [ ! -f "$out/$mod/japicmp-0.23.1.jar" ] || cp "$out/$mod/japicmp-0.23.1.jar" "$out/japicmp.jar"
    lvl=$(echo "$line" | sed -n 's/^api-compat [^:]*: \([A-Z]*\).*/\1/p')
    if [ -z "$lvl" ]; then echo "| $u | $mod | not compared: the check could not run (see the log) |" >> "$out/summary.md"; continue; fi
    echo "| $u | $mod | $lvl |" >> "$out/summary.md"
    r=$(rank "$lvl"); [ "$r" -le "$urank" ] || urank=$r
  done
  rows="$rows| **$u** | | **$(name_of_rank "$urank")** |"$'\n'
  [ "$urank" -le "$overall" ] || overall=$urank
done
{
  echo
  echo "| Unit | | Smallest bump for the unit (highest of its modules) |"
  echo "|---|---|---|"
  printf '%s' "$rows"
  echo
  echo "MAJOR = an incompatible change (binary or source), MINOR = additions only, PATCH = compatible changes inside existing members, NONE = no API difference (a change still needs at least a PATCH release). The full japicmp reports are in the artifact api-compat-report."
  if [ -n "${API_PR_LABEL:-}" ]; then
    if [ "$(rank "$API_PR_LABEL")" -ge "$overall" ]; then echo; echo "The label \`$API_PR_LABEL\` covers the highest bump above."
    else echo; echo "The label \`$API_PR_LABEL\` is lower than the highest bump above (\`$(name_of_rank "$overall")\`). Report only: nothing fails."; fi
  fi
} >> "$out/summary.md"
cat "$out/summary.md" >> "$summary"
echo "api-compat-units: highest bump $(name_of_rank "$overall")"
exit 0
