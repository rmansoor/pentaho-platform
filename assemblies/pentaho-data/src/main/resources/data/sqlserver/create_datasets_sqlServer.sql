--
-- CWBA-413: the database for data from files uploaded to datasets, and a login that owns only it.
--
-- No password is written here. Give one when you run the script, as an administrator:
--
--   sqlcmd -S localhost -i create_datasets_sqlServer.sql -v DatasetsPassword="..."
--
-- sqlcmd stops when DatasetsPassword isn't given. Then put the same password in the jdbc/Datasets data source
-- (tomcat/webapps/pentaho/META-INF/context.xml). Nothing is dropped: run it once.
--

:on error exit

USE master
IF NOT EXISTS(select * from sys.databases where name = N'datasets')
CREATE DATABASE datasets
GO
IF NOT EXISTS (SELECT name FROM master.sys.server_principals WHERE name = N'datasets_user')
CREATE LOGIN datasets_user WITH PASSWORD = N'$(DatasetsPassword)', DEFAULT_DATABASE = datasets
GO

USE datasets;
CREATE USER datasets_user FOR LOGIN datasets_user
EXEC sp_addrolemember N'db_owner', N'datasets_user'
GO
