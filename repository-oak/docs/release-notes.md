# Release notes: Jackrabbit Oak is the default repository (CWBA-181)

## What changed

- **New installs keep the repository in Apache Jackrabbit Oak**, on Oak's file store in
  `pentaho-solutions/system/jackrabbit/oak` (`backend=oak`, `oak.store=segment` in `repository.spring.properties`).
  For an external database, set `oak.store=document` and point `jdbc/jackrabbit` at it.
- **Jackrabbit 2 is still supported** with `backend=jackrabbit2`, for servers not migrated yet and for going back.
- **The migration tool**: `migrate-repository.sh` / `.bat` moves a Jackrabbit 2 repository into Oak with the server
  stopped, and verifies the copy. Since CWBA-661 it is a separate download, `helix-repository-migration-<version>.zip`,
  unzipped into the server folder (see below).

## Upgrading

- A server upgraded **with its own `repository.spring.properties`** stays on Jackrabbit 2: files from before this
  release have no `backend` line, and no line means Jackrabbit 2.
- A server upgraded **with the new `repository.spring.properties`** (`backend=oak`) whose content is still in
  Jackrabbit 2 **does not start empty**: it stops and says how to migrate (`./migrate-repository.sh`), or to set
  `backend=jackrabbit2` to stay on Jackrabbit 2.
- Migrating: stop the server, back up `pentaho-solutions/system/jackrabbit` and the Jackrabbit 2 database, run
  `./migrate-repository.sh --check`, then `./migrate-repository.sh`, then set the settings it prints and start.

## Going back

Set `backend=jackrabbit2` and restart: the migration leaves Jackrabbit 2's data as it was. Content created or changed
on Oak since the migration is not carried back.

## Why

Customers report Jackrabbit 2 slowing down and running out of memory as repositories grow. In the benchmark
(CWBA-125), Jackrabbit 2 could not serve 2,000,000 objects in a 12 GB heap, while Oak kept its heap flat and kept
folder listings and saves well under a second at 500,000 objects. Whole-tree walks are slower on Oak at that size.

See `repository-oak/docs/admin-guide.md` for the settings, the upgrade and rollback steps, and operations.

## Also in this release (Oak)

- Versions of node-data files (PDI shared objects, transformations, jobs) keep their data on Oak (CWBA-124); existing
  repositories take the node-type update at startup.
- Studio files (`.xview`, `.xtable`, `.xboard`) can be imported (CWBA-283).
- The server logs through log4j2 on every start (a second SLF4J binding is gone).

## Security: the repository admin's name is reserved (CWBA-183)

The name the repository uses for its own admin login (`repositoryAdminUsername`, `pentahoRepoAdmin` by default) can no
longer belong to a user. On Oak, a user with that name would have signed in to the repository as its admin.

- Creating a user with that name, in any case or tenant, fails with "The user name … is reserved for the
  repository".
- Signing in with that name is refused for every source of users: the built-in user store, LDAP, JDBC, SSO, bearer
  tokens and trusted-proxy requests. The sign-in is refused (DisabledException) or the request gets 403, and the
  server logs a WARN from `ReservedUserNameAuthenticationProvider` or `ReservedUserNameFilter`.
- **Before upgrading**, check your directory (LDAP, Active Directory, JDBC, SSO provider) for an account named
  `pentahoRepoAdmin` in any case, and rename it: after the upgrade it can't sign in. The repository's own logins are
  unaffected.

## Jackrabbit 2 retired: the server runs Oak only (CWBA-182)

This follows the release above, in which Oak became the default and Jackrabbit 2 stayed available for going back.

- **`backend=jackrabbit2` is refused.** The server stops at startup and says how to move the content to Oak. A
  `repository.spring.properties` with no `backend` line now means Oak, not Jackrabbit 2.
- **Content still in Jackrabbit 2 is never lost or hidden.** Oak still refuses to start empty over it, and the
  migration tool (`./migrate-repository.sh`, `.bat` on Windows) still reads Jackrabbit 2 and moves it into Oak.
- **Going back** means running the previous release with `backend=jackrabbit2`: the migration leaves Jackrabbit 2's
  directory and tables as they were. Content created or changed on Oak since is not carried back.
- **The WAR no longer has `jackrabbit-core`.** The migration tool brings its own, in `migrate-repository/lib`. A plugin that used Jackrabbit 2's internal classes
  (`org.apache.jackrabbit.core.*`) has to stop doing so; the JCR API and `org.apache.jackrabbit.api` are still there.
