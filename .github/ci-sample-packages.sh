#!/bin/bash
# SPDX-FileCopyrightText: 2026 CrossWalk Data
# SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary
# CWBA-1125 (test servers): builds the three samples packages (samples-meridian-health, samples-flowboard-saas,
# samples-retail) from this checkout, for a test server of the same run, with the server zip's own packer. The layout
# comes from the CWBA-1118 tool (the JDK alone); the packer is helix-plugin-core's PackageWriter, in the zip's
# plugin-manager/lib/helix-plugins.jar (the same one the Plugin Manager reads packages with).
#
#   ci-sample-packages.sh <pentaho-server-ce zip> <out folder>
#
# The packages are unsigned (version <VERSION>-e2e): only for a throwaway server with allow-unsigned=true, as the
# smoke and e2e servers have. They are never published. Needs java, unzip and python3 (for the checker).
set -euo pipefail
ZIP=$1
OUT=$2
ROOT=$(cd "$(dirname "$0")/.." && pwd)
M="$ROOT/assemblies/pentaho-samples"
WORK=$(mktemp -d)
trap 'rm -rf "$WORK"' EXIT

fail() { echo "::error::ci-sample-packages: $*" >&2; exit 1; }

java "$M/src/main/tools/SamplePackages.java" "$M/src/main/resources/samples" "$M/src/main/packages" "$WORK/layout" >/dev/null \
  || fail "the layout tool failed"
python3 "$ROOT/.github/check-sample-packages.py" "$WORK/layout" >/dev/null || fail "the layout doesn't agree with the samples"

jar=$(unzip -Z1 "$ZIP" | grep -E '(^|/)plugin-manager/lib/helix-plugins\.jar$' | head -1)
[ -n "$jar" ] || fail "the zip has no plugin-manager/lib/helix-plugins.jar"
unzip -p "$ZIP" "$jar" > "$WORK/helix-plugins.jar"

version="$(tr -d ' \t\r\n' < "$M/src/main/packages/VERSION" | sed 's/-SNAPSHOT$//')-e2e"
# no third-party code is in a samples package: an empty bill of materials, as the console e2e's test package has
echo '{"bomFormat": "CycloneDX", "specVersion": "1.5", "components": []}' > "$WORK/bom.json"
mkdir -p "$OUT"
for manifest in "$WORK"/layout/manifests/*/helix-plugin.json; do
  id=$(basename "$(dirname "$manifest")")
  [ -d "$WORK/layout/server/$id" ] || fail "no server/$id in the layout"
  java -cp "$WORK/helix-plugins.jar" org.pentaho.helix.plugins.pkg.PackageWriter --manifest "$manifest" \
    --version "$version" --server "$WORK/layout/server/$id" --sbom "$WORK/bom.json" --out "$OUT" >/dev/null \
    || fail "PackageWriter failed for $id"
done
n=$(compgen -G "$OUT/samples-*.hpk" | wc -l)
[ "$n" -eq 3 ] || fail "$n samples packages built, not 3"
ls -1 "$OUT"/samples-*.hpk
