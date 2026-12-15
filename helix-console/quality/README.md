# Quality gates

Checks the `helix-console` workflow runs on every pull request that touches the console (CWBA-11).
None needs a server, and none retries.

| Gate | Fails when | Run it |
|---|---|---|
| Bundle budget | the initial JavaScript is over the limit in `budgets.json` | `npm run gate:bundle` |
| Accessibility | axe finds a WCAG 2.0–2.2 A or AA violation that isn't in `axe-baseline.json` | `npm run gate:axe` |
| Only shrinks | a pull request adds to the baseline or raises the JavaScript limit | `node quality/only-shrinks.mjs <base commit>` |
| Route coverage (unit test) | a route in `src/app/router.tsx` has no entry in `screens.ts` | `npm test` |

## Budgets

| Budget | Limit | Checked |
|---|---|---|
| Initial JavaScript, gzip | 250 KB (1 KB = 1000 bytes) | every pull request; until it is met, up to `allowedTodayKB` |
| Console ready after sign-in | 1.5 s on the reference machine | not yet: needs a server |
| Scrolling a 10,000-item folder | no dropped frames | not yet: needs a server |

**Initial JavaScript** is every script `index.html` loads or preloads, plus what those import
statically. Code behind `import()` isn't counted. The job summary lists every file. A user whose
language isn't English also downloads that language's texts before the first screen; they are listed
under "Loaded on demand".

`allowedTodayKB` exists because the console was already over 250 KB when the gate came in. It can only
go down: lower it when the check says so, and remove it (with `why`) once the size is under 250 KB. If
your change goes over the limit, load the new code with the area that needs it (`lazyRouteComponent`
in `router.tsx`, or `import()`).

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
