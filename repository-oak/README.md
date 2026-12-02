# Repository on Jackrabbit Oak — differences from Jackrabbit 2

Select it with `backend=oak` in `pentaho-solutions/system/repository.spring.properties` (CWBA-115). What behaves
differently from the Jackrabbit 2 backend, for upgrade notes and support:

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

## Backups of the segment store (CWBA-178)

With `oak.store=segment` the whole repository is the `jackrabbit/oak` directory. Oak appends to its tar files while the
server runs (and compacts them, from CWBA-123 on), so a file copy taken while the server runs is not a consistent
backup. Either stop the server and copy the directory, or take an online backup with Oak's `FileStoreBackup`
(`oak-run backup <store> <backup-dir>`, the oak-run version matching Oak 2.6). The document store is backed up with the
database, as Jackrabbit 2's tables were.

