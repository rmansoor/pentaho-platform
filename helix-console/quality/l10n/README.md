<!-- SPDX-FileCopyrightText: 2027 CrossWalk Data
     SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary -->

# Translation workflow (CWBA-1458)

`catalog.mjs` and `l10n.mjs` are copies of rmansoor/pentaho-studio-common `web/scripts/l10n/`, where the workflow is
described (`web/l10n/README.md`) and tested. Keep the copies alike: change them there first, then copy them here
(`node quality/l10n/l10n.mjs version` must match).

The console's settings are `helix-console/l10n.config.json`: English in `src/i18n/en/`, the languages from
`src/i18n/languages.json` (a preview language only warns), ICU messages. `npm run l10n:check` runs in CI.

Machine draft and review, per language (see studio-common's README for the steps):

```sh
node quality/l10n/l10n.mjs draft ja --tm ~/pentaho-tm.json --glossary ../../pentaho-studio-common/web/l10n/glossary.csv
node quality/l10n/l10n.mjs import ja l10n-ja-draft.csv --draft
node quality/l10n/l10n.mjs export ja --what review
```
