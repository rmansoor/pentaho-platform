#!/bin/bash
# SPDX-FileCopyrightText: 2026 CrossWalk Data
# SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary
# CWBA-985: points the helix-tray plugin (Administration > Tray) at the Tray that comes with the server (CWDI-330).
#
#   tray-connect.sh <pentaho-server folder>
#
# Run after the first start: Tray's launcher makes its tokens then (tray/data/secrets.properties, owner-only). The admin
# token is copied into helix-tray/tray.properties without being printed, and that file is made owner-only too. The
# plugin reads its settings at each request, so no restart is needed. Without the helix-tray plugin, nothing is done.
set -euo pipefail
SRV=${1:?usage: tray-connect.sh <pentaho-server folder>}
props="$SRV/pentaho-solutions/system/helix-tray/tray.properties"
secrets="$SRV/tray/data/secrets.properties"
bundled="$SRV/tray/bundled.properties"
[ -f "$props" ] || { echo "tray-connect.sh: the helix-tray plugin is not installed; nothing to do"; exit 0; }
[ -f "$secrets" ] || { echo "tray-connect.sh: no $secrets (has the server started once?)" >&2; exit 1; }
port=$(sed -n 's/^tray.port=//p' "$bundled")
[ -n "$port" ] || { echo "tray-connect.sh: no tray.port in $bundled" >&2; exit 1; }
python3 -I - "$props" "$secrets" "$port" <<'PY'
import os, re, sys
props, secrets, port = sys.argv[1:4]
token = next((l.split('=', 1)[1].strip() for l in open(secrets) if l.startswith('admin-token=')), '')
if not token:
    sys.exit("tray-connect.sh: no admin-token in the Tray's secrets")
text = open(props).read()
for key, value in (('tray.enabled', 'true'), ('tray.url', f'http://127.0.0.1:{port}'), ('tray.adminToken', token)):
    text, n = re.subn(rf'^{re.escape(key)}=.*$', lambda m: f'{key}={value}', text, flags=re.M)
    if n == 0:
        text += f'\n{key}={value}\n'
fd = os.open(props, os.O_WRONLY | os.O_TRUNC)
os.write(fd, text.encode())
os.close(fd)
os.chmod(props, 0o600)
PY
echo "tray-connect.sh: helix-tray uses the bundled Tray on 127.0.0.1:$port"
