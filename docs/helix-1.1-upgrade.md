# Upgrading to Helix 1.1

This page lists what changes when a server moves from Helix 1.0 to 1.1, and what to do before or after the upgrade:
the database drivers, the samples (see [Samples are now packages](#samples-are-now-packages)), and the brand (see
[The brand is kept](#the-brand-is-kept)).

## Database drivers

Helix 1.1 no longer puts drivers for customer databases in the server's web application (`WEB-INF/lib`). Each database
is reached through a connector plugin, installed with the Plugin Manager (epic CWBA-616). This page lists what changes
for each driver, and what to do before or after the upgrade.

The drivers the platform needs for its own databases (the repository, Quartz, Hibernate and audit) stay in
`tomcat/lib`: HSQLDB and PostgreSQL.

### Databases that need a connector plugin

These drivers were in `WEB-INF/lib` until Helix 1.0. In 1.1 each comes with its connector plugin instead. Install the
connector with the Plugin Manager: Administration > Plugins, or `helix-plugins --server pentaho-solutions/system
install connector-snowflake-<version>.hpk`. The connector brings its own driver, so there is nothing else to download.

| Database | Driver until 1.0 | Connector to install | Removed in |
|---|---|---|---|
| Snowflake | `snowflake-jdbc-4.4.2.jar` | `connector-snowflake` (connector `snowflake`) | 1.1 (CWBA-631) |

Kept in `WEB-INF/lib` for now: SQLite (`sqlite-jdbc`), until the SQLite connector is released (CWBA-1005).

### Drivers you install yourself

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

### Existing connections get their connector (CWBA-999)

At every start, the server moves each saved connection of a built-in type (made before connectors) to the connector
that replaced its driver, **if that connector is installed**. No connector is pre-installed: install the ones your
connections need, before or after the upgrade. A connection whose connector you install later moves at the next start.

| Connection type | Connector to install |
|---|---|
| PostgreSQL (`POSTGRESQL`) | **install the postgresql connector**. Customer PostgreSQL connections no longer use the platform's own PostgreSQL driver in `tomcat/lib` |
| Greenplum | greenplum |
| Amazon Redshift | redshift |
| SQL Server (`MSSQLNATIVE`, and `MSSQL`, which was jTDS) | sqlserver |
| Azure SQL Database | azuresql |
| MySQL | mysql (its driver you install yourself, see above) |
| MariaDB | mariadb (its driver you install yourself) |
| Snowflake | snowflake |
| Google BigQuery | bigquery-jdbc |
| Databricks | databricks |
| SQLite | sqlite |
| Exasol | exasol (its driver you install yourself) |
| Vertica | vertica (its driver you install yourself) |

The sample data and the platform's own HSQLDB and H2 connections stay as they are. Other types (Oracle, DB2, Athena,
MonetDB, Informix, …) have no connector yet: those connections stay as they are and can't connect.

What moves:
- **Host, port, database and user** stay. **The password** is stored again, encrypted with the server's key; the old
  Kettle-obfuscated form is removed.
- **Extra options** that are settings of the connector move to those settings. Other options stay on the connection,
  unused, and are listed in the report.
- **Security is never weakened.** A security option (TLS or SSL, `sslmode`, `encrypt`, `trustServerCertificate`,
  certificate and key store paths, the sign-in mechanism, Kerberos and the like) that the connector can't take exactly
  leaves the connection as it is, marked **"needs an administrator: &lt;option&gt;"**. So does a password that uses a
  variable. Open the connection, choose its connector and set the option there.
- **Connections to databases without TLS will need an administrator.** The connectors' own security defaults are
  stricter than the old drivers' (for example `sslmode=require` for PostgreSQL, `encrypt=true` for SQL Server), and
  the report lists them for each connection it moved. A database that doesn't offer TLS then refuses the connection
  until an administrator opens it and changes that setting.

**The report**: Data Sources shows "Connections made before connectors" with each connection that still waits, and
why. The file `pentaho-solutions/system/logs/connections-upgrade.txt` lists every connection of a built-in type found at
the last start, with no values. Each change also writes one line to the audit log
(`org.pentaho.helix.audit.connectors`, `action=connection-upgrade`).

A connection that wasn't moved fails with "The connection [ name ] was made before connectors and wasn't moved to one:
&lt;why&gt;" instead of "driver not found".

## Samples are now packages

Helix 1.0 imported the samples of three businesses (Meridian Health, Flowboard SaaS and Retail) at a server's first
start, from `samples.zip`. In 1.1 that import is gone: each business is an optional samples package, and a new server
installs none. See [Samples packages](plugin-manager-guide.md#samples-packages) in the Plugin Manager guide.

Back up the repository before the upgrade, as for any upgrade: the samples are in it, and so is each package's record.

**What an upgraded server does with its 1.0 samples:**
- **Nothing, until you install a package.** At the first start of 1.1 nothing is imported, replaced or removed. The 1.0
  samples stay in their folders, and the server goes on serving their sample databases.
- **When you install a business's package,** each 1.0 sample of that business is checked at the next start:
  - still as shipped by 1.0: **adopted**. From then on an upgrade of the package replaces it and removing the package
    removes it.
  - changed since: **kept** as yours ("kept user version"), never replaced or removed by the package.
  - a pipeline (`.ktr`, `.kjb`): always kept, because the server can't compare a pipeline with the package's. To have
    the package's version, delete the 1.0 pipeline, then use **Restore samples** (CWBA-1343 may change this).
  - a group whose plugin isn't installed (for example analyses, without Analytics Studio): its 1.0 files are left as
    they are, and adopted at the start after you install the plugin.
- **For a business you don't want,** **Administration > Maintenance > 1.0 business samples…** removes its unchanged 1.0
  samples after a preview. It leaves alone what someone changed, what a schedule runs, and everything of a business
  whose package is installed. Removed files go to the trash. When it removes a sample database's connection, the
  database's files are renamed to `*.removed`.

**Other changes:**
- **Sample datasets** come with the packages. The data-access setting `helix.samples.install`
  (`HELIX_SAMPLES_INSTALL`) is retired: it does nothing in 1.1. Datasets that data-access installed under 1.0 are
  adopted when you install their business's package. One you deleted doesn't come back.
- **Sample databases** come with the packages. A package starts its database. Removing the package renames the
  database's files to `*.removed` (nothing is deleted) at the next restart, unless a connection of the package stays
  (a report or model you kept uses it): then the database stays too.
- **A deleted sample stays deleted.** Edits always win: an upgrade or a removal of a package never touches a sample
  someone changed. To bring deleted samples back, use **Restore samples…** in the package's **Samples…** dialog on
  the Plugins page. It applies at the next start.
- **Sample users** are not in the packages. **Sample users…** on Maintenance makes the users of the installed packages,
  with passwords you choose.
- **Logs:** each import, adoption, kept sample, replacement and removal writes a line to the audit log
  `helix.audit.samples`.

## The brand is kept

From 1.1 an administrator can give the server a customer's name, logos and colours (Administration > Branding, epic
CWBA-1477). The brand is data, not part of the build: it lives in one folder, `pentaho-solutions/system/helix-brand/`,
or in the folder named by the environment variable `HELIX_BRAND_DIR` (for a container, a mounted volume). The folder
holds the published pack, the draft and the 10 revisions before the published one.

- **An upgrade in place keeps it.** The server zip has no `helix-brand` folder, so unzipping a newer build over the
  server leaves the brand as it was. CI checks this on every build (`brand-upgrade` job, `.github/ci-brand-upgrade.sh`):
  a pack published on the server is served unchanged after the build is unzipped over it.
- **A new server next to the old one:** copy `pentaho-solutions/system/helix-brand/` to the new server (as you copy
  `helix-sso/sso.properties`), or set `HELIX_BRAND_DIR` to it. The folder names no path of its own, so a copy works
  wherever it is put.
- **Back it up** with the repository: a copy of the folder (or the volume) is a full backup. Restoring it (or pointing
  `HELIX_BRAND_DIR` at the copy) brings back the same brand, revisions and draft. **Export** on the Branding page
  (brand-pack.zip) saves one pack, without the revisions.
- **A pack written by a newer Helix** (a later schema) is never changed or replaced by an older one: the older server
  shows Helix's own look and tells administrators why, and the newer server finds the pack as it left it.
- Without a brand, or when the brand can't be read, the server shows Helix's own look; sign-in always works.
