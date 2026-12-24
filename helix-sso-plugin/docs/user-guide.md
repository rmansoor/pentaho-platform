# Signing in to Helix with single sign-on

*[Deutsch](user-guide.de.md)*

With single sign-on (SSO), people sign in to Helix through your organisation's own sign-in service, the
*identity provider*: the same one they use for email and other work applications. Helix supports any
OpenID Connect identity provider, with ready-made presets for **Okta**, **Microsoft Entra ID** (Azure AD),
**Google**, **Amazon Cognito**, **Auth0** and **Keycloak**.

This guide has two parts:

- **[For everyone](#part-1-for-everyone):** signing in and out, what happens the first time, sessions,
  access tokens for desktop and command-line tools, and what to do when sign-in doesn't work.
- **[For administrators](#part-2-for-administrators):** setting up each identity provider step by step,
  the **Single sign-on** settings page field by field, role mapping, several providers at once, the local
  administrator sign-in, every setting and error message, a checklist and a troubleshooting section.

The [administrator guide](admin-guide.md) has the same settings in reference form, plus installation,
API bearer tokens for services and the security notes.

**Contents**

- [Part 1: For everyone](#part-1-for-everyone)
  - [Sign in](#sign-in)
  - [Your first sign-in](#your-first-sign-in)
  - [What you may do: your roles](#what-you-may-do-your-roles)
  - [When your session ends](#when-your-session-ends)
  - [Sign out](#sign-out)
  - [Access tokens for desktop and command-line tools](#access-tokens-for-desktop-and-command-line-tools)
  - [When sign-in doesn't work](#when-sign-in-doesnt-work)
- [Part 2: For administrators](#part-2-for-administrators)
  - [Before you start](#before-you-start)
  - [How single sign-on works in Helix](#how-single-sign-on-works-in-helix)
  - [The Single sign-on settings page](#the-single-sign-on-settings-page)
  - [Keycloak, step by step (with a full walkthrough)](#keycloak)
  - [Okta](#okta)
  - [Microsoft Entra ID (Azure AD)](#microsoft-entra-id-azure-ad)
  - [Google](#google)
  - [Amazon Cognito](#amazon-cognito)
  - [Auth0](#auth0)
  - [Any other OpenID Connect provider](#any-other-openid-connect-provider)
  - [Several identity providers at once](#several-identity-providers-at-once)
  - [Local administrator sign-in alongside SSO](#local-administrator-sign-in-alongside-sso)
  - [Who may sign in: allowed domains and tenants](#who-may-sign-in-allowed-domains-and-tenants)
  - [Mapping groups to Helix roles](#mapping-groups-to-helix-roles)
  - [First sign-in, user records and existing accounts](#first-sign-in-user-records-and-existing-accounts)
  - [Sign-out and session length](#sign-out-and-session-length)
  - [Access tokens: administrator settings](#access-tokens-administrator-settings)
  - [Every setting in sso.properties](#every-setting-in-ssoproperties)
  - [Every message, and what to do](#every-message-and-what-to-do)
  - [Administrator checklist](#administrator-checklist)
  - [Troubleshooting and FAQ](#troubleshooting-and-faq)

In the pictures, Helix runs at `http://localhost:8730/pentaho` and a test Keycloak at
`http://localhost:8733`. On your server, use your own addresses, such as `https://bi.example.com/pentaho`.

---

# Part 1: For everyone

## Sign in

1. Open Helix in your browser, for example `https://bi.example.com/pentaho`.
2. Choose **Sign in with &lt;your organisation&gt;**. The name on the button is the one your administrator
   gave it, such as "Sign in with Example Corp".

   ![The Helix sign-in page with single sign-on](images/signin-sso.png)

3. Your organisation's sign-in page opens. Sign in there as usual, with your work account, password and
   any second step (an app, a code, a security key). If you are already signed in there, for example to
   your email, this step is skipped and you go straight back to Helix.

   ![The identity provider's own sign-in page (here Keycloak)](images/keycloak-07-signin-filled.png)

4. You are back in Helix, on the page you were opening, or on **Home**. Your user name is shown at the
   bottom of the left-hand bar.

   ![Signed in to Helix](images/signin-done-home.png)

**More than one button?** Your organisation may let people sign in through more than one service, for
example staff through one and partners through another. Choose the one your account belongs to.

![The sign-in page with two identity providers](images/signin-two-providers.png)

**Use a password instead** opens the classic user name and password form. It is for *local* Helix accounts
only, such as the administrator's. The password of your organisation account doesn't work there.

![Use a password instead, opened](images/signin-password-open.png)

## Your first sign-in

The first time you sign in, Helix makes your Helix account by itself. There is nothing to fill in and no
password to choose.

- Your **Helix user name** comes from your organisation account: usually your sign-in name
  (`alex.morgan`) or your email address (`alex.morgan@example.com`), depending on the identity provider.
  It doesn't change later, even if your name changes at your organisation.
- You get a **home folder** under `/home/<your user name>`, like every Helix user.
- Your **roles**, and so what you may do, come from your groups at your organisation (see below).

If the first sign-in fails with "Single sign-on could not sign you in", your user name may already belong
to another Helix account. Ask your administrator.

## What you may do: your roles

What you see and may do in Helix depends on your **roles**, such as *Report Author* or *Business Analyst*.
With single sign-on, your roles come from your **groups at your organisation**. Your administrator decides
which group gives which role.

- Roles are updated **every time you sign in**. If you were just added to a group, sign out and sign in
  again.
- If something is missing (a menu, the **Schedule** button, **Administration**), ask your administrator to
  check your groups. They can't change an SSO user's roles in Helix itself.
- People who sign in with Google get only the basic role, unless the administrator names them in the
  settings: Google sends no groups.

## When your session ends

Helix signs you out after **2 hours without activity** (your administrator can change this). If that happens
while you work, Helix asks you to sign in again in a small window and keeps your open pages and anything
you were changing.

![Your session has ended](images/session-ended.png)

- Choose **Sign in with &lt;your organisation&gt;**. A small sign-in window opens; sign in there if asked. If
  you are still signed in at your organisation, it closes by itself after a moment. You carry on where you
  were. If your browser blocks the window, Helix opens the full sign-in page instead and brings you back.
- **or with your user name and password** is for local Helix accounts only.
- **Use the full sign-in page instead** leaves the page and opens the normal sign-in page.
- **Not now** closes the window. What you were doing at that moment (opening or saving something) doesn't
  go through; sign in again before you carry on.

Messages in that window:

| Message | What to do |
| --- | --- |
| Single sign-on didn't sign you in. Try again, or use your password. | Choose the sign-in button again. If it keeps happening, use **Use the full sign-in page instead**. |
| This Google account can't be used here. Sign in with your company account. | You chose a personal Google account. Choose the button again and pick your company account. |
| You aren't signed in yet. Try again. | The sign-in window was closed before it finished. Choose the button again. |
| That user name and password didn't work. Try again. | Only for local accounts: check the user name and password. |

## Sign out

1. Choose your name at the bottom of the left-hand bar.
2. Choose **Sign out**.

![The user menu](images/user-menu.png)

This signs you out of Helix **and** of your organisation's sign-in service, so the next person at the
computer has to sign in again. You see the sign-in page with "You have signed out."

![Signed out](images/signin-signed-out.png)

Two exceptions: **Google** and **Amazon Cognito** don't offer this. Signing out of Helix signs you out of
Helix only; you stay signed in to your Google account or Cognito until you sign out there. On a shared
computer, also sign out at Google, or close the browser.

## Access tokens for desktop and command-line tools

Spoon, Kitchen, Pan, Report Designer and the import/export command-line tools can't open your
organisation's sign-in page. Instead, they sign in with your **Helix user name** and an **access token**
instead of a password. Scripts and other schedulers (such as Airflow or cron) use them too.

### Make a token

1. Choose your name at the bottom of the left-hand bar, then **Access tokens**.

   ![The Access tokens window](images/access-tokens-dialog.png)

2. Fill in:
   - **Name:** where the token is used, such as "Spoon on my laptop". Required.
   - **Expires in:** 30, 90, 180 or 365 days. Your administrator sets the default (90 days) and the
     longest allowed; longer choices aren't offered.
   - **Can be used for:**
     - **Everything you may do** (the default): the token can do whatever you may do in Helix.
     - **Running schedules from another scheduler:** the token can only list your schedules and run them
       now, for a tool such as Airflow or cron. It is marked "Runs schedules only".
3. Choose **Make token**.
4. **Copy the token now** with **Copy**. Helix shows it only once. If you lose it, revoke it and make
   another.

   ![A new access token, shown once](images/access-tokens-new.png)

Make a separate token for each tool and computer, so you can revoke one without affecting the others.
Keep tokens as safe as a password: anyone with your user name and a token can use Helix as you.

### Use a token

Wherever the tool asks for your Helix password, enter the token. Your user name is your Helix user name,
as shown at the bottom of the console's left-hand bar.

- **Spoon:** **Connect** (top right) > **Pentaho Repository**, with the repository URL
  `https://<server>/pentaho`. Sign in with your user name, and the token as the password.
- **Kitchen and Pan:** `-rep=<repository name> -user=<your user name> -pass=<token>`. The repository name
  is the one you gave the connection in Spoon on that computer.
- **Report Designer:** **File > Publish**, with the server URL `https://<server>/pentaho`, your user name,
  and the token as the password.
- **Import and export** (`import-export.sh` / `.bat`): `--url=https://<server>/pentaho --username=<your
  user name> --password=<token>`.
- **Scripts calling the REST API:** HTTP Basic authentication with your user name and the token.

In scripts, read the token from a protected file or environment variable rather than writing it into the
script.

### See, revoke and replace tokens

The **Access tokens** window lists your tokens with their expiry, when each was last used, and "Runs
schedules only" for limited ones.

![Your tokens](images/access-tokens-list.png)

- **Revoke** stops a token at once, for example when a laptop is lost or a script is retired.
- When a token expires, the tool's sign-in fails. Make a new token and update the tool.
- You can have up to 10 tokens (your administrator may set another limit). At the limit, Helix says "You
  have 10 tokens, the most you can have. Revoke one to make another."
- Your administrator can also revoke your tokens. When your Helix account is removed, all of them stop.

A token only works in tools and API calls: it doesn't work on the sign-in page, and it can't be used to
make more tokens. If you are signed in with a token and try, Helix says "Sign in with your password or
single sign-on to make access tokens."

**Tokens for scripts** under **Administration** is something else: tokens for the Plugin Manager's script
accounts, used only by the `helix-plugins` command line. See the Plugin Manager guide.

## When sign-in doesn't work

| What you see | What it means | What to do |
| --- | --- | --- |
| "Sign-in through &lt;provider&gt; is not available right now. Try again in a few minutes, or sign in below if you have a local account." | Helix can't reach your organisation's sign-in service. | Try again in a few minutes. If it lasts, tell your administrator. |
| "Single sign-on is not available right now. …" | The same, for a sign-in service that is no longer set up. | Reload the sign-in page; tell your administrator. |
| "Single sign-on could not sign you in. If this keeps happening, ask your administrator." | Your organisation signed you in, but Helix refused the account: for example, your user name belongs to another Helix account, or your account isn't allowed to use Helix. | Ask your administrator, and tell them the time you tried. |
| "This Google account cannot be used here. Sign in with your company account. If Google does not let you choose, sign out of this account at Google first." | You used a personal Google account, or one of another company. | Choose **Sign in** again and pick your company account. If Google picks the wrong one by itself, sign out of it at Google first. |
| An error page **at your organisation's sign-in service**, such as "Invalid parameter: redirect_uri", "redirect_uri_mismatch" or "AADSTS50011" | Helix isn't set up correctly at the sign-in service. | Tell your administrator; it isn't something you can fix. |
| "You are not assigned to this application" or similar, at your organisation's sign-in service | Your account hasn't been given access to Helix there. | Ask your administrator to assign you. |
| "That user name and password do not match." | Only for **Use a password instead**. | Local accounts only: your organisation password doesn't work there. Use **Sign in with …** instead. |
| "Too many failed sign-ins. This account is locked for a while: try again later, or ask your administrator." | Too many wrong passwords on the password form. | Wait, or ask your administrator. |
| You sign in but can't see or do something | Your groups don't give you that role. | Ask your administrator to check your groups. Sign out and in after a change. |
| Spoon, Kitchen or a script says your sign-in failed | The token is wrong, expired or revoked, or you used your organisation password. | Make a new access token and use it as the password. |

![Sign-in through a provider that isn't available](images/signin-error-unavailable.png)

![Sign-in refused](images/signin-error-refused.png)

---

# Part 2: For administrators

## Before you start

**Who can set up SSO:** people with the **Administer Security** permission (the *Administrator* role has it).
Only they see **Administration > Single sign-on**, and only when the Helix SSO plugin is installed. If the
page is missing, install the plugin first (see the [administrator guide](admin-guide.md#install-the-plugin)).

You need:

1. **The address people use for Helix**, such as `https://bi.example.com`. The examples below call it
   `<server>`.
2. **Administrator access to your identity provider**, to register Helix as an application there.
3. **An ID for each identity provider** in Helix: a short name of letters, digits, `-` and `_`, such as
   `okta` or `entra`. It is part of the return address and can't be changed later.
4. **A local administrator account that keeps working** if SSO doesn't (the "break-glass" account). The
   built-in `admin` is one. See [Local administrator sign-in](#local-administrator-sign-in-alongside-sso).
5. **Which groups should give which Helix roles.** Plan the groups at the identity provider first, for
   example `helix-admins`, `helix-authors` and `helix-readers`.

## How single sign-on works in Helix

Helix uses **OpenID Connect** with the *authorization code flow*. For every identity provider, you register
Helix as a **web application** (a "confidential client") with these values:

| What | Value |
| --- | --- |
| Application type | Web application, confidential, authorization code flow |
| Sign-in redirect URI (callback) | `https://<server>/pentaho/login/oauth2/code/<id>` |
| Sign-out redirect URI (post-logout) | `https://<server>/pentaho/index.jsp` |
| Scopes | `openid profile email` |
| Groups | a **groups claim** in the ID token (claim name `groups`, unless you say otherwise) |
| Client authentication | a client secret, or a private key (`private_key_jwt`) |

Helix shows you the exact two addresses for your server and ID in the **Add identity provider** panel.

What happens at a sign-in:

1. The person chooses **Sign in with …**. Helix sends the browser to the identity provider
   (`/pentaho/oauth2/authorization/<id>`). Before it does, it checks the provider answers (up to 2 seconds);
   if not, the sign-in page says the provider isn't available.
2. The person signs in at the identity provider, which sends them back to the redirect URI.
3. Helix checks the ID token (signature, issuer, audience, expiry), then its own rules: allowed domains and
   tenants, reserved and existing user names.
4. Helix takes the **user name** from one claim (`preferred_username` unless the preset or your settings
   say otherwise) and the **groups** from another, maps the groups to roles, and signs the person in.

**Provider presets.** In the settings, `provider` picks a preset that works out the issuer from the
provider's own terms (an Okta domain, an Entra tenant…) and uses the claims that provider sends:

| Provider | `provider=` (also accepted) | You give | Issuer Helix works out | User name | Groups |
| --- | --- | --- | --- | --- | --- |
| Keycloak | `keycloak` | `base-url`, `realm` | `<base-url>/realms/<realm>` | `preferred_username` | `groups` |
| Okta | `okta` | `domain`, optional `authorization-server` | `https://<domain>` or `https://<domain>/oauth2/<server>` | `preferred_username` | `groups` |
| Microsoft Entra ID | `entra` (`azure`, `azure-ad`, `azuread`, `microsoft`) | `tenant`, optional `authority-host` | `https://login.microsoftonline.com/<tenant>/v2.0` | `preferred_username` (the UPN) | `groups` (object IDs) |
| Google | `google` | nothing; `allowed-domains` is required | `https://accounts.google.com` | `email` | none |
| Amazon Cognito | `cognito` (`aws`, `aws-cognito`) | `user-pool-id`, optional `region` | `https://cognito-idp.<region>.amazonaws.com/<pool id>` | `cognito:username` | `cognito:groups` |
| Auth0 | `auth0` | `domain` | `https://<domain>/` | `email` | your own claim |
| Any other | `oidc` (the default) | `issuer-uri` | as given | `preferred_username` | `groups` |

Anything you set yourself (`issuer-uri`, `user-name-claim`, `groups-claim`) wins over the preset.

## The Single sign-on settings page

**Administration > Single sign-on** changes the identity providers, the role map and the sign-in page
without editing files or restarting the server. It has three cards: **Identity providers**, **Roles** and
**Sign-in page**, and **Save** / **Discard changes** at the bottom.

![The Single sign-on page before any provider is added](images/sso-tab-empty.png)

As shipped, there is no identity provider: "No identity providers yet. People sign in with their Helix
password only." The sign-in page then shows only the password form.

![The sign-in page without single sign-on](images/signin-password-only.png)

### Identity providers card

Each provider is listed with its button label, ID, **Provider**, **Issuer URL**, **Client ID** and where its
**Client secret** comes from, plus:

- **Show on sign-in** (on by default). Off hides the provider's button on the sign-in page. Nothing else
  changes: its own sign-in address (`/pentaho/oauth2/authorization/<id>`) and its API tokens still work.
  Use it to test a new provider before people see it, or for a provider only some people should use (send
  them the address).
- **Edit** opens the provider's panel. The ID can't be changed: "The ID can't change. The provider sends
  people back to …".
- **Remove** asks "Remove &lt;name&gt;?". When you save, its sign-in button goes. People signed in through it
  stay signed in until they sign out; their Helix accounts, files and schedules stay. Its links to local
  accounts, service accounts and its own role mappings are removed too.
- **Add identity provider** opens the panel below.

![Two identity providers](images/sso-providers-two.png)

### The Add identity provider panel, field by field

| Field | What to enter | Default and limits |
| --- | --- | --- |
| **Provider** | The kind of identity provider: Microsoft Entra ID, Google, Okta, Auth0, Amazon Cognito, Keycloak, or Other OpenID Connect provider. The fields below change with it, and a hint names what that provider needs. | Other OpenID Connect provider |
| **ID** | A short name, such as `okta`. It is part of the return address shown under the field. | Letters, digits, `-` and `_`, 1 to 64. Can't change after saving. Must be unique. |
| **Button label** | The name on the button: "Sign in with *Button label*". | Empty uses the ID. |
| Provider fields | Entra: **Directory (tenant) ID**, **Authority host**. Okta: **Domain**, **Authorization server**. Auth0: **Domain**. Amazon Cognito: **User pool ID**, **Region**. Keycloak: **Keycloak address**, **Realm**. Other: **Issuer URL**. | See each provider's section. |
| "Helix works out the issuer: …" | Shows the issuer the fields give. | Read only. |
| **Test connection** | Checks that the server can reach the provider (see below). | Doesn't check the client ID or secret. |
| **Client ID** | The client or application ID the provider gave you. | Required. |
| **Client secret** | One of: **Read it from an environment variable on the server** (with the variable's name), **Enter the secret**, or **None: a public client (PKCE protects the sign-in)**. When editing: **Keep the current secret**. | Environment variable, named `HELIX_SSO_SECRET` until you change it. |
| **Scopes** | The scopes Helix asks for, comma-separated. | `openid, profile, email`. Must include `openid`. |
| **API audience** | Optional. Lets services call the Helix REST API with this provider's own access tokens when they carry this audience. See the [administrator guide](admin-guide.md#services-calling-the-api-with-idp-tokens). | Empty: off. |
| **Who may sign in: Allowed domains** | Comma-separated email domains. Only people whose verified email address is in one may sign in. For Google: your Google Workspace domains (required). | Empty allows any. `*` allows any. |
| **Allowed tenants** (Entra only) | Comma-separated directory (tenant) IDs that may sign in. | Required with `organizations` or `common`. `*` allows any organisation. |
| **User names by tenant** (Entra, several tenants) | For each tenant, the domains of the user names that belong to it. **Add tenant** adds a row. | Needed with more than one allowed tenant. |
| **Accept new user names in other domains** (Entra, several tenants) | The first allowed tenant to send such a name keeps it. | Off. Never applies to existing local accounts. |
| **Advanced: Issuer URL override** | Replaces the issuer the provider type works out. | Empty. |
| **Advanced: User-name claim** | The claim that becomes the Helix user name. | Empty uses the preset's (`preferred_username`, `email` or `cognito:username`). |
| **Advanced: Groups claim** | The claim with the person's groups. | Empty uses the preset's (`groups` or `cognito:groups`). |
| **Advanced: Accept email addresses the provider hasn't verified** | Only for a provider that sends addresses it controls. | Off. |
| (bottom) "Register these at the provider. Sign-in returns to …; sign-out returns to …" | The two addresses to register at the provider. | Read only. |

**The three client secret choices:**

- **Read it from an environment variable on the server** (recommended): the secret stays out of Helix's
  files. Set the variable for the server process (for example in `start-pentaho.sh` or your service
  manager) **before the server starts**; a variable set later needs a restart. In the file this is
  `client-secret=env:NAME`.
- **Enter the secret:** Helix stores it encrypted in `sso.properties` (`ENC:…`), readable only by the
  server's account, and never shows it again. It applies at once.
- **None: a public client:** for a provider set up without a secret; PKCE protects the sign-in.
- A **private key** instead of a secret is set up in the file only; the panel then shows **Private key (set
  in the file)**. Choosing anything else removes the key's settings when you save (the key file stays). See
  [A private key instead of a client secret](admin-guide.md#a-private-key-instead-of-a-client-secret).

**Done** closes the panel; nothing is saved until you choose **Save** on the page. While something is
missing, **Done** is unavailable; point at it to see why (for example "Google needs at least one allowed
domain, or * for any Google account.").

### Test connection

**Test connection** asks the provider for its discovery document and signing keys, from the Helix server,
and shows four checks:

| Check | Passes when |
| --- | --- |
| **Discovery document** | `<issuer>/.well-known/openid-configuration` answers. |
| **Issuer matches** | The document names exactly the issuer Helix uses. |
| **Sign-in and token endpoints** | It names the authorization, token and keys endpoints. |
| **Signing keys** | The keys endpoint returns at least one key. |

![All four checks passed](images/sso-test-connection.png)

All passed: "The server can reach this provider. Sign-in also needs the client ID, secret and return
address registered there." The test can't check the client ID, the secret or the redirect URI: sign in once
to check those.

A failed check names the reason, such as "cannot reach localhost: ConnectException" (wrong address, or a
firewall between the server and the provider), "the document names another issuer" (the issuer must match
exactly, including `http`/`https`, a trailing `/` and the host name), "missing …", or "no signing keys at
jwks_uri".

![A failed test](images/sso-test-connection-failed.png)

### Roles card

- **Every single sign-on user gets:** the role everyone who signs in through SSO gets, in addition to the
  roles from their groups. Default **Authenticated**.
- **Group at the identity provider / Provider / Helix roles:** one row per group. Type the group name exactly
  as the provider sends it, choose **Add role…** to add one or more Helix roles, and **×** to remove one. The
  bin icon removes the row. **Add group** adds a row.
- **Provider** (shown with more than one identity provider): which provider's group this row is for, or
  **All providers**. "A provider with rows of its own uses only those. The others use the rows for all
  providers."

![Group-to-role rows](images/sso-tab-keycloak-saved.png)

### Sign-in page card

**Go straight to the identity provider:** the sign-in page skips itself and sends people straight to the
provider. Available only with exactly one provider shown on sign-in ("Available with exactly one identity
provider shown on sign-in."). The local administrator can still sign in at `/pentaho/Login?local=1`.

### Save, Discard changes and when a restart is needed

- **Save** checks the settings exactly as the server would at start-up. If something is wrong, it says
  "Not saved: &lt;problem&gt;" and saves nothing. When it works: "Single sign-on settings saved. They apply to
  the next sign-in." People already signed in stay signed in.
- **Discard changes** goes back to the saved settings.
- If someone else saved in between, Helix says "Someone changed the single sign-on settings since this page
  loaded. Reload the page and make your changes again." instead of overwriting their changes.
- **No restart** is needed for anything this page changes, except a client secret read from an
  environment variable that the server process doesn't have yet.
- **A restart is needed** after you edit `sso.properties` by hand. `sso.user-store` and `sso.post-login-url`
  always need one.
- The page rewrites only the lines it manages and keeps the rest of `sso.properties` as written, with its
  comments: service accounts, `sso.link`, user, token and reserved-name settings, Entra `graph-groups`,
  `graph-host`, `admin-tenants` and `tenant-role-map`, Google `user-roles`, and the private key settings are
  edited in the file.

---

## Keycloak

Keycloak is the provider you can run yourself, so this section walks through a complete set-up, from an
empty realm to a person signed in to Helix. The pictures were taken on a test Keycloak 26.

### 1. In Keycloak: groups and users

1. Choose your realm (top left). Here it is called *Example Corp*.
2. **Groups > Create group:** make one group for each kind of Helix user, such as `helix-admins`,
   `helix-authors` and `helix-readers`.

   ![Groups in Keycloak](images/keycloak-08-groups.png)

3. **Users >** a user **> Groups > Join Group:** add people to the groups. One person can be in several.

   ![A user's groups in Keycloak](images/keycloak-06-user-groups.png)

### 2. In Keycloak: register Helix as a client

1. **Clients > Create client.** Leave **Client type** at **OpenID Connect**. Enter a **Client ID**, such as
   `helix-server`, and a **Name** if you like. **Next**.

   ![Create client: General settings](images/keycloak-01-create-client.png)

2. **Capability config:** turn **Client authentication** **On** (this makes it a confidential client with a
   secret). Keep **Standard flow** ticked; leave **Direct access grants** and **Implicit flow** off. **Next**.

   ![Create client: Capability config](images/keycloak-02-capability.png)

3. **Login settings:**
   - **Valid redirect URIs:** `https://<server>/pentaho/login/oauth2/code/keycloak` (the ID you will use in
     Helix at the end). If people reach Helix by more than one address, add each.
   - **Valid post logout redirect URIs:** `https://<server>/pentaho/index.jsp`.
   - **Web origins:** `https://<server>`.

   Then **Save**.

   ![Create client: Login settings](images/keycloak-03-login-settings.png)

4. **Credentials** tab: leave **Client Authenticator** at **Client Id and Secret**. Copy the **Client Secret**
   (the copy icon); you need it on the Helix server. **Regenerate** makes a new one; Helix then needs the
   new one too.

   ![The client's Credentials tab](images/keycloak-04-credentials.png)

5. **Client scopes** tab > **helix-server-dedicated** > **Configure a new mapper** (or **Add mapper > By
   configuration**) > **Group Membership**:
   - **Name:** `groups`
   - **Token Claim Name:** `groups`
   - **Full group path:** **Off** (Helix then gets `helix-admins`, not `/helix-admins`; plain names in the
     role map match either way)
   - **Add to ID token:** **On**

   **Save**.

   ![The Group Membership mapper](images/keycloak-05-groups-mapper.png)

The **issuer** is `https://<keycloak>/realms/<realm>`. Use one address for Keycloak that works both in
people's browsers and from the Helix server: Keycloak names its issuer after the address it is called by,
and Helix refuses tokens from any other issuer. With Keycloak in a container, `localhost` inside the
container is not the Helix server's `localhost`.

### 3. On the Helix server: the secret

Set the client secret as an environment variable of the Helix server process, for example
`HELIX_SSO_KEYCLOAK_SECRET`, and restart the server once so it has the variable. (Or choose **Enter the
secret** in the next step; then no restart is needed.)

### 4. In Helix: add the provider

1. **Administration > Single sign-on > Add identity provider.**
2. **Provider:** Keycloak. **ID:** `keycloak` (the same as in the redirect URI). **Button label:** your
   organisation's name, such as *Example Corp*.
3. **Keycloak address:** `https://<keycloak>` (without `/realms/…`). **Realm:** the realm's name, such as
   `helix-demo`. Helix shows the issuer it works out.
4. **Test connection:** all four checks should pass.
5. **Client ID:** `helix-server`. **Client secret:** **Read it from an environment variable on the server**,
   `HELIX_SSO_KEYCLOAK_SECRET`.
6. **Done**.

   ![Keycloak in the Add identity provider panel](images/sso-provider-keycloak.png)

7. Open **Roles** and add a row for each group: `helix-admins` → Administrator, `helix-authors` → Report
   Author and Power User, `helix-readers` → Business Analyst.
8. **Save**. "Single sign-on settings saved. They apply to the next sign-in."

The same in `sso.properties`:

```properties
sso.registrations=keycloak
sso.registration.keycloak.provider=keycloak
sso.registration.keycloak.display-name=Example Corp
sso.registration.keycloak.base-url=https://sso.example.com
sso.registration.keycloak.realm=helix-demo
sso.registration.keycloak.client-id=helix-server
sso.registration.keycloak.client-secret=env:HELIX_SSO_KEYCLOAK_SECRET
sso.registration.keycloak.scopes=openid,profile,email
sso.role-map.helix-admins=Administrator
sso.role-map.helix-authors=Report Author,Power User
sso.role-map.helix-readers=Business Analyst
```

(`issuer-uri=https://sso.example.com/realms/helix-demo` instead of `base-url` and `realm` works too.)

### 5. Test the sign-in

1. In a private browser window, open `https://<server>/pentaho/Login`. It shows **Sign in with Example Corp**.
2. Choose it, and sign in at Keycloak as a test person who is in `helix-authors`.
3. You land on Helix **Home**, signed in as that person. They see what a Report Author and Power User may see
   (no **Administration**).
4. Choose the name at the bottom left, then **Sign out**: you see "You have signed out", and choosing **Sign
   in with Example Corp** again asks for the Keycloak password again.
5. In `tomcat/logs/pentaho.log`, a refused sign-in has a line starting `SSO sign-in through 'keycloak'
   refused:` with the reason.

### Keycloak: users and roles

- **User name:** the Keycloak **Username** (`preferred_username`).
- **Groups:** the groups the mapper sends. With **Full group path** on, Helix gets `/parent/helix-admins`;
  a plain role-map key (`helix-admins`) still matches the last part, and a key starting with `/` matches only
  that full path.
- Keycloak *roles* instead of groups: add a **User Realm Role** mapper with token claim name `roles`, and set
  **Groups claim** (Advanced) to `roles`. Nested claims work too: `realm_access.roles`.

### Keycloak: common errors

| What you see | Cause and fix |
| --- | --- |
| Keycloak: "We are sorry… Invalid parameter: redirect_uri" | The redirect URI isn't in **Valid redirect URIs**, or differs (http/https, host, port, ID, a trailing `/`). Copy it from the Helix panel. ![Invalid parameter: redirect_uri](images/keycloak-error-redirect-uri.png) |
| "Single sign-on could not sign you in" for everyone, right after Keycloak | The client secret is wrong or was regenerated. Keycloak's log says `invalid_client_credentials`. Set the new secret. |
| "Sign-in through … is not available right now" | Helix can't reach Keycloak at the issuer address, or the realm name is wrong. Use **Test connection**. |
| Everyone gets only the default role | No groups mapper, **Add to ID token** off, or a different claim name. Check the mapper. |
| Groups arrive as `/helix-admins` | **Full group path** is on. Either turn it off, or keep it: plain keys still match. |
| Everyone is refused after the realm was re-created | A new realm gives everyone new IDs, and their Helix names are still bound to the old ones (`belongs to another account at the identity provider` in the log). Remove the affected SSO users in **Administration > Users > Single sign-on users**. |
| Sign-out goes to a Keycloak "You are logged out" page | **Valid post logout redirect URIs** doesn't contain `https://<server>/pentaho/index.jsp`. |

---

## Okta

Steps from Okta's documentation for the Okta Admin Console (Workforce Identity Cloud).

### 1. In Okta: create the app integration

1. **Applications and Resources > Applications > Create App Integration** (older consoles: **Applications >
   Applications**).
2. **Sign-in method:** **OIDC - OpenID Connect**. **Application type:** **Web Application**. **Next**.

   > Screenshot needed: Okta "Create a new app integration" dialog with OIDC - OpenID Connect and Web Application selected.

3. **General Settings:**
   - **App integration name:** Helix.
   - **Grant type:** **Authorization Code** (ticked by default).
   - **Sign-in redirect URIs:** `https://<server>/pentaho/login/oauth2/code/okta`.
   - **Sign-out redirect URIs:** `https://<server>/pentaho/index.jsp`.
4. **Assignments:** **Limit access to selected groups** and choose the groups that may use Helix (or allow
   everyone). **Save**.

   > Screenshot needed: Okta "New Web App Integration" general settings with the two redirect URIs and Assignments.

5. On the app's **General** tab, under **Client Credentials**, copy the **Client ID** and the **Client
   secret**. Keep **Client authentication** at **Client secret** (or **Public key / Private key** for a
   private key; see [the administrator guide](admin-guide.md#a-private-key-instead-of-a-client-secret)).

   > Screenshot needed: Okta app General tab, Client Credentials section (secret hidden).

6. People and groups who should use Helix must be **assigned** to the app (**Assignments** tab).

### 2. In Okta: send groups

Which way depends on the **authorization server** you use:

- **A custom authorization server** (for example `default`; issuer `https://<your-okta-domain>/oauth2/default`):
  **Security > API > Authorization Servers >** `default` **> Claims > Add Claim**:
  - **Name:** `groups`
  - **Include in token type:** **ID Token**, **Always**
  - **Value type:** **Groups**
  - **Filter:** **Starts with** `helix-` (or **Matches regex** `.*` for all groups; keep the list short)
  - **Create**. The server's **Access Policies** must have a rule that lets the Helix app in.

  > Screenshot needed: Okta authorization server "Add Claim" dialog for the groups claim.

- **The org authorization server** (issuer `https://<your-okta-domain>`): on the app's **Sign On** tab,
  **OpenID Connect ID Token > Edit**: **Group claim type** **Filter**, **Group claims filter** `groups`
  **Starts with** `helix-`. **Save**. Also add `groups` to the **Scopes** in Helix: `openid, profile, email,
  groups`.

  > Screenshot needed: Okta app Sign On tab, OpenID Connect ID Token section with the groups claim filter.

### 3. In Helix

**Administration > Single sign-on > Add identity provider**, **Provider:** Okta.

![Okta in the Add identity provider panel](images/sso-provider-okta.png)

| Field | Value |
| --- | --- |
| ID | `okta` |
| Button label | your organisation's name |
| Domain | your Okta domain, such as `example.okta.com` (or your custom domain), without `https://` |
| Authorization server | `default` (or your custom server's ID); empty for the org authorization server |
| Client ID / Client secret | from the app's **General** tab |

Map your Okta group names under **Roles**, then **Save**. In the file:

```properties
sso.registrations=okta
sso.registration.okta.provider=okta
sso.registration.okta.display-name=Example Corp
sso.registration.okta.domain=example.okta.com
sso.registration.okta.authorization-server=default
sso.registration.okta.client-id=<client id>
sso.registration.okta.client-secret=env:HELIX_SSO_OKTA_SECRET
sso.registration.okta.role-map.helix-admins=Administrator
sso.registration.okta.role-map.helix-authors=Report Author
```

**Users and roles:** the user name is Okta's `preferred_username`, usually the person's Okta username (an
email address). Groups are the Okta group names the claim lets through.

**Test:** **Test connection** passes; then sign in as an assigned test person in a private window, and check
that they get the roles of their groups.

### Okta: common errors

| What you see | Cause and fix |
| --- | --- |
| Okta: "400 Bad Request: The 'redirect_uri' parameter must be a Login redirect URI in the client app settings" | The redirect URI isn't in **Sign-in redirect URIs**, exactly (case, trailing `/`, port, ID). |
| Okta: "User is not assigned to the client application." | Assign the person, or one of their groups, to the app. |
| Everyone gets only the default role | The groups claim is on the wrong authorization server (app **Sign On** tab = org server; **Security > API** = custom server), it is in the access token only, or the filter doesn't match. With the org server, add `groups` to **Scopes**. |
| "Sign-in through … is not available right now", or the test says the issuer doesn't match | **Authorization server** in Helix doesn't match where the app is used: `default` gives `/oauth2/default`; empty gives the org server. |
| "Single sign-on could not sign you in" for everyone right after Okta (Okta logs `invalid_client`) | Wrong client secret, or **Client authentication** isn't **Client secret**. |
| Okta: "Policy evaluation failed" or no rule matches | The custom authorization server has no access policy rule for the Helix app. |

---

## Microsoft Entra ID (Azure AD)

Steps from Microsoft's documentation for the Microsoft Entra admin center.

### 1. In Entra: register the application

1. **Entra ID > App registrations > New registration.**
2. **Name:** Helix. **Supported account types:**
   - **Single tenant only** (your own organisation): recommended.
   - **Multiple Entra ID tenants**: only if people from other organisations must sign in (see
     [several tenants](#several-entra-tenants)).
3. **Redirect URI:** platform **Web**, `https://<server>/pentaho/login/oauth2/code/entra`. **Register**.

   > Screenshot needed: Entra "Register an application" page with name, supported account types and the Web redirect URI.

4. On **Overview**, copy the **Application (client) ID** and the **Directory (tenant) ID**.

   > Screenshot needed: Entra app Overview with Application (client) ID and Directory (tenant) ID (values blurred).

5. **Authentication** (**Redirect URI configuration** tab, **Add Redirect URI**, **Web**): also add
   `https://<server>/pentaho/index.jsp` as a redirect URI. Entra checks the address it returns to after
   sign-out against this list.
6. **Certificates & secrets > Client secrets > New client secret:** a description and an expiry, **Add**. Copy
   the **Value** at once (not the *Secret ID*); Entra never shows it again. Note the expiry date: sign-in
   stops when the secret expires. (Microsoft recommends a certificate for production: **Certificates >
   Upload certificate**; see [the administrator guide](admin-guide.md#a-private-key-instead-of-a-client-secret).)

   > Screenshot needed: Entra Certificates & secrets, New client secret panel.

7. **Token configuration > Add groups claim:** tick **Security groups** (or **Groups assigned to the
   application**, which keeps the list short in big organisations). Under **ID**, keep **Group ID**.
   **Add**.

   > Screenshot needed: Entra Token configuration, "Edit groups claim" panel.

8. **API permissions:** `User.Read` is there by default. If your organisation doesn't let people consent
   themselves, choose **Grant admin consent for &lt;tenant&gt;**.
9. Optional, to let only some people in: **Entra ID > Enterprise apps >** Helix **> Properties > Assignment
   required? Yes**, then **Users and groups > Add user/group**.

### 2. In Helix

**Administration > Single sign-on > Add identity provider**, **Provider:** Microsoft Entra ID.

![Microsoft Entra ID in the Add identity provider panel](images/sso-provider-entra.png)

| Field | Value |
| --- | --- |
| ID | `entra` |
| Directory (tenant) ID | the tenant ID, or a verified domain of the tenant; `organizations` or `common` for several organisations |
| Authority host | empty; `login.microsoftonline.us` (US Government) or `login.partner.microsoftonline.cn` (China) for a national cloud |
| Client ID | the Application (client) ID |
| Client secret | the secret's **Value** |

In the file:

```properties
sso.registrations=entra
sso.registration.entra.provider=entra
sso.registration.entra.display-name=Microsoft
sso.registration.entra.tenant=<directory (tenant) id>
sso.registration.entra.client-id=<application (client) id>
sso.registration.entra.client-secret=env:HELIX_SSO_ENTRA_SECRET
sso.registration.entra.role-map.<group object id>=Administrator
```

### Entra: users and roles

- **User name:** `preferred_username`, which is the person's **UPN** (`alex.morgan@example.com`). If your
  users have short names in Helix today, see [existing accounts](#existing-local-accounts). Don't use
  `email` as the user name with Entra: Entra doesn't verify it, so Helix refuses it unless **Accept email
  addresses the provider hasn't verified** is on.
- **Groups:** Entra sends group **object IDs** (GUIDs), not names. Put the object ID in the **Group at the
  identity provider** column. To see names instead, define **App roles** on the app registration, assign them
  to groups, and set **Groups claim** (Advanced) to `roles`: then map the app roles' **Value**s.
- **More than 200 groups:** Entra then leaves the groups out ("overage"), and the person gets only the
  default role. Use **Groups assigned to the application** or app roles, or let Helix read the groups from
  Microsoft Graph: `sso.registration.entra.graph-groups=true` in the file (and **Grant admin consent** for
  `User.Read`). See [Reading groups from Microsoft Graph](admin-guide.md#reading-groups-from-microsoft-graph).
- **Renamed people** keep their Helix account: Helix recognises Entra users by tenant and object ID, not by
  name.

### Several Entra tenants

With **Directory (tenant) ID** `organizations` (or `common`), people from any organisation could reach your
sign-in, so you must say which may sign in:

- **Allowed tenants:** the tenant IDs, comma-separated (required). `*` allows any organisation; use it only
  on purpose.
- **User names by tenant:** with more than one allowed tenant, list the domains of the user names that belong
  to each tenant (`example.com` → your tenant, `partner.example` → the partner's). A new name in another
  domain is refused, unless **Accept new user names in other domains** is on.
- **Administrator roles** in the shared role map count only for tenants listed in
  `sso.registration.entra.admin-tenants=<your tenant id>` (in the file). Without that line, nobody who signs
  in through Entra gets an administrator role. A tenant can have a role map of its own:
  `sso.registration.entra.tenant-role-map.<tenant id>.<group>=<roles>`.

Details: [Roles from several tenants](admin-guide.md#roles-from-several-tenants).

### Entra: test

**Test connection** passes. Then sign in as a test person in a private window. The log line
`SSO sign-in through 'entra'` shows refusals; `Entra group overage` shows a person with too many groups.

### Entra: common errors

| What you see | Cause and fix |
| --- | --- |
| Microsoft: **AADSTS50011** "The redirect URI … does not match the redirect URIs configured for the application" | Add the exact redirect URI under **Authentication** (Web platform). Changes can take a few minutes. |
| Microsoft: **AADSTS7000215** "Invalid client secret is provided." | You used the secret's ID instead of its **Value**, or the wrong secret. Make a new one. |
| Microsoft: **AADSTS7000222** "The provided client secret keys are expired." | Make a new secret and update Helix before the old one expires. |
| Microsoft: **AADSTS50105** "The signed in user isn't assigned to a role for the signed in app." | **Assignment required?** is on: assign the person or their group. |
| Microsoft: **AADSTS700016** "Application … was not found in the directory" | Wrong **Directory (tenant) ID** or **Client ID**. |
| Microsoft: **AADSTS65001** (consent) | **Grant admin consent** under **API permissions**. |
| Only the default role | No groups claim, the role map uses names instead of object IDs, or more than 200 groups. |
| "Single sign-on could not sign you in" for new people from another tenant | Their tenant isn't in **Allowed tenants**, or nothing in **User names by tenant** gives their domain to their tenant. |
| Administrators from Entra lost their administrator role | Several tenants are allowed, and yours isn't in `admin-tenants`. |

---

## Google

Steps from Google's documentation for the Google Cloud console (**Google Auth Platform**). For staff only,
you need **Google Workspace**.

### 1. In Google Cloud: the consent screen and the client

1. In the Google Cloud console, choose (or create) a project and open **Google Auth Platform**. If no app is
   registered yet, Google asks you to set one up.
2. **Branding:** **App name** (Helix), **User support email**, **Developer contact information**.
3. **Audience:** **User type** **Internal**: only accounts of your Google Workspace organisation can sign in.
   (**External** is for people outside it; then Helix's **Allowed domains** decide.)

   > Screenshot needed: Google Auth Platform, Audience page with User type Internal.

4. **Data access:** add the scopes `openid`, `.../auth/userinfo.email` and `.../auth/userinfo.profile`.
5. **Clients > Create client:** **Application type** **Web application**, a name, and under **Authorized
   redirect URIs** `https://<server>/pentaho/login/oauth2/code/google`. **Create**.

   > Screenshot needed: Google Auth Platform "Create OAuth client ID" with Web application and the authorized redirect URI.

6. Copy the **Client ID** and the **Client secret** now: Google shows the full secret only once. Changes can
   take a few minutes to apply.

   > Screenshot needed: Google OAuth client created dialog (client ID and secret blurred).

### 2. In Helix

**Provider:** Google. Nothing else to fill in for the provider: the issuer is always
`https://accounts.google.com`.

![Google in the Add identity provider panel](images/sso-provider-google.png)

| Field | Value |
| --- | --- |
| ID | `google` |
| Client ID | `<number>-<…>.apps.googleusercontent.com` |
| Client secret | from step 6 |
| **Allowed domains** | **Required:** your Google Workspace domains, such as `example.com` |

```properties
sso.registrations=google
sso.registration.google.provider=google
sso.registration.google.display-name=Google
sso.registration.google.client-id=<client id>.apps.googleusercontent.com
sso.registration.google.client-secret=env:HELIX_SSO_GOOGLE_SECRET
sso.registration.google.allowed-domains=example.com
```

### Google: users and roles

- **User name:** the verified email address (`alex.morgan@example.com`).
- **Allowed domains is required**, because every Google account shares one issuer. Only accounts **run by**
  one of those Google Workspace domains may sign in (Helix checks the Workspace, not the address). **A
  personal Google account is refused, even with an address in your domain.** `gmail.com` in the list lets
  personal Gmail accounts in; `*` lets any Google account in.
- **Google sends no groups.** Every Google user gets **Every single sign-on user gets** (default
  Authenticated) and nothing more. To give named people more roles, add lines to the file, then restart:

  ```properties
  sso.registration.google.user-roles.gina@example.com=Report Author,Power User
  ```

  The Administrator role can't be given this way. Details:
  [Roles for named Google users](admin-guide.md#roles-for-named-google-users).
- **Sign-out** from Helix doesn't sign people out of Google: Google offers no sign-out for other sites.

### Google: test

Sign in with a company account in a private window: it works. Then try a personal Gmail account: it gets
"This Google account cannot be used here. Sign in with your company account."

### Google: common errors

| What you see | Cause and fix |
| --- | --- |
| Google: "Error 400: redirect_uri_mismatch" | The redirect URI isn't in **Authorized redirect URIs**, exactly. |
| Google: "Error 403: org_internal" | **User type** is Internal and the person's account is outside your organisation. |
| "This Google account cannot be used here…" | A personal account, or one of a Workspace not in **Allowed domains**. The log says `is a personal Google account` or names the Workspace: add that domain if it is yours. |
| Save says "Google needs at least one allowed domain, or * for any Google account." | Fill in **Allowed domains**. |
| Only the default role | Expected: Google sends no groups. Use `user-roles` entries, or a provider that sends groups. |
| "Single sign-on could not sign you in" for everyone (Google: `invalid_client`) | Wrong or rotated client secret; Google shows a secret only once, so make a new one. |

---

## Amazon Cognito

Steps from Amazon's documentation for Cognito user pools in the AWS console.

### 1. In Cognito: the domain, the app client and groups

1. **Amazon Cognito > User pools >** your pool (or **Create user pool**). Note the **User pool ID**, such as
   `eu-west-1_AbCdEf123`.
2. **Domain:** if the pool has none, add a **Cognito domain** (or your own domain) and choose **Managed
   login** (or the classic hosted UI). With managed login, assign a style to the app client.
3. **App clients > Create app client:**
   - **Application type:** **Traditional web application** (it has a client secret).
   - **Name:** Helix.
   - **Return URL:** `https://<server>/pentaho/login/oauth2/code/cognito`.
   - **Create app client**.

   > Screenshot needed: Cognito "Set up resources for your application" with Traditional web application and the return URL.

4. On the app client's **Login pages** tab, **Edit**:
   - **Allowed callback URLs:** `https://<server>/pentaho/login/oauth2/code/cognito`.
   - **Allowed sign-out URLs:** `https://<server>/pentaho/index.jsp`.
   - **OAuth 2.0 grant types:** **Authorization code grant**.
   - **OpenID Connect scopes:** `openid`, `email`, `profile`.

   > Screenshot needed: Cognito app client Login pages, Edit managed login pages configuration.

5. Copy the **Client ID** and **Client secret** from the app client's page. If the console stored the secret
   in AWS Secrets Manager with automatic rotation, turn rotation off or update Helix each time: Helix keeps
   one secret.
6. **Groups > Create group** for each kind of Helix user, and **Add users to this group**.

   > Screenshot needed: Cognito Groups page with the Helix groups.

### 2. In Helix

**Provider:** Amazon Cognito.

![Amazon Cognito in the Add identity provider panel](images/sso-provider-cognito.png)

| Field | Value |
| --- | --- |
| ID | `cognito` |
| User pool ID | `eu-west-1_AbCdEf123` (it must look like `<region>_<id>`) |
| Region | empty: taken from the pool ID |
| Client ID / Client secret | from the app client |

```properties
sso.registrations=cognito
sso.registration.cognito.provider=cognito
sso.registration.cognito.display-name=Company sign-in
sso.registration.cognito.user-pool-id=eu-west-1_AbCdEf123
sso.registration.cognito.client-id=<app client id>
sso.registration.cognito.client-secret=env:HELIX_SSO_COGNITO_SECRET
sso.registration.cognito.role-map.helix-admins=Administrator
```

### Cognito: users and roles

- **User name:** `cognito:username` (the pool's username).
- **Groups:** `cognito:groups`, the Cognito group names. Map them under **Roles**.
- **Sign-out** from Helix doesn't end the Cognito session: Cognito's sign-out isn't OpenID Connect sign-out.

### Cognito: test

**Test connection** passes (it reads `https://cognito-idp.<region>.amazonaws.com/<pool id>`, not your login
domain). Then sign in as a test user who is in a group.

### Cognito: common errors

| What you see | Cause and fix |
| --- | --- |
| Cognito: `redirect_mismatch` | The redirect URI isn't in **Allowed callback URLs**, exactly. |
| Cognito: `unauthorized_client` | **Authorization code grant** isn't on for the app client. |
| Cognito: `invalid_scope` | A scope Helix asks for (`openid`, `profile`, `email`) isn't allowed on the app client. |
| The login page doesn't load | The pool has no domain, or the app client has no managed login style. |
| "Single sign-on could not sign you in" for everyone | Wrong secret, the app client has no secret (recreate it as **Traditional web application**), or the secret was rotated. |
| Save says "user-pool-id must look like <region>_<id>" | Copy the **User pool ID**, not the pool's name or ARN. |

---

## Auth0

Steps from Auth0's documentation for the Auth0 Dashboard.

### 1. In Auth0

1. **Applications > Applications > Create Application:** a name, **Regular Web Applications**, **Create**.
2. **Settings** tab:
   - Note the **Domain**, **Client ID** and **Client Secret**.
   - **Allowed Callback URLs:** `https://<server>/pentaho/login/oauth2/code/auth0`.
   - **Allowed Logout URLs:** `https://<server>/pentaho/index.jsp`.
   - **Save Changes**.

   > Screenshot needed: Auth0 application Settings tab with Allowed Callback URLs and Allowed Logout URLs.

3. **Credentials** tab: **Authentication Method** **Client Secret (Post)** or **Client Secret (Basic)**.
4. **Groups:** Auth0 sends none by default. **Actions > Library > Create Action > Create Custom Action**,
   trigger **Login / Post Login**, with:

   ```js
   exports.onExecutePostLogin = async (event, api) => {
     api.idToken.setCustomClaim('https://helix.example.com/groups', event.authorization?.roles || []);
   };
   ```

   **Deploy**, then add it to **Actions > Triggers > post-login** (or **Flows > Login**) and **Apply**.

   > Screenshot needed: Auth0 post-login Action editor with the custom claim.

### 2. In Helix

**Provider:** Auth0. **Domain:** `example.eu.auth0.com` (or your custom domain). Under **Advanced**, **Groups
claim:** `https://helix.example.com/groups` (the claim name from the Action, exactly).

![Auth0 in the Add identity provider panel](images/sso-provider-auth0.png)

```properties
sso.registrations=auth0
sso.registration.auth0.provider=auth0
sso.registration.auth0.domain=example.eu.auth0.com
sso.registration.auth0.client-id=<client id>
sso.registration.auth0.client-secret=env:HELIX_SSO_AUTH0_SECRET
sso.registration.auth0.groups-claim=https://helix.example.com/groups
```

**Users and roles:** the user name is the **verified email**; the groups are the Auth0 role names the Action
sends.

### Auth0: common errors

| What you see | Cause and fix |
| --- | --- |
| Auth0: "Callback URL mismatch" | Add the exact redirect URI to **Allowed Callback URLs**. |
| Sign-out stops at Auth0 | Add `https://<server>/pentaho/index.jsp` to **Allowed Logout URLs**. |
| Only the default role | The Action isn't deployed or isn't in the login flow, or **Groups claim** in Helix differs from the claim name. |
| "Single sign-on could not sign you in" (log: `has not verified the email address`) | The person's email isn't verified at Auth0. |
| The test says the issuer doesn't match | Use the domain only: Helix adds `https://` and the trailing `/` itself. |

---

## Any other OpenID Connect provider

Ping, OneLogin, JumpCloud, IBM Security Verify, Salesforce, GitLab and others work as long as they support
OpenID Connect. Providers that do only OAuth 2.0 (GitHub, for example) are not supported.

1. At the provider, create a **web** OpenID Connect application with the values in
   [How single sign-on works in Helix](#how-single-sign-on-works-in-helix), and add a groups claim to the ID
   token.
2. In Helix, **Provider:** Other OpenID Connect provider. **Issuer URL:** the address the provider's
   discovery document lives under, without `/.well-known/openid-configuration`, exactly as the provider names
   itself.
3. If the provider names users or groups with other claims, set **User-name claim** and **Groups claim**
   under **Advanced**.

![Another OpenID Connect provider](images/sso-provider-oidc.png)

```properties
sso.registrations=company
sso.registration.company.display-name=Company sign-in
sso.registration.company.issuer-uri=https://idp.example.com
sso.registration.company.client-id=helix-server
sso.registration.company.client-secret=env:HELIX_SSO_SECRET
```

---

## Several identity providers at once

You can add as many providers as you like; each gets its own **Sign in with …** button. The buttons are
listed in the order the server registers them, which may differ from the order in the settings.

![Two providers on the sign-in page](images/signin-two-providers.png)

- **Give each its own role rows.** Under **Roles**, choose the **Provider** of each row. A provider with rows
  of its own uses only those. With rows for **All providers**, any provider that sends a group of that name
  gets those roles, and the page warns: "… use the rows for all providers, so any of them can grant those
  roles by sending a group of that name. Choose a provider for each row to keep them apart."

  ![Rows shared by all providers: a warning](images/sso-roles-shared-warning.png)

  ![Rows per provider](images/sso-roles-per-provider.png)

  In the file this is `sso.registration.<id>.role-map.<group>=…` instead of `sso.role-map.<group>=…`.
- **User names must not clash.** A user name belongs to the provider account that used it first; the same
  name from another provider is refused.
- **Hide a provider** with **Show on sign-in** off: it keeps working at
  `https://<server>/pentaho/oauth2/authorization/<id>`.
- **Go straight to the identity provider** works only with exactly one provider shown.

## Local administrator sign-in alongside SSO

Local Helix accounts (and LDAP or database users, if your server uses them) keep working next to SSO:

- On the sign-in page, **Use a password instead** opens the password form.
- `https://<server>/pentaho/Login?local=1` always shows the password form ("Sign in with a password — For
  local accounts, such as the administrator."), even with **Go straight to the identity provider** on. **Back
  to single sign-on** returns to the normal page. Bookmark this address: it is your **break-glass** way in
  when the identity provider is down or misconfigured.

  ![The password-only sign-in page](images/signin-local.png)

- `sso.reserved-user-names` (default `admin`) lists names SSO may never sign in as. **Add your break-glass
  account's name** (in the file), so nobody at the identity provider can take it. The repository
  administrator's own name is always refused.
- 10 failed password sign-ins from one address within 24 hours lock the password form for that address: "Too
  many failed sign-ins…". A server restart clears it.

## Who may sign in: allowed domains and tenants

By default, **anyone the identity provider signs in** may use Helix. To narrow it down:

1. **At the identity provider** (best): assign only the right people or groups to the Helix app (Okta
   Assignments, Entra **Assignment required?**, Google Internal audience, Keycloak realm membership).
2. **Allowed domains** in Helix: only people whose **verified** email domain is listed. Required for Google,
   where it means the Google Workspace that runs the account.
3. **Allowed tenants** (Entra): only these tenant IDs.
4. **Accept email addresses the provider hasn't verified:** off by default. With it off, an unverified email
   doesn't count for **Allowed domains**, and a user name taken from `email` must be verified.

People refused by these rules see "Single sign-on could not sign you in" (Google: "This Google account cannot
be used here…"); the log names the rule.

## Mapping groups to Helix roles

- **Every single sign-on user gets** one role (default **Authenticated**), plus the roles of their groups.
- **A group name** is matched as the provider sends it. Plain names match the last part of a path
  (`helix-admins` matches `/corp/helix-admins`); a name starting with `/` matches only that full path. Write
  spaces in the file as `\ `: `sso.role-map.data\ team=Report Author`.
- **Roles are refreshed at every sign-in**, and also count for the person's schedules and access tokens. A
  group change at the provider applies at their next sign-in.
- **SSO users' roles can't be changed in Administration > Users.** Change their groups, or the role map.
- **Mapped roles have exactly the permissions they have in Administration > Permissions.** Check the
  defaults: *Business Analyst* can't schedule, and neither *Business Analyst* nor *Report Author* may
  **Create content**, so a scheduled report can't save its output. Map groups to roles with the permissions
  people need.
- Entra special cases: object IDs, app roles, Graph groups, tenants' own maps and `admin-tenants`
  ([above](#microsoft-entra-id-azure-ad)). Google: `user-roles` per person ([above](#google)).

## First sign-in, user records and existing accounts

**First sign-in.** Helix makes the account by itself: there is no invitation or approval step. It records the
person (name, provider, the provider's ID for them, email, last sign-in, roles) under `/etc/helix-sso` in the
repository, so schedules, sharing and user pickers know them while they are signed out
(`sso.user-store=repository`, the default). Use `none` only when your own user directory (LDAP, for example)
already knows every SSO user and their roles.

**Each name belongs to one provider account.** The first sign-in **binds** the Helix user name to that
provider account (for Entra: tenant and object ID). Someone else who later arrives with the same name is
refused.

**Managing SSO users.** **Administration > Users** lists them under **Single sign-on users**, with "Signs in
through &lt;provider&gt;", **Email**, **Last signed in**, their current roles, their **Access tokens**, and for
Entra the tenant and object ID.

![An SSO user in Administration > Users](images/admin-sso-user.png)

**Remove** forgets the person: they leave the user lists; their schedules run without roles until they sign
in again (hand schedules over first: **Schedules >** select **> Change owner…**); their access tokens are
revoked; and the name is released, so the next person to sign in with it takes it over. Their files stay. To
keep someone out, also remove or disable them at the identity provider.

### Existing local accounts

If a person already has a local Helix account (or an LDAP or database account) with the same name, the SSO
sign-in is **refused** by default, so nobody at the identity provider can take over that account. To move
existing users to SSO and keep their files:

1. Make sure the provider's user name is the **same** as their Helix name (or choose another claim).
2. Link the accounts in the file: `sso.link.<id>=suzy,pat`, or during the move `sso.link.<id>=*` (logged as a
   warning at every start-up).
3. Each linked account is bound at its first SSO sign-in. When everyone has signed in once, remove the `*`.

Details: [Moving an existing site to SSO](admin-guide.md#moving-an-existing-site-to-sso).

## Sign-out and session length

- **Sign out** ends the Helix session and, for providers that offer it (Keycloak, Okta, Entra, Auth0 and
  most others), the identity provider's session too, then returns to `https://<server>/pentaho/index.jsp`.
  This is why that address must be registered as the post-logout redirect URI. Google and Cognito don't offer
  it: people stay signed in there.
- **Session length:** a Helix session ends after **120 minutes without activity**. This is the
  `<session-timeout>` in `tomcat/webapps/pentaho/WEB-INF/web.xml`, in minutes; restart after changing it.
  The identity provider's own session has its own length: when Helix asks again and the person is still
  signed in there, they come straight back.
- Helix keeps no refresh tokens: a session ends when it ends, and the person signs in again (usually without
  typing anything).
- **Where people land:** after signing in they go to the page they were opening, or to
  `sso.post-login-url` (default `/console/home`). Restart after changing it.

## Access tokens: administrator settings

People make [access tokens](#access-tokens-for-desktop-and-command-line-tools) themselves. In
`sso.properties` (restart after changing):

| Setting | Default | What it does |
| --- | --- | --- |
| `sso.tokens.enabled` | `true` | Lets people make access tokens. |
| `sso.tokens.default-days` | `90` | The expiry offered first. |
| `sso.tokens.max-days` | `365` | The longest expiry allowed (1 to 3650). |
| `sso.tokens.max-per-user` | `10` | How many tokens one person may have. |

- Administrators can see and revoke anyone's tokens on that person's card in **Administration > Users**.
  Removing the person revokes them all.
- Tokens use the person's **current** roles: a group change or removal applies at once.
- Helix keeps only a sealed hash of each token, never the token itself. How tokens and SSO user records are
  kept is described in
  [System folders under /etc and sealed Helix SSO records](https://ramaizmansoor.atlassian.net/wiki/spaces/HELIX/pages/3441102).
- Services that already have credentials at your identity provider can call the API with the provider's own
  access tokens instead: **API audience** in the panel, and
  [Services calling the API with IdP tokens](admin-guide.md#services-calling-the-api-with-idp-tokens).

## Every setting in sso.properties

The file is `pentaho-solutions/system/helix-sso/sso.properties`. **Restart the server after editing it by
hand.** A mistake stops the plugin at start-up, and `pentaho.log` names the property.

### Per identity provider: `sso.registration.<id>.…`

| Setting | Console field | Default | What it does |
| --- | --- | --- | --- |
| `sso.registrations` | (the list) | none | The IDs of the providers, comma-separated. |
| `display-name` | Button label | the ID | "Sign in with *…*". |
| `show-on-sign-in` | Show on sign-in | `true` | `false` hides the button only. |
| `provider` | Provider | `oidc` | `keycloak`, `okta`, `entra` (`azure`, `azure-ad`, `azuread`, `microsoft`), `google`, `cognito` (`aws`, `aws-cognito`), `auth0`, `oidc`. |
| `issuer-uri` | Issuer URL / Issuer URL override | from the preset | The issuer; wins over the preset. Required for `oidc`. |
| `base-url`, `realm` | Keycloak address, Realm | required for Keycloak | |
| `domain` | Domain | required for Okta, Auth0 | A host name, without `https://`. |
| `authorization-server` | Authorization server | none | Okta custom authorization server, such as `default`. |
| `tenant` | Directory (tenant) ID | required for Entra | Tenant ID, verified domain, `organizations` or `common`. |
| `authority-host` | Authority host | `login.microsoftonline.com` | Entra national clouds. |
| `user-pool-id`, `region` | User pool ID, Region | required for Cognito | Region from the pool ID unless set. |
| `client-id` | Client ID | required | |
| `client-secret` | Client secret | none | The secret, `env:NAME`, or `ENC:…`. None: public client with PKCE. |
| `client-auth`, `client-key`, `client-key-password`, `client-key-id` | (file only) | `client_secret` | A private key instead of a secret. |
| `scopes` | Scopes | `openid,profile,email` | Must include `openid`. |
| `user-name-claim` | User-name claim | the preset's, else `sso.user-name-claim` | |
| `groups-claim` | Groups claim | the preset's, else `sso.groups-claim` | Namespaced and dotted names work. |
| `allowed-domains` | Allowed domains | any; required for Google | |
| `allowed-tenants` | Allowed tenants | any; required for multi-tenant Entra | |
| `tenant-domains.<tenant id>` | User names by tenant | none | Entra, several tenants. |
| `allow-unlisted-domains` | Accept new user names in other domains | `false` | |
| `trust-unverified-email` | Accept email addresses the provider hasn't verified | `false` | |
| `role-map.<group>` | Roles rows for this provider | none | This provider's own role map. |
| `admin-tenants` | (file only) | none | Entra tenants whose people get administrator roles from the shared map. |
| `tenant-role-map.<tenant id>.<group>` | (file only) | none | An Entra tenant's own map. |
| `graph-groups`, `graph-host` | (file only) | `false` | Entra: read groups from Microsoft Graph. |
| `user-roles.<email>` | (file only) | none | Google: roles for a named person. |
| `bearer-audience` | API audience | off | Accept this provider's access tokens on the API. |
| `bearer-issuers` | (file only) | none | More issuers of those tokens. |
| `service-account.<client id>` | (file only) | none | The Helix user a service's token acts as. |

### For all providers

| Setting | Console field | Default | What it does |
| --- | --- | --- | --- |
| `sso.user-name-claim` | | `preferred_username` | The user-name claim when the preset or provider names none. **Don't change it after people have signed in.** |
| `sso.groups-claim` | | `groups` | The groups claim when the preset or provider names none. |
| `sso.default-role` | Every single sign-on user gets | `Authenticated` | |
| `sso.role-map.<group>` | Roles rows for All providers | none | Shared by every provider without a map of its own. |
| `sso.reserved-user-names` | | `admin` | Names SSO may never use. Add your break-glass account. |
| `sso.link.<id>` | | none | Existing local accounts this provider may sign in as; `*` for all (migration only). |
| `sso.user-store` | | `repository` | `repository` or `none`. Restart needed. |
| `sso.auto-redirect` | Go straight to the identity provider | `false` | Only with exactly one provider shown. |
| `sso.post-login-url` | | `/console/home` | Where people land. Restart needed. |
| `sso.tokens.*` | | see above | Access tokens. |

## Every message, and what to do

### On the sign-in page

| Message | Cause | Fix |
| --- | --- | --- |
| Sign-in through &lt;provider&gt; is not available right now. … | The provider's discovery document didn't answer within 2 seconds: it is down, unreachable from the server, or the issuer is wrong. | **Test connection**; check the address, DNS, firewall and proxy from the server. |
| Single sign-on is not available right now. … | The provider in the link is no longer configured. | Use the buttons on the page. |
| Single sign-on could not sign you in. If this keeps happening, ask your administrator. | Helix refused the sign-in. The log line `SSO sign-in through '<id>' refused: <reason>` says why (table below). Nothing in the log: usually a wrong client secret or clock difference. | See below. |
| This Google account cannot be used here. … | Personal Google account, or a Workspace not in **Allowed domains**. | Use the company account; add the domain if it is yours. |
| That user name and password do not match. … | Password form only. | |
| Too many failed sign-ins. … | 10 failed password sign-ins from one address in 24 hours. | Wait, or restart the server. |
| You have signed out. | Normal sign-out. | |

### Reasons in `pentaho.log` (`SSO sign-in through '<id>' refused: …`)

| Reason in the log | Fix |
| --- | --- |
| `The identity provider sent no '<claim>' claim` | Set **User-name claim**, or add the claim at the provider (`profile` scope). |
| `'<name>' is reserved for a local account` | A reserved name (`sso.reserved-user-names`). Use another account. |
| `'<name>' cannot be used as a user name` | The name has characters Helix can't use. Choose another claim. |
| `'<name>' is an existing local account not linked to '<id>'` | Link it with `sso.link.<id>`, or rename. |
| `'<name>' belongs to another account at the identity provider` | The name is bound to someone else (or to a re-created realm). Remove the old SSO user if that is right. |
| `'<name>' belongs to SSO users of '<other id>'` | The name was first used through another provider. |
| `the identity provider has not verified the email address` | Verify it at the provider, or (carefully) **Accept email addresses the provider hasn't verified**. |
| `the user's domain (…) is not in …allowed-domains` | Add the domain, or the person isn't one of yours. |
| `the user's directory (tenant …) is not in …allowed-tenants` | Add the tenant, if it should be allowed. |
| `is a personal Google account` / `has an account of the Google Workspace '…'` | Google: use a company account; add the Workspace's domain if it is yours. |
| `… nothing gives it to tenant …` | Entra, several tenants: set **User names by tenant**. |
| `the ID token has no tid or oid` | Entra: keep `profile` in **Scopes**. |
| `'<id>' is no longer a configured identity provider` | The provider was removed while the person was signing in. |
| `could not read the SSO users …` | The repository couldn't be read; check the server log for the cause. |

### Saving the Single sign-on page

| Message | Fix |
| --- | --- |
| Enter an ID: letters, digits, "-" and "_". | |
| Another identity provider already has this ID. | Choose another ID. |
| Enter the issuer URL (http or https). / Enter an http or https URL. | |
| Enter the client ID. | |
| The scopes must include openid. | |
| Enter the environment variable's name: letters, digits and "_", not starting with a digit. | |
| Enter the client secret, or choose another option. | |
| &lt;field&gt;: required for this provider. | Fill in the provider's own field (tenant, domain, pool ID…). |
| &lt;field&gt;: a host name, without https:// or a path. | For Okta/Auth0 **Domain** and Entra **Authority host**. |
| &lt;field&gt;: only letters, digits, ".", "_" and "-". | For tenant, realm, authorization server, region. |
| &lt;field&gt;: like eu-west-1_AbCdEf123. | Cognito **User pool ID**. |
| Google needs at least one allowed domain, or * for any Google account. | |
| With organizations or common, list the allowed tenants, or * for any organization. | |
| Give each tenant its directory (tenant) ID and at least one domain, or remove the row. / A tenant is listed twice. | |
| Enter a group name in every role mapping, or remove the empty row. / A group is mapped twice. / Choose at least one role for each group. | |
| Going straight to the identity provider needs exactly one provider shown on sign-in. | |
| Not saved: &lt;problem&gt; | The server's check failed; the problem names the setting. |
| Someone changed the single sign-on settings since this page loaded. … | Reload and redo your changes. |
| You need the Administer Security permission to change single sign-on. | Ask an administrator. |

### At server start-up (`pentaho.log`)

A mistake in `sso.properties` stops SSO at start-up with one of these (the password form keeps working):

- `sso.registration.<id>.<field> is required for this provider (…), or set sso.registration.<id>.issuer-uri`
- `… must be a host name, without https:// or a path` / `… may only use letters, digits, '.', '_' and '-'`
- `… user-pool-id must look like <region>_<id>, e.g. eu-west-1_AbCdEf123`
- `… provider must be one of oidc, entra, google, okta, auth0, cognito or keycloak`
- `… issuer-uri is required` / `… is not a URL` / `… must be an http(s) URL with a host`
- `… scopes must include 'openid'`
- `… allowed-domains is required for Google sign-in`
- `… allowed-tenants is required with a multi-tenant Microsoft Entra issuer`
- `… names environment variable NAME, which is not set`: set it for the server process and restart.
- `… is encrypted (ENC:) but cannot be decrypted`: enter the secret again in the console.
- `registration id '…' may only use letters, digits, '_' and '-'` / `… is listed twice`
- `sso.auto-redirect=true needs exactly one identity provider shown on the sign-in page`
- `sso.user-store must be 'repository' or 'none'` / `sso.post-login-url must be a path in the server, starting with one '/'`
- `… user-roles works only for Google` / `… needs sso.user-store=repository` / `… must end in an email address`
- `… must be a whole number` / `… must be between <min> and <max>` (token settings)

When it works, there is one line per provider: `SSO sign-in method published: AuthenticationMethod{id='<id>', …}`.

## Administrator checklist

1. ☐ The SSO plugin is installed, and **Administration > Single sign-on** is there.
2. ☐ A local administrator can sign in at `https://<server>/pentaho/Login?local=1`, and its name is in
   `sso.reserved-user-names`.
3. ☐ `fully-qualified-server-url` in `pentaho-solutions/system/server.properties` is the address people use.
4. ☐ At the provider: a web application with the **redirect URI** and **post-logout URI** for your server
   and ID, the scopes `openid profile email`, and a **groups claim** in the ID token.
5. ☐ The client secret (or key) is on the server, preferably as an environment variable set before start.
6. ☐ The right people (or groups) are assigned to the application at the provider.
7. ☐ The provider is added in Helix; **Test connection** passes all four checks.
8. ☐ Groups are mapped to roles, per provider when there is more than one; the roles have the permissions
   people need (scheduling, **Create content**).
9. ☐ Google: **Allowed domains** set. Entra with several tenants: **Allowed tenants**, **User names by
   tenant** and `admin-tenants`.
10. ☐ Existing local users who move to SSO: names match, and `sso.link` is set during the move.
11. ☐ Tested in a private window: sign in as an ordinary person and as an administrator, check roles, sign
    out, sign in again.
12. ☐ Tested an access token in one desktop tool.
13. ☐ Noted when the client secret or certificate expires, and who renews it.

## Troubleshooting and FAQ

**Nobody can sign in, and I'm locked out of Helix.** Use `https://<server>/pentaho/Login?local=1` with the
local administrator. If the settings file is broken, fix `sso.properties` (the error is in `pentaho.log`) and
restart.

**The sign-in button doesn't appear.** No provider is saved, the provider's **Show on sign-in** is off, or the
plugin didn't start (look for `SSO sign-in method published` in `pentaho.log`).

**People get "not available right now".** The Helix *server* can't reach the provider. Use **Test
connection**: it runs from the server, not your browser. Check proxies and firewalls on the server.

**Everyone is refused right after the provider, with nothing in the log.** Almost always the client secret
(wrong, expired, regenerated, or with a line break). Enter it again. Also check that the server's clock is
right (NTP): more than a minute off makes tokens look expired.

**The provider shows a redirect URI error.** Compare the `redirect_uri` in the browser's address bar with the
ones registered at the provider. If people reach Helix by more than one address or port, register each.

**People sign in but have only the default role.** Check the groups claim at the provider (in the ID token),
the claim name in Helix (**Groups claim**), and the exact group names under **Roles** (Entra: object IDs).

**Someone's roles didn't change after I changed their groups.** They change at the next sign-in. Ask them to
sign out and in.

**Can I give an SSO user a role in Administration > Users?** No. Use their groups (or, for Google,
`user-roles`).

**Can people use both a password and SSO?** Only for local accounts, which keep their password. SSO users
have no Helix password; desktop tools use access tokens.

**Do scheduled reports keep running when the person is signed out?** Yes, with their roles from the last
sign-in (with `sso.user-store=repository`).

**What if someone leaves?** Disable them at the provider: they can't sign in. Then remove their SSO user in
**Administration > Users**, which also revokes their access tokens; hand over their schedules first.

**Can I change the user-name claim later?** Not safely: home folders, owners, schedules and permissions use
the name. Decide before people sign in.

**Can I rename a provider's ID?** No: it is part of the redirect URI, and people's user names are bound to
the provider they first used. To move to a new ID, add the new provider, remove the old one, and remove the
affected SSO users in **Administration > Users** (their files stay): at their next sign-in through the new
provider, the same names are bound again and they find their files. Do it for everyone at once, so nobody
else can take a released name.

**Where are the logs?** `tomcat/logs/pentaho.log`, logger `org.pentaho.platform.security.sso`.
