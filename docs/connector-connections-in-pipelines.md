# Connector connections in transformations and jobs

For administrators and pipeline authors. [Deutsch](connector-connections-in-pipelines.de.md)

Connector connections are the connections an administrator makes under **Data sources** with an installed connector plugin. This page explains how transformations and jobs use them: in the Helix server, in the PDI designer, and on Tray and Carte workers. A transformation never keeps a connection's password or other secret. It keeps only the connection's name.

## Two kinds of connector

- **JDBC connectors** (for example a database driver packaged as a connector plugin) appear in Kettle as a database type named after the connector. Table input, Table output, Execute SQL and the other database steps use them like any database connection.
- **Native connectors** (no JDBC driver, for example an API or a file service) have two steps of their own:
  - **Connector input** reads a table of the connection. You can choose the columns and a row limit.
  - **Connector output** writes the incoming rows to a table: appended, replacing the table's rows, or upserted on key columns, as far as the connector allows. The rows pass on unchanged.

## Where a run gets the connection

| Where the transformation runs | Where the connection comes from | Who must be allowed to use it |
|---|---|---|
| In the Helix server (Studio Pipelines, a schedule run in the server) | The server's saved connection | The user the run runs as; a schedule uses its owner |
| In the PDI designer signed in to the Helix repository | The server, asked as the signed-in user | The signed-in user |
| On a Tray or Carte worker, for a run the Helix server sent | The server, through the run's grant (see below) | The run's owner |
| Anywhere else | Only a JDBC connection: its own host, database and settings in the file | — |

For a native connection, "allowed" means the connection is shared with that user or one of their roles: **Read** for Connector input, **Write** for Connector output. For a JDBC connection, the user needs the usual right to use the connection.

## Set up

1. **On the server:** install the connector plugin with the Plugin Manager. Then make the connection under **Data sources → Connector connections** and share it with the people and roles who need it.
2. **In the PDI designer and on every Tray or Carte worker:**
   1. Unzip `helix-connectors-kettle-<version>-plugin.zip` into Kettle's `plugins` folder.
   2. Install the connector plugin's PDI part next to it, in `plugins/<plugin>/connectors/<id>/`.
   3. The connector must be the same one as on the server. Nothing goes into Kettle's `lib` folder.
3. **Customer-supplied drivers** go into the folder named by `HELIX_CONNECTOR_DRIVERS` (a system property or environment variable). By default that is `connector-drivers` next to the plugins folder, with one folder per connector id.
4. **Running steps in the server:** Studio Pipelines' default execution policy lets everyone run Connector input and Connector output on the server, the same as Table input and Table output. An administrator can change that on the execution policy page.

In a saved transformation, a Connector step names its connection in `<connector_connection>`, not in `<connection>`, the tag Kettle uses for database connections. Steps saved before this change used `<connection>`. They still load, and saving them again writes the new tag.

## "Usable by workers"

Every connector connection, JDBC or native, has a **Usable by workers** switch. It is on by default.

- **On:** Tray and Carte workers and the PDI designer may use the connection, for people who are allowed to use it.
- **Off:** the connection works only inside the server. On a worker or in the designer, the step stops with *the connection … is kept on the server*.

Turning the switch off or on doesn't ask for the connection's secrets again.

Pipelines that run on workers can change data with a connection. For real read-only access, give the connection a read-only account at the source.

## Runs on workers: run grants

When the server hands a run to a worker, it gives the run one or two **run grants**. A grant lets the worker ask the server for the connections that run uses, as the run's owner:

- `HELIX_RUN_GRANT` covers connector connections (JDBC and native). A run gets it only when its pipelines use one.
- `HELIX_RUN_GRANT_VFS` covers VFS connections (`vfsc://`). A run gets it only when its pipelines use one.

Each grant:

- covers only the connections the run's pipelines name. When a pipeline names a connection through a variable, the server decides when the run asks for it;
- can be bound only once. After that, each call is signed with a key the worker made for that run;
- never appears in the run's log, its history, its saved XML or the worker service's job record;
- ends when the run ends, however it ends. **Restarting the Helix server ends every grant,** so runs that are still going lose access to their connections.

