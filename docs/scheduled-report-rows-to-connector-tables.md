# Scheduled report rows to a connector table (CWBA-729)

A schedule for a report (`.prpt`) can write the report's data to a table of a connector connection instead of saving a
file. The data is the rows of the report's main query, run with the schedule's parameter values. The report's layout
is not used: totals, groups and subreports are not written.

## How a schedule names the table

The schedule's `outputFile` is

```
connector:<connection>/<table>?mode=APPEND|REPLACE
```

- `<connection>` is the connector connection's name and `<table>` is the table (`schema.table` where the connector has
  schemas). Both are URL-encoded, so a `/` or `?` in them can't be misread.
- `mode` is `APPEND` (the default) or `REPLACE`.

## Who may write, and when it is checked

- The schedule runs as its owner, never as the system. A schedule without an owner fails without writing anything.
- The connection must be shared with the owner for **Write**, and its connector must declare `write`.
- `REPLACE` also needs a connector that declares `replace` and `transactions`, so a failed run never leaves the table
  half replaced.
- The table must already exist. A run doesn't create it.
- These checks run when the schedule is saved (an edit is checked for the schedule's owner, not the editor) and again
  before every run. A share revoked since the last run refuses the next one, with an audit line.
- When an administrator changes a schedule's owner, the new owner is checked the same way.
- Imports leave such schedules out: schedule them again in the console.

## Row limit

One run writes at most **1,000,000** rows. An administrator can change this with the system setting
`scheduler.connector-max-rows`. A report with more rows fails the run with a message saying so. Nothing is truncated.

## When a run fails

The run fails, and its message says why: a check that no longer passes, invalid parameters, a query that fails, a row
the connector refuses, or the row limit.

- On a connector with **transactions**, the whole write is one transaction. A failed run leaves the table as it was,
  and the message ends with "Nothing was written".
- On a connector **without transactions**, only `APPEND` is offered. A failed `APPEND` may leave the rows it wrote
  before the failure. The run's message says how many: "N rows were written to … before it stopped: this connector
  can't undo them."

## Logs

- `org.pentaho.platform.scheduler.connector.audit` logs each run, with its schedule, owner, table and the rows written,
  or the reason it was refused.
- The data-access plugin audits the write itself. Messages never contain a secret, and connector errors are masked as
  they are for reads.

## Parts

- Platform API (`org.pentaho.platform.api.scheduler2`): `IConnectorRowTarget` (implemented by data-access),
  `IReportRowSource` (implemented by the reporting plugin), and `RowSource`.
- Platform extensions:
  - `ConnectorOutputStreamProvider`, stored in the job;
  - `ConnectorRunActionInvoker`, which runs the query and writes instead of rendering the report;
  - the checks when a schedule is saved, in `ScheduleOutputFolderFilter`, and when its owner changes, in
    `ScheduleOwnerResource`.
- Without the data-access target or the reporting plugin's row source, such schedules can't be saved, and existing
  ones fail without writing anything.
