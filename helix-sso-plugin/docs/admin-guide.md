# Helix single sign-on: administrator guide

*[Deutsch](admin-guide.de.md)*

The Helix SSO plugin lets people sign in to Helix through your organisation's identity provider
(IdP) using OpenID Connect: Keycloak, Microsoft Entra ID, Okta, Auth0, Google and others. It also
gives desktop and command-line tools a way in (personal access tokens), and lets services call the
REST API with the IdP's own tokens.

Nothing else about Helix changes. Local accounts keep working, and a local administrator can always
sign in with a password (the "break-glass" account) when the IdP is down or misconfigured.

Managing SSO users (Administration > Users), the SSO settings (Administration > Single sign-on) and
making access tokens (user menu > Access tokens) are screens of the Helix console at
`/pentaho/console/`, which is part of the server. Administrators can also use
[REST calls](#managing-sso-users-with-rest-calls), for scripts.

- [What changes for users](#what-changes-for-users)
- [Install the plugin](#install-the-plugin)
- [Register Helix at the identity provider](#register-helix-at-the-identity-provider)
- [Configure the plugin: every setting](#configure-the-plugin-every-setting)
- [Roles and permissions](#roles-and-permissions)
- [Moving an existing site to SSO](#moving-an-existing-site-to-sso)
- [Managing SSO users](#managing-sso-users)
- [Access tokens](#access-tokens)
- [Services calling the API with IdP tokens](#services-calling-the-api-with-idp-tokens)
- [Troubleshooting](#troubleshooting)
- [Security notes](#security-notes)

## What changes for users

- The sign-in page shows **Sign in with &lt;provider&gt;** above a folded password form. People
  sign in at the IdP and come back signed in to Helix, with roles mapped from their IdP groups.
- Signing out of Helix also signs them out of the IdP.
- Their home folder, schedules and sharing work as for any Helix user. Scheduled reports run while
  they are signed out.
- For Spoon, Kitchen, Pan, Report Designer and the import/export tools they make an access token in
  the console (user menu > **Access tokens**) and use it as the password. See the
  [user guide](user-guide.md).

## Install the plugin

The plugin is not part of the Helix CE server zip.

1. Get `helix-sso-plugin-<version>.zip`:
   - **From CI (simplest):** every run of the *Helix SSO* workflow on `helix-rebrand` attaches it
     as the artifact `helix-sso-plugin`. Download it from the run's page, or with
     `gh run download <run id> -R rmansoor/pentaho-platform -n helix-sso-plugin`. GitHub keeps
     artifacts for 90 days.
   - **Build it:** `mvn -o package -pl extensions,helix-sso-plugin -DskipTests` from a checkout of the
     same branch as your server. This needs every Pentaho dependency already in your local Maven
     repository (`-o`); an online build also needs access to the Pentaho package registry
     (`PACKAGES_READ_TOKEN`, see `.github/ci-maven-settings.sh`).
2. Stop the server, and unzip it into `pentaho-solutions/system/`, which creates
   `system/helix-sso/`.
3. Add an identity provider: in the console (Administration > Single sign-on) once the server runs,
   or in `system/helix-sso/sso.properties` (below). As shipped, the file sets up no identity
   provider and maps no group to a role, so single sign-on stays off and the sign-in page shows only
   the password form until you add one.
4. Start the server and look in `tomcat/logs/pentaho.log` for one line per identity provider:

   ```
   INFO  [...SsoAuthenticationMethods] SSO sign-in method published: AuthenticationMethod{id='keycloak', ...}
   ```

   Then open `https://<server>/pentaho/Login`: it should show **Sign in with &lt;display name&gt;**.
   A mistake in `sso.properties` stops the plugin at start-up, with a message naming the property
   (and no "published" line).

**Upgrading by hand:** the zip carries the shipped `sso.properties`, without your providers. Keep a
copy of `system/helix-sso/sso.properties` before you unzip a new version, and put it back before you
start the server. The Plugin Manager does this for you when it upgrades the plugin.

To remove SSO, stop the server and delete `system/helix-sso/`. The users it recorded stay in the
repository under `/etc/helix-sso` until you remove them (see [Managing SSO users](#managing-sso-users)).

## Register Helix at the identity provider

Every IdP needs the same four things. `<server>` is the address people use for Helix, such as
`https://bi.example.com`, and `<id>` is the name you give the IdP in `sso.registrations`.

| What | Value |
| --- | --- |
| Application type | Web application, confidential, authorization code flow |
| Redirect URI | `https://<server>/pentaho/login/oauth2/code/<id>` |
| Post-logout redirect URI | `https://<server>/pentaho/index.jsp` |
| Scopes | `openid profile email` |

You also need a **groups claim** in the ID token, so roles can be mapped.

Helix builds both addresses from the one in the browser. If people reach Helix by more than one host name
or port, register each. Also set `fully-qualified-server-url` in `system/server.properties` to the main one.

### Keycloak

1. In your realm: **Clients > Create client**. Pick OpenID Connect, client ID `helix-server`, and
   turn **Client authentication** on.
2. **Valid redirect URIs:** `https://<server>/pentaho/*`. **Valid post logout redirect URIs:**
   `https://<server>/pentaho/*`.
3. **Credentials** tab: copy the client secret.
4. **Client scopes > helix-server-dedicated > Add mapper > By configuration > Group Membership**.
   Use token claim name `groups`, turn **Full group path** off, and add it to the ID token.
5. In `sso.properties`, either `provider=keycloak` with `base-url=https://<keycloak>` and
   `realm=<realm>`, or the issuer URI `issuer-uri=https://<keycloak>/realms/<realm>`.
6. Recommended: **Advanced > Advanced settings > Proof Key for Code Exchange Code Challenge Method**: `S256`.
   Helix sends a PKCE challenge with every sign-in, so Keycloak can then refuse a sign-in without one.

Use one address for Keycloak that works both in people's browsers and on the Helix server. Keycloak
names its issuer after the address it is called by, and Helix refuses tokens from any other issuer.
With Keycloak in a container, `localhost` inside the container is not the Helix server's `localhost`.

### Microsoft Entra ID (Azure AD)

1. **App registrations > New registration**. Choose a **Web** platform and enter the redirect URI
   above. Under **Authentication**, add the post-logout URI as a second redirect URI: Entra checks
   the address it returns to after sign-out against that list.
   - *Accounts in this organizational directory only* for your own staff (single tenant).
   - *Accounts in any organizational directory* only if people from other organizations must sign in
     (multi-tenant; see below).
2. **Certificates & secrets**: create a client secret.
3. **Token configuration > Add groups claim**: choose *Security groups* (or *Groups assigned to the
   application*), emitted in the ID token. Entra sends group **object IDs**, not names, so map those
   IDs in Entra's own role map (`sso.registration.entra.role-map.6f1d...=Administrator`). Alternatively define **app roles**
   on the registration, assign them to groups, and set `groups-claim=roles`: then the role map uses
   the app roles' values, which read better than IDs.
4. In `sso.properties`:

   ```properties
   sso.registration.entra.provider=entra
   sso.registration.entra.tenant=<directory (tenant) id>
   sso.registration.entra.client-id=<application (client) id>
   sso.registration.entra.client-secret=env:HELIX_SSO_ENTRA_SECRET
   ```

   This is the same as `issuer-uri=https://login.microsoftonline.com/<tenant id>/v2.0`. For a
   national cloud, add `authority-host=login.microsoftonline.us` (US Government) or
   `login.partner.microsoftonline.cn` (China).
5. `preferred_username` is the user's UPN (`alice@example.com`). That becomes the Helix user name,
   so see [Moving an existing site to SSO](#moving-an-existing-site-to-sso) if your users currently
   sign in with short names. Don't use `email` as the user name with Entra: Entra doesn't verify it,
   so Helix refuses it unless you set `trust-unverified-email=true`.
6. **Many groups:** a user in more than 200 groups gets no groups claim at all (Entra's "overage").
   Helix then gives only the default role and logs it. Choose *Groups assigned to the application*
   in step 3, or use app roles, to keep the list short. If neither is possible, Helix can
   [ask Microsoft Graph](#reading-groups-from-microsoft-graph).

**Multi-tenant** (`tenant=organizations`, or `common` to include personal Microsoft accounts): any
organization's Entra users could reach your sign-in, so you must say which directories may sign in.
Helix checks each ID token's issuer against the user's own tenant and refuses everyone else:

```properties
sso.registration.entra.tenant=organizations
sso.registration.entra.allowed-tenants=<tenant id>,<partner tenant id>
```

`allowed-tenants=*` accepts every organization; use it only with `sso.link` and role mapping you
have thought through. See [Roles from several tenants](#roles-from-several-tenants).

**Say which user names belong to which tenant.** Each organization chooses its users'
`preferred_username`, so a foreign tenant can send a name that matches one of your users. With more
than one allowed tenant, or `*`, list each tenant's domains:

```properties
sso.registration.entra.tenant-domains.<tenant id>=example.com,example.de
sso.registration.entra.tenant-domains.<partner tenant id>=partner.example
```

- A name in a listed domain can only be used for the first time from that tenant.
- **A new name in any other domain is refused**, and so is a new name without a domain. To accept
  such names from whichever allowed tenant sends them first, set `allow-unlisted-domains=true`. That
  never opens an existing local account: for those, the tenant must be listed, even with `sso.link`.
- With exactly one tenant id in `allowed-tenants` you don't need `tenant-domains`.
- People who have already signed in are not affected by these rules, as long as Helix remembers SSO users
  (`sso.user-store=repository`, the default).

[Bearer tokens](#what-to-set-for-each-idp) of people and services in these tenants follow the same rules.

#### Reading groups from Microsoft Graph

For people in more than 200 groups, Helix can read the groups from Microsoft Graph while they sign in.
This is off by default:

```properties
sso.registration.entra.graph-groups=true
```

- **Grant the permission first.** Helix then also asks for the delegated Microsoft Graph permission
  `User.Read` (*Sign in and read user profile*). Under **API permissions** on the app registration, check
  that it is listed and choose **Grant admin consent**. Otherwise everyone may be asked to consent at
  their next sign-in, or be unable to sign in where your organisation doesn't let people consent. With
  several tenants, each tenant's administrator does this.
- Graph returns group **object IDs**, so the role map must use those, even if your ID tokens carry group
  names. It returns every group the person is in, also through other groups and including Microsoft 365
  groups and distribution lists.
- Helix asks only when Entra says it left the groups out, and only with `groups-claim=groups` (the
  default). Other sign-ins are not slower.
- **If Graph fails, the person gets only the default role**, and the log gives the reason. That also
  happens after 10 seconds, or with more than 5,000 memberships. Those roles also apply to their
  schedules and access tokens until they sign in again.
- The server must be able to reach Graph over HTTPS. Helix takes the address from your sign-in address:
  `graph.microsoft.com`, `graph.microsoft.us` or `microsoftgraph.chinacloudapi.cn`. For the US Government
  DoD cloud, set `sso.registration.entra.graph-host=dod-graph.microsoft.us`.
- It doesn't help bearer tokens on the API: those are issued for Helix and can't be used for Graph.

#### Roles from several tenants

Groups and app roles are handed out by each organization's own administrators. With more than one allowed
tenant, or `*`, Helix therefore looks at which tenant sent them:

| The person's tenant | Roles they get |
| --- | --- |
| has a map of its own (`tenant-role-map`) | those of that map, and no others |
| is listed in `admin-tenants` | all of the shared role map (`role-map`, or else `sso.role-map`) |
| is only listed in `allowed-tenants` | those of the shared role map, **without administrator roles** |
| is let in by `*` and named nowhere | `sso.default-role` only |

```properties
sso.registration.entra.allowed-tenants=<your tenant id>,<partner tenant id>
sso.registration.entra.role-map.bi-admins=Administrator
sso.registration.entra.role-map.bi-authors=Report Author
# your own administrators
sso.registration.entra.admin-tenants=<your tenant id>
# the partner's groups have their own meaning
sso.registration.entra.tenant-role-map.<partner tenant id>.consultants=Business Analyst
```

- **Administrator roles** are `Administrator` (or your server's own name for it) and every role with the
  *Administer Security* permission. If Helix can't look that permission up, the person gets only the default
  role, and the log says so.
- `admin-tenants` takes tenant ids, not `*`. Naming a tenant there lets *its* administrators decide who
  administers Helix. An administrator role in a tenant's own map counts too.
- To let `*` in and still give some tenants the shared map, list them beside it:
  `allowed-tenants=*,<partner tenant id>`. `tenant-domains` doesn't name a tenant for this.
- The rules also apply to the roles kept from someone's last sign-in, which their schedules and access tokens
  use. Roles you gave a local account in Helix itself are not touched.
- With one allowed tenant, none of this applies: its role map counts in full.

**Before you upgrade** to a version with CWBA-402, if several tenants may sign in:

1. Add `sso.registration.<id>.admin-tenants=<your tenant id>` to `sso.properties`. Older versions ignore the
   line, so you can do it in advance. **Without it, everyone who signs in through Entra loses their
   administrator roles**, your own administrators included.
2. Check that you can sign in with a local administrator account (`/pentaho/Login?local=1`). It isn't affected,
   and you can add the line with it later. Restart the server after editing the file.
3. If you use `allowed-tenants=*`: tenants you haven't named now get only the default role. Add the ids of those
   that should keep the shared role map, as above.

If the line is missing, `pentaho.log` has an error at start-up with the line to add.

#### How Helix recognizes Entra users

Helix binds each Entra user to their tenant id (`tid`) and object id (`oid`), which Microsoft never
changes or reuses, and not to their name. This applies to single-tenant registrations too.

- **Renamed in Entra:** people keep their Helix user name, home folder, schedules and permissions. The
  log says `signs in as '<Helix user>'`.
- **A name given to someone else:** the new person is refused, because the name still belongs to its
  first user. Don't remove the SSO user just to let them in: removing releases the name, and the new
  person would get the old one's files and permissions.
- **Users from before this version** were bound by `sub`. Helix adds `tid` and `oid` at their next
  sign-in, when the `sub` matches. There is nothing to do. If `tenant-domains` gives the name to
  another tenant, the sign-in is refused instead, because the wrong tenant may have claimed it: check
  the user, then remove them to release the name.
- **A new app registration (client id):** people keep their accounts, but must make new access tokens.
- **The `profile` scope is required** (it is in the default `scopes`): without it Entra sends no `oid`.
  A multi-tenant registration then refuses new users, and users already bound to an `oid`.
- **`sso.user-store=none`:** Helix remembers nobody, so every sign-in counts as a first one. With more
  than one allowed tenant you need `tenant-domains`: without it every sign-in is refused, linked accounts
  included, and `pentaho.log` has an error at start-up. `allow-unlisted-domains=true` lets in new names,
  but not names your configured provider (LDAP, for example) already knows.

### Google

1. Google Cloud console: **APIs & Services > Credentials > Create credentials > OAuth client ID**,
   type *Web application*. Add the redirect URI above. Configure the consent screen first; for
   staff only, make it *Internal* (Google Workspace).
2. In `sso.properties`:

   ```properties
   sso.registration.google.provider=google
   sso.registration.google.display-name=Google
   sso.registration.google.client-id=<client id>.apps.googleusercontent.com
   sso.registration.google.client-secret=env:HELIX_SSO_GOOGLE_SECRET
   sso.registration.google.allowed-domains=example.com
   ```

3. The user name is the verified email address (Google sends no `preferred_username`).
4. **`allowed-domains` is required** for Google: every Google account shares one issuer, so without
   it anyone with a Google account could sign in. Helix refuses to load a Google registration without
   it. List your Google Workspace domains. Only accounts run by one of those Workspaces may sign in (Helix
   checks the `hd` claim of Google's ID token):
   - **A personal Google account is refused, even with an address in your domain.** Anyone can make one with
     their company address, and keeps it after leaving. The person sees "This Google account cannot be used
     here. Sign in with your company account."
   - `gmail.com` in the list lets any personal Gmail account sign in.
   - If your organisation has several domains, the log names the one Google sends when it refuses someone:
     `has an account of the Google Workspace '...'`. Add that one.
   - `allowed-domains=*` lets any Google account sign in: use it only on purpose.

   See [Upgrading](#upgrading-google-sign-in-needs-company-accounts) if people signed in with personal
   accounts before.
5. Google sends **no groups**, so every Google user gets `sso.default-role` and nothing more. Roles of
   SSO users can't be changed in **Administration > Users**. To give someone more, name them
   [in the settings](#roles-for-named-google-users), or federate Google Workspace through another IdP
   that sends groups.
6. Google has no sign-out endpoint: signing out of Helix doesn't sign the user out of Google.

#### Upgrading: Google sign-in needs company accounts

Before CWBA-414, Helix also accepted a personal Google account with an address in an allowed domain. It is now
refused. After the upgrade:

- **Look for them in the log:** `is a personal Google account, not a Google Workspace account`.
- **Someone who still works for you** must use their company account. To Helix that is another account with the
  same name, so first [remove their SSO user](#managing-sso-users). Their files stay. Their schedules run
  without roles until they sign in again, and they must make new access tokens.
- **Someone who has left:** remove their SSO user too. Refusing the sign-in doesn't end their access tokens or
  their schedules; removing the user does away with the tokens and the roles.

#### Roles for named Google users

```properties
sso.registration.google.user-roles.gina@example.com=Report Author,Power User
sso.registration.google.user-roles.gus@example.com=Business Analyst
```

Edit the entries in the file and restart the server. Each person gets these roles besides
`sso.default-role`, from their next sign-in.

- The address must match the one Google sends; upper and lower case make no difference. Google must mark
  it as verified, and it must be a Google Workspace account or a Gmail address. With
  `allowed-domains=*`, people with any other address sign in without the roles: Google can't know whether
  the mailbox has a new owner.
- An entry works only for the Google registration it is written for. The user name must be the email
  address (Google's default), and `sso.user-store` must be `repository`.
- **The Administrator role can't be given this way.** An entry stays in the file after a person leaves, and
  their address can go to someone else. Use a local administrator account, or groups from another IdP. Take
  the same care with other roles that have the Administer Security permission: Helix doesn't stop those.
- A role name the server doesn't have is reported in `pentaho.log` at start-up. Role names must match
  exactly.
- **Removing an entry** takes the roles away at the person's next sign-in. Until then, their schedules and
  access tokens keep them. To take them away at once, also [remove the SSO user](#managing-sso-users).
- **When someone leaves, remove their entry, restart the server, and only then remove the SSO user.** As
  long as the SSO user exists, a new owner of the address is refused. Once it is removed, the next person
  with that address can sign in, and would get the roles of an entry that is still there.

### Okta

Step by step, with pictures and testing: [Configure Okta for Helix](okta-guide.md).

1. **Applications > Create App Integration > OIDC > Web Application**. Add the redirect URI and the
   sign-out redirect URI above.
2. Groups: on your authorization server (**Security > API > default > Claims**) add a claim `groups`,
   included in the ID token, value type *Groups*, with a filter such as *Starts with* `helix-`.
3. In `sso.properties`:

   ```properties
   sso.registration.okta.provider=okta
   sso.registration.okta.domain=example.okta.com
   sso.registration.okta.authorization-server=default
   sso.registration.okta.client-id=<client id>
   sso.registration.okta.client-secret=env:HELIX_SSO_OKTA_SECRET
   ```

   Leave out `authorization-server` to use the org authorization server (`https://example.okta.com`);
   then add the groups claim on the app's **Sign On** tab instead and add `groups` to `scopes`.

### Auth0

1. **Applications > Create Application > Regular Web Application**. Add the redirect URI to
   *Allowed Callback URLs* and the post-logout URI to *Allowed Logout URLs*.
2. Auth0 sends no groups by default. Add a post-login Action that sets a namespaced claim, for
   example `api.idToken.setCustomClaim('https://helix.example.com/groups', event.authorization.roles)`.
3. In `sso.properties`:

   ```properties
   sso.registration.auth0.provider=auth0
   sso.registration.auth0.domain=example.eu.auth0.com
   sso.registration.auth0.client-id=<client id>
   sso.registration.auth0.client-secret=env:HELIX_SSO_AUTH0_SECRET
   sso.registration.auth0.groups-claim=https://helix.example.com/groups
   ```

   The user name is the verified email. Use your custom domain in `domain` if you have one.

### Amazon Cognito

1. In the user pool: **App integration > App clients > Create app client**, type *Confidential*,
   with a client secret. Add the redirect URI to *Allowed callback URLs* and the post-logout URI to
   *Allowed sign-out URLs*, and allow the scopes `openid profile email`.
2. Cognito puts the user's groups in `cognito:groups` and the user name in `cognito:username`; the
   preset uses both.
3. In `sso.properties`:

   ```properties
   sso.registration.cognito.provider=cognito
   sso.registration.cognito.user-pool-id=eu-west-1_AbCdEf123
   sso.registration.cognito.client-id=<app client id>
   sso.registration.cognito.client-secret=env:HELIX_SSO_COGNITO_SECRET
   ```

   The region comes from the pool id. Cognito's hosted sign-out is not OpenID Connect sign-out, so
   signing out of Helix doesn't end the Cognito session.

### Any other OpenID Connect provider

Ping, OneLogin, JumpCloud, IBM Security Verify, Salesforce, GitLab and others: create a web OIDC
application with the values in the table above and set `issuer-uri`: the address its discovery
document lives under, without `/.well-known/openid-configuration`. If the provider names users or
groups with other claims, set `user-name-claim` and `groups-claim` for that provider. Providers
that only do OAuth 2.0, without OpenID Connect (GitHub, for example), are not supported.

### A private key instead of a client secret

Helix can prove who it is to the IdP with a private key and certificate (`private_key_jwt`) instead of a
client secret. Microsoft recommends this for Entra; Keycloak, Okta and Auth0 support it too. The key never
leaves the server: Helix sends a short signed statement, made anew for each sign-in and valid for one
minute.

1. **Make a key file.** Helix reads one format: PKCS#12 (`.p12` or `.pfx`), with a password, holding one RSA
   key of at least 2048 bits and its certificate. To make both anew:

   ```sh
   umask 077
   openssl req -x509 -newkey rsa:2048 -days 365 -subj "/CN=helix" -keyout client.key -out client.crt
   openssl pkcs12 -export -inkey client.key -in client.crt -out client.p12
   ```

   If you already have the key and certificate as PEM files, only the last command is needed. `openssl` asks
   for the passwords, so they don't end up in the shell's history; don't add them to the command. Delete
   `client.key` once `client.p12` works.
2. **Put `client.p12` on the server**, outside Helix's own folders, for example in `/etc/helix/sso/`. Only the
   server's account may read it: `chown <server account> client.p12 && chmod 400 client.p12`. Helix refuses
   a file that everyone on the machine can read, or that its group can change, and one inside
   `pentaho-solutions/system` or the web application. On Windows, Helix can't check this: set the
   permissions yourself.
3. **Register the certificate** (`client.crt`, never the `.p12` file) at the IdP:
   - *Entra:* **Certificates & secrets > Certificates > Upload certificate**.
   - *Keycloak:* on the client's **Credentials** tab choose **Signed JWT**, then import the certificate on
     the **Keys** tab.
   - *Okta, Auth0:* register the public key as their documentation describes. If they give the key an id,
     set it as `client-key-id`.
4. **In `sso.properties`**, replace the `client-secret` line:

   ```properties
   sso.registration.entra.client-auth=private_key_jwt
   sso.registration.entra.client-key=/etc/helix/sso/client.p12
   sso.registration.entra.client-key-password=env:HELIX_SSO_KEY_PASSWORD
   ```

   Restart the server. `pentaho.log` then says `client key of 'entra' (...): in use, certificate valid
   until ...`.

**If the key can't be used**, sign-in through that IdP is not available, and the log says why. Helix never
falls back to a client secret. Other IdPs and local accounts keep working.

**Replacing the key without an outage:**

1. Make a new key file **with the same password**, and register its certificate at the IdP next to the old
   one.
2. Replace the file on the server: copy the new one beside it, set its owner and permissions, then rename it
   over the old one. Helix notices at the next sign-in, without a restart. It switches only if the new key
   fits its certificate and the certificate is valid now. Otherwise it keeps the old key and logs an error.
3. When the log says the new certificate is in use, remove the old one at the IdP.

An IdP that holds only one certificate for a client, as Keycloak does with an imported one, refuses sign-ins
between the two changes: make them right after each other.

From 30 days before the certificate in use expires, Helix logs a warning once a day when someone signs in,
and at start-up.

## Configure in the console

**Administration > Single sign-on** in the Helix console changes the most common settings, without
editing files or restarting. The tab appears only when the plugin is installed, and only for users
with the Administer Security permission.

- **Identity providers:** add, edit and remove them. Choose the **Provider** (Microsoft Entra ID,
  Google, Okta, Auth0, Amazon Cognito, Keycloak, or another OpenID Connect provider) and fill in its
  own fields, such as the Entra tenant or the Okta domain: Helix works out the issuer and shows it.
  **Who may sign in** sets the allowed domains (required for Google) and the allowed Entra tenants
  (required with `organizations` or `common`). For several tenants, **User names by tenant** sets
  `tenant-domains`, and a checkbox sets `allow-unlisted-domains`. If tenants have role maps of their own in the
  file, a note says so: the rows under **Roles** don't count for them. **Advanced** has the user-name and groups claims, an
  issuer override and `trust-unverified-email`. **Only let in users whose groups give them a role** sets
  `require-mapped-group`. **Test connection** checks that the server can
  read the issuer's discovery document and signing keys. It doesn't check the client ID or secret:
  sign in once to check those.
- **Client secret:** choose one of three:
  - an environment variable on the server, recommended because it keeps the secret out of files;
    set it before the server starts;
  - the secret itself, stored encrypted (`ENC:…`) in `sso.properties` and never shown again;
  - none, for a public client.

  A [private key](#a-private-key-instead-of-a-client-secret) is set up in the file. The screen shows it as
  **Private key (set in the file)** and keeps it; choosing anything else removes its settings on save.
- **Roles:** the role every SSO user gets, and which Helix roles each IdP group gives. With more than
  one provider, choose the **Provider** of each row, or *All providers*. A provider with rows of its
  own uses only those; the screen warns when two or more providers share the rows for all providers.
- **Sign-in page:** go straight to the identity provider (with exactly one provider).

**Save** checks the settings as the server would at start-up. If something is wrong, it says what
and saves nothing. Saved settings apply to the next sign-in. People already signed in stay signed in.
If someone else saved in between, Helix asks you to reload instead of overwriting their changes.

The screen rewrites only the lines it manages and keeps the rest of `sso.properties` as you wrote it,
including comments: service accounts, `sso.link` and the user, token and reserved-name settings,
`graph-groups`, `graph-host`, `user-roles`, `client-auth`, `client-key`, `admin-tenants` and
`tenant-role-map` are edited in the file. Saving a provider from the screen removes any preset field that
provider doesn't use.

## Configure the plugin: every setting

All settings live in `system/helix-sso/sso.properties`. After editing the file by hand, restart the
server. The console screen above applies its own changes at once. Two settings always need a restart:
`sso.user-store` and `sso.post-login-url`.

### Identity providers

| Setting | Default | What it does |
| --- | --- | --- |
| `sso.registrations` | (none) | Comma-separated ids of the IdPs, using letters, digits, `_` and `-`. Each id appears in the URLs above and gets its own **Sign in with** button. |
| `sso.registration.<id>.display-name` | the id | The name on the button: "Sign in with *Company sign-in*". |
| `sso.registration.<id>.show-on-sign-in` | `true` | `false` takes the provider's button off the sign-in page. Nothing else changes: its own sign-in address (`/pentaho/oauth2/authorization/<id>`) and its bearer tokens still work. |
| `sso.registration.<id>.provider` | `oidc` | A preset: `entra` (also `azure`), `google`, `okta`, `auth0`, `cognito`, `keycloak`, or `oidc` for any other provider. A preset works out the issuer from the settings below and picks the claims that provider sends. |
| `sso.registration.<id>.issuer-uri` | from the preset; else required | The IdP's issuer (http or https). Helix reads its discovery document on first use, so the server starts even while the IdP is down. Set, it wins over the preset. |
| `sso.registration.<id>.tenant` | (entra: required) | The Entra directory (tenant) id or a verified domain; `organizations` or `common` for multi-tenant. |
| `sso.registration.<id>.authority-host` | `login.microsoftonline.com` | Entra national clouds: `login.microsoftonline.us`, `login.partner.microsoftonline.cn`. |
| `sso.registration.<id>.domain` | (okta, auth0: required) | The Okta or Auth0 domain, such as `example.okta.com`. |
| `sso.registration.<id>.authorization-server` | (none) | Okta: a custom authorization server, such as `default`. |
| `sso.registration.<id>.user-pool-id` | (cognito: required) | The Cognito user pool id, such as `eu-west-1_AbCdEf123`. `region` overrides the region taken from it. |
| `sso.registration.<id>.base-url`, `.realm` | (keycloak: required) | The Keycloak server's address and the realm. |
| `sso.registration.<id>.user-name-claim` | the preset's, else `sso.user-name-claim` | The claim that becomes the user name for this IdP (Google, Auth0: `email`; Cognito: `cognito:username`). |
| `sso.registration.<id>.groups-claim` | the preset's, else `sso.groups-claim` | The groups claim for this IdP (Cognito: `cognito:groups`). A namespaced name (`https://example.com/groups`) is read as it is; a dotted name that isn't a claim is followed into nested claims (`realm_access.roles`). |
| `sso.registration.<id>.allowed-domains` | any; required for Google | Only users of these domains may sign in: for Google, accounts run by a Google Workspace with one of these domains, not personal accounts with such an address (`gmail.com` allows personal Gmail accounts); for other IdPs, the domain of a verified email. `*` accepts any. |
| `sso.registration.<id>.allowed-tenants` | any; required for multi-tenant Entra | Only users of these Entra tenant ids (`tid`) may sign in. `*` accepts any. |
| `sso.registration.<id>.tenant-domains.<tenant id>` | (none); needed with several Entra tenants | The domains of the user names that belong to this tenant, comma-separated. Only this tenant may use such a name for the first time. A domain can have one tenant. |
| `sso.registration.<id>.allow-unlisted-domains` | `false` | With several Entra tenants, accept new names outside `tenant-domains` from whichever allowed tenant sends them first. Never applies to existing local accounts. |
| `sso.registration.<id>.graph-groups` | `false` | Entra: read the groups of people in more than 200 from Microsoft Graph. See [Reading groups from Microsoft Graph](#reading-groups-from-microsoft-graph). Edit it in the file. |
| `sso.registration.<id>.graph-host` | from the sign-in address | Entra: the Microsoft Graph address for `graph-groups`. Only Microsoft's own addresses are accepted. Needed for the US Government DoD cloud. Edit it in the file. |
| `sso.registration.<id>.trust-unverified-email` | `false` | With `user-name-claim=email`, accept an address the IdP doesn't mark `email_verified`. Leave it off unless the IdP only ever sends addresses it controls. It also lets an unverified email's domain count for `allowed-domains`. |
| `sso.registration.<id>.require-mapped-group` | `false` | Refuse people whose groups (or app roles) give them no role beyond `sso.default-role`, and who have no role by name (`user-roles`). They see "your account isn't in a group that gives access to Helix" on the sign-in page; their access tokens are refused too. Off: they sign in with the default role only. See [Only people with a mapped group](#only-people-with-a-mapped-group). |
| `sso.registration.<id>.client-id` | required | The client ID from the IdP. |
| `sso.registration.<id>.client-secret` | (none) | The client secret, or `env:NAME` to read it from the environment variable `NAME` (recommended). An `ENC:…` value is encrypted with the server's password service; the console writes these. Leave it out for a public client: PKCE is used instead. |
| `sso.registration.<id>.client-auth` | `client_secret` | `private_key_jwt` signs in to the IdP with a key file instead of a secret. See [A private key instead of a client secret](#a-private-key-instead-of-a-client-secret). Edit it in the file, like the next three. |
| `sso.registration.<id>.pkce` | `true` | Each sign-in sends a PKCE challenge (S256) and the code exchange its verifier, also for a client with a secret or a key. `false` leaves it out, only for a provider that refuses the extra parameters; the server log says so at start-up. A public client (no secret) always uses PKCE. |
| `sso.registration.<id>.client-key` | (private_key_jwt: required) | The full path of the PKCS#12 file. |
| `sso.registration.<id>.client-key-password` | (private_key_jwt: required) | The file's password: `env:NAME` (recommended) or an `ENC:…` value. |
| `sso.registration.<id>.client-key-id` | (none) | The IdP's id for the key (`kid`), if it needs one. |
| `sso.registration.<id>.scopes` | `openid,profile,email` | Must include `openid`. |
| `sso.registration.<id>.bearer-audience` | off | Accept this IdP's access tokens on the REST API. See [Services calling the API](#services-calling-the-api-with-idp-tokens). |
| `sso.registration.<id>.bearer-issuers` | (none) | More issuers (`iss`) of this IdP's access tokens, comma-separated, signed with the same keys. With several Entra tenants, write `{tenantid}` where the tenant ID goes. Needs `bearer-audience`. Edit it in the file. |
| `sso.registration.<id>.service-account.<client id>` | (none) | The Helix user a service's client-credentials token acts as. Needs `bearer-audience`. |

### Users and roles

| Setting | Default | What it does |
| --- | --- | --- |
| `sso.user-name-claim` | `preferred_username` | The claim that becomes the Helix user name, for IdPs whose preset or registration doesn't name one. **It is permanent:** home folders, file owners, schedules and permissions use it, so don't change it after people have signed in. |
| `sso.groups-claim` | `groups` | The claim that lists the user's groups, for IdPs whose preset or registration doesn't name one. |
| `sso.default-role` | `Authenticated` | Every SSO user gets this role. |
| `sso.registration.<id>.user-roles.<email>` | (none) | Google: the Helix roles for the person with this verified email address, comma-separated, besides `sso.default-role`. Never the Administrator role. See [Roles for named Google users](#roles-for-named-google-users). Edit it in the file. |
| `sso.registration.<id>.tenant-role-map.<tenant id>.<group>` | (none) | With several Entra tenants: this tenant's own role map. It then uses only that one. See [Roles from several tenants](#roles-from-several-tenants). Edit it in the file. |
| `sso.registration.<id>.admin-tenants` | (none) | With several Entra tenants: the tenant ids whose people also get the administrator roles of the shared role map. Without it, nobody does. Edit it in the file. |
| `sso.registration.<id>.role-map.<group>` | (none) | This IdP's own role map, written like `sso.role-map`. **An IdP with its own map uses only that one**, so a group name another IdP can send never grants roles meant for this one. Use it whenever you have more than one IdP. |
| `sso.role-map.<group>` | (none) | The Helix roles for an IdP group, comma-separated, for every IdP without a map of its own. **Those IdPs share it:** any of them that sends a group with a mapped name gets those roles, and Helix logs a warning at start-up when two or more share it. A plain key (`helix-admins`) matches the group's last path segment. A key starting with `/` matches only that full path (`sso.role-map./corp/helix-admins`). Escape spaces: `sso.role-map.data\ team=Report Author`. |
| `sso.reserved-user-names` | `admin` | Names SSO may never sign in as (case ignored). **Add your break-glass account here.** The repository administrator's name (`pentahoRepoAdmin`) is always refused, listed or not. |
| `sso.link.<id>` | (none) | Existing local accounts this IdP may sign in as. See [Moving an existing site](#moving-an-existing-site-to-sso). |
| `sso.user-store` | `repository` | Where SSO users are remembered, so schedules, sharing and user pickers know them while they are signed out. Use `none` only when your configured provider (LDAP, for example) already knows every SSO user and their roles. |

### Sign-in page

| Setting | Default | What it does |
| --- | --- | --- |
| `sso.auto-redirect` | `false` | With exactly one IdP shown on the sign-in page, `/pentaho/Login` goes straight to it; hidden ones don't count, and with none shown the page shows the password form. `/pentaho/Login?local=1` always shows the password form. |
| `sso.post-login-url` | `/console/home` | Where people land after signing in, when they weren't on their way to another page. The classic `/Home` still works: it redirects to the Helix console. |

### Access tokens

| Setting | Default | What it does |
| --- | --- | --- |
| `sso.tokens.enabled` | `true` | Lets users make personal access tokens. |
| `sso.tokens.default-days` | `90` | Expiry offered by default. |
| `sso.tokens.max-days` | `365` | The longest expiry allowed (1 to 3650). |
| `sso.tokens.max-per-user` | `10` | How many tokens one user may have. |

### Example

```properties
sso.registrations=company
sso.registration.company.display-name=Company sign-in
sso.registration.company.issuer-uri=https://idp.example.com/realms/staff
sso.registration.company.client-id=helix-server
sso.registration.company.client-secret=env:HELIX_SSO_COMPANY_SECRET
sso.role-map.bi-admins=Administrator
sso.role-map.bi-authors=Report Author,Power User
sso.role-map.bi-readers=Business Analyst
sso.reserved-user-names=admin,breakglass
```

Set the environment variable for the server process, for example in `start-pentaho.sh` or your
service manager, rather than writing the secret into the file.

## Roles and permissions

Mapped roles carry exactly the permissions they have in **Administration > Permissions**; SSO adds
none. The default role permissions catch many sites out:

- **Business Analyst** can't schedule content.
- Neither **Business Analyst** nor **Report Author** can **Create content**, so a scheduled report
  can't save its output.

Either map your groups to roles that have the permissions people need, or give those roles the
permissions. Roles are refreshed every time someone signs in, so a group change at the IdP applies
at their next sign-in, and to their access tokens straight away.

### Only people with a mapped group

By default, anyone the identity provider lets in can sign in, with at least the default role
(`sso.default-role`, usually **Authenticated**). To let in only people whose groups give them a role,
turn on **Only let in users whose groups give them a role** for the provider (in **Configure in the
console**, or `sso.registration.<id>.require-mapped-group=true`). It is set per provider, and never
affects local accounts. With it on:

- someone whose groups map to no role, and who has no role by name, is refused. The sign-in page
  says their account isn't in a group that gives access to Helix and to ask an administrator; it
  never names their groups. Nothing is recorded for them as an SSO user.
- their access tokens are refused as well (401), so API access ends when their groups stop giving a
  role. A role by name counts for a token as it did at the user's last browser sign-in, while
  `user-roles` still gives it.
- each refusal is in **Administration > Audit** (a refused sign-in, with the user and the provider),
  and in the server log with the groups the provider sent, to help you fix a role map.
- each change of the setting is in the audit too: who turned it on or off, for which provider.

With Entra, people in more than 200 groups send none in the token: turn on `graph-groups`, or they
are refused.

## Moving an existing site to SSO

By default Helix refuses an SSO sign-in whose name belongs to an existing local account (a
repository, LDAP or JDBC user). Otherwise anyone who can choose their own name at the IdP could take
over that account's files, schedules and permissions. The person sees "Single sign-on could not sign
you in", and `pentaho.log` says why.

To move existing users onto SSO, keeping their home folders and files:

1. Make sure the IdP's user-name claim gives the **same names** people use now. If it doesn't (UPNs
   instead of short names, for example), choose another claim with `sso.user-name-claim`, or rename
   at the IdP.
2. Link the accounts:
   - a few at a time: `sso.link.<id>=suzy,pat`
   - everyone, during the move: `sso.link.<id>=*`. This is logged as a warning at every start-up.
     Reserved names stay refused.
3. Each linked account is **bound** to the IdP account that first signs in with it (provider and
   subject; tenant and object id for Entra). After that, nobody else can claim the name, even with the
   link still in place. With several Entra tenants, the first sign-in must come from the tenant that
   `tenant-domains` gives the name's domain to. Names without a domain can't be linked that way: allow
   only your own tenant until those people have signed in.
4. When everyone has signed in once, remove the `*` link.

Linked accounts keep their local password. Remove it, or disable the account, if people should only
use SSO.

## Managing SSO users

**Administration > Users** in the Helix console lists SSO users under **Single sign-on users**. Selecting one shows the
IdP they use, their email, last sign-in, the roles that count for them now, and their access tokens. For
Entra users it also shows the tenant ID and object ID their name is bound to.

![An SSO user in Administration > Users](images/admin-sso-user.png)

**Remove** forgets a user:

- they leave the user lists;
- their schedules run without roles until they sign in again. To keep a schedule working, first hand it to
  someone else: **Schedules**, select it, **Change owner…**;
- their access tokens are revoked;
- the name is released from their IdP account, so the next person to sign in with it takes it over
  (with several Entra tenants: the next person the [domain rules](#microsoft-entra-id-azure-ad) allow).

To keep someone out, also remove or disable them at the IdP. Their files stay in the repository.

SSO users are stored in the repository under `/etc/helix-sso/users`, and are included in repository
backups and exports.

### Managing SSO users with REST calls

As an administrator (Basic authentication with a local administrator account):

```sh
# list SSO users
curl -u admin https://<server>/pentaho/plugin/helix-sso/api/users
# (for Entra users, tenantId and objectId name the account they are bound to)
# remove one (releases the name and revokes their tokens)
curl -u admin -X DELETE https://<server>/pentaho/plugin/helix-sso/api/users/<name>
# list a user's access tokens, and revoke one
curl -u admin "https://<server>/pentaho/plugin/helix-sso/api/tokens/all?user=<name>"
curl -u admin -X DELETE https://<server>/pentaho/plugin/helix-sso/api/tokens/<token id>
```

If the Helix Security Web plugin's CSRF protection is on, `DELETE` calls also need a CSRF token
from `GET /pentaho/api/csrf/token?url=<the DELETE address>` (sent in the header it names).

## Access tokens

Desktop and command-line tools can't do a browser sign-in. People make **personal access tokens** in
the console and use them as the password with their user name.

- Tokens start with `hlx_` and are shown once, at creation. Helix keeps only a hash.
- A token works only for its owner's user name, until it expires. It's accepted on API requests with
  Basic authentication, never in the sign-in form.
- It uses the owner's current roles, so changing someone's groups, or removing the user, applies at
  once.
- Removing a user, local or SSO, revokes their tokens. A new user given the same name starts without
  any.
- After 10 failed token sign-ins for one user from one address within 15 minutes, token sign-ins
  from that address are refused until the 15 minutes have passed.
- A token can't be used to make more tokens.

Administrators can revoke any user's tokens from that user's card in **Administration > Users**.
Token use is logged once an hour per token (`Access token '<name>' used by <user>`), and every
refusal is logged with the user and address. Token values are never logged.

## Services calling the API with IdP tokens

A service that already has credentials at your IdP can call `/pentaho/api/**` and
`/pentaho/plugin/**` with `Authorization: Bearer <access token>`.

1. At the IdP, make sure the service's access tokens carry an **audience** for Helix. In Keycloak,
   add an *Audience* mapper to the client with included client audience `helix-server`.
2. Set `sso.registration.<id>.bearer-audience=helix-server`.
3. For a client-credentials (service account) client, choose the Helix user it acts as:
   `sso.registration.<id>.service-account.<client id>=svc-reports`. That user must exist (a local
   user is fine), and its roles are what the service can do.

### What to set for each IdP

| IdP | `bearer-audience` | Client ID for `service-account.<client id>` |
| --- | --- | --- |
| Keycloak | the client in the *Audience* mapper | the client ID |
| Entra | what the tokens' `aud` says: the API's application (client) ID, or its *Application ID URI* (`api://...`), which only version 1.0 tokens can carry | the application (client) ID of the service |
| Cognito | the app client ID, or the resource server's URL if the service asks for a token bound to it | the app client ID |
| Google | the audience the service asks for | the service account's *unique ID* (a number), not its email address |
| Auth0, Okta | the API's audience | the client ID |

- **Entra** issues version 1.0 tokens unless the API's manifest asks for version 2 (`accessTokenAcceptedVersion`
  or `requestedAccessTokenVersion` is `2`). Helix accepts both. In the US Government and China clouds, name the
  issuer of version 1.0 tokens yourself:
  `sso.registration.<id>.bearer-issuers=<the token's iss>`.
- **Entra with several tenants:** each token must come from the tenant it names, and that tenant must be in
  `allowed-tenants`. Roles follow [the rules for several tenants](#roles-from-several-tenants). With
  `allowed-tenants=*`, a service is accepted only from a tenant named in the settings.
- **Cognito:** only access tokens are accepted, not ID tokens.
- **Google:** its access tokens can't be checked by anyone but Google. Send a Google-signed **ID token**
  instead, such as a service account gets with
  `gcloud auth print-identity-token --audiences=<audience>`.

How these requests are handled:

- Tokens are checked against the IdP's signing keys, issuer, audience and expiry. Anything else gets
  `401` with `WWW-Authenticate: Bearer error="invalid_token"`.
- **A token is a service's own only if the IdP says so**, not because it has no user name: for Entra it has no
  `scp`, and `sub` and `oid` are the same; for Cognito, Google, Okta and Auth0 its subject is the client; for Keycloak its user is
  `service-account-<client id>`. A person's token from the same client never gets the service's roles. A
  token that is neither clearly a service's nor names a person is refused.
- A person's own access token works only once that person has signed in to Helix through the
  browser with the same IdP account.
- The IdP's sign-in rules apply to a person's access token too: a verified email when the user name
  is `email`, plus `allowed-domains` and `allowed-tenants`. The access token must carry the claims
  they check (`email` and `email_verified`, Google's `hd`, Entra's `tid`), or it is refused. Some IdPs
  leave these out of access tokens by default (Auth0 and Okta, for example): add them with a claim
  mapper. Removing a domain or tenant from the list also ends its users' API access.
- Bearer requests are stateless. Send the token on every request, and **no session cookie**: a
  request that brings both is refused with `400`.

## Keycloak's sign-in page in your brand

If you sign in through Keycloak, the brand from Administration › Branding can be used on Keycloak's sign-in page,
account console and e-mails too. Helix makes a Keycloak theme JAR from the published brand
(`GET /pentaho/api/helix/brand/keycloak-theme.jar`, Manage Branding); you install it in your Keycloak's `providers/`
folder and choose `helix-brand` as the realm's login, account and e-mail theme. Helix sends nothing to Keycloak. Steps, limits and updates: `docs/brand/keycloak-theme.md` in the platform
repository.

## Troubleshooting

All SSO messages are in `tomcat/logs/pentaho.log` under `org.pentaho.platform.security.sso`.

| What people see | Likely cause | Look for in the log |
| --- | --- | --- |
| "Sign-in through &lt;provider&gt; is not available right now" | The IdP is down or unreachable from the server, or the issuer URI is wrong. Helix checks the discovery document before redirecting (2-second timeout). | `could not read the issuer at ...` |
| "Single sign-on could not sign you in" | The name is reserved, belongs to an unlinked local account, or is bound to another IdP account; or the name claim is missing. | `SSO sign-in through '<id>' refused: ...` |
| "Single sign-on could not sign you in" with Google, Auth0 or Entra | The email isn't verified, or the user's domain or tenant isn't in `allowed-domains` / `allowed-tenants`. | `refused: ... not in sso.registration.<id>.allowed-...` or `has not verified the email address` |
| "Single sign-on could not sign you in" for new people from Entra, with several tenants allowed | Nothing says that their user name's domain belongs to their tenant. | `refused: ... nothing gives it to tenant ...`: set `tenant-domains` |
| "Single sign-on could not sign you in" with Entra after changing `scopes` | Without `profile`, Entra sends no `oid`. | `the ID token has no tid or oid`, or `belongs to another account` |
| Only the default role with Entra | The groups claim isn't configured, or the user is in more than 200 groups. With `graph-groups` on, Microsoft Graph didn't answer or refused. | `Entra group overage`; with `graph-groups`: `could not read the user's groups from Microsoft Graph`, with the reason. `403` means the permission is missing. |
| "This Google account cannot be used here. Sign in with your company account." | It is a personal Google account, or one of another company's Workspace. If Google keeps choosing it, the person must sign out of it at Google. | `refused: '...' is a personal Google account` or `has an account of the Google Workspace '...'` |
| Administrators from Entra have lost their administrator roles | Several tenants may sign in, and their tenant isn't in `admin-tenants`. | `administrator roles [...] are not given`, and at start-up the line to add |
| Only the default role with Google | Google sends no groups, and the person has no `user-roles` entry, or it isn't used. | `user-roles for this address are not given, because ...`, or at start-up `user-roles names the role ...` |
| They sign in, but can't schedule or save | The mapped roles lack those permissions. | (see [Roles and permissions](#roles-and-permissions)) |
| "Single sign-on could not sign you in" for everyone, right after signing in at the IdP | The client secret is wrong. If you encrypted it yourself, check that it didn't include a line break from a file. Save it again in **Administration > Single sign-on**, which trims it. | Nothing in `pentaho.log`; the address ends in `sso_error=refused`. The IdP's own log shows an invalid client (Keycloak: `invalid_client_credentials`). |
| "Sign-in through &lt;provider&gt; is not available right now", and the IdP uses a private key | The key file can't be read or used, or its certificate has expired. | `client key of '<id>' (...) cannot be used: ...` |
| "Single sign-on could not sign you in" for everyone after the key was replaced | The new certificate isn't registered at the IdP, or the old one is still the only one there. | `client key of '<id>' (...): in use, certificate valid until ...`, and the IdP's own log |
| The IdP shows an error about the redirect URI and nobody gets back to Helix | The address people use isn't registered at the IdP, including its port. | Nothing: the IdP stops the sign-in. Compare the `redirect_uri` in the browser's address bar with the registered ones. |
| Everyone is refused after the realm was re-created | A new realm gives users new subjects, and their names are still bound to the old ones. | `belongs to another account at the identity provider` |
| "Too many failed sign-ins" on the password form | 10 failed password sign-ins from one address within 24 hours lock form sign-in from that address. | A server restart clears it. |
| Sign-in fails right after the IdP, with "could not sign you in" | The server and IdP clocks differ by more than a minute, so the IdP's tokens look expired or not yet valid. | Nothing at INFO: check both clocks (NTP). Bearer calls log `The bearer token is not valid`. |
| Tools get `401` with a token | The token is wrong, expired, revoked or someone else's, or the address is rate-limited. | `Access token sign-in refused for '<user>' from <address>: ...` |

For a re-created realm: remove the affected users in **Administration > Users > Single sign-on
users**. Their names are released, and their next sign-in binds the new account.

The break-glass path is always `https://<server>/pentaho/Login?local=1`.

## Security notes

- **What Helix stores:**
  - SSO users (name, roles, IdP, subject, Entra tenant and object id, email, last sign-in) under
    `/etc/helix-sso/users`;
  - access-token hashes, never the tokens themselves, under `/etc/helix-sso/tokens`.
  
  Both are hidden and admin-only.
- **Not stored:** the IdP's access tokens and refresh tokens are not kept. The ID token is kept in
  the HTTP session for sign-out only. With `graph-groups` on, the access token is used during the
  sign-in, only towards Microsoft Graph, and then dropped.
- **Clusters:** sign-in state lives in the HTTP session, so use sticky sessions, as clustering
  already needs. Servers sharing a repository see each other's SSO users within 5 minutes, and new
  or revoked tokens within a minute.
- **Session fixation:** the session id changes at every SSO sign-in.
- **Private keys:** Helix reads a key file only where the settings point, and keeps the key in memory. The
  settings API says only that a key is used, never its path, password or certificate. Neither the key, its
  password nor a signed statement is logged.
- **The settings file:** when the console saves `sso.properties`, the file becomes readable and
  writable by the server's own account only. A client secret entered in the console is stored as
  `ENC:…`, encrypted with the platform's password service, like `tray.properties`. That keeps it out of plain sight in
  backups and screenshots. It is not strong protection against someone who can read the server's
  files, so prefer an environment variable. Hand-written `ENC:` values work too; get one from
  `/pentaho/api/password/encrypt`. Secrets never appear in the settings API's answers or in the logs.
  Each save is logged with the administrator's name.
- **Changing the settings:** saving and testing (PUT and POST under `/plugin/helix-sso/api/settings`)
  need the Administer Security permission. They are CSRF-protected when the Helix Security Web
  plugin enforces CSRF, and are refused when a browser marks the request as coming from another
  site. Test connection reports only check results, and follows redirects only on the same server.
- **The break-glass account:** keep it local, list it in `sso.reserved-user-names`, and keep its
  password safe.
