# Helix server release notes

## Helix 1.1

### Pipeline Designer: designing pipelines needs Design pipelines (CWBA-1522)

- **A new server makes the role Pipeline Designer**, with Use pipelines, Design pipelines, Read Content, Create Content
  and Execute. Studio Pipelines' designer (and saving and running there) needs **Design pipelines**, which goes to
  Administrator and Pipeline Designer only: Report Author and Business Analyst no longer get the designer through Create
  Content.
- **An existing server keeps its role bindings.** Where Design pipelines went to Authenticated, an administrator makes
  Pipeline Designer (or picks roles), gives it Design pipelines, and takes Design pipelines away from Authenticated: see
  [authenticated-role-bindings-upgrade.md](authenticated-role-bindings-upgrade.md#pipeline-designer-and-design-pipelines-cwba-1522).

### License public key (CWBA-1368)

- **The package ships the production license public key** as `pentaho-solutions/system/helix-license/license-public-key.der`
  (SHA-256 `1d29ff2ad69b76631f36055228fa9bd24f78461e523b74a9340692ac5666cbc0`), so a new server accepts licenses signed
  by CrossWalk Data's licensing service without placing a key. It replaces the development key.
- **An upgrade replaces that file.** If you placed a key of your own there (to test with licenses you sign yourself),
  **put it back after upgrading**, or point the server at it with `-Dcrosswalk.license.publicKeyFile=<file>` (or
  `CROSSWALK_LICENSE_PUBLIC_KEY_FILE`), which an upgrade doesn't touch. A server that trusts a key that did not sign its
  license shows the license as not valid (reason code `INVALID_LICENSE`).

### Plugins from the portal: the portal's reason for a 403 (CWBA-1434)

- **When the portal refuses this server's link token for a call (HTTP 403), the page shows the portal's own reason**
  after its usual sentence, for example "The portal says: Your portal account is not linked to an organization yet."
  The 401, 404 and 503 messages are unchanged and still carry no portal text. The Plugin Manager API's answer has the
  reason as `portalText`, only for a 403.

### Connection forms: the connector's own host and port (CWBA-1420)

- **A new Google BigQuery or Google Cloud Spanner connection starts with Google's endpoint** (`bigquery.googleapis.com`,
  `spanner.googleapis.com`, port 443) instead of `localhost`, so **Test connection** no longer fails with "no database
  answers at localhost:443". This holds for every connector that gives a host or port a default. A value you type is kept
  when you change the type, and a saved connection is never changed. Connections already saved with `localhost` keep it:
  open them and type the Google host.

### Test connection: TLS and file-path refusals (CWBA-1407)

- **Test connection says when the database refuses TLS**, instead of "no database answers at …": change **TLS** under
  Advanced settings. Another refusal says "The database refused the connection. Check its TLS setting and the server's
  access rules."
- **A successful test of a SQLite or DuckDB connection names its file** (CWBA-1452), for example `Connected to
  "sales/sales.db".`, instead of `Connected to "".`; with nothing to name it says `Connected.`
- **A SQLite or DuckDB database file outside the connector's folder** now says the file must be inside this server's
  folder for the connector. The message names no server path. Needs the SQLite and DuckDB connectors from their next
  release; with older ones the old message stays.

### One connection list (CWBA-946)

- **New database connection lists every installed connector**, also those that need no database driver (MongoDB,
  Elasticsearch, REST, Files ...). Choosing one opens that connector's own editor. **Connector connections** still lists
  and edits them, and keeps its own **New** button for now.
- **Connectors the license portal offers but that aren't installed** show at the end of the list, not selectable, with a
  link to Administration > Plugins from the portal. Only for administrators who may manage plugins, on a linked server.

### Repository on PostgreSQL (CWBA-1398)

- **The repository database on PostgreSQL must use collation `C`.** With `oak.store=document` on a PostgreSQL database
  that sorts by language (`en_US.UTF-8`, the usual default), users other than the administrator were refused their
  files and the next start failed with `OakMerge0004`. The server now refuses such a database at start, with a message
  saying how to create it, and so does the migration tool for its target. `data/postgresql/create_jcr_postgresql.sql`
  creates it with `C`. **Check before you upgrade, if the repository is on PostgreSQL:**
  `SELECT datcollate FROM pg_database WHERE datname = 'jackrabbit';` must say `C` (or `POSIX`, `C.UTF-8`). Otherwise
  create a new database with collation `C` and restore the repository into it (see the Oak administrator guide). The
  file store (`oak.store=segment`, the default) is not affected.
