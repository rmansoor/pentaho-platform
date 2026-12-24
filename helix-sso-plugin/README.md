# Helix SSO plugin

Optional drop-in plugin (`system/helix-sso/`) for OpenID Connect sign-in. Not part of Helix CE.
Configuration: `src/main/plugin/sso.properties` (every setting is documented there). As shipped it sets up
no identity provider and no role map, so SSO is off until an administrator adds one; the test harness below
writes its own settings.

Guides, in English and [German](docs/admin-guide.de.md): [administrator guide](docs/admin-guide.md) (install, IdP registration, every setting,
migration, troubleshooting) and [user guide](docs/user-guide.md) (signing in, access tokens for
desktop and command-line tools).

## Test harness (CWBA-292)

1. Start the test identity provider (Keycloak in Docker on `127.0.0.1:8180`, realm `helix`):

       HELIX_URL=http://localhost:8080 src/test/keycloak/keycloak.sh up

   Users (their passwords are in the realm template, for tests only): `alice` (group helix-analysts), `carol` (helix-admins) and
   `suzy` (helix-analysts; same name as the sample server's local user, so SSO must refuse her).
   `keycloak.sh down` removes the container; `keycloak.sh secret` prints the client secret.
   `KEYCLOAK_PORT` and `KEYCLOAK_CONTAINER` run a second one beside it. Give the same values to `down`,
   so you don't remove someone else's container, and use the port in `issuer-uri`.

2. Install the plugin on the server and start the server with
   `export HELIX_SSO_KEYCLOAK_SECRET="$(src/test/keycloak/keycloak.sh secret)"`. The browser checks (step 3) add
   the provider and role map below through the settings API before they run, and remove them afterwards. To
   sign in by hand, or for the bearer-token checks, write them into `system/helix-sso/sso.properties` yourself:

       sso.registrations=keycloak
       sso.registration.keycloak.display-name=Keycloak
       sso.registration.keycloak.issuer-uri=http://localhost:8180/realms/helix
       sso.registration.keycloak.client-id=helix-server
       sso.registration.keycloak.client-secret=env:HELIX_SSO_KEYCLOAK_SECRET
       sso.role-map.helix-admins=Administrator
       sso.role-map.helix-analysts=Business Analyst,Report Author

   The analysts' roles need Create Content for the scheduling check (a default Report Author can't
   save output).

3. Run the browser checks (`helix-console/e2e-sso/sso.spec.ts`), with a local administrator as the
   break-glass account:

       cd helix-console
       HELIX_URL=http://localhost:8080 HELIX_ADMIN_USER=admin HELIX_ADMIN_PASSWORD=... npm run e2e:sso

   They cover the sign-in button, sign-in with roles and home folder, sign-out ending the Keycloak
   session, refusal of a local account's name, the page shown for an unavailable provider,
   break-glass sign-in, the admin users endpoint, and a report scheduled by an SSO user that runs
   while they are signed out (about 2 minutes; the output is deleted afterwards).

   Some checks write to the server: one schedules a report, one makes an access token, and one adds an
   identity provider to `sso.properties`. On a server people use, leave out the first and last of these,
   and don't put the test realm's users on a server others can reach.

### Signing in with a private key (CWBA-357)

The realm's client `helix-server-key` takes a signed statement instead of a secret. `keycloak.sh up` makes its
key (`.client-key.p12`, opened with the client secret; git-ignored). To check it against the running Keycloak,
from Keycloak's sign-in page to the tokens, and with a key Keycloak doesn't know:

    mvn test -Dtest=ClientKeysKeycloakTest -Dsso.keycloak.issuer=http://localhost:8180/realms/helix -Dsso.keycloak.helix=http://localhost:8080

Use the `HELIX_URL` that Keycloak was started with. Without the issuer the test is skipped.

### Bearer tokens on the API (CWBA-294)

The realm also has `helix-automation` (a service account: client credentials) and `helix-cli` (a
test-only public client that allows the password grant). Both put `helix-server` in the token's
audience. To check bearer tokens:

    sso.registration.keycloak.bearer-audience=helix-server
    sso.registration.keycloak.service-account.helix-automation=svc-automation

`svc-automation` must be a Helix user, such as a local user with the roles the service needs; the
service acts as that user. Run the browser checks with
`HELIX_SSO_AUTOMATION_SECRET="$(src/test/keycloak/keycloak.sh secret automation)"` to include the
bearer check; without it, that check is skipped. A user's own access token works only after that
user has signed in to Helix through the provider once.

`BearerTokensKeycloakTest` checks the same against a running Keycloak without a Helix server: run it with the
`-Dsso.keycloak.issuer` shown above.

Re-creating the realm (`down`, then `up`) gives every Keycloak user a new subject. SSO names are
bound to the subject that first used them, so remove the old users first (Administration > Users >
Single sign-on users, or `DELETE /pentaho/plugin/helix-sso/api/users/<name>`).
