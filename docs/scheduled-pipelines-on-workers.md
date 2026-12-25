# Transformations and jobs on workers

For administrators. [Deutsch](scheduled-pipelines-on-workers.de.md)

Schedules, "Run in background", "Run" on a file, action sequences, Spoon and the pipeline designer can hand transformations and jobs to workers instead of running them in the Pentaho server. One switch decides: **may pipelines run inside this server?**

## The switch

- **Not allowed** (the default): pipelines run only on workers. The server comes with Tray and one worker of its own. Without a worker service, a run is refused and says why. It never runs in the server instead.
- **Allowed**: pipelines may run in the server, as in earlier versions. Each run inside the server is written to the server's log and audit, with who started it, the file and how it was started.

An administrator changes it on the Tray page, or with `PUT /pentaho/api/pipeline-runs/server-runs` and `{"allowed": true}` or `{"allowed": false}`. That needs Administer Security. It counts at once, with no restart. Each change is in the server's log and audit, with the old and the new value. The choice is kept in `pentaho-solutions/system/pipelines/server-runs.properties`, which only the server's account can read.

Without a choice there, `pentaho.xml` decides. A new server ships with:

```xml
<pipelines>
  <server-runs>false</server-runs>
  <overlapping-schedule-runs>false</overlapping-schedule-runs>
</pipelines>
```

### Upgrading

- **Existing servers without a saved choice stop running pipelines inside the server.** An upgraded server keeps its old `pentaho.xml`, which has no `server-runs`. Unless an administrator has saved a choice on the Tray page, its schedules, "Run", action sequences, Spoon runs and designer runs now go to workers. The server says so in its log at every start, and the Tray page shows a notice, until an administrator chooses. After the upgrade, open the Tray page and check that a worker is connected. If you aren't ready, choose "Inside this server and on workers" there, or set `<server-runs>true</server-runs>` in `pentaho.xml`.
- **`use-run-service` from an earlier version** is still read while `server-runs` is missing: `true` there means not allowed. `false`, which earlier versions shipped, decides nothing, so the default applies.
- **What changes with "not allowed":**
  - People who run action sequences that run a saved transformation or job need the right to run pipelines (Execute).
  - Old links to a .ktr or .kjb ask before they run.
  - A Spoon run configuration that sends to this server's own Carte must not send resources with the run.

Switch to allowed, and new runs go to the server, as in earlier versions. Runs that are already on workers go on, and people can still see and stop them.

### What stays in the server either way

Some features run a transformation in memory to read rows; they aren't pipeline runs: CDA joins, CSV metadata models and the data source wizard. The server's own statistics jobs stay in the server too. So do reports and CDA files that run a .ktr.

## "Run" on a file

- **Opening a transformation or job no longer runs it.** The page shows the file, and any values that a link sets, and runs it when you press **Run**.
- **You can leave the page or reload it.** The run goes on, and the page's address shows the same run again.
- **Who sees a run:** the person who started it, and administrators. The same people can stop it and read its log.
- **The log** loads only when somebody opens or refreshes it. The server records each read in its audit, by administrators too.

## What changes for a schedule

- **Last run** is the time the schedule started the run, as before. The run may still be waiting or running.
- **A run that fails or can't start** leaves a note on the schedule for its owner, with the reason, the time and the run's id. The next run that ends well takes it away. Every run's end is also in the server's log and audit.
- **The next due time comes while a run hasn't ended:** that run is skipped, and the schedule goes on. The owner sees a note. Set `overlapping-schedule-runs` to `true` to start it anyway.
- **A run that waited too long for a worker** has ended. The next due time runs again.

## Parameters and variables

A transformation or job gets the parameters and variables that the schedule's author set, as it does in the server.

- **The schedule gives three values** that a file can use as `${...}`, in the server and on workers:

  | Variable | Value |
  | --- | --- |
  | `scheduledFireTime` | The time the run was due, with its offset, for example `2026-12-24T06:00:00-05:00`. A late start, or a run started again after its server stopped, still gets the time it was due. |
  | `jobName` | The schedule's name |
  | `jcrOutputPath` | The schedule's output folder, in the **Pentaho repository**, not on the worker's disk |

  A value the schedule's author sets wins, and so does a parameter that the file declares (its default stands). Schedules saved before this version get the values too. Run in background gets them as well; its due time is when it was started.
- **To get the day from the due time,** read `scheduledFireTime` with a date mask such as `yyyy-MM-dd'T'HH:mm:ssXXX`, for example in a Select values step (Meta-data tab) or a Formula step. The text names its offset, so a worker in another time zone reads the same moment. Convert it to the time zone the day belongs to before you take the date.
- **Any other variable that the file uses but the schedule doesn't set is empty.**
- **No longer there on workers:** values the scheduler adds for itself, such as `startTime` (when the schedule was saved) and the addresses of the schedule's email.

## Failure emails

With `scheduler.failure.email.enabled` in `pentaho.xml`, failed runs on workers send the same email as before: the reason in words and the run's id.

- **Who gets it:** the schedule's recipients at that moment, and the administrators in `scheduler_failure_email.properties`.
- **Stored addresses:** a schedule that runs once is gone when its run ends, so the server keeps recipients in `system/pipelines/failure-email-recipients.json`, readable only by the server's account. They are deleted when the run's end is recorded, after 30 days at the latest, and when failure emails are switched off (at the next restart or run).
- **Several servers in a cluster:** if another server records the end of such a one-time run, only the administrators get the email.

## For other programs

Runs have an address of their own, `/pentaho/api/pipeline-runs`. Sign in as for every other address of the server, and send changing requests as `application/json`.

| Request | What it does |
|---|---|
| `GET /status` | Whether files run on workers here, and whether a run would be accepted now |
| `POST /` | Runs a saved file: `{"path": "/public/etl/Load.ktr", "parameters": {"YEAR": "2026"}, "requestId": "load-2026-12-21"}` |
| `GET /{id}` | How the run is doing |
| `GET /{id}/log?lines=500` | The last lines of its log, as text |
| `POST /{id}/stop` | Stops it. Send `{}` |

- **More fields for `POST /`:** `variables`, `arguments`, `logLevel`, `safeMode`, `gatherMetrics`, `startEntry` (jobs). A field the server doesn't know is refused.
- **`requestId`:** if you get no answer, send the same request again with the same id. You get the first run instead of a second one. The same id with another file or other values is refused.
- **Refusals** have a `code` and a `message`. 503 means that running on workers is switched off, isn't set up, or can't be reached now.

## When you turn this on for an existing server

- **Links and bookmarks** to `/pentaho/api/repos/<file>/viewer` used to run a transformation or job by being opened. Now they lead to its page, which asks first.
- **Scripts that called such a link** to run a file must use `POST /pentaho/api/pipeline-runs`.
- **Values that the scheduler adds for itself** aren't there on workers: see "Parameters and variables".
