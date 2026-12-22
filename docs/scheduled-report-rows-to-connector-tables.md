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

- `REPLACE` runs only on connectors that declare `replace` and `transactions`, which promise to swap the rows in one
  transaction. A failed `REPLACE` leaves the old rows, and the message ends with "Nothing was written".
- The row limit is checked before any row is handed to the connector (the report's query is asked for one row more
  than the limit), so a report over the limit never leaves rows behind, in any mode.
- `APPEND` writes rows as the connector receives them; the connector SPI doesn't promise to undo an append that fails
  halfway. A failed `APPEND` may leave rows. The run's message gives the most there can be: "Up to N rows may have stayed
  in …: the connector doesn't undo a write that stopped halfway."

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
