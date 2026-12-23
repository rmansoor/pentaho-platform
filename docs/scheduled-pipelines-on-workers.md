# Transformations and jobs on workers

For administrators. [Deutsch](scheduled-pipelines-on-workers.de.md)

Schedules, "Run in background" and "Run" on a file can hand transformations and jobs to workers instead of running them in the Pentaho server. This is off until you turn it on.

## Turn it on

In `pentaho-solutions/system/pentaho.xml`, then restart the server:

```xml
<pipelines>
  <use-run-service>true</use-run-service>
  <overlapping-schedule-runs>false</overlapping-schedule-runs>
</pipelines>
```

Without a worker service, a run then fails and says so. It never runs in the server instead.

Turn it off again, and new runs go to the server as before. Runs that are already on workers go on, and people can still see and stop them.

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

- **A variable that the file uses but the schedule doesn't set is empty.** That includes names such as `jobName` and `scheduledFireTime`: the schedule doesn't fill them in.
- **To give a file its day, name or folder,** set them as parameters of the schedule, or let the file work out the day itself. A worker can be in another time zone than the server, so set the time zone in the file when the day matters.
- **In a script,** `getVariable("jobName")` and `getVariable("jcrOutputPath")` return the schedule's name and its output folder, if the file doesn't also use them as `${...}`. The folder is in the **Pentaho repository**, not on the worker's disk.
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
