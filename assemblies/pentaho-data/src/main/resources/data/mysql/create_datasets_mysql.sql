--
-- CWBA-413: the database for data from files uploaded to datasets, and a user that owns only it.
--
-- No password is written here. Give one when you run the script, as an administrator:
--
--   mysql -u root -p -e "SET @datasets_password='...'; source create_datasets_mysql.sql"
--
-- Without @datasets_password the user isn't created and the script stops with an error.
-- Then put the same password in the jdbc/Datasets data source (tomcat/webapps/pentaho/META-INF/context.xml).
-- Nothing is dropped: run it once; a second run stops at the user that exists.
--

CREATE DATABASE IF NOT EXISTS `datasets` DEFAULT CHARACTER SET utf8mb4;

-- Without @datasets_password the statement reads IDENTIFIED BY NULL, which MySQL refuses.
SET @create_user = CONCAT( 'CREATE USER ''datasets_user''@''localhost'' IDENTIFIED BY ', QUOTE( @datasets_password ) );
PREPARE create_user FROM @create_user;
EXECUTE create_user;
DEALLOCATE PREPARE create_user;
SET @create_user = NULL;

-- Every right on its own database, none on any other, and none to grant to others.
GRANT ALL PRIVILEGES ON `datasets`.* TO 'datasets_user'@'localhost';

commit;
