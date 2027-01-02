# The Pentaho repository on Jackrabbit Oak: administrator guide

From this release, Pentaho Server keeps its repository (files, folders, permissions, versions, users and roles) in
Apache Jackrabbit Oak by default, instead of Apache Jackrabbit 2 (CWBA-181). This guide covers new installs, upgrading
a server that holds Jackrabbit 2 content, going back to Jackrabbit 2, and the settings.

All settings below are in `pentaho-solutions/system/repository.spring.properties`.

## Which engine and store a server uses

| Setting | Meaning |
| --- | --- |
| `backend=oak` | Oak (shipped, and the only engine). |
| no `backend` line | Oak. A `repository.spring.properties` from before Oak has no such line; a server upgraded with its own settings starts on Oak, and stops if its content is still in Jackrabbit 2 (see below). |
| `backend=jackrabbit2` | Refused: the server stops at startup and says how to move the content. Jackrabbit 2 was retired in this release (CWBA-182). |
| `oak.store=segment` | Oak's file store in `pentaho-solutions/system/jackrabbit/oak`: one server, no database (shipped; the bundled server's choice). |
| `oak.store=document` | Oak's tables (`oak_*`) in the `jdbc/jackrabbit` database: H2, PostgreSQL, MySQL, Oracle, SQL Server or DB2, **not HSQLDB**. Use it for an external database, and for several servers sharing one repository (each with its own `oak.clusterId`). |

## New installs

Nothing to do: the server starts on Oak's file store. To keep the repository in an external database instead, point
`jdbc/jackrabbit` in `tomcat/webapps/pentaho/META-INF/context.xml` at it and set `oak.store=document` before the first
start. For MySQL, add `useLocalSessionState=true&useLocalTransactionState=true&readOnlyPropagatesToServer=false` to the
JDBC URL (CWBA-185) and create the database with `utf8mb4` / `utf8mb4_bin`.

For PostgreSQL, create the database with collation `C` (byte order), as `data/postgresql/create_jcr_postgresql.sql`
does:

```sql
CREATE DATABASE jackrabbit WITH OWNER = jcr_user ENCODING = 'UTF8' LC_COLLATE = 'C' LC_CTYPE = 'C' TEMPLATE = template0;
```

Oak finds a folder's contents by comparing its IDs as text, which only works in byte order. A database that sorts by
language (`en_US.UTF-8` and similar, the default on most Linux servers and managed cloud databases) loses permission
entries and version histories: users other than the administrator are refused their own files, and the next start
fails with `OakMerge0004 ... already existed`. The server checks this at start and refuses such a database with a
message saying how to create it; the migration tool checks its target the same way before copying anything. To see a
database's collation: `SELECT datcollate FROM pg_database WHERE datname = 'jackrabbit';`. A repository already written
under a language collation can't be trusted: start from a new database, and move content in again from a backup with
the migration tool if needed.

Keep `rollbackOnReturn="true"` on `jdbc/jackrabbit` in `context.xml` (shipped since CWBA-1398). The server ends Oak's
transactions itself too, so a pool set up without it still works, but other pools (another `factory`, a pool in front
of the database) should also roll back on return.

## Upgrading a server that holds Jackrabbit 2 content

