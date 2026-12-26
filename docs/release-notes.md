# Helix server release notes

## Helix 1.1

### Database drivers

- **MonetDB's driver is no longer shipped (CWBA-631).** Helix 1.0 had `monetdb-jdbc-2.8.jar` in `WEB-INF/lib`; 1.1
  doesn't. MonetDB's driver is now customer-installed, like the MySQL, MariaDB, Firebird and IBM i drivers. Saved
  MonetDB connections are kept with all their settings. There is no MonetDB connector yet, so they can't connect after
  the upgrade. Opening one says "The connection [ <name> ] needs the JDBC driver nl.cwi.monetdb.jdbc.MonetDriver,
  which isn't installed on this server" instead of a stack trace.

The full list of drivers that changed in 1.1, and what to do for each, is in
[Upgrading to Helix 1.1: database drivers](helix-1.1-upgrade.md).
