# Jackrabbit 2 → Oak repository migration (CWBA-126)

Moves a Pentaho repository from Jackrabbit 2 to the Oak backend (`backend=oak`, CWBA-124). Offline: run it with the
server **stopped**, on a **backup** of the repository (its database and `pentaho-solutions/system/jackrabbit`).

## Steps the tool runs

1. **Pre-flight** (read only): same-name siblings (Oak has none: an error), ACL entries for principals not stored in
   the repository (LDAP/JDBC users and roles look the same: a warning), string values over 1 MB, users in Jackrabbit's
   security workspace (not copied; Pentaho keeps its users in the default workspace).
2. **Copy** with `oak-upgrade` into the target: a database (tables prefixed `oak_`) or a directory (Oak's file
   store). The target must be empty.
3. **Repairs**: user folders `oak-upgrade` leaves untyped; files versioned through `pho_mix:pentahoVersionable`
   (Jackrabbit 2 simple versioning) are linked to their copied history and the mixin moved to `mix:versionable`, so
   Oak can keep versioning them.
4. **Verification**: every node and property (binaries by length), users and groups (password hash, disabled), and
   the version count of every versioned file, source against copy.

ACLs are copied as they are: the Oak backend reads Jackrabbit 2's `rep:policy` form, and magic ACEs are computed per
session.

## Run from a Pentaho server folder (CWBA-282)

The server zip ships the tool (`migrate-repository/lib`) and a script that reads everything from that folder:

```
./migrate-repository.sh --check   # pre-flight only, nothing written
./migrate-repository.sh           # shows what it will do, asks, migrates, verifies, prints the next steps
```

(`migrate-repository.bat` on Windows; `--yes` skips the question.) What it reads:

- the source: `pentaho-solutions/system/jackrabbit/repository.xml` and its repository home, and the database behind
  `jdbc/jackrabbit` in `tomcat/webapps/pentaho/META-INF/context.xml`. The bundled HSQLDB server only runs inside
  Tomcat, so its files (`web.xml`'s `hsqldb-databases`, under `tomcat/bin`) are opened directly;
- the target, from `oak.store` in `repository.spring.properties`: `segment` → `pentaho-solutions/system/jackrabbit/oak`;
  `document` → Oak's `oak_` tables in the same `jdbc/jackrabbit` database (not HSQLDB: set `oak.store=segment` or
  move `jdbc/jackrabbit` to a supported database first);
- passwords: from `context.xml` (`ENC:` values decrypted as the server does), else asked for; never on the command line.

It refuses to run while anything answers on the server's ports (`tomcat/conf/server.xml`). Any option below can be
added to override what it reads. Heap: `PENTAHO_MIGRATION_XMX` (default `4g`).

## Run the tool directly

```
java -cp <repository-oak-migration and its dependencies> \
  org.pentaho.platform.repository2.unified.jcr.backend.oak.migration.JackrabbitToOakMigration \
  --source-config pentaho-solutions/system/jackrabbit/repository.xml \
  --source-home   pentaho-solutions/system/jackrabbit/repository \
  --source-driver org.postgresql.Driver --source-url jdbc:postgresql://host/jackrabbit \
  --source-user jcr_user --source-password ... \
  --target-url jdbc:postgresql://host/jackrabbit_oak --target-user ... --target-password ... \
  [--table-prefix oak_] [--admin-id pentahoRepoAdmin] [--check]
```

Or into Oak's file store (one server, no database: `oak.store=segment`), instead of `--target-url`:

```
  --target-segment pentaho-solutions/system/jackrabbit/oak
```

`--source-driver`/`--source-url` are the database behind `jdbc/jackrabbit` (the configuration reaches it through
JNDI, which the tool does not have). `--check` runs the pre-flight only. Exit code 0: done and verified; 1: errors in
the report (nothing is copied when the pre-flight finds errors).

The target database must be one Oak supports: H2, PostgreSQL, MySQL, Oracle, SQL Server or DB2 (not HSQLDB).

## If a run fails

The source is only read; nothing to undo there. The target may be partly filled: the tool refuses a target that is
not empty, so clean it before running again (drop the `oak_` tables, or use another `--table-prefix`; for a file
store, empty the directory). Run with the server stopped: the tool refuses a repository whose lock is held.

## Then

Set `backend=oak` in `pentaho-solutions/system/repository.spring.properties`, and either point `jdbc/jackrabbit`
(`META-INF/context.xml`) at the target database, or set `oak.store=segment` for the file store (its default directory
is `pentaho-solutions/system/jackrabbit/oak`). Then start the server.
