#!/bin/bash
# SPDX-FileCopyrightText: 2026 CrossWalk Data
# SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary
#
# CWBA-1118: writes ../packages/earlier-versions.txt, the SHA-256 of every version that git has of each file of the
# three demo businesses' folders and of the models at the top of the samples. SamplePackages.java puts a package's lines into its samples.json ("earlierVersions"),
# so the samples importer can adopt the files a server imported from an earlier samples.zip and nobody changed since
# (design: Confluence 7799913, section 9). Run it after a change to the samples is committed, and commit the result:
# the build can't run it, its checkout has no history.
#
#   assemblies/pentaho-samples/src/main/tools/earlier-versions.sh [<commit>]     (default HEAD)
set -euo pipefail
cd "$(git rev-parse --show-toplevel)"
REV="${1:-HEAD}"
SAMPLES=assemblies/pentaho-samples/src/main/resources/samples
OUT=assemblies/pentaho-samples/src/main/packages/earlier-versions.txt
FOLDERS=("public/Meridian Health" "public/Flowboard SaaS" "public/Retail")
tmp=$(mktemp); trap 'rm -f "$tmp"' EXIT
args=(); for f in "${FOLDERS[@]}"; do args+=("$SAMPLES/$f"); done
# CWBA-1431: the analysis and metadata models at the top of the samples too, so a catalog or model a server imported
# from an earlier samples.zip can be adopted as well (SamplePackages.java keys them "catalog:<name>", "domain:<id>")
while IFS= read -r -d '' m; do args+=("$m"); done < <(git ls-tree -z --name-only "$REV" -- "$SAMPLES/" | grep -zE '\.(mondrian\.xml|xmi)$')
git rev-list "$REV" -- "${args[@]}" | while read -r c; do
  git ls-tree -r -z "$c" -- "${args[@]}" | while IFS= read -r -d '' line; do
    blob=$(cut -d' ' -f3 <<< "${line%%$'\t'*}")
    path="${line#*$'\t'}"
    printf '%s %s\n' "$(git cat-file blob "$blob" | shasum -a 256 | cut -d' ' -f1)" "${path#$SAMPLES/}"
  done
done | sort -u -k2 -k1 > "$tmp"
{ echo "# Written by src/main/tools/earlier-versions.sh from $(git rev-parse --short "$REV"): every version git has of the"
  echo "# demo businesses' files (sha256 path). Don't edit; run the script again."
  cat "$tmp"; } > "$OUT"
echo "$(grep -vc '^#' "$OUT") versions of $(grep -v '^#' "$OUT" | cut -d' ' -f2- | sort -u | wc -l | tr -d ' ') files -> $OUT"
