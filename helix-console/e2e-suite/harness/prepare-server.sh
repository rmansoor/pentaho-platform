#!/bin/bash
# SPDX-FileCopyrightText: 2026 CrossWalk Data
# SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary
# CWBA-982: settings the e2e suite needs on a fresh server, run with the server folder before the start.
# Used by server.sh (local) and helix-e2e.yml (CI). E2E_ALSO_PREPARE: another such command to run after this one
# (the single sign-on variant's e2e-sso/prepare-server.sh).
set -euo pipefail
SRV=${1:?usage: prepare-server.sh <pentaho-server folder>}
# the HTTP port of the first live (not commented out) HTTP/1.1 connector
port=$(python3 -I - "$SRV/tomcat/conf/server.xml" <<'PY'
import re, sys
xml = re.sub(r'<!--.*?-->', '', open(sys.argv[1]).read(), flags=re.S)
for c in re.findall(r'<Connector\b[^>]*>', xml):
    if 'HTTP/1.1' in c:
        m = re.search(r'\bport="(\d+)"', c)
        if m:
            print(m.group(1)); break
PY
)
[ -n "$port" ] || { echo "prepare-server.sh: no HTTP port in server.xml" >&2; exit 1; }

# pages on this server may talk to an embedded dashboard (the embedding test in specs/dashboards.spec.ts)
dash="$SRV/pentaho-solutions/system/studio-dashboards/settings.xml"
if [ -f "$dash" ]; then
  sed -i.bak "s#<embed-host-origins></embed-host-origins>#<embed-host-origins>http://localhost:$port</embed-host-origins>#" "$dash"
  rm -f "$dash.bak"
  grep -q "<embed-host-origins>http://localhost:$port</embed-host-origins>" "$dash" || echo "prepare-server.sh: embed-host-origins was already set; left as it is" >&2
fi

if [ -n "${E2E_ALSO_PREPARE:-}" ]; then
  $E2E_ALSO_PREPARE "$SRV"
fi
