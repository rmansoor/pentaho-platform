# Repository on Jackrabbit Oak — differences from Jackrabbit 2

Oak is the repository engine (`backend=oak` in `pentaho-solutions/system/repository.spring.properties`, CWBA-181).
Jackrabbit 2 was retired from the server (CWBA-182); the migration tool still reads it. For administrators:
`docs/admin-guide.md` (settings, upgrading and migrating, going back, operations) and `docs/release-notes.md`. What behaves differently from the Jackrabbit 2
backend, for upgrade notes and support:

## Transactions: save as you go, plus cleanup (CWBA-124)

Jackrabbit 2 ran each repository operation in one XA transaction: nothing was visible to other sessions until it
committed, and a failure rolled everything back. Oak has no XA, so on Oak:

- **Isolation:** each save inside an operation commits at once. Other sessions can see an operation's completed steps
  before the operation ends (for example a new file before its ACL is final, which is why new files and folders start
  with an owner-only ACL until they are complete).
- **Failures:** a failed operation is undone by cleanup steps registered for each committed step (`JcrRollback`), run
  newest first in the same process. This is best effort: a failing cleanup step is logged and the others still run.
- **Crashes:** if the server stops in the middle of an operation, its committed steps stay; nothing undoes them on the
  next start.
- **Nesting:** `REQUIRED` joins the current operation; `REQUIRES_NEW` and `NOT_SUPPORTED` suspend it (own session, own
  cleanup log), as on Jackrabbit 2.

## Version names after a restore (CWBA-124)

Jackrabbit 2 uses simple versioning: the history is one line, and a restore checks the old content in as the next
version (`1.0`, `1.1`, then `1.2` for a restore of `1.0`). Oak only has full versioning (`mix:versionable`), where a
restore makes the restored version the base, so the next check-in starts a branch from it (`1.0.0`). The versions
are listed by creation date when the history has branched (`JcrRepositoryFileUtils.getVersionSummaries`), so clients
(the console, PDI's version history) see the same order as on Jackrabbit 2; only the names differ. Checked with PDI
on both engines: a restore of `1.0` loads `1.0`'s content and runs it (CWBA-180).

## Backups of the segment store (CWBA-178)

With `oak.store=segment` the whole repository is the `jackrabbit/oak` directory. Oak appends to its tar files while the
server runs (and compacts them, from CWBA-123 on), so a file copy taken while the server runs is not a consistent
backup. Either stop the server and copy the directory, or take an online backup with Oak's `FileStoreBackup`
(`oak-run backup <store> <backup-dir>`, the oak-run version matching Oak 2.6). The document store is backed up with the
database, as Jackrabbit 2's tables were.

## Stores and garbage collection (CWBA-178, CWBA-123)

- `oak.store=segment` (shipped, CWBA-181): Oak's file store in `jackrabbit/oak`, one server, no database.
  `oak.store=document` (when the setting is absent): the `jdbc/jackrabbit` database (H2, PostgreSQL, MySQL, Oracle,
  SQL Server, DB2; not HSQLDB).
- Neither store reclaims space by itself. The backend collects garbage every `oak.gc.intervalHours`, the first run 60-90
  minutes after start, keeping `oak.gc.maxRevisionAgeHours` of history (default 24):
  - document store: revision GC (old revisions, deleted documents), journal GC, blob GC (binaries no longer used);
  - segment store: compaction and cleanup, of the tail daily and of everything every seventh run. Oak keeps two
    generations, so removed content is reclaimed from the second run on, and reclaimed tar files are deleted shortly
    after (at the latest when the server stops).
- Unset, the interval is 24 hours on a single server and off on a cluster node (`oak.clusterId` set): Oak's revision and
  blob GC are meant to run on one node of a shared document store, so set `oak.gc.intervalHours` on that one node. 0
  turns it off.
- Stopping the server cancels a running collection before the store closes.
- `OakRepositoryBackend#collectGarbage()` runs it on demand.

## Queries and indexes (CWBA-123)

Oak indexes only what is declared. Pentaho's own queries are all served by indexes: the trash lookup by
`pentahoTrashOrigParentFolderPath`, users and groups by Oak's built-in indexes. The repository ITs run with
traversing queries failing (`-Doak.failTraversal=true`) to keep it that way. There is no full-text (Lucene) index:
Pentaho does not use full-text search, and Oak's Lucene module would clash with Jackrabbit 2's Lucene 3.6 in one WAR.


## The trash folder type (CWBA-125)

On Oak, each user's `.trash` folder is a `pho_nt:pentahoTrashFolder`: a subtype of the internal folder without ordered children (Oak does not inherit orderability; Jackrabbit 2 would).
Oak stores an orderable folder's child order as one list of every child's name on the folder, and rewrites it with
each child added. With `pho_nt:pentahoInternalFolder` (ordered, as on Jackrabbit 2), every deletion into a large trash
rewrote the whole list: at 25,000 deleted files, 7 MB per deletion. Deleted files are sorted when listed, so the
stored order was never used.

The Oak backend registers the type at start (not in the Spring list of node types, so Jackrabbit 2 stays as it is). A
trash made as an internal folder, by an earlier preview or by the migration tool, is converted by the user's next
deletion. Other internal folders keep their order: file content stored as data nodes can depend on it.
