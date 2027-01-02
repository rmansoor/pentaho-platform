# Keycloak themes from the brand pack (CWBA-1496, CWBA-1512, CWBA-1513)

**Customers run their own Keycloak. Helix ships nothing into it and never calls it to install a theme:** the server
makes a theme JAR from the published brand pack, and the Keycloak administrator installs it. A customer who signs in
through another identity provider (Microsoft Entra ID, Okta, Google) styles its screens there; this theme is for
Keycloak only.

## What the JAR holds

One theme named **`helix-brand`**, for Keycloak 26 (tested on 26.4.0), with three types: **login** (the sign-in
pages), **account** (the account console, where people change their name, password and sessions) and **email** (the
HTML e-mails Keycloak sends: password reset, e-mail check, required actions and so on). A newer JAR replaces
the older one, so the realm keeps pointing at the same theme name.

| File | From the brand pack |
| --- | --- |
| `META-INF/keycloak-themes.json` | the theme's name and types (login, account, email) |
| `theme/helix-brand/login/theme.properties` | `parent=keycloak.v2`, Keycloak's own style sheet plus `css/helix-brand.css`, `darkMode=true` when the pack has a dark theme. **The first line names the brand and revision**, e.g. `# Helix brand acme-analytics revision 3 (a1b2c3d4)`, so you can see which one is installed |
| `resources/css/helix-brand.css` | the pack's colours (the same tokens as the console) set as PatternFly variables, light and dark; the font (fixed list, or the pack's WOFF2 files); the logo in the header |
| `resources/img/logo.png`, `logo-dark.png` | the light word mark (else the mark), the dark word mark; SVG logos are drawn as PNG |
| `resources/img/favicon.ico` | the favicon (or the mark) as an icon |
| `resources/fonts/*.woff2` | uploaded fonts, when the pack has them |
| `messages/messages_<language>.properties` | the product name for the page title and header, in English and each language the pack has a name for |
| `theme/helix-brand/account/theme.properties` | `parent=keycloak.v3` (Keycloak's account console); the style sheet, the logo, the favicon and the brand's name as the page title, all as keycloak.v3 theme properties; the same first line naming the brand and revision |
| `account/resources/css/helix-brand.css` | the same colours and font; the top bar and menu in the brand's menu (rail) colour, as the Helix console's menu |
| `account/resources/img/logo.png`, `favicon.ico`, `fonts/*.woff2` | the logo for dark backgrounds (dark word mark, else the mark, else the light word mark), the favicon, the fonts |
| `theme/helix-brand/email/theme.properties` | `parent=keycloak` (Keycloak's e-mails); the same first line naming the brand and revision |
| `email/html/template.ftl` | **the only template in the JAR**: the HTML e-mail layout (Keycloak's `emailLayout`), with a table layout and inline styles as e-mail programs need: the logo (or the name), the brand's light colours, the font when it is one from the fixed list (else common system fonts), and a footer with the e-mail footer and the legal footer. The text of each e-mail stays Keycloak's. The pack's words reach it only through `${msg(...)}`, which Keycloak escapes |
| `email/resources/img/logo.png` | the e-mail logo (else the light word mark, else the mark), linked from the e-mail at Keycloak's address (`url.resourcesUrl`) |
| `email/messages/messages_<language>.properties` | the name, e-mail footer and legal footer, in English and each language the pack has; other languages use the English ones |

Keycloak's own pages, forms and scripts are not changed (no `.ftl` templates), as in the CrossWalk portal theme
(CWDI-132); for e-mail only the layout is replaced. In dark mode, text fields and the password button use the brand's page colour, not PatternFly's grey.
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
   `helix-brand`, **Account theme**: `helix-brand` and **Email theme**: `helix-brand`. Save. (Each works alone
   too.)
4. Open Helix's sign-in and choose single sign-on: Keycloak's page now shows the brand's name, logo and colours. The
   account console (`https://<keycloak>/realms/<realm>/account/`) shows them as well, and so do e-mails such as the
   password reset. Keycloak's e-mail texts name the realm ("your … account"): set the realm's **Display name** to the
   brand's name (Realm settings › General) so they match.

To update it after the brand changes: download the JAR again, replace the file in `providers/`, and restart
Keycloak (with `kc.sh build` first for an optimised start). The theme name stays `helix-brand`, so the realm setting
stays. To stop using it, set the login theme back to `keycloak.v2`, the account theme back to `keycloak.v3` and the
e-mail theme back to `keycloak`, then remove the JAR.

Keycloak caches themes. If the old look stays after a restart, check that only one `helix-brand` JAR is in
`providers/`, and look at the first line of `theme.properties` in the JAR to see which brand revision it is.

## Limits

- Login pages, the account console and HTML e-mails. Plain-text e-mails (the second part of each e-mail) stay
  Keycloak's, without the footer.
- The e-mail logo is an image on Keycloak's server; mail programs that block remote images show the brand's name (the
  image's alt text) until the reader allows images. E-mails use the light colours only.
- The page title and header use the brand's name; Keycloak's other texts ("Sign in to your account") stay Keycloak's,
  in Keycloak's languages.
- The realm's display name is not used; the brand's name replaces it on the login pages and as the account console's
  page title. The account console's texts stay Keycloak's.

## How it is checked

- `BrandKeycloakThemeTest`: the JAR's files, colours (every one `#rrggbb`), dark mode and the dark text fields, SVG
  logos, uploaded fonts, names that try to break out of the properties file, MessageFormat or HTML, the Helix
  default, the account theme's properties and logo, the e-mail layout (only checked values in the template, the words
  through `${msg(...)}` quoted for MessageFormat, the e-mail logo, footers per language). (keycloak.v3 escapes the account page title itself; checked on
  Keycloak 26.4.0 with a name holding `<b>`, `&` and quotes.)
- CI, job "Brand kept by upgrades" (`.github/ci-brand-upgrade.sh`, `.github/ci-keycloak-theme.sh`): after publishing
  `lakeside-health` it downloads the JAR from the server, starts Keycloak 26.4.0 with it, sets a test realm's login
  and account themes to `helix-brand`, and checks, signed out, that the sign-in page and the account console page link
  their theme, their title is the brand's name, and the style sheets, logos and favicons are served. Screenshots
  (light and dark) are in the artifact `brand-signin-screenshots` (`keycloak-light.png`, `keycloak-dark.png`, and
  `keycloak-account-light.png`, `keycloak-account-dark.png` signed in as a test user whose password is made up for
  that run only). It also asks for a password reset for the test user and reads the e-mail Keycloak sends, from a
  Mailpit container: the layout, the brand's name, and the logo link (served); screenshot `keycloak-email.png`.
