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

## Run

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
