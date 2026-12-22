# The Datasets database

For administrators.

Data from files uploaded to datasets (CSV files and the files appended to them) is loaded into tables of a database of
its own, **Datasets**, not into the server's own databases (its repository, scheduler and audit data). The server reads
it through the data source `jdbc/Datasets`. Its user owns only that database: it can create, fill and drop the
datasets' tables, and can't read the server's own tables (CWBA-413).

## New servers with the bundled HSQLDB

Nothing to do: the bundled HSQLDB serves a `datasets` database, made at the first start,
with the user `datasets_user`, which owns its `DATASETS` schema. Its files are
`tomcat/bin/data/hsqldb/datasetsdb.*`.

**Change the password.** `datasets_user` starts with the password `password`, like the bundled databases' other users.
Change it before the server holds real data:

1. While the server runs, connect to `jdbc:hsqldb:hsql://localhost:9001/datasets` as `SA` (the bundled databases'
   `SA` has no password) with any JDBC SQL tool, for example HSQLDB's own on a machine with a desktop:

   ```sh
   java -cp tomcat/lib/hsqldb-*.jar org.hsqldb.util.DatabaseManagerSwing \
     --url jdbc:hsqldb:hsql://localhost:9001/datasets --user SA
   ```

2. Run `ALTER USER "datasets_user" SET PASSWORD '<new password>';`
3. Put the new password in `password` of `jdbc/Datasets` in `tomcat/webapps/pentaho/META-INF/context.xml`. It may be
   encrypted with `encr.sh` like the other data sources' passwords.
4. Restart the server.

The start-up script that makes the database runs at every start, but it doesn't change a user that exists, so the new
password stays.

## New servers on PostgreSQL, MySQL, Oracle or SQL Server

1. Create the database and its user with the script for your database, in `data/<database>/`. None of them has a
   password written in it: you give one when you run it.

   | Database | Run as an administrator |
   |---|---|
   | PostgreSQL | `psql -U postgres -v datasets_password='...' -f create_datasets_postgresql.sql` |
   | MySQL | `mysql -u root -p -e "SET @datasets_password='...'; source create_datasets_mysql.sql"` |
   | Oracle | `sqlplus admin@pentaho @create_datasets_ora.sql` (it asks for the password) |
   | SQL Server | `sqlcmd -S localhost -i create_datasets_sqlServer.sql -v DatasetsPassword="..."` |

2. In `tomcat/webapps/pentaho/META-INF/context.xml`, remove the comment marks around `jdbc/Datasets`, and put in
   the database's address and the password you chose.
3. Restart the server.

Until `jdbc/Datasets` is there, uploaded files are loaded as before, and the server says so in its log at start-up.

## Servers upgraded from an earlier build

The upgrade adds the database, but doesn't move anything: datasets loaded before keep their tables where they are and
keep working, and so do new uploads, until an administrator moves them.

- **Bundled HSQLDB:** the server zip brings the `datasets` database. Servers installed from an older zip keep their
  own `tomcat/webapps/pentaho/META-INF/context.xml` and `WEB-INF/web.xml`: add the `jdbc/Datasets` resource and the
  `datasets@file:./data/hsqldb/datasetsdb` entry of `hsqldb-databases` from the new zip by hand, and copy
  `data/hsqldb/datasets.script`.
- **Other databases:** as for a new server, above.

Moving the datasets loaded before is a separate step, made by an administrator in the console (Administration >
Settings > Uploaded files): a dry run first, then the move, which can be undone. The old tables are removed only when
the administrator chooses to.
