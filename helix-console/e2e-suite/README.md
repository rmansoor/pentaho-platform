# Helix e2e suite

Browser and API tests of every Helix feature (epic CWBA-972), against a fresh server that is thrown away afterwards.
The harness is CWBA-973; each area's tests belong to their own story (CWBA-974 to 987) and are tagged with it.

It builds on, and does not replace:
- the console e2e in `../e2e` (CWBA-418): its `Server` helpers are reused here;
- the report goldens (CWBA-51);
- the gates on the mock build (axe, visual, scroll).

## What the harness does

| Part | File |
|---|---|
| A server from a `pentaho-server-ce` zip on free ports (local runs) | `harness/server.sh` |
| Test users and data, made for the run and removed after it | `global-setup.ts`, `global-teardown.ts` |
| One sign-in per account through the real login page (never retried) | `auth.setup.ts` |
| Fixtures: a signed-in page and an API context per account | `support/fixtures.ts` |
| A summary by Jira story, with known bugs | `support/story-report.ts` |
| Configuration: HTML + JUnit report, traces of failed tests | `../playwright.suite.config.ts` |
| CI: `@smoke` on pull requests, the full suite nightly (and the SSO checks on a second server) | `../../.github/workflows/helix-e2e.yml` |

The accounts:

| Fixture | Account | Roles |
|---|---|---|
| `adminPage`, `adminApi`, `admin` | the server's administrator (`HELIX_USER`, `HELIX_PASSWORD`) | Administrator |
| `userPage`, `userApi` | `e2e-analyst` | Power User |
| `noRightsPage`, `noRightsApi` | `e2e-norights` | none (only Authenticated) |

The two test users get passwords made up for each run. The passwords live only in the test processes' environment,
never in a file. The seeded folder is `/public/e2e-suite`, with one sample report copied in.

## Run it locally

You need a `pentaho-server-ce` zip, for example the `helix-rebrand-latest` pre-release, and optionally a folder of
plugin zips (data-access, analytics-studio, studio-reporting, studio-dashboards, as CI uses).

```bash
cd helix-console
e2e-suite/harness/server.sh up ~/Downloads/pentaho-server-ce-11.1.0.0-SNAPSHOT.zip ~/Downloads/helix-plugins
HELIX_URL=http://localhost:8960 HELIX_PASSWORD='<the new server's admin password>' npm run e2e:suite   # or e2e:smoke
npx playwright show-report e2e-suite/report
e2e-suite/harness/server.sh down
```

How the local server is set up:
- Its ports are `E2E_PORT` (8960), `E2E_SHUTDOWN_PORT` (8965) and `E2E_HSQLDB_PORT` (9960).
- `server.sh` refuses a port in use and the ports of the team's shared servers.
- It moves every HSQLDB URL off 9001, including the URLs without a port, and stops if one is left.
- `harness/prepare-server.sh` applies the suite's own settings before the start: it lets pages on the server itself talk to an embedded dashboard (`embed-host-origins`). CI runs the same script.
- It watches start-up in the logs only.
- `down` stops only this server's Tomcat, by PID, and deletes `e2e-suite/.run`.

## Single sign-on (CWBA-974)

The single sign-on checks are in `../e2e-sso`. They need a server with the Helix SSO plugin and the test Keycloak.
The nightly run starts a second server for them (variant `sso` of `helix-e2e.yml`). Locally:

```bash
# Keycloak on a free port; keycloak.sh keeps the realm's client secrets next to itself, so run it from a private
# temporary copy and delete the copy afterwards
KC=$(mktemp -d) && cp ../helix-sso-plugin/src/test/keycloak/{keycloak.sh,helix-realm.template.json} "$KC"/
KEYCLOAK_PORT=8970 KEYCLOAK_CONTAINER=e2e-keycloak HELIX_URL=http://localhost:8960 "$KC"/keycloak.sh up
# the server with the plugin zip in the plugins folder, pointed at Keycloak before it starts
export HELIX_KEYCLOAK_URL=http://localhost:8970 HELIX_SSO_KEYCLOAK_SECRET="$("$KC"/keycloak.sh secret)"
E2E_PREPARE=$PWD/e2e-sso/prepare-server.sh e2e-suite/harness/server.sh up <zip> <plugins folder with helix-sso-plugin-*.zip>
HELIX_URL=http://localhost:8960 HELIX_ADMIN_USER=admin HELIX_ADMIN_PASSWORD='<admin password>' \
  HELIX_SSO_AUTOMATION_SECRET="$("$KC"/keycloak.sh secret automation)" npm run e2e:sso
e2e-suite/harness/server.sh down; KEYCLOAK_CONTAINER=e2e-keycloak "$KC"/keycloak.sh down; rm -r "$KC"
```

