# Configure Okta for Helix

This guide connects Helix to Okta with OpenID Connect (OIDC). People then sign in to Helix with their Okta
account, and their Okta groups decide their Helix roles. You can keep Keycloak, another identity provider
or local passwords next to Okta.

For every SSO setting, see the [administrator guide](admin-guide.md).

- [Before you start](#before-you-start)
- [1. Create the groups in Okta](#1-create-the-groups-in-okta)
- [2. Create the Helix app in Okta](#2-create-the-helix-app-in-okta)
- [3. Add the groups claim](#3-add-the-groups-claim)
- [4. Assign the app and set its sign-in policy](#4-assign-the-app-and-set-its-sign-in-policy)
- [5. Configure Helix](#5-configure-helix)
- [6. Restart Helix](#6-restart-helix)
- [7. Test](#7-test)
- [Signing out](#signing-out)
- [Troubleshooting](#troubleshooting)
- [Keeping Keycloak or another provider](#keeping-keycloak-or-another-provider)
- [Removing Okta](#removing-okta)

## Before you start

You need:

- The Helix SSO plugin, installed in `pentaho-solutions/system/helix-sso/`. See
  [Install the plugin](admin-guide.md#install-the-plugin).
- An Okta administrator account for your Okta org.
- Your Okta domain, such as `example.okta.com`. It is the address of your Okta sign-in page, without
  `-admin`.
- The address people use for Helix, such as `https://bi.example.com`. In this guide it is `<server>`.
- A local Helix administrator account (the "break-glass" account), so you can still sign in if Okta is down.

Helix uses two addresses. Register both in Okta exactly as written, including the port if there is one:

| What | Value |
| --- | --- |
| Sign-in redirect URI | `https://<server>/pentaho/login/oauth2/code/okta` |
| Sign-out redirect URI | `https://<server>/pentaho/index.jsp` |

The `okta` at the end of the sign-in redirect URI is the provider id you will use in Helix. If you
choose another id, change it in both places.

## 1. Create the groups in Okta

Helix gives roles by group. Make one Okta group for each kind of Helix user. Start every name with the same
prefix, such as `helix-`, so you can send only these groups to Helix.

1. In the Okta Admin Console, open **Directory > Groups**.
2. Click **Add group**.
3. Make these groups (names are a suggestion):

   | Okta group | Helix role | Who it is for |
   | --- | --- | --- |
   | `helix-admins` | Administrator | People who manage Helix |
   | `helix-authors` | Power User, Report Author | People who make reports and dashboards |
   | `helix-analysts` | Business Analyst | People who explore and save analyses |
   | `helix-viewers` | (none: only Authenticated) | People who only open content |

4. Add people to the groups.

## 2. Create the Helix app in Okta

1. Open **Applications > Applications** and click **Create App Integration**.
2. Choose **OIDC - OpenID Connect**, then **Web Application**. Click **Next**.
3. Fill in:

   | Field | Value |
   | --- | --- |
   | App integration name | `Helix` (people see this name on the Okta sign-in page) |
   | Grant type | **Authorization Code** only. Leave Refresh Token and Implicit off. |
   | Sign-in redirect URIs | `https://<server>/pentaho/login/oauth2/code/okta` |
   | Sign-out redirect URIs | `https://<server>/pentaho/index.jsp` |
   | Initiate login URI (optional) | `https://<server>/pentaho/oauth2/authorization/okta` |
   | Controlled access | **Limit access to selected groups**: the four `helix-` groups |

4. Click **Save**.
5. On the **General** tab, copy the **Client ID**. Under **Client Credentials**, keep **Client secret**
   selected and copy the secret. Keep the secret safe: you need it in step 5.

## 3. Add the groups claim

Helix reads the groups from the ID token, in a claim called `groups`.

1. In the Helix app, open the **Sign On** tab.
2. Under **OpenID Connect ID Token**, click **Edit**.
3. Set **Groups claim type** to **Filter**.
4. Set **Groups claim filter** to `groups`, **Starts with**, `helix-`.
5. Click **Save**.

Okta then sends only the `helix-` groups, and only when Helix asks for the `groups` scope. Helix asks for it
because of the `scopes` setting in step 5.

This guide uses Okta's org authorization server (the issuer is `https://<your Okta domain>`). If you use a
custom authorization server instead, see [Using a custom authorization server](#using-a-custom-authorization-server).

## 4. Assign the app and set its sign-in policy

1. On the **Assignments** tab, check that the four `helix-` groups are listed. People who are not assigned
   can't sign in to Helix: Okta stops them (see [Troubleshooting](#troubleshooting)).
2. On the **Sign On** tab, under **User authentication**, choose the authentication policy for Helix. Okta's
   default policy may ask for two factors. That works with Helix too: Helix accepts whatever Okta allows.
   Choose the policy your security team wants.

## 5. Configure Helix

You can do this in the Helix console or in the settings file.

### In the console

Sign in as an administrator and open **Administration > Single sign-on**.

1. Click **Add identity provider**.
2. **Provider:** Okta. **ID:** `okta` (it is part of the sign-in redirect URI). **Button label:** `Okta`
   (the button reads "Sign in with Okta").
3. **Domain:** your Okta domain, such as `example.okta.com`. Leave **Authorization server** empty.
   Helix works out the issuer and shows it: `https://example.okta.com`.
4. **Client ID:** the client ID from step 2.
5. **Client secret:** use an environment variable on the server (recommended), or enter the secret. An
   entered secret is stored encrypted and never shown again.
6. **Scopes:** `openid, profile, email, groups`. Without `groups`, Okta sends no groups.
7. Under **Roles**, add one row per group, with **Provider** set to **Okta**: `helix-admins` →
   Administrator, `helix-authors` → Power User and Report Author, `helix-analysts` → Business Analyst.
8. Click **Test connection**, then **Save**. The console applies the change at once: no restart is needed.

![Administration, Single sign-on: Keycloak and Okta](images/okta-06-sso-providers.png)

![Single sign-on, Roles: rows for Okta next to the rows for all providers](images/okta-07-role-map.png)

### In the settings file

Edit `pentaho-solutions/system/helix-sso/sso.properties`:

```properties
# Add okta to the list. Keep the providers you already have.
sso.registrations=keycloak,okta

sso.registration.okta.display-name=Okta
sso.registration.okta.provider=okta
sso.registration.okta.domain=example.okta.com
sso.registration.okta.client-id=<client id>
sso.registration.okta.client-secret=env:HELIX_SSO_OKTA_SECRET
sso.registration.okta.scopes=openid,profile,email,groups
sso.registration.okta.role-map.helix-admins=Administrator
sso.registration.okta.role-map.helix-authors=Power User,Report Author
sso.registration.okta.role-map.helix-analysts=Business Analyst
```

What each line does:

| Setting | What it does |
| --- | --- |
| `sso.registrations` | The providers, comma-separated. Each one gets a "Sign in with" button. |
| `display-name` | The name on the button. |
| `provider=okta` | Use the Okta preset. Helix works out the issuer from the domain. |
| `domain` | Your Okta domain, without `https://` and without `-admin`. |
| `client-id` | The client ID from the Okta app. |
| `client-secret` | `env:NAME` reads the secret from the environment variable `NAME` (recommended). You can also write the secret itself; then make the file readable only by the server's account. |
| `scopes` | Must include `openid`. Add `groups` so Okta sends the groups claim. |
| `role-map.<group>` | The Helix roles for an Okta group, comma-separated. These rows belong to Okta only. |

Notes:

- **Viewers need no row.** Every SSO user gets the role in `sso.default-role` (Authenticated), so
  `helix-viewers` members get only that. See [Roles and what people can do](#roles-and-what-people-can-do).
- **User names.** Helix uses Okta's `preferred_username` claim, which is the person's Okta username (often
  their email address). It becomes their Helix user name, home folder and file owner. Don't change it after
  people have signed in.
- **Set the environment variable** for the server process before it starts, for example in your service
  manager or in `start-pentaho.sh`: `export HELIX_SSO_OKTA_SECRET=...`.

## 6. Restart Helix

Changes in the file need a restart. (Changes saved in the console don't.)

1. Stop Helix (`stop-pentaho.sh`) and check that it has stopped.
2. Start it (`start-pentaho.sh`).
3. In `tomcat/logs/pentaho.log`, look for:

   ```
   INFO  [...SsoAuthenticationMethods] SSO sign-in method published: AuthenticationMethod{id='okta', type='oidc', url='oauth2/authorization/okta'}
   ```

   If that line is missing, a setting is wrong: the log names the property. Until you fix it, single sign-on
   is off for every provider, so sign in with a password at `https://<server>/pentaho/Login?local=1`.

At the first Okta sign-in, the log shows where Helix found Okta:

```
INFO  [...LazyClientRegistrationRepository] SSO registration 'okta' resolved from https://example.okta.com
```

## 7. Test

Test with one person from each group.

1. Open `https://<server>/pentaho/Login`. The page shows **Sign in with Okta** next to your other providers.

   ![The Helix sign-in page with Okta and Keycloak](images/okta-01-signin-two-providers.png)

2. Click **Sign in with Okta**. Okta's sign-in page opens and names the Helix app.

   ![Okta asks for the username](images/okta-02-okta-username.png)

3. Enter the username, then the password (and any other factor your policy asks for).

   ![Okta asks for the password](images/okta-03-okta-password.png)

4. Okta sends you back to Helix, signed in, on the Home page.

   ![Home page of an administrator](images/okta-04-home-admin.png)

5. As an administrator, open **Administration > Users**. Okta users are listed under **Single sign-on
   users**, with "Signs in through okta" and their roles.

   ![An Okta user and the roles from their group](images/okta-05-user-roles.png)

Check what each group can do:

| Group | Expected |
| --- | --- |
| `helix-admins` | **Administration** is in the menu. |
| `helix-authors` | **New > Report** opens the Report Designer. **Schedules**, **Datasets** and **Connections and models** are in the menu. No **Administration**. |
| `helix-analysts` | Can open and save analyses. Only **Home** and **Files** in the menu. |
| `helix-viewers` | Can open reports and analyses. Can't save. Opening **Administration** says "You don't have access to this area". |

![An author starts a new report](images/okta-08-author-new-report.png)

![An analyst opens an analysis](images/okta-09-analyst-analysis.png)

![A viewer can explore an analysis, but Save is off: "saving needs the Create Content permission"](images/okta-10-viewer-save-disabled.png)

![A viewer opens Administration](images/okta-11-viewer-admin-refused.png)

### Roles and what people can do

Helix roles carry exactly the permissions in **Administration > Permissions**. Okta adds none. Check that
tab before you go live:

- **Authenticated** is the role of every signed-in user. If it has **Create Content**, every Okta user can
  save files, viewers included. For read-only viewers, leave **Create Content** off for Authenticated and give
  it to the authoring roles (Report Author, Business Analyst, Power User).
- Business Analyst can't schedule content by default.

Roles are refreshed at every sign-in. If you move someone to another Okta group, the change applies the next
time they sign in.

## Signing out

**Account menu > Sign out** signs the person out of Helix and out of Okta. Okta then sends them back to
`https://<server>/pentaho/index.jsp`. The next **Sign in with Okta** asks for their username again.

If the page after signing out shows "HTTP Status 401 – Unauthorized", the person is signed out. Reloading
the page, or opening `https://<server>/pentaho/`, shows the sign-in page.

## Troubleshooting

| What people see | Likely cause | What to do |
| --- | --- | --- |
| Okta page "400 Bad Request. Your request resulted in an error. User is not assigned to the client application." (Error Code: `access_denied`) | The person is in none of the groups assigned to the Helix app. | Add them to a `helix-` group, or assign the app to them. |
| An Okta error page about the redirect URI, right after **Sign in with Okta** | The address people use for Helix isn't registered (Okta compares host and port exactly). | Add `https://<server>/pentaho/login/oauth2/code/okta`, exactly as the browser uses it, to **Sign-in redirect URIs**. Compare with the `redirect_uri` in the browser's address bar. |
| An Okta error page after **Sign out** | The sign-out address isn't registered. | Add `https://<server>/pentaho/index.jsp` to **Sign-out redirect URIs**. |
| Helix: "Single sign-on could not sign you in. If this keeps happening, ask your administrator." for everyone | Most often a wrong client secret. | Check the secret (no line break when copied from a file). Nothing is logged in Helix; Okta's **Reports > System Log** shows the failed token request. |
| Helix: "Single sign-on could not sign you in. If this keeps happening, ask your administrator." for one person | Their name is reserved (`sso.reserved-user-names`), belongs to an existing local account, or is bound to another Okta account. | `pentaho.log`: `SSO sign-in through 'okta' refused: ...` names the reason. |
| Helix: "Sign-in through Okta is not available right now" | Helix can't reach Okta, or the domain is wrong. | `pentaho.log`: `could not read the issuer at ...`. Check the domain and the server's internet access. |
| People sign in but get only the Authenticated role | No groups arrive: the groups claim or the `groups` scope is missing, or the group names don't match the role map. | Check step 3, the scopes, and that each role-map row uses the exact Okta group name. |
| "HTTP Status 401 – Unauthorized" right after **Sign out** | The person is signed out; the page Okta returns to doesn't show the sign-in form. | Reload the page or open `https://<server>/pentaho/`: the sign-in page appears. |
| Okta asks for a second factor | The app's authentication policy asks for it. | Expected. Change the policy in Okta if your security team agrees. |

![The message Helix shows when it refuses a sign-in](images/okta-13-refused.png)

![Okta refuses a person who isn't assigned to the app](images/okta-12-not-assigned.png)

The break-glass path is always `https://<server>/pentaho/Login?local=1`.

### Using a custom authorization server

If you use a custom authorization server (such as `default`) instead of the org authorization server:

- Add `sso.registration.okta.authorization-server=default`. The issuer becomes
  `https://example.okta.com/oauth2/default`.
- Add the `groups` claim on the server: **Security > API > default > Claims > Add Claim**, name `groups`,
  include in **ID Token** (Always), value type **Groups**, filter **Starts with** `helix-`.
- Make sure an access policy of that server includes the Helix app, with a rule that allows the
  Authorization Code grant.
- The `groups` scope is then not needed.

## Keeping Keycloak or another provider

Okta can sit next to other providers. Each one gets its own button on the sign-in page.

- List them all in `sso.registrations`, such as `keycloak,okta`.
- Give each provider its own role map (`sso.registration.<id>.role-map.*`). A provider with its own map uses
  only that one, so a group name from one provider never gives roles meant for another.
- Keep `sso.auto-redirect=false`: it only works with exactly one provider on the sign-in page.
- A person who signs in through Okta and through Keycloak gets two separate Helix users unless both send the
  same user name. The first sign-in binds a user name to its provider. A later sign-in with the same name from
  the other provider is refused.

## Removing Okta

1. In **Administration > Single sign-on**, click **Remove** on Okta and **Save**. Or, in `sso.properties`, take
   `okta` out of `sso.registrations`, delete the `sso.registration.okta.*` lines and restart Helix.
2. The Okta users stay in **Administration > Users > Single sign-on users**, with their files. Remove the
   ones you don't need. That also revokes their access tokens.
3. In Okta, deactivate and delete the Helix app.
