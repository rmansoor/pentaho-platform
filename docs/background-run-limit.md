# Limit on background runs per person

For administrators. [Deutsch](background-run-limit.de.md)

Studio analyses, reports and dashboards that run in the background share the scheduler's threads with everyone's schedules. That includes runs from a schedule and from "Run in background". So one person's many slow runs can't take all of those threads, each person can have only a few of these runs going at once.

## The setting

In `pentaho-solutions/system/pentaho.xml`, then restart the server:

```xml
<scheduler.per-person-background-runs>2</scheduler.per-person-background-runs>
```

The default is 2 when the setting is missing or isn't a positive whole number.

- **Counted:** Studio analyses, reports and dashboards. Classic reports (`.prpt`), transformations and jobs are not counted.
- **The person** is the user the run runs as, which is the schedule's owner. Administrators are counted like everyone else.
- **Per server.** The count covers only the runs on one server. When several servers share one schedule store, each server counts only the runs it runs itself, so one person can have up to the limit going on each server.

## A run over the limit

- It doesn't wait on a scheduler thread. It is scheduled again as a one-time run 30 seconds later. If the person still has no free place, the wait doubles each time: 1, 2 and 4 minutes, then at most 5 minutes.
- It keeps its parameters, where its output goes and its e-mail.
- On the Schedules page, it shows "Waiting: you already have 2 runs going" under **Next run**. Other people see the owner's name instead of "you". The server log has the same line.
- A run from a recurring schedule is dropped if the schedule has run again in the meantime. The newer run replaces it, so the run doesn't happen twice.
- A run that waits doesn't change the schedule's "Last run failed" note.
