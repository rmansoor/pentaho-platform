--
-- note: this script assumes pg_hba.conf is configured correctly
--

-- \connect postgres postgres

drop database if exists jackrabbit;
drop user if exists jcr_user;

CREATE USER jcr_user PASSWORD 'password';

-- The repository (Oak's tables) needs byte order (collation C): under a language collation such as en_US.UTF-8,
-- the server's usual default, users other than the administrator cannot read their files and the server fails at its
-- next start. The server checks it at start and refuses a database that sorts by language.
CREATE DATABASE jackrabbit WITH OWNER = jcr_user ENCODING = 'UTF8' LC_COLLATE = 'C' LC_CTYPE = 'C' TEMPLATE = template0 TABLESPACE = pg_default;

GRANT ALL PRIVILEGES ON DATABASE jackrabbit to jcr_user;
