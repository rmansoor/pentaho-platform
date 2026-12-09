# The Pentaho repository on Jackrabbit Oak: administrator guide

From this release, Pentaho Server keeps its repository (files, folders, permissions, versions, users and roles) in
Apache Jackrabbit Oak by default, instead of Apache Jackrabbit 2 (CWBA-181). This guide covers new installs, upgrading
a server that holds Jackrabbit 2 content, going back to Jackrabbit 2, and the settings.

All settings below are in `pentaho-solutions/system/repository.spring.properties`.

## Which engine and store a server uses

| Setting | Meaning |
| --- | --- |
| `backend=oak` | Oak (shipped). |
| `backend=jackrabbit2` | Jackrabbit 2, configured in `pentaho-solutions/system/jackrabbit/repository.xml`. |
| no `backend` line | Jackrabbit 2. A `repository.spring.properties` from before Oak has no such line, so a server upgraded with its own settings stays on Jackrabbit 2 until you change it. |
| `oak.store=segment` | Oak's file store in `pentaho-solutions/system/jackrabbit/oak`: one server, no database (shipped; the bundled server's choice). |
| `oak.store=document` | Oak's tables (`oak_*`) in the `jdbc/jackrabbit` database: H2, PostgreSQL, MySQL, Oracle, SQL Server or DB2, **not HSQLDB**. Use it for an external database, and for several servers sharing one repository (each with its own `oak.clusterId`). |

## New installs

Nothing to do: the server starts on Oak's file store. To keep the repository in an external database instead, point
`jdbc/jackrabbit` in `tomcat/webapps/pentaho/META-INF/context.xml` at it and set `oak.store=document` before the first
start. For MySQL, add `useLocalSessionState=true&useLocalTransactionState=true&readOnlyPropagatesToServer=false` to the
JDBC URL (CWBA-185) and create the database with `utf8mb4` / `utf8mb4_bin`.

## Upgrading a server that holds Jackrabbit 2 content

Oak never starts empty over Jackrabbit 2 content. If `backend=oak` is set while the Oak store is empty and Jackrabbit 2
data exists (workspaces in `jackrabbit/repository`, or Jackrabbit 2's tables in the `jdbc/jackrabbit` database), the
server stops at startup and says what to do. You then either move the content, or stay on Jackrabbit 2 for now.

To move it:

1. Stop the server.
2. Back up `pentaho-solutions/system/jackrabbit` and the Jackrabbit 2 database (on the bundled server:
   `tomcat/bin/data/hsqldb`).
3. In the server folder, check, then migrate:

   ```
   ./migrate-repository.sh --check      # pre-flight only, nothing written
   ./migrate-repository.sh              # shows what it will do, asks, copies, verifies
   ```

   (`migrate-repository.bat` on Windows.) The script reads everything from the server folder: the source
   (`jackrabbit/repository.xml`, `jdbc/jackrabbit`), the target (`oak.store`), and the passwords (from `context.xml`,
   or it asks; never on the command line). It refuses to run while the server is up. It ends with a verification of
   every node, user and version, and prints the settings to use.
4. Set `backend=oak` and the `oak.store` it printed, and start the server.

Details and options: `repository-oak-migration/README.md`.

To stay on Jackrabbit 2 for now: set `backend=jackrabbit2` and start the server. Nothing else changes.

## Going back to Jackrabbit 2

The migration only reads Jackrabbit 2: its directory and tables are left as they were. To go back:

1. Stop the server.
2. Set `backend=jackrabbit2` (and point `jdbc/jackrabbit` back at the Jackrabbit 2 database, if it was moved).
3. Start the server.

The server comes up with the content as it was when it was migrated. **Anything created, changed or deleted on Oak
since is not carried back**: export what must be kept first (import-export or the console's download) and import it
after. Keep the Jackrabbit 2 data until you are sure; then the directory and its tables can go.

## Operations

- **Backups.** File store: the whole repository is `jackrabbit/oak`; copy it with the server stopped, or use Oak's
  online backup. Document store: back up the database as usual (the `oak_*` tables).
- **Garbage collection** runs daily on a single server (`oak.gc.intervalHours`, `oak.gc.maxRevisionAgeHours`): old
  revisions and removed binaries on the document store, compaction on the file store. On a cluster, set it on one node.
- **Cache** (document store): `oak.cacheSizeMb`, default 256. Raise it to 1024 only for folders of several thousand
  files; whole-tree walks of large repositories get slower with a bigger cache (CWBA-280).
- **Logs** go to `tomcat/logs/pentaho.log` as before.

## What to expect

Measured on PostgreSQL with 500,000 and 2,000,000 objects (CWBA-125):

- Oak serves 2,000,000 objects in a 12 GB heap with its heap flat; Jackrabbit 2 runs out of memory.
- Opening a folder, browsing and saving stay well under a second at 500,000 objects.
- Walking the whole tree (the classic console's full tree view) is 20–45% slower than on Jackrabbit 2 at 500,000
  objects, and folders of thousands of files are slower to save into.