The worker needs to reach the server's address (`HELIX_SERVER_URL`, which the run carries). Grants need nothing else on the worker, but the worker must already take runs of the server:

- **Tray** knows the server as a submitter of its own, with its own submit token, and knows the address workers fetch runs from:
  ```properties
  tray.submitters.helix=<token>
  tray.server-runs.servers.helix=https://helix.example.com/pentaho
  ```
  Studio Pipelines' settings use that token. The address must be the server's fully qualified URL, the same one as in `server.properties`.
- **The Carte worker** takes runs of the server only (`TRAY_SERVER_RUNS_ONLY=Y`) and names that same address in `TRAY_PENTAHO_SERVERS`. The address must be https, or on the worker's own machine.
- **An administrator approves the worker in Tray.** Compare the fingerprint the worker writes in its log with the one Tray shows, then approve it.
- **Who may run:** anyone with Execute can run a pipeline on a worker, and the run acts as that person, with the connections shared with them. Steps that run code or commands run on workers only for administrators, or in a schedule an administrator approved. Connector input and Connector output aren't among those steps.

## Kettle's own database types in the server

Inside the Helix server, some of Kettle's built-in database types get their driver from a connector plugin instead of a driver in the web application: PostgreSQL and Greenplum from the `postgresql` connector, SQLite from `sqlite`, MySQL from `mysql`, and so on. Transformations don't change: a connection of type PostgreSQL, saved on the server or defined in the file, keeps its type and settings. The server's log names the types this applies to when it starts:

```
Built-in types served by connectors: SQLITE -> sqlite, POSTGRESQL -> postgresql, GREENPLUM -> greenplum
```

If the connector for a type isn't installed, steps on such a connection fail with *The connection X is of type MYSQL, which the connector mysql replaces on this server; install it (Administration > Plugins)*. Install the connector, or run the transformation somewhere with its own driver.

Known issues (live check of 2026-12-31):

- The **PostgreSQL bulk loader** step fails in the server with a `ClassCastException` (`PGConnection`) when PostgreSQL comes from the connector (CWBA-1446). Use Table output, or run the transformation on a worker.
- After an administrator deletes a connection under **Data sources**, saving a transformation whose connection has the same name fails (500) until the server restarts (CWBA-1447). Give the connection a new name, or restart.

## When something goes wrong

| Message | What it means | What to do |
|---|---|---|
| *There is no connector connection named X that you can use for reading/writing* | The connection doesn't exist, or isn't shared with the user (or the run's owner) for that access | Share the connection for Read or Write, or check the name |
| *the connection … is kept on the server* | The connection's **Usable by workers** switch is off | Turn it on, or run the pipeline in the server |
| *The connector connection X needs a Helix server* | The step runs outside the server, but no grant or signed-in repository was found | Run it from the Helix server, or sign in to the Helix repository in the designer |
| *The connection X is of type T, which the connector Y replaces on this server* | Kettle's built-in type T is served by connector Y in this server, and Y isn't installed | Install the connector Y (Administration > Plugins) |
| *The connector Y of the connection X isn't installed here*, or the database type is missing | The connector plugin's PDI part isn't installed there | Install it next to `helix-connectors-kettle` |
| Runs fail right after a server restart | Their grants ended with the restart | Run them again |
| *Tray doesn't take runs from this server* (in the schedule's record) | Tray has no `tray.server-runs.servers.<name>` for the token Studio Pipelines uses | Give the server a submitter and an address in Tray, and use that submitter's token |
| The run waits in Tray: *takes no runs of the Pentaho Server* | No worker takes server runs, or none is approved | Set `TRAY_SERVER_RUNS_ONLY=Y` on the worker and approve it in Tray |
| Worker log: *the package names a server this worker isn't set up for* | The server's address in Tray differs from the worker's `TRAY_PENTAHO_SERVERS` (for example `localhost` against `127.0.0.1`) | Use the server's fully qualified URL in both |