- **The first start on PostgreSQL failed** with "Cannot change transaction read-only property in the middle of a
  transaction". The server now ends Oak's transactions itself, whatever the connection pool is set to, and the shipped
  `context.xml` sets `rollbackOnReturn="true"` on `jdbc/jackrabbit`.
- `data/mysql/create_jcr_mysql.sql` now creates the database with `utf8mb4` / `utf8mb4_bin`, as the guide already said.

### Plugin permissions

- **Plugins can declare their own permissions (CWBA-1114).** They show on **Administration > Permissions** in a group
  named after the plugin. A plugin installed for the first time gives its permissions to the roles it names. **After
  upgrading, review the Permissions page:** when a plugin that was already installed, or ships with the server, gains
  a permission that guards content people could already use (marked `keepAccess` in its manifest, such as Use reports
  or Design analyses), each role that had Read Content or Execute Schedules gets it, so nobody loses access, and so do
  the roles the plugin names (a stock Report Author has no Read Content, yet keeps Use reports). Each permission given
  this way is recorded as "upgrade-seed". Any other permission, such as an administration permission, goes only to
  the roles the plugin names, also on an upgrade, recorded as "default-roles" (CWBA-1116). A permission may name
  other server permissions whose holders keep access instead of Read Content (`keepAccessFrom`, CWBA-1191): the
  Tray page's **Administer Tray** goes, on an upgrade, to the roles with Administer Security, and to nobody else.
- **Permissions for administrators only (CWBA-1192).** A plugin permission that names no default role goes to no role,
  on a first install and on an upgrade alike: only administrators have it until an administrator gives it to a role. It
  is recorded as "admins-only". Studio Pipelines' **Run code steps on workers** is such a permission.
- **The server enforces plugin permissions (CWBA-1130).** A plugin's guarded file types are left out of Files and
  search for users without the permission, and its guarded addresses answer 403 "permission-required" with the
  permission's name. Schedules whose owner lacks the permission to run their file are paused ("Paused: needs the …
  permission"), audited, and resume by themselves when it is given back. The CWBA-1032 answer for a missing engine
  (404 "engine-not-installed") is unchanged; it now comes from the same filter, PluginAccessFilter, which replaces
  EngineNotInstalledFilter in `web.xml`. The filter covers every route into a plugin: `/plugin`, `/content`,
  `/api/repos/<plugin>`, `/webservices/plugins`, `/gwtrpc` and `/upload`, as well as the Analysis query service and the xaction servlets.

### User and role names

- **The full user and role lists need Administer Security (CWBA-952).** `GET /api/userrolelist/users`, `/roles`,
  `/allRoles`, `/permission-users`, `/permission-roles` and `/api/userroledao/users`, `/roles` answer 403 with a short
  reason to anyone who lacks Read Content, Create Content and Administer Security, like the rest of
  `/api/userroledao` already did. So do the SOAP `userrolelistservice` calls (`getAllUsers`, `getAllRoles`,
  `getUserRoleInfo`, `getUsersInRole`, `getRolesForUser` and the per-tenant ones), used by the PDI client's repository
  permissions dialog: a non-administrator there no longer sees the lists. Administrators see no change.
- **Pickers search names instead (CWBA-952).** `GET /api/userrolelist/search?q=<start of a name>&type=user|role`
  answers at most 20 names that start with `q` (any case), for any signed-in user, once `q` has at least 2 characters.
  Roles are those a permission can be given to. The console's Sharing tab and the datasets' Share and Change owner
  dialogs use it. **Upgrading:** scripts that read `/api/userrolelist/users` or the other lists as a non-administrator
  now get 403: use `/api/userrolelist/search`, or run them as an administrator. To offer only whole names, set
  `<principals-search>exact</principals-search>` in `pentaho-solutions/system/pentaho.xml`: a search then finds a name
  only when all of it is typed (administrators still search by its start).
- `login-show-users-list` in `pentaho.xml` only lists users on the sign-in page; it does not affect these calls.

### Single sign-on

- **Every sign-in sends a PKCE challenge (CWBA-953).** Until now only a public client (no secret) did. Now each sign-in
  through an identity provider sends `code_challenge` with `code_challenge_method=S256`, and the code exchange sends
  its verifier, also for a client with a secret or a private key. Keycloak, Microsoft Entra ID, Okta and Google accept
  it; nothing needs changing on upgrade. Afterwards, consider making the provider require it (Keycloak: the client's
  **Proof Key for Code Exchange Code Challenge Method** = `S256`). For a provider that refuses the extra parameters,
  `sso.registration.<id>.pkce=false` leaves them out; the server log notes it at start-up.

