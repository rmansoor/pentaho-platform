#!/bin/bash
# SPDX-FileCopyrightText: 2026 CrossWalk Data
# SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary
# Builds a test plugin package (.hpk) that declares two permissions, for plugin-permissions-live.spec.ts (CWBA-1114,
# CWBA-1130, CWBA-1131). Live check 2026-12-31 (group M2).
#
#   permission-test-plugin.sh <server folder> <out folder> <id> <version> [permission prefix] [replaces id] [key.pem]
#
# <prefix>.use  "Use the permission test plugin", default role Report Author; guards the area (perspective <id>.area)
#               and GET/POST of /plugin/<id>/api (POST runs).
# <prefix>.design "Design with the permission test plugin", no default role (administrators only); guards the
#               Administration panel and the other methods of /plugin/<id>/api. The New item opens plugin/<id>/api/new.
# Labels in de, es, fr and zh-CN. The package is built with the server's own PackageWriter (plugin-manager/lib); with a
# key (an EC P-256 private key in PEM) it is signed as cosign sign-blob signs SHA256SUMS. A server takes a package
# signed with a key only when that key is in its .plugin-manager/trusted-keys.json, or an unsigned one with
# allow-unsigned=true: test servers only.
set -euo pipefail
SRV=$1 OUT=$2 ID=$3 V=$4 P=${5:-ptest} REPLACES=${6:-} KEY=${7:-}
work=$(mktemp -d); trap 'rm -rf "$work"' EXIT
mkdir -p "$work/server/resources" "$OUT"
echo "<html><body>Permission test plugin $ID $V</body></html>" > "$work/server/resources/index.html"
cat > "$work/server/plugin.xml" <<XML
<plugin title="$ID" name="$ID">
  <perspective id="$ID.area" title="Permission test area" layout-priority="901" content-url="content/$ID/resources/index.html"/>
  <overlays>
    <overlay id="admin.perspective.overlay.$ID" priority="901">
      <treechildren id="adminCatTreeChildren">
        <treeitem id="$ID-panel" container="false" command="mantleXulHandler.loadAdminContent('$ID-panel', 'content/$ID/resources/index.html')">
          <treerow><treecell label="Permission test panel"/></treerow>
        </treeitem>
      </treechildren>
    </overlay>
    <overlay id="startup.$ID" priority="901">
      <menubar id="newmenu">
        <menuitem id="$ID-new" label="Permission test item" command="mantleXulHandler.openUrl('Permission test item','Permission test item','plugin/$ID/api/new')"/>
      </menubar>
    </overlay>
  </overlays>
  <static-paths><static-path url="/$ID/resources" localFolder="resources"/></static-paths>
</plugin>
XML
python3 - "$work/helix-plugin.json" "$ID" "$V" "$P" "$REPLACES" <<'PY'
import json, sys
path, id_, v, p, replaces = sys.argv[1:]
use, design = p + '.use', p + '.design'
m = {
  "manifestVersion": 1, "id": id_, "name": "Permission test plugin", "version": v, "vendor": "Helix", "kind": "server",
  "license": "none", "requires": {"helix": ">=1.0.0 <2.0.0", "java": 17}, "data": [{"root": "system", "path": id_ + "-data"}],
  "permissions": [
    {"id": use, "name": "Use the permission test plugin", "defaultRoles": ["Report Author"],
     "labels": {"de": "Testplugin verwenden", "es": "Usar el plugin de prueba", "fr": "Utiliser le plugin de test", "zh-CN": "使用测试插件"}},
    {"id": design, "name": "Design with the permission test plugin",
     "labels": {"de": "Mit dem Testplugin gestalten", "es": "Diseñar con el plugin de prueba", "fr": "Concevoir avec le plugin de test", "zh-CN": "使用测试插件设计"}}],
  "provides": {
    "menus": [{"id": id_ + ".area", "guards": {"view": use}},
              {"id": "admin.perspective.overlay." + id_, "guards": {"view": design}}],
    "restPaths": [{"path": "/plugin/" + id_ + "/api", "guards": {"view": use, "run": use, "edit": design}, "methods": {"POST": "run"}}]},
}
if replaces:
  m["replaces"] = [replaces]
json.dump(m, open(path, "w"), indent=1, ensure_ascii=False)
PY
echo '{"bomFormat": "CycloneDX", "specVersion": "1.5", "components": []}' > "$work/sbom.json"
java -cp "$SRV/plugin-manager/lib/helix-plugins.jar" org.pentaho.helix.plugins.pkg.PackageWriter \
  --manifest "$work/helix-plugin.json" --server "$work/server" --sbom "$work/sbom.json" --out "$OUT" >/dev/null
hpk="$(cd "$OUT" && pwd)/$ID-$V.hpk"
if [ -n "$KEY" ]; then
  key="$(cd "$(dirname "$KEY")" && pwd)/$(basename "$KEY")"
  (cd "$work" && unzip -q "$hpk" SHA256SUMS \
    && openssl dgst -sha256 -sign "$key" SHA256SUMS | base64 | tr -d '\n' > SHA256SUMS.sig && zip -q "$hpk" SHA256SUMS.sig)
fi
echo "$hpk"
