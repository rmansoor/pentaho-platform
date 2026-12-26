# Helix repository migration tool (Jackrabbit 2 → Oak)

`helix-repository-migration-<version>.zip` moves a Pentaho/Helix repository from Jackrabbit 2 to Oak, the only
repository engine since this release. It is a separate download, not part of the server zip: only servers upgraded
from a release that ran on Jackrabbit 2 need it. Use the zip with the same version as the server.

## Install

Unzip it into the server folder, the one that holds `start-pentaho.sh` and `set-pentaho-env.sh`:

```
cd /path/to/pentaho-server
unzip /path/to/helix-repository-migration-<version>.zip
```

This adds `migrate-repository.sh`, `migrate-repository.bat` and the `migrate-repository/` folder (this README,
`log4j2.xml` and `lib/`). Nothing of the server is replaced. The tool runs on the server's own libraries
(`tomcat/webapps/pentaho/WEB-INF/lib`) and JDBC drivers (`tomcat/lib`); `lib/` holds only what the server lacks
(the Jackrabbit 2 reader and Oak's upgrade classes).

## Run

With the server **stopped**, after a **backup** of `pentaho-solutions/system/jackrabbit` and the Jackrabbit 2
database (bundled server: `tomcat/bin/data/hsqldb`):

```
./migrate-repository.sh --check   # pre-flight only, nothing written
./migrate-repository.sh           # shows what it will do, asks, migrates, verifies, prints the next steps
```

(`migrate-repository.bat` on Windows; `--yes` skips the question.) It reads the source and the target from the
server folder, refuses to run while the server answers on its ports, and prints the settings to change before
starting the server on Oak. Heap: `PENTAHO_MIGRATION_XMX` (default `4g`). Logging: `migrate-repository/log4j2.xml`.

When the migration is done and the rollback window is over, the tool can be removed: delete `migrate-repository.sh`,
`migrate-repository.bat` and `migrate-repository/`.

More: "Repository on Jackrabbit Oak: administrator guide" (upgrading from Jackrabbit 2) and "Migrating a repository
from Jackrabbit 2 to Oak: tool reference".