- **Before upgrading** a server that is still on Jackrabbit 2, migrate it on the previous release first, or run the
  migration tool from this release with the server stopped.

## The migration tool is a separate download (CWBA-661)

- **The server zip no longer contains the Jackrabbit 2 → Oak migration tool.** It is its own download,
  `helix-repository-migration-<version>.zip`, next to the server zip. Only servers upgraded from a release that ran on
  Jackrabbit 2 need it: unzip it into the server folder, then run `./migrate-repository.sh` as before
  (admin guide, "Upgrading a server that holds Jackrabbit 2 content").
- **Why:** the tool used Apache's `oak-upgrade` jar, which carries old copies of Netty, Tika, Guava, Jackson, logback,
  nimbus-jose-jwt, reactor-netty and the Azure SDK; security scanners flagged twelve known vulnerabilities in it
  (CWBA-661 and linked). The download ships only Oak's upgrade classes (`pentaho-platform-repository-oak-upgrade`) and
  runs on the server's own libraries, so none of those copies ship anywhere.
- **Logging** of the tool is now `migrate-repository/log4j2.xml` (it was `logback.xml`).

## Repository sessions are closed when they leave the cache (CWBA-369)

- On Oak, sessions that left the session cache stayed open until the server stopped. They are now closed once nobody
  uses them, at most about 30 seconds later on a busy server; an idle server closes them with its next request.
- `cache-size` and `cache-ttl` in `repository.spring.properties` now apply. They were read but ignored, so a server
  always ran with 100 sessions and 300 seconds. **Check these two values before upgrading** if you ever changed them.
- A transaction started inside another repository call no longer closes the session that call is using.

## Single sign-on: Google sign-in needs company accounts (CWBA-414)

- With `allowed-domains` set, the SSO plugin now accepts only accounts that a Google Workspace of those domains runs. A
  **personal Google account made with a company address is refused**; until now it was accepted, also after its owner
  had left the company. `gmail.com` in the list allows personal Gmail accounts, and `*` any Google account, as before.
- **After upgrading,** people who signed in with such an account must use their company account. An administrator has to
  remove their SSO user first, because Helix sees a different account with the same name. Remove the SSO users of people
  who have left too: that also ends their access tokens. See *Upgrading* in the Google part of
  `helix-sso-plugin/docs/admin-guide.md`.
- Other identity providers are not affected.

## Single sign-on: roles from several Microsoft Entra tenants (CWBA-402)

Only for Entra registrations that let several tenants in (two or more ids in `allowed-tenants`, or `*`).

**Before you upgrade**, add `sso.registration.<id>.admin-tenants=<your tenant id>` to `system/helix-sso/sso.properties`.
Earlier versions ignore the line. Without it, **everyone who signs in through that registration loses their administrator
roles**, your own administrators included; local administrator accounts are not affected and can add the line later.
Check that you can sign in with one. `pentaho.log` has an error at start-up with the line to add.

- Administrator roles in the role map count only for tenants in `admin-tenants`. That includes every role with the
  *Administer Security* permission.
- **`allowed-tenants=*` gives less than before:** a tenant you haven't named gets only `sso.default-role`, not the role
  map. List the tenants that should keep it beside the `*`: `allowed-tenants=*,<tenant id>`.
- New: a role map for one tenant, `sso.registration.<id>.tenant-role-map.<tenant id>.<group>`.
- The rules also apply to the roles kept from earlier sign-ins, which schedules and access tokens use.
- Registrations with one tenant, and other identity providers, are not affected. See *Roles from several tenants* in
  `helix-sso-plugin/docs/admin-guide.md`.

## Single sign-on: API bearer tokens from Entra, Cognito and Google (CWBA-356)

- With `bearer-audience` set, the API also accepts Entra's version 1.0 access tokens, tokens from several Entra tenants,
  Cognito access tokens and Google-signed ID tokens. See *What to set for each IdP* in
  `helix-sso-plugin/docs/admin-guide.md`.
- **Check before you upgrade, if services call the API with the IdP's tokens:**
  - A token counts as a service's own only if the IdP says so. For Keycloak, the token needs its
    `preferred_username` (`service-account-<client id>`), which the standard `profile` scope adds.
  - Entra and Cognito **ID tokens** are refused: send access tokens.
