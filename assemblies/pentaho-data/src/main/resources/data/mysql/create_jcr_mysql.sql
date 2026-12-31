
-- The repository (Oak's tables): utf8mb4 with binary collation, as the administrator guide says (CWBA-185, CWBA-1398)
CREATE DATABASE IF NOT EXISTS `jackrabbit` DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_bin;

CREATE USER 'jcr_user'@'localhost' identified by 'password';
GRANT ALL PRIVILEGES ON jackrabbit.* TO 'jcr_user'@'localhost' WITH GRANT OPTION;

commit;