# Brand pack v1: format, token map and API contract

Story CWBA-1479 (BR-1), epic CWBA-1477 "Personalization: customer name, logo, look and layout (white label)". Design:
Confluence page 13631785. This page is the shared contract: lane P builds the server side against it, lanes C (console),
S (Studio) and X (clients) mock it until the endpoints land.

| File | What |
|---|---|
| `extensions/src/main/resources/com/crosswalkdata/helix/brand/brand-pack-v1.schema.json` | JSON Schema (2020-12) of `brand.json` |
| `extensions/src/main/resources/com/crosswalkdata/helix/brand/token-map-v1.json` | How base colours become the `--hx-*` tokens, light and dark; the exact Helix values; the contrast pairs |
| `docs/api/brand-v1.openapi.yaml` | The REST API: public and admin calls, status codes, caching, examples |
| `docs/brand/samples/acme-analytics/` | Full sample pack (every group, both themes, German texts) |
| `docs/brand/samples/lakeside-health/` | Minimal sample pack (name, mark, favicon, one accent colour; the rest falls back) |
| `docs/brand/mock/*.brand.json`, `*.brand.css` | Mock responses of `GET /api/helix/brand`, the bootstrap `brand` block, and `brand.css` for the samples |
| `docs/brand/tools/MakeLogos.java` | Makes the samples' images (`java docs/brand/tools/MakeLogos.java docs/brand/samples`) |

`BrandContractTest` (extensions, `com.crosswalkdata.helix.brand`) checks all of it: the samples fit the schema, bad
packs don't, the token map covers every semantic token in `helix-console/packages/ui/src/theme.css` in both themes and
its Helix values equal that file, the samples pass the contrast rules, the mock CSS equals what the rules give, the mock
JSON equals the OpenAPI examples, and the sample images are real PNG/JPEG within the limits.

## The pack

```text
brand-pack.zip
  brand.json          this schema (schema: 1)
  logos/              mark, wordmark-light, wordmark-dark, favicon (32 px), apple-touch (180 px), email, pdf
                      (PNG, JPEG or SVG)
  signin/             panel image (optional)
  fonts/              up to 4 WOFF2 files, at most 400 KB each (optional)
  client/             PDI splash 700 x 500 PNG, .ico (optional; phase 4)
```

To make a zip from a sample: `cd docs/brand/samples/acme-analytics && zip -r ../acme-analytics.zip .`

Rules that are in the schema: `schema` is required and is `1`; every other field is optional and falls back to the
Helix default; unknown fields are refused (a newer format gets a new schema number; the server reads older schemas and
refuses newer ones); texts are plain (no `<`, `>` or control characters) and have length limits; URLs are `https://`
or a path on this server; colours are `#rrggbb`; a theme that sets any colour must set `accent`; files are named by
pack paths (`logos/x.png`), never outside the pack's folders; fonts from the fixed list, or an uploaded family with
`licenseConfirmed: true`.

