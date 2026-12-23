--
-- CWBA-413: the database for data from files uploaded to datasets, and a user that owns only it.
--
-- No password is written here. Give one when you run the script, as a superuser:
--
--   psql -U postgres -v datasets_password='...' -f create_datasets_postgresql.sql
--
-- Then put the same password in the jdbc/Datasets data source (tomcat/webapps/pentaho/META-INF/context.xml).
-- Nothing is dropped: run it once; a second run stops at the user or database that exists.
--

\set ON_ERROR_STOP on
\if :{?datasets_password}
\else
  \echo 'Give the new user a password: psql -v datasets_password=... -f create_datasets_postgresql.sql'
  \quit
\endif

CREATE USER datasets_user PASSWORD :'datasets_password';

CREATE DATABASE datasets WITH OWNER = datasets_user ENCODING = 'UTF8' TABLESPACE = pg_default;

-- Only its owner (and superusers) may connect.
REVOKE ALL ON DATABASE datasets FROM PUBLIC;
GRANT CONNECT, TEMPORARY ON DATABASE datasets TO datasets_user;
