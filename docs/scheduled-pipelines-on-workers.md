# Scheduled transformations and jobs on workers

For administrators. [Deutsch](scheduled-pipelines-on-workers.de.md)

Schedules can hand their transformations and jobs to workers instead of running them in the Pentaho server. This is off until you turn it on. "Run in background" works the same way.

## Turn it on

In `pentaho-solutions/system/pentaho.xml`, then restart the server:

```xml
<pipelines>
  <use-run-service>true</use-run-service>
  <overlapping-schedule-runs>false</overlapping-schedule-runs>
</pipelines>
```

Without a worker service, a schedule's run then fails and says so. It never runs in the server instead.

## What changes for a schedule

- **Last run** is the time the schedule started the run, as before. The run may still be waiting or running.
- **A run that fails or can't start** leaves a note on the schedule for its owner, with the reason, the time and the run's id. The next run that ends well takes it away. Every run's end is also in the server's log and audit.
- **The next due time comes while a run hasn't ended:** that run is skipped, and the schedule goes on. The owner sees a note. Set `overlapping-schedule-runs` to `true` to start it anyway.
- **A run that waited too long for a worker** has ended. The next due time runs again.

## Variables a schedule offers

A transformation or job gets the parameters and variables set in its schedule, and these three:

| Variable | What it holds |
|---|---|
| `scheduledFireTime` | When the run was due, also if it started later. Text such as `Sun Dec 20 06:00:00 EST 2026`, in the **server's** time zone, which the text names |
| `jobName` | The schedule's name |
| `jcrOutputPath` | The schedule's output folder, if it has one. It's a folder in the **Pentaho repository**, not on the worker's disk |

- **A worker can be in another time zone.** To pick a day from `scheduledFireTime`, read the text with its time zone (format `EEE MMM dd HH:mm:ss zzz yyyy`, language English), not only its date.
- **If the file declares a parameter with one of these names,** the file's parameter is used.
- **If the schedule sets a value with one of these names,** it replaces `jobName` and `jcrOutputPath`, but not `scheduledFireTime`.
- **Not offered on workers:** other values of the scheduler that a transformation could read when it ran in the server, such as `startTime` and `timezone`. Set them as parameters of the schedule if a file needs them.

## Failure emails

With `scheduler.failure.email.enabled` in `pentaho.xml`, failed runs on workers send the same email as before: the reason in words and the run's id.

- **Who gets it:** the schedule's recipients at that moment, and the administrators in `scheduler_failure_email.properties`.
- **Stored addresses:** a schedule that runs once is gone when its run ends, so the server keeps recipients in `system/pipelines/failure-email-recipients.json`, readable only by the server's account. They are deleted when the run's end is recorded, after 30 days at the latest, and when failure emails are switched off (at the next restart or run).
- **Several servers in a cluster:** if another server records the end of such a one-time run, only the administrators get the email.