The suite also runs on a server with single sign-on on: it signs in on the break-glass page (`/pentaho/Login?local=1`).
Okta, Microsoft Entra and Google need real accounts: they are manual tests (see the CWBA-974 test plan).

## Specs by story

| Spec | Story | What it covers |
|---|---|---|
| `specs/harness.spec.ts` | CWBA-973 | the harness itself: accounts, rights, seed folder |
| `specs/sign-in.spec.ts` | CWBA-974 | session end and signing in again (single sign-on: `../e2e-sso`) |
| `specs/admin.spec.ts` | CWBA-975 | users, roles, permissions, Administration pages |
| `specs/files.spec.ts` | CWBA-976 | folders, rename, duplicate, move, trash, missing files, read-only folders |
| `specs/reporting.spec.ts` | CWBA-980 | Quick report, groups, prompts in the viewer, Designer mode |
| `specs/pipelines.spec.ts` | CWBA-984 | Studio Pipelines editor: step settings, Save as, Check, read-only, assistant (mock provider) |
| `specs/tray.spec.ts` | CWBA-985 | Tray and its workers: the bundled worker online and approved, runs only on workers; a run from Files on the worker with its diagram, step counts and log; a failed run with why; only administrators see Tray |
| `specs/dashboards.spec.ts` | CWBA-982 | Studio Dashboards: filters, click-to-filter, details, building and saving, shared filtered links, embedding, Ask this dashboard (mock provider) |
| `specs/data-sources.spec.ts` | CWBA-978 | Datasets from a CSV file (profile, calculated column, publish, certify), PostgreSQL connections and SQL datasets, safe edit (reports a change breaks) |
| `specs/vfs.spec.ts` | CWBA-979 | VFS connections on MinIO: add and test, a dataset from a cloud folder, delete warnings, scheduled output and who may use it |
| `specs/schedules.spec.ts` | CWBA-977 | editing a schedule, its history, a failed run, who may schedule, e-mailed output (mail catcher) |
| `specs/analysis.spec.ts` | CWBA-981 | Studio Analysis: building from a model, pivot, keep only, a chart, save and open again; roles in a model (table and Show details); a scheduled CSV with the schedule's own filter values; a read-only folder |
| `specs/plugins.spec.ts` | CWBA-986 | the Plugin Manager's catalog from a local mirror signed with a key made for the run: what is offered, withdrawn and too new, install and cancel, a package that doesn't match its checksum, a catalog signed by an untrusted key, no access without administration rights; Connector drivers; a connector plugin (H2's driver) installed with no restart, a connection on it (Test connection), a SQL dataset on it, its password never sent back |
| `specs/models.spec.ts` | CWBA-983 | Studio Models: a model built from a table, saved, renamed and saved again (history), used by an analysis; roles with a hidden member and the totals warning; a metadata model used by a Quick report; no Publish permission |

**Studio Pipelines gets no nightly coverage until its repository is public.** The plugin is built from a private repository, so the GitHub run can't install it and `pipelines.spec.ts` skips there, with that reason. Run it locally: build the plugin from main (`dist/studio-pipelines.zip`), put it in the plugins folder you give `harness/server.sh up`, and run the spec through `heavy`. The assistant test starts its own mock OpenAI-compatible endpoint on 127.0.0.1 (`E2E_MOCK_AI_PORT`, default 8971). It sets the shared AI provider and puts it back afterwards. It skips if a provider is already set.

**Studio Models, the same:** its repository is private, so `models.spec.ts` skips on GitHub. Locally, download the `snapshot` release of rmansoor/pentaho-studio-models (`studio-models-0.1.0-SNAPSHOT.zip`), put it in the plugins folder, and run the spec through `heavy`.
| `specs/cross-cutting.spec.ts` | CWBA-987 | across the console: axe (light and dark) on its pages, the Studio editors and the sign-in page; keyboard only (sign-in, skip link, menu, Files and its menus); each language (de, es, fr, zh-CN) shows no English it has a translation for, and the pseudo-locale shows no untranslated text; no sideways scrolling at desktop and phone width |

**Studio Pipelines gets no nightly coverage until its repository is public.** The plugin is built from a private repository, so the GitHub run can't install it and `pipelines.spec.ts` skips there, with that reason. Run it locally: build the plugin from main (`dist/studio-pipelines.zip`), put it in the plugins folder you give `harness/server.sh up`, and run the spec through `heavy`. The assistant test starts its own mock OpenAI-compatible endpoint on 127.0.0.1 (`E2E_MOCK_AI_PORT`, default 8971). It sets the shared AI provider and puts it back afterwards. It skips if a provider is already set.

**Tray (`tray.spec.ts`) runs locally only, for now (CWBA-1098).** The server zip starts its own Tray and one worker (CWDI-330). `harness/server.sh` moves them to 127.0.0.1:8966 (Tray) and :8967 (worker), with a 1 GB worker heap (`E2E_TRAY_PORT`, `E2E_WORKER_PORT`, `E2E_WORKER_HEAP`), and `down` stops them with the server's own launcher. The runs also need Studio Pipelines (above), and the Tray page needs the helix-tray plugin. Install the `.hpk` from the latest green `helix-tray.yml` run with Administration > Installed plugins: it is unsigned, so the throwaway server needs `allow-unsigned=true` in `pentaho-solutions/system/.plugin-manager/plugin-manager.properties`. Restart the server, then run `harness/tray-connect.sh <the server folder>`: it points the plugin at the bundled Tray, with Tray's admin token copied from its owner-only file without printing it. Without either plugin, the spec skips with the reason.

### PostgreSQL for the data source tests

`specs/data-sources.spec.ts` needs a PostgreSQL for its connection and SQL dataset tests, and skips them without one. `harness/postgres.sh` starts a throwaway one in Docker, seeds a small table, and prints the `E2E_PG_*` variables. The password is made up for each start; it is printed for your shell only and never written to a file. CI does the same in the full run.

```bash
eval "$(E2E_PG_PORT=8972 e2e-suite/harness/postgres.sh up)"
HELIX_URL=http://localhost:8960 npm run e2e:suite -- e2e-suite/specs/data-sources.spec.ts
e2e-suite/harness/postgres.sh down
```

### MinIO for the VFS connection tests

`specs/plugins.spec.ts` writes a test catalog key and the mirror's address into the server's own folder (`HELIX_SERVER_DIR`; locally it defaults to the folder `harness/server.sh` made) and puts both files back afterwards. The key is made for each run and is never written anywhere else. The mirror listens on 127.0.0.1:8968 (`HELIX_E2E_MIRROR_PORT`). Without the server's folder those tests skip. The connector tests also need an H2 jar (`HELIX_E2E_H2_JAR`, h2-2.3.232.jar from Maven Central; CI downloads it with a checksum check). They start H2 on 127.0.0.1:8969 (`HELIX_E2E_H2_PORT`) with a password made for the run, and stop it afterwards.

`specs/vfs.spec.ts` needs an S3-compatible store and skips without one. `harness/minio.sh` starts a throwaway MinIO in Docker, with bucket `e2e` holding `sales/e2e-sales.csv`, and prints the `E2E_S3_*` variables. Its keys are made up for each start; they are printed for your shell only and never written to a file. CI does the same in the full run.

```bash
eval "$(E2E_S3_PORT=8973 e2e-suite/harness/minio.sh up)"
HELIX_URL=http://localhost:8960 npm run e2e:suite -- e2e-suite/specs/vfs.spec.ts
e2e-suite/harness/minio.sh down
```

### Mail catcher for the schedule e-mail test

`specs/schedules.spec.ts` e-mails a schedule's output to a throwaway Mailpit and skips that test without one. `harness/mailpit.sh` starts it in Docker and prints `E2E_SMTP_HOST`, `E2E_SMTP_PORT` and `E2E_MAILPIT_URL`. The test sets the server's mail settings and puts them back afterwards. CI does the same in the full run.

```bash
eval "$(e2e-suite/harness/mailpit.sh up)"
HELIX_URL=http://localhost:8960 npm run e2e:suite -- e2e-suite/specs/schedules.spec.ts
e2e-suite/harness/mailpit.sh down
```

Each story's test plan is on Confluence under "Plans and designs" (linked from its Jira story).

## Writing tests

- Put specs in `specs/<area>.spec.ts`. Import `test` and `expect` from `../support/fixtures`.
- Tag every test with its story, for example `{ tag: ['@CWBA-975'] }`. Add `@smoke` only to a few fast tests that guard the main paths: the pull request set must stay under 2 minutes.
- Each test makes what it needs and removes it, also when it fails. Use names starting `e2e-`.
- Tests are never retried.
  - A flaky test is fixed, or quarantined with `test.fixme` and a bug.
  - A test that finds a real bug stays as an expected failure: `test.fail()` with the annotation `{ type: 'bug', description: 'CWBA-…' }`.
- Nothing calls paid AI or cloud services: assistants use a mock provider.
- Okta, Entra and Google sign-in are manual tests.
