# Upgrading to Helix 1.1: database drivers

Helix 1.1 no longer puts drivers for customer databases in the server's web application (`WEB-INF/lib`). Each database
is reached through a connector plugin, installed with the Plugin Manager (epic CWBA-616). This page lists what changes
for each driver, and what to do before or after the upgrade.

The drivers the platform needs for its own databases (the repository, Quartz, Hibernate and audit) stay in
`tomcat/lib`: HSQLDB and PostgreSQL.

## Databases that need a connector plugin

These drivers were in `WEB-INF/lib` until Helix 1.0. In 1.1 each comes with its connector plugin instead. Install the
connector with the Plugin Manager: Administration > Plugins, or `helix-plugins --server pentaho-solutions/system
install connector-snowflake-<version>.hpk`. The connector brings its own driver, so there is nothing else to download.

| Database | Driver until 1.0 | Connector to install | Removed in |
|---|---|---|---|
| Snowflake | `snowflake-jdbc-4.4.2.jar` | `connector-snowflake` (connector `snowflake`) | 1.1 (CWBA-631) |

Kept in `WEB-INF/lib` for now: SQLite (`sqlite-jdbc`), until the SQLite connector is released (CWBA-1005).

## Drivers you install yourself

These drivers were in `WEB-INF/lib` until Helix 1.0. Helix doesn't ship them any more, because their licences don't
allow it to: Helix ships a driver only under a permissive licence. Install each driver from its vendor, through the
customer-installed driver process (CWBA-772): Administration > Plugins > **Connector drivers**, or
`helix-plugins --server pentaho-solutions/system driver add <connector> <file.jar>`.

| Database | Driver | Licence | Removed in | What to do |
|---|---|---|---|---|
| Firebird | Jaybird (`jaybird-*.jar`) | LGPL | 1.1 (CWBA-631) | Download Jaybird from https://firebirdsql.org/en/jdbc-driver/ and install it for the Firebird connector, once that connector is available (CWBA-657). Until then, Firebird connections can't connect |
| IBM i (AS/400) | IBM Toolbox for Java (`jt400-*.jar`) | IBM Public License 1.0 | 1.1 (CWBA-631) | Download it from IBM (https://github.com/IBM/JTOpen) and install it for an IBM i connector. There is no IBM i connector yet, so IBM i connections can't connect after the upgrade |
| MonetDB | MonetDB JDBC (`monetdb-jdbc-*.jar`; Helix 1.0 shipped 2.8, from 2013) | MonetDB Public License 1.1 (2.8); MPL-2.0 from the Jul2015 release | 1.1 (CWBA-631) | Download it from MonetDB (https://www.monetdb.org/downloads/Java/) and install it for a MonetDB connector. There is no MonetDB connector yet, so MonetDB connections can't connect after the upgrade |

Saved connections of these types are kept with all their settings. Until their driver is installed, opening one
gives "The connection [ <name> ] needs the JDBC driver <class>, which isn't installed on this server", not a stack
trace. Linking them to their connector when it is
installed is CWBA-999.
