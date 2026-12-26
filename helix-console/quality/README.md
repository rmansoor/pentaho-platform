# Quality gates

Checks the `helix-console` workflow runs on every pull request that touches the console (CWBA-11).
None needs a server, and none retries.

| Gate | Fails when | Run it |
|---|---|---|
| Bundle budget | the initial JavaScript is over the budget in `budgets.json` | `npm run gate:bundle` |
| Accessibility | axe finds a WCAG 2.0–2.2 A or AA violation that isn't in `axe-baseline.json` | `npm run gate:axe` |
| Scrolling | a 10,000-item folder draws 150 rows or more, or none of three scrolls keeps frames within 25 ms at the 95th percentile and 50 ms at most | `npm run gate:scroll` |
| Visual snapshots | a screen in `screens.ts` doesn't match its picture in `snapshots/`, light or dark | CI only (`visual` job) |
| Hard-coded UI strings | console TSX has English text, a string child or a read attribute (`title`, `aria-label`, `placeholder`, …) that isn't in `ui-strings-baseline.json`; the baseline's hits are warnings | `npm run lint:strings` |
| Only shrinks | a pull request adds to a baseline or raises the JavaScript budget | `node quality/only-shrinks.mjs <base commit>` |
| Route coverage (unit test) | a route in `src/app/router.tsx` has no entry in `screens.ts` | `npm test` |

## Budgets

| Budget | Limit | Checked |
|---|---|---|
| Initial JavaScript, gzip | 250 KB (1 KB = 1000 bytes) | every pull request |
| Console ready after sign-in | 1.5 s, median of three sign-ins | `e2e/performance.spec.ts` in console-e2e (nightly, and pull requests that change the e2e tests), against a real server on the job's runner, which is the reference machine |
| Scrolling a 10,000-item folder | a frame every 25 ms at the 95th percentile, none more than 50 ms apart, in the best of three passes | `quality/scroll.gate.ts`, every pull request that changes the console |

**Scrolling** is measured on the sample-data build with a 10,000-item folder sorted by size, so that every
page loads; then the page scrolls 120 px a frame, three times for three seconds. Smooth is a frame every 16.7 ms; the
25 ms limit and taking the best of the three passes leave room for a busy CI runner, which only adds delay. The file table draws only the rows in view, and some spare rows, once
a folder has 300 items or more (CWBA-705); spacers keep the scroll height. Before that, on 2026-12-22, loading
all the pages took about 2.5 minutes and scrolling drew a frame every 83 ms at the 95th percentile. After it,
on the same machine: 22 s, of which 12.5 s is the sample data's own 250 ms a page, and 16.7 ms. The gate opens
the page without `openScreen`, whose fixed clock would distort the frame times.

**Initial JavaScript** is every script `index.html` loads or preloads, plus what those import
statically. Code behind `import()` isn't counted. The job summary lists every file. A user whose
language isn't English also downloads that language's texts before the first screen; they are listed
under "Loaded on demand".

If your change goes over the budget, load the new code with the area that needs it: `lazyRouteComponent` in
`router.tsx` for a page, `lazySheet` (`src/shell/lazy-sheet.tsx`) for a sheet or dialog. Many new texts for
one area can load with it too (`AREAS` in `src/i18n/index.ts`). The budget can only go down.

Three things keep the first download small (CWBA-597). Keep them that way:

- **zod/mini in the first download.** The API modules the first screen needs (`http`, `bootstrap`, `repo`,
  `scheduler`, `datasources`, `plugin-menu`, `pick-lists`, `reporting`) import `zod/mini`, whose functions
  (`z.nullish(z.string())`, `z.pipe(schema, z.transform(fn))`) leave out what they don't use. One
  `import { z } from 'zod'` in a module the first screen loads brings back all of zod, about 10 KB gzip.
  Modules that load on demand can use either.
- **HTTP sources load with their first call.** `httpDatasetSource` and `httpAdminSource` forward each call to
  `datasets-http.ts` and `admin-http.ts`, which load on first use. Their schemas and requests belong in those
  files, not in `datasets.ts` or `admin.ts`.
- **Messages are parsed at build time** (`precompile-messages.ts`), so the build has no ICU parser. A message
  that isn't valid ICU fails the build.

Splitting code out does not always help (CWBA-992). Each file the first page loads has its own import/export glue
and is compressed on its own. A split that cuts through code the shell shares (the command palette, a menu
handler) makes the bundler move that shared code into more small first-download files, and the total grows. Split
self-contained pieces, like the sign-in-again dialog (`SessionRecovery` loads `SessionExpiredDialog`), and compare
the exact bytes before and after.

## Accessibility

`axe.gate.ts` opens each screen in `screens.ts`, light and dark, on a build that uses the sample data in
`src/api/mock` (`npm run build:sample`). The clock, time zone and language are fixed. A request the
sample data doesn't answer fails the check, so a screen is never checked in an error state by accident.

It checks each screen as it opens. Dialogs, sheets and menus aren't opened, and axe finds only part
of what a person would: the manual audit is CWBA-53.

**A new route** needs an entry in `screens.ts`: its address, and something that is on the page once its
data has loaded.

**The baseline.** `axe-baseline.json` lists the violations that were there when the gate came in: the
screen (`*` is every screen), the theme (`*` is both), the axe rule, how many elements break it, and why.

- Fixed one? The gate fails until you lower or remove its entry.
- Added one? Fix it. Entries can't be added, and their numbers can't go up.

On a failure the job keeps Playwright traces as the `accessibility-traces` artifact. Open one with
`npx playwright show-trace <trace.zip>`.

## Visual snapshots

`visual.gate.ts` compares each screen with its picture in `snapshots/`. No pixel may differ by more than
Playwright's colour tolerance (0.2), so a very slight colour change can pass.

Text renders differently on every system, so the pictures are only right in the image the `visual` job runs in
(`mcr.microsoft.com/playwright`, pinned to the version of `@playwright/test` in `package.json`; update both
together). Don't take them on your own machine: the gate only runs with `VISUAL=1`, which `npm run gate:visual` sets.

**When a screen was meant to change**, let CI draw the new pictures:

```sh
gh run download <run id> -n visual-snapshots -D /tmp/snapshots   # from the failed run
cp /tmp/snapshots/quality/snapshots/*.png quality/snapshots/
git diff --stat quality/snapshots                                # only the screens you changed?
```

The artifact also has `visual-diff/`, with the expected, actual and difference picture of each failure.
Commit the new pictures with the change, so the reviewer sees both. If two branches changed the same
screen, merge the base branch and take the pictures from the next run; don't pick one side.

## Hard-coded UI strings

`ui-strings.mjs` (CWBA-8) reads every `.tsx` under `src/` except tests, sample data (`api/mock`), the catalogs
(`i18n`) and the development-only component catalogue (`dev`). It flags JSX text with words in it, string
literals as JSX children, and string literals in the attributes people read or hear. Words that are the same
in every language (Helix, SQL, CSV, …) don't count.

The 27 hits that were there when the check came in are in `ui-strings-baseline.json`, by file and text, so
moving code around them changes nothing. CI prints them as warnings and fails on any other. Most are example
values in placeholders (`smtp.example.com`), which can stay. When you move a text into a catalog, run
`node quality/ui-strings.mjs --update` so the baseline shrinks; `only-shrinks.mjs` stops it from growing.