Rules the server adds (BR-3, CWBA-1481): contrast (below), images (magic bytes, decoded, at most 512 KB and
2048 x 2048, re-encoded to PNG), zip (at most 5 MB and 50 entries, no `..`, absolute paths or backslashes, no nested
zips, no file the brand.json doesn't name), every named file present.

SVG logos (CWBA-1494): `logos/*.svg` only (not the sign-in panel or client files). The server parses the file with no
DTD, entities or XInclude and writes it again from an allow-list: `svg g defs title desc path rect circle ellipse line
polyline polygon linearGradient radialGradient stop clipPath text tspan` with geometry, paint, gradient and font-name
attributes; links only to `#id`, `url(#id)` only. It refuses the file (`SVG_UNSAFE`) for script, foreignObject, image,
use, a, style (element or attribute), animation and set, filters, patterns, masks, markers, event handlers, any link or
`url()` outside the image, `javascript:`/`data:` values, or a dangerous element hidden in metadata; more than 5000
elements or 32 levels is `SVG_TOO_COMPLEX`; it needs a `viewBox` (or pixel width and height). Editor metadata
(Inkscape, Illustrator, `class`, `data-*`, comments) is dropped. SVG files are served as `image/svg+xml` with
`default-src 'none'; style-src 'unsafe-inline'; sandbox` and `nosniff`. Where SVG can't go the server draws a PNG
(512 px on the longest side, with JSVG): the favicon and apple-touch icon in the API, the e-mail and PDF logos, and
from Java `Snapshot.raster(path)` / `rasterAsset(path)` (e-mail, reports, Keycloak export). `BrandSvgTest` holds the
malicious set (`extensions/src/test/resources/com/crosswalkdata/helix/brand/svg-bad/`).

Texts per language go in `localized.<tag>` (`de`, `pt-BR`); a missing text falls back to the top-level one. The
product's licence and notices block (About, `LICENSE.TXT`) is not part of the pack and cannot be changed by it.

### Changes to schema 1

Schema 1 only ever gains what it allows, so a pack written for an older server still reads the same; a change that
would refuse or change the meaning of an older pack gets schema 2.

| Story | Change |
| --- | --- |
| CWBA-1494 | `logos.*` may be `logos/<name>.svg` (sanitised, drawn as PNG where SVG can't go) |
| CWBA-1495 | `fonts.sans` as an uploaded WOFF2 family is accepted (it was in the schema, the server refused it before) |
| CWBA-1498 | `layout.startPage`, `layout.navLinks`, `layout.roles` (navigation rules per role) and `localized.<tag>.navLinks` |
| CWBA-1497 | `layout.homeSections`, `layout.homeLinks`, `layout.homeLinksTitle`, the same two in `layout.roles[]`, `localized.<tag>.homeLinks` and `.homeLinksTitle` |
| CWBA-1499 | `layout.navPosition`; `layout.railCollapsed` no longer refuses a value that isn't true or false (a warning, and it means false) |

## Home page and navigation position (CWBA-1497, CWBA-1499)

```json
"layout": {
  "navPosition": "side",
  "railCollapsed": false,
  "homeSections": ["create", "favorites", "recent", "output", "links"],
  "homeLinks": [{ "id": "handbook", "label": "Analytics handbook", "url": "https://docs.acme.example/analytics" }],
  "homeLinksTitle": "Acme links",
  "roles": [{ "roles": ["Business Analyst"], "homeSections": ["output", "recent", "links"],
              "homeLinks": [{ "id": "kpi", "label": "KPI book", "url": "https://docs.acme.example/kpi" }] }]
}
```

- `homeSections`: the home page's sections in the order to show them, from the fixed set `create`, `quickActions`,
  `favorites`, `recent`, `output`, `links`. A section not listed is hidden (`[]` hides them all). Without the field the
  page is as today, in that order with `links` last. An unknown id or the same id twice is refused.
- `homeLinks`: the links card, at most 8, `{ id, label (at most 40), url }`; URLs as the other brand links. **Labels are
  plain text.** `homeLinksTitle` (at most 40) is the card's title. Both per language in `localized.<tag>.homeLinks`
  (`{ id: label }`) and `localized.<tag>.homeLinksTitle`.
- Per role: the rule that applies (the first that matches, as for the navigation below) replaces everyone's
  `homeSections` with its own when it has them, and its `homeLinks` come after everyone's.
- The bootstrap has `brand.layout.home = { sections, links, linksTitle }`, worked out for the user. The public brand
  has none of it.
- `navPosition`: `side` (the rail, default) or `top`. `railCollapsed`: the rail starts collapsed (default `false`).
  Both are the same for everyone, so they are in the public brand too (`layout: { navPosition, railCollapsed }`) and in
  the bootstrap. A value the server doesn't know only gives a warning, and means `side` / not collapsed.

## Navigation per role (CWBA-1498)

`layout` can say what the console shows each role. Hiding is for comfort only: nothing is granted or taken away, and
the server still refuses what a user may not do (a hidden area's calls still answer a user who may use them).

```json
"layout": {
  "startPage": "/home",
  "navLinks": [{ "id": "status", "label": "Service status", "url": "https://status.acme.example" }],
  "roles": [
    { "roles": ["Business Analyst"], "hideAreas": ["schedules", "connections"], "hideNewItems": ["upload"],
      "navLinks": [{ "id": "glossary", "label": "Metric glossary", "url": "https://docs.acme.example/glossary" }],
      "startPage": "/files?path=%2Fpublic%2FQuarterly" },
    { "roles": ["Report Author", "Power User"], "hideAdminTabs": ["audit"] },
    { "roles": ["*"], "hideNewItems": ["connection"] }
  ]
}
```

- **The first rule that matches wins.** The server goes through `layout.roles` in order and uses the first rule that
  names one of the user's roles (exactly as the server spells them) or `"*"` (everyone). Rules are not merged: a user
  with two roles gets only the earlier rule. Put the `"*"` rule last; rules after it never apply (a warning says so).
  With no matching rule nothing is hidden. The Branding page shows the rules in this order, numbered.
- Ids: areas `home`, `files`, `schedules`, `datasets`, `connections`, `admin` (or a plugin menu's id); New items
  `folder`, `upload`, `dataset`, `connection`, `plugin:<id>`; admin tabs by their key (`users`, `roles`, `permissions`,
  `mail`, `audit`, `branding`, `plugin:<id>`, ...). Ids are `[a-z0-9][a-z0-9:._-]*`, at most 64 characters; an id the
  console doesn't know is ignored.
- `navLinks`: everyone's first, then the rule's; at most 8 each; `url` as the other brand links (`https://` or a path
  on this server). **Labels are plain text: the console shows them as text, never as HTML.** Labels per language go
  in `localized.<tag>.navLinks` (`{ "status": "Dienststatus" }`).
- `startPage`: the rule's, else the top-level one, else the console's own. It is **a console path only**: one leading
  `/`, no scheme, no host, no `//`, no backslash, no control characters, also not %-escaped (`/%2F%2Fhost`). The schema
  and the server both check it, and the server drops a start page that fails when it works out a user's navigation, so
  a brand can never send a user to another site.
- A user with Manage Branding never gets `admin` or the `branding` tab hidden, so no rule can lock out the people who
  fix the rules.
- Errors (block Publish): a bad link URL or start page, a role, id or link id named twice in one rule. Warnings: a rule
  after `"*"`, a role the server doesn't have (roles from LDAP or single sign-on may still be right).
- Where the rules are: the draft and the export (Manage Branding) have all of them. The public brand
  (`GET /api/helix/brand`) has none. After sign-in, the bootstrap's `brand.layout.nav` and `GET /api/helix/brand/nav`
  have only what applies to the user: `rule` (index, or `null`), `hideAreas`, `hideNewItems`, `hideAdminTabs`,
  `navLinks` (`id`, `label`, `url`, in the user's language) and `startPage` (or `null`).

## Token map

The pack names base colours per theme: `accent`, `rail`, `bg`, `surface`, `fg`, `border`, `highlight`. The server
works out the console's semantic tokens from them with the rules in `token-map-v1.json`:

- A theme the pack gives no colours for keeps the exact Helix values (`helix` in the map), so a pack with only a logo
  changes no colour. When light has colours and dark has none, dark is worked out from light (`darkFromLight`).
- Missing base colours come from `defaults` (Helix's base colours).
- `derived` has one rule per token and theme, with `mix(a, b, t)`, `ink(a)`, `alpha(a, t)` and `light.x`.
- `fixed` tokens never come from the pack: status colours (success, danger, warning) keep their meaning; shadows and
  sizes are product values.
- `colors.chart[i]` becomes `--hx-chart-<i+1>`.
- `contrast` lists the pairs BR-3 checks in both themes: text pairs at least 4.5:1 (block Publish, with the nearest
  passing colour suggested), non-text pairs at least 3:1 (warning).

`brand.css` writes the derived tokens with the same selectors as `theme.css` (`:root`, the `prefers-color-scheme: dark`
block, `:root[data-theme="dark"]`), so loading it after the bundle overrides the Helix values and the per-user
light/dark/system choice (CWBA-40) keeps working. See `docs/brand/mock/acme-analytics.brand.css`.

A token added to `theme.css` later must get a rule or go in `fixed`: the test fails until it does.

## API in short

Full contract: `docs/api/brand-v1.openapi.yaml`.

| Call | Who | Caching |
|---|---|---|
| `GET /api/helix/brand` | anyone, before sign-in too; public fields only | ETag = pack hash, `max-age=60` |
| `GET /api/helix/brand.css` | anyone | ETag, `max-age=60` |
| `GET /api/helix/brand/assets/<sha256-32>.<png, jpg, svg, ico, woff2>` | anyone; published pack and kept revisions only | `max-age=31536000, immutable` |
| `GET /api/helix/brand/nav` (CWBA-1498) | any signed-in user; only their own navigation | `no-store` |
| `GET /api/helix/brand/status`, `GET /api/helix/brand/revisions` | Manage Branding | `no-store` |
| `GET/PUT/DELETE /api/helix/brand/draft`, `GET/PUT/DELETE /api/helix/brand/draft/files/{path}`, `GET /api/helix/brand/draft/brand.css` | Manage Branding (+ CSRF for changes) | `no-store` |
| `POST /api/helix/brand/publish`, `/revert`, `/reset` | Manage Branding, CSRF, audited, `expectedRevision` guard | `no-store` |
| `GET /api/helix/brand/export`, `POST /api/helix/brand/import?dryRun=` | Manage Branding (+ CSRF, audited for import) | `no-store` |
| `GET /api/helix/brand/keycloak-theme.jar?which=` (CWBA-1496, CWBA-1512, CWBA-1513, [keycloak-theme.md](keycloak-theme.md)) | Manage Branding | `no-store` |

- The bootstrap (`GET /api/helix/bootstrap`) gains `brand` (the public brand plus `email`, `reports`, `layout` with
  the user's `nav`, and `problem` for Manage Branding users) and `permissions.canManageBranding` (CWBA-1482). Mock:
  `docs/brand/mock/acme-analytics.bootstrap-brand.json`.
- The Helix default (`docs/brand/mock/default.brand.json`): `isDefault: true`, revision 0, hash `0000000000000000`,
  name "Helix", logos `null` (the page keeps its built-in images), `colors: null`, and an empty `brand.css`.
- A pack that can't be read never blocks sign-in: the public calls serve the Helix default and `status.problem` says
  why (`UNREADABLE`, `NEWER_SCHEMA`, `INVALID`) for the admin banner.
- Import never publishes: it replaces the draft (or, with `dryRun=true`, only reports what would change).
- Storage (BR-2, CWBA-1480): `pentaho-solutions/system/helix-brand/` or the folder in `HELIX_BRAND_DIR`, with the
  published pack, a draft and the last 10 revisions; every call is for tenant `default` until tenant brands exist.
- Manage Branding is the logical role action `org.pentaho.helix.branding.manage`, granted to Administrator by default.

## Upgrades and backups (CWBA-1504)

The brand is kept by upgrades: it is data in `system/helix-brand/` (or `HELIX_BRAND_DIR`), which the server zip never
contains. A copy of the folder is a full backup (pack, draft, revisions) and works wherever it is put. See
[The brand is kept](../helix-1.1-upgrade.md#the-brand-is-kept); the end-to-end check is `.github/ci-brand-upgrade.sh`
(CI job "Brand kept by upgrades").

## The sign-in page (CWBA-1484)

The server draws the sign-in page (`PUCLogin.jsp`) with the published brand, without JavaScript, through
`com.crosswalkdata.helix.brand.SignInBrand`:

- the name (also for `{product}` in the sign-in bundles: title, heading, the single sign-on "no group" message), the
  mark as an `<img>`, the favicon and apple-touch icon, the claim, sub-claim and notice in the page's language;
- the page's colour variables from the brand's light and dark tokens (the same rules as `brand.css`), a font from the
  fixed list or uploaded, and the sign-in panel image in place of the Helix artwork;
- public fields only, every text HTML escaped, links only to this server's `/api/helix/brand/assets/` files; nothing
  from the request is written into the brand parts (CWBA-335);
- with the Helix default, or a pack that can't be read, the page is exactly Helix's own.
- in dark the panel has its own colour (CWBA-1508): the accent mixed into the page background, as strongly (45% down
  to 15%) as keeps the claim and sub-claim at 4.5:1 with white or the theme's text colour; the brand's dark rail is
  kept when no mix passes;
- an uploaded WOFF2 family is used on the page too (`@font-face` to this server's asset URLs); the mark may be the
  served SVG (CWBA-1510).

The CI job "Brand kept by upgrades" checks the page's HTML for the default and for `lakeside-health`, and keeps
screenshots of both, light and dark (artifact `brand-signin-screenshots`).

## E-mails (CWBA-1486)

- Sender name, when Administration › Mail sets none: `email.senderName`, else the brand's `name`, else "Helix" (the
  bundles' `emailFromName` is `{product}`). A name set in Administration › Mail always wins. The test e-mail uses the
  same rule, so it shows the sender e-mails will have.
- `email.footer`: one line under the plain text of scheduled, failure and test e-mails (`-- ` separator). HTML
  e-mails (a report embedded in the message) get it with the HTML layout later.
- Brand texts are one line in e-mails: line breaks and control characters become spaces (no header injection).
- How it is wired: `com.crosswalkdata.platform.email.EmailBrand` in core asks the provider
  `com.crosswalkdata.helix.brand.BrandEmail` (extensions, `META-INF/services`); without it, or when the brand can't be
  read, e-mails are as before.

## Error pages (CWBA-1485)

The error pages name no product, so they fit any brand without reading it: `unavailable.html` (403/404/500),
`jsp/InitFailure.jsp` ("The server could not start"; shown when start-up failed, so it never uses the brand service)
and the action error template `system/ui/templates/viewActionErrorTemplate.html` with its texts
(`MessageFormatter.*`). Their footer shows the server's version number only, not the product title. Start-up errors on
`InitFailure.jsp` are HTML escaped. `ErrorPagesTest` keeps it so.

## For plugins on the server (CWBA-1509)

`com.crosswalkdata.platform.brand.PublishedBrand.current()` (platform core) gives the published brand, read-only, with no
reflection: `isDefault()`, `name()`, `shortName()`, `colors()` (light theme: `accent bg surface fg fgMuted border`,
each `#rrggbb`), `chart()`, `font()` (from the fixed list, else null for the product's font), `wordmark()` and `mark()`
(PNG or JPEG bytes and media type, an SVG logo as its PNG drawing, else null); for reports `pdfCreator()` (`reports.pdfCreator`, else the name) and `companyLogo()` (the logo `reports.companyLogo` names, `pdf` by default, else the light word mark, else null). It never throws: without a brand, or when it can't be read, it is
Helix's own (`isDefault()` true). Extensions provides it (`com.crosswalkdata.helix.brand.BrandPublished`,
`META-INF/services`). Texts are plain: escape them for HTML.

## Uploaded fonts (CWBA-1495)

`fonts.sans` may name an uploaded family instead of a font from the list:
`{"family": "Acme Sans", "licenseConfirmed": true, "files": ["fonts/acme-sans.woff2"]}`. WOFF2 only (TTF, OTF and
WOFF 1 are refused with `FONT_TYPE`), at most 4 files of 400 KB (`FONT_SIZE`). The server reads each file as a browser
starts to: header, table directory, and the Brotli data unpacked to exactly the size the directory gives (never more
than 8 MB); collections, SVG glyph tables, a missing basic table or data that doesn't match are `FONT_INVALID`. The
file is kept as uploaded. Uploading one needs `PUT /draft/files/fonts/<name>.woff2?licenseConfirmed=true`
(`FONT_LICENSE` otherwise), and brand.json needs `licenseConfirmed: true`: the administrator confirms the licence allows
use on the web. brand.css then has one `@font-face` per file (`font-display: swap`, URL relative to brand.css, so any
context path works) and `--hx-font-sans` / `--font-sans` with the family first. Files are served as `font/woff2` with
`nosniff` and the brand-file CSP. The sign-in page and `PublishedBrand.font()` keep to the fixed list for now.

## For lane C (console) and lane S (Studio)

- Load `brand.css` in the page head after the bundle: `<link rel="stylesheet" href="../api/helix/brand.css">`. The
  `?v=<hash>` form from `brand.css` in the bootstrap block busts the cache at once.
- Take the name, short name, logos and favicon from the bootstrap `brand` block; before sign-in (sign-in page) from
  `GET /api/helix/brand`. A `null` logo means "keep the built-in Helix image".
- Show texts as text, never as HTML. That includes nav link labels.
- Navigation (CWBA-1498): hide what `brand.layout.nav` says (areas, New items, admin tabs), add its `navLinks` to the
  rail, and open `startPage` after sign-in when the user came to no other page. Don't work the rules out yourself.
- Home page (CWBA-1497): show the sections in `brand.layout.home.sections`, in that order, and its `links` under
  `linksTitle` (or the console's own title). Navigation position (CWBA-1499): `brand.layout.navPosition` and
  `railCollapsed`, also before sign-in from `GET /api/helix/brand`.