### Database drivers

- CWBA-1155: the repository web services (SOAP and GWT `unifiedRepository`, which the PDI client's repository
  connection uses) follow plugin permissions on file types too: files of a type the user may not view are left out
  and refused, and changing one needs its edit permission. Administrators and unguarded types are unaffected.
- **MonetDB's driver is no longer shipped (CWBA-631).** Helix 1.0 had `monetdb-jdbc-2.8.jar` in `WEB-INF/lib`; 1.1
  doesn't. MonetDB's driver is now customer-installed, like the MySQL, MariaDB, Firebird and IBM i drivers. Saved
  MonetDB connections are kept with all their settings. There is no MonetDB connector yet, so they can't connect after
  the upgrade. Opening one says "The connection [ <name> ] needs the JDBC driver nl.cwi.monetdb.jdbc.MonetDriver,
  which isn't installed on this server" instead of a stack trace.

The full list of drivers that changed in 1.1, and what to do for each, is in
[Upgrading to Helix 1.1](helix-1.1-upgrade.md).

### Samples

- **Samples are optional packages (CWBA-1111).** A new server has no samples. Each demo business (Meridian Health,
  Flowboard SaaS, Retail) is a samples package you install with the Plugin Manager; a group whose plugin isn't
  installed waits for it. Edits always win, a deleted sample stays deleted, and **Restore samples…** in a package's
  **Samples…** dialog brings deleted ones back at the next start. An upgraded 1.0 server keeps its samples until you
  install a package or use **1.0 business samples…**. `helix.samples.install` is retired. Details:
  [Samples packages](plugin-manager-guide.md#samples-packages) and
  [Upgrading to Helix 1.1](helix-1.1-upgrade.md#samples-are-now-packages).

### Pipelines

- **The MongoDB Input and MongoDB Output steps are no longer included (CWBA-991).** They came from a plugin under a
  proprietary licence, which Helix can't ship. Read MongoDB data through the MongoDB connector instead (`connector-mongodb`,
  installed with the Plugin Manager): it shows MongoDB collections as tables.
  - Uploading or publishing a transformation that still uses one of these steps is refused with "Could not import:
    this file uses the MongoDB steps MongoDbInput, which Helix no longer includes. Read MongoDB data through the
    MongoDB connector instead."
  - A transformation already stored on the server that uses one of them doesn't run. Its log says "Can't run
    transformation due to plugin missing". Replace it with **Connector input** or **Connector output** on a MongoDB
    connector connection ([Connector connections in transformations and jobs](connector-connections-in-pipelines.md)).

### Server package

- **The Reporting engine is the Reporting plugin's (CWBA-876, CWBA-877).** Its jars are in
  `pentaho-solutions/system/reporting/lib`, not in `WEB-INF/lib`. Reports run, export and schedule as before. A report
  uploaded while the plugin is missing is stored with its file name as title, and gets its own title at the next start
  with the plugin.
- **Open Flash Chart is gone; JFreeChart draws every chart (CWBA-1104).** Open Flash Chart needed a Flash player. A chart,
  action sequence or `chartbeans_config.xml` that still names it is drawn with JFreeChart instead. The warning about it is
  a `WARN` line, so it shows only when the `org.pentaho.platform.plugin.action.chartbeans` logger is at `WARN` or lower
  (the shipped root logger is `ERROR`).
- **No OSGi in the server (CWBA-1202).** `osgi.core`, `osgi.cmpn`, `org.osgi.service.*` and `osgi-resource-locator` are no
  longer in `WEB-INF/lib`. The only OSGi build left is `artemis-jms-client-osgi` in the Kettle JMS plugin, until
  CWBA-736. A build check fails if one comes back.
- **Unused and dead jars removed (CWBA-1152, CWBA-1204).** 24 jars nothing in the server used (for example `annogen`,
  `javacc`, `jcifs`, `mstor`, the old `gdata-*`, `mvel2` 2.0; the Drools plugin brings its own `mvel2` 2.5) and five dead
  Pentaho jars (`pentaho-capability-manager`, `pentaho-versionchecker`, `commons-xul-html`, `commons-xul-swing`,
  `pentaho-concurrent`) are no longer in `WEB-INF/lib`. A custom plugin that relied on one of them must bring it in its
  own `lib` folder.
- **Check an installed server:** `.github/check-deployed-server.py <pentaho-server folder>` runs the same packaging
  checks as the build (engine jars, removed and dead jars, OSGi, proprietary licences, MongoDB, Open Flash Chart) on a
  server folder, read-only.
