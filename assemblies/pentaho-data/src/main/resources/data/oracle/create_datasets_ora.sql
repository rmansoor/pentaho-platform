--
-- CWBA-413: a schema for data from files uploaded to datasets: a user that may create tables in its own schema
-- only, with no right on any other user's objects.
--
-- No password is written here: SQL*Plus asks for it (datasets_password) when you run the script as a DBA:
--
--   sqlplus admin@pentaho @create_datasets_ora.sql
--
-- Then put the same password in the jdbc/Datasets data source (tomcat/webapps/pentaho/META-INF/context.xml).
-- Nothing is dropped: run it once; a second run stops at the user that exists.
-- The tablespace is the one create_repository_ora.sql makes; change it if yours differs.
--

whenever sqlerror exit failure

alter session set "_ORACLE_SCRIPT"=true;

accept datasets_password char prompt 'Password for datasets_user: ' hide

create user datasets_user identified by "&&datasets_password" default tablespace pentaho_tablespace quota unlimited on pentaho_tablespace temporary tablespace temp;

grant create session, create table, create sequence to datasets_user;

undefine datasets_password

commit;
