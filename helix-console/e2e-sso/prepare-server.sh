#!/bin/bash
# SPDX-FileCopyrightText: 2026 CrossWalk Data
# SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary
# CWBA-974: points a stopped test server's Helix SSO plugin at the test Keycloak (helix-sso-plugin/src/test/keycloak),
# with what the settings API can't set: the bearer audience and the service account for the bearer-token check. The
# client secret is read on the server from HELIX_SSO_KEYCLOAK_SECRET, which the server must be started with.
#
#   HELIX_KEYCLOAK_URL=http://localhost:8180 prepare-server.sh <pentaho-server folder>
set -euo pipefail
SRV=$1
[ -n "${HELIX_KEYCLOAK_URL:-}" ] || { echo "set HELIX_KEYCLOAK_URL" >&2; exit 1; }
KEYCLOAK=${HELIX_KEYCLOAK_URL%/}
PROPS="$SRV/pentaho-solutions/system/helix-sso/sso.properties"
[ -f "$PROPS" ] || { echo "no $PROPS: install the helix-sso plugin first" >&2; exit 1; }
! grep -q '^sso.registrations=' "$PROPS" || { echo "$PROPS already has providers; not changing it" >&2; exit 1; }
cat >> "$PROPS" <<PROPS

# test identity provider of the e2e checks (CWBA-974)
sso.registrations=keycloak
sso.registration.keycloak.display-name=Keycloak
sso.registration.keycloak.issuer-uri=$KEYCLOAK/realms/helix
sso.registration.keycloak.client-id=helix-server
sso.registration.keycloak.client-secret=env:HELIX_SSO_KEYCLOAK_SECRET
sso.registration.keycloak.bearer-audience=helix-server
sso.registration.keycloak.service-account.helix-automation=svc-automation
sso.role-map.helix-admins=Administrator
sso.role-map.helix-analysts=Business Analyst,Report Author
PROPS
echo "helix-sso: provider keycloak at $KEYCLOAK/realms/helix"
