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
