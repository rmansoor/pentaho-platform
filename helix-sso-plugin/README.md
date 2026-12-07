# Helix SSO plugin

Optional drop-in plugin (`system/helix-sso/`) for OpenID Connect sign-in. Not part of Helix CE.
Configuration: `src/main/plugin/sso.properties` (every setting is documented there).

## Test harness (CWBA-292)

1. Start the test identity provider (Keycloak in Docker on `127.0.0.1:8180`, realm `helix`):

       HELIX_URL=http://localhost:8080 src/test/keycloak/keycloak.sh up

   Users, password `<name>-e2e-pw`: `alice` (group helix-analysts), `carol` (helix-admins) and
   `suzy` (helix-analysts; same name as the sample server's local user, so SSO must refuse her).
   `keycloak.sh down` removes the container; `keycloak.sh secret` prints the client secret.

2. Install the plugin on the server and point it at Keycloak in `system/helix-sso/sso.properties`:

       sso.registrations=keycloak
       sso.registration.keycloak.display-name=Keycloak
       sso.registration.keycloak.issuer-uri=http://localhost:8180/realms/helix
       sso.registration.keycloak.client-id=helix-server
       sso.registration.keycloak.client-secret=env:HELIX_SSO_KEYCLOAK_SECRET
       sso.role-map.helix-admins=Administrator
       sso.role-map.helix-analysts=Business Analyst,Report Author

   Start the server with `export HELIX_SSO_KEYCLOAK_SECRET="$(src/test/keycloak/keycloak.sh secret)"`.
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

Re-creating the realm (`down`, then `up`) gives every Keycloak user a new subject. SSO names are
bound to the subject that first used them, so remove the old users first (Administration > Users >
Single sign-on users, or `DELETE /pentaho/plugin/helix-sso/api/users/<name>`).
