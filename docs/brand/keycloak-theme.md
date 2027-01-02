# Keycloak themes from the brand pack (CWBA-1496, CWBA-1512)

**Customers run their own Keycloak. Helix ships nothing into it and never calls it to install a theme:** the server
makes a theme JAR from the published brand pack, and the Keycloak administrator installs it. A customer who signs in
through another identity provider (Microsoft Entra ID, Okta, Google) styles its screens there; this theme is for
Keycloak only.

## What the JAR holds

One theme named **`helix-brand`**, for Keycloak 26 (tested on 26.4.0), with two types: **login** (the sign-in pages)
and **account** (the account console, where people change their name, password and sessions). A newer JAR replaces
the older one, so the realm keeps pointing at the same theme name.

| File | From the brand pack |
| --- | --- |
| `META-INF/keycloak-themes.json` | the theme's name and types (login, account) |
| `theme/helix-brand/login/theme.properties` | `parent=keycloak.v2`, Keycloak's own style sheet plus `css/helix-brand.css`, `darkMode=true` when the pack has a dark theme. **The first line names the brand and revision**, e.g. `# Helix brand acme-analytics revision 3 (a1b2c3d4)`, so you can see which one is installed |
| `resources/css/helix-brand.css` | the pack's colours (the same tokens as the console) set as PatternFly variables, light and dark; the font (fixed list, or the pack's WOFF2 files); the logo in the header |
| `resources/img/logo.png`, `logo-dark.png` | the light word mark (else the mark), the dark word mark; SVG logos are drawn as PNG |
| `resources/img/favicon.ico` | the favicon (or the mark) as an icon |
| `resources/fonts/*.woff2` | uploaded fonts, when the pack has them |
| `messages/messages_<language>.properties` | the product name for the page title and header, in English and each language the pack has a name for |
| `theme/helix-brand/account/theme.properties` | `parent=keycloak.v3` (Keycloak's account console); the style sheet, the logo, the favicon and the brand's name as the page title, all as keycloak.v3 theme properties; the same first line naming the brand and revision |
| `account/resources/css/helix-brand.css` | the same colours and font; the top bar and menu in the brand's menu (rail) colour, as the Helix console's menu |
| `account/resources/img/logo.png`, `favicon.ico`, `fonts/*.woff2` | the logo for dark backgrounds (dark word mark, else the mark, else the light word mark), the favicon, the fonts |

Keycloak's own pages, forms and scripts are not changed (no `.ftl` templates), as in the CrossWalk portal theme
(CWDI-132). In dark mode, text fields and the password button use the brand's page colour, not PatternFly's grey.
The same pack always gives the same JAR, byte for byte.

## Download it

Administration › Branding (when the console offers the button), or with the API, as a user with **Manage Branding**:

```bash
curl -u <admin> -o helix-brand-keycloak-theme.jar \
  "https://helix.example.com/pentaho/api/helix/brand/keycloak-theme.jar"          # the published brand
curl -u <admin> -o helix-brand-keycloak-theme-draft.jar \
  "https://helix.example.com/pentaho/api/helix/brand/keycloak-theme.jar?which=draft" # the draft, to try it first
```

## Install it in Keycloak

1. Copy the JAR into Keycloak's `providers/` folder (for the container image: `/opt/keycloak/providers/`, for example
   with a volume or in your own image: `COPY helix-brand-keycloak-theme.jar /opt/keycloak/providers/`).
2. For an optimised production start, run `bin/kc.sh build` (or rebuild your image); then restart Keycloak. In
   development mode (`start-dev`) a restart is enough.
3. In the Keycloak admin console: the realm Helix signs in with › **Realm settings** › **Themes** › **Login theme**:
   `helix-brand`, and **Account theme**: `helix-brand`. Save. (Either one alone works too.)
4. Open Helix's sign-in and choose single sign-on: Keycloak's page now shows the brand's name, logo and colours. The
   account console (`https://<keycloak>/realms/<realm>/account/`) shows them as well.

To update it after the brand changes: download the JAR again, replace the file in `providers/`, and restart
Keycloak (with `kc.sh build` first for an optimised start). The theme name stays `helix-brand`, so the realm setting
stays. To stop using it, set the login theme back to `keycloak.v2` and the account theme back to `keycloak.v3`, then
remove the JAR.

Keycloak caches themes. If the old look stays after a restart, check that only one `helix-brand` JAR is in
`providers/`, and look at the first line of `theme.properties` in the JAR to see which brand revision it is.

## Limits

- Login pages and the account console. The e-mail theme is a later story (CWBA-1513).
- The page title and header use the brand's name; Keycloak's other texts ("Sign in to your account") stay Keycloak's,
  in Keycloak's languages.
- The realm's display name is not used; the brand's name replaces it on the login pages and as the account console's
  page title. The account console's texts stay Keycloak's.

## How it is checked

- `BrandKeycloakThemeTest`: the JAR's files, colours (every one `#rrggbb`), dark mode and the dark text fields, SVG
  logos, uploaded fonts, names that try to break out of the properties file, MessageFormat or HTML, the Helix
  default, the account theme's properties and logo. (keycloak.v3 escapes the account page title itself; checked on
  Keycloak 26.4.0 with a name holding `<b>`, `&` and quotes.)
- CI, job "Brand kept by upgrades" (`.github/ci-brand-upgrade.sh`, `.github/ci-keycloak-theme.sh`): after publishing
  `lakeside-health` it downloads the JAR from the server, starts Keycloak 26.4.0 with it, sets a test realm's login
  and account themes to `helix-brand`, and checks, signed out, that the sign-in page and the account console page link
  their theme, their title is the brand's name, and the style sheets, logos and favicons are served. Screenshots
  (light and dark) are in the artifact `brand-signin-screenshots` (`keycloak-light.png`, `keycloak-dark.png`, and
  `keycloak-account-light.png`, `keycloak-account-dark.png` signed in as a test user whose password is made up for
  that run only).