Oak never starts empty over Jackrabbit 2 content. If `backend=oak` is set while the Oak store is empty and Jackrabbit 2
data exists (workspaces in `jackrabbit/repository`, or Jackrabbit 2's tables in the `jdbc/jackrabbit` database), the
server stops at startup and says what to do: move the content, or keep running the previous release, which still
has Jackrabbit 2.

To move it:

1. Stop the server.
2. Back up `pentaho-solutions/system/jackrabbit` and the Jackrabbit 2 database (on the bundled server:
   `tomcat/bin/data/hsqldb`).
3. Get the migration tool. It is **not in the server zip**: it is its own download,
   `helix-repository-migration-<version>.zip`, published next to the server zip (the `helix-rebrand-latest`
   pre-release for development builds; the release page for releases). Take the one with the server's version, and
   unzip it into the server folder (the one with `start-pentaho.sh`):

   ```
   cd /path/to/pentaho-server
   unzip /path/to/helix-repository-migration-<version>.zip
   ```

   It adds `migrate-repository.sh`, `migrate-repository.bat` and `migrate-repository/` (with its README); nothing of
   the server is replaced. Servers that never ran Jackrabbit 2 do not need it. (Since CWBA-661: Apache's
   `oak-upgrade` jar, which the tool used, carries old copies of many libraries; the download ships only Oak's
   upgrade classes and runs on the server's own libraries.)
4. In the server folder, check, then migrate:

   ```
   ./migrate-repository.sh --check      # pre-flight only, nothing written
   ./migrate-repository.sh              # shows what it will do, asks, copies, verifies
   ```

   (`migrate-repository.bat` on Windows.) The script reads everything from the server folder: the source
   (`jackrabbit/repository.xml`, `jdbc/jackrabbit`), the target (`oak.store`), and the passwords (from `context.xml`,
   or it asks; never on the command line). It refuses to run while the server is up. It ends with a verification of
   every node, user and version, and prints the settings to use.
5. Set `backend=oak` and the `oak.store` it printed, and start the server.
6. Once the rollback window is over, the tool can be removed: `migrate-repository.sh`, `migrate-repository.bat` and
   `migrate-repository/`.

Details and options: `repository-oak-migration/README.md`.

## Going back to Jackrabbit 2

This release runs Oak only (CWBA-182). The migration only reads Jackrabbit 2: its directory and tables are left as
they were, so the previous release can still open them. To go back:

1. Stop the server.
2. Start the previous release's server with `backend=jackrabbit2`, on the same `pentaho-solutions/system/jackrabbit`
   directory and Jackrabbit 2 database (point its `jdbc/jackrabbit` back at that database, if it was moved).

The server comes up with the content as it was when it was migrated. **Anything created, changed or deleted on Oak
since is not carried back**: export what must be kept first (import-export or the console's download) and import it
after. Keep the Jackrabbit 2 data until you are sure; then the directory and its tables can go.

## Operations

- **Backups.** File store: the whole repository is `jackrabbit/oak`; copy it with the server stopped, or use Oak's
  online backup. Document store: back up the database as usual (the `oak_*` tables).
- **Garbage collection** runs daily on a single server (`oak.gc.intervalHours`, `oak.gc.maxRevisionAgeHours`): old
  revisions and removed binaries on the document store, compaction on the file store. On a cluster, set it on one node.
- **Session cache** (both stores): `cache-size` (100) and `cache-ttl` (300 seconds) in `repository.spring.properties`.
  Helix keeps that many repository sessions for reuse, one for each user and server thread, for that long after their
  last use. Raise `cache-size` towards the number of busy Tomcat threads if many people work at once. 0 keeps none.
- **Cache** (document store): `oak.cacheSizeMb`, default 256. Raise it to 1024 only for folders of several thousand
  files; whole-tree walks of large repositories get slower with a bigger cache (CWBA-280).
- **Logs** go to `tomcat/logs/pentaho.log` as before.
- **Several servers on one repository** (document store, one `oak.clusterId` each): what is supported and the
  known limits are in [cluster.md](cluster.md) (CWBA-128).

## Sizing

- **Heap.** `start-pentaho.sh` (and `.bat`) start the server with a 6 GB heap (`JAVA_XMX`), which is enough for Oak at the sizes
  measured (CWBA-125, PostgreSQL): about 0.8 GB used after garbage collection at 500,000 objects; under 1.2 GB while
  loading 2,000,000 objects, and 2–3 GB while walking the whole 2,000,000-object tree (the classic console's full
  tree view holds the result in memory). Jackrabbit 2 filled a 12 GB heap at 500,000 objects; a server that was given
  a larger heap for Jackrabbit 2 can keep it, but does not need it for Oak.
- **Disk, file store.** A new install with the samples has a file store of about 55 MB. Compaction writes the live
  content to a new generation before it removes the old one, so keep free space at least as large as
  `jackrabbit/oak` itself.
- **Disk, document store.** Space is in the `oak_*` tables of the `jdbc/jackrabbit` database. Old revisions stay until
  revision garbage collection removes them (`oak.gc.maxRevisionAgeHours`, default 24), so a database that takes many
  changes in a day grows in between.
- **Document store cache.** See `oak.cacheSizeMb` above: the default suits most repositories.

## Versions

With `versioningEnabled=false` in `repository.spring.properties` (shipped), the repository keeps only the latest
version of each file, on Oak as on Jackrabbit 2. With versioning on, Oak keeps every version with its content, PDI
transformations, jobs and shared objects included (CWBA-124). One visible difference: restoring an earlier version
on Oak adds a version named after the one restored (`1.0.0` after restoring `1.0`), where Jackrabbit 2 continues
the sequence (`1.2`). The history is listed in the order the versions were made on both engines.

## What to expect

Measured on PostgreSQL with 500,000 and 2,000,000 objects (CWBA-125):

- Oak serves 2,000,000 objects in a 12 GB heap with its heap flat; Jackrabbit 2 runs out of memory.
- Opening a folder, browsing and saving stay well under a second at 500,000 objects.
- Walking the whole tree (the classic console's full tree view) is 20–45% slower than on Jackrabbit 2 at 500,000
  objects, and folders of thousands of files are slower to save into.
