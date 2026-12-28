#!/usr/bin/env python3
# SPDX-FileCopyrightText: 2026 CrossWalk Data
# SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary
"""CWBA-631: the server zip ships no JDBC driver for customer data.

    check-drivers.py <pentaho-server-ce zip>

Drivers for customer databases come with connector plugins (rmansoor/helix-connectors), installed with the Plugin
Manager, each in its own class loader. The only drivers the zip may carry are:

- in tomcat/lib, the drivers of the platform's own databases (repository, Quartz, Hibernate, audit), decision D7:
  HSQLDB and PostgreSQL;
- in WEB-INF/lib, the platform's own drivers (Mondrian's and olap4j's OLAP drivers, the platform's JNDI driver), and
  the drivers kept for now, each with its reason (KEPT).

Drivers the customer installs (CUSTOMER: MonetDB, Firebird, IBM i, MySQL, MariaDB) are refused by name wherever they
are, with their reason.

A jar counts as a driver when it has META-INF/services/java.sql.Driver or one of the driver classes in CLASSES (old
drivers, such as MonetDB 2.8, have no service file). The check looks into every jar of tomcat/lib and WEB-INF/lib,
and fails on any other driver.
"""
import io
import re
import sys
import zipfile

WEB_INF_LIB = 'tomcat/webapps/pentaho/WEB-INF/lib/'
TOMCAT_LIB = 'tomcat/lib/'

# decision D7: the platform's own databases
PLATFORM = {'hsqldb', 'postgresql'}
# drivers that are part of the platform itself, not database drivers for customer data
OWN = {'mondrian': 'the OLAP engine (olap4j driver)', 'olap4j-xmla': 'olap4j over XMLA',
       'pentaho-platform-extensions': "the platform's JNDI driver (PentahoSystemDriver)"}
# kept in WEB-INF/lib for now, each with its reason
KEPT = {'sqlite-jdbc': 'until a sqlite connector exists (CWBA-631, reviewer 2026-12-25)'}
# never shipped: the customer installs these drivers (CWBA-772), each with the reason
CUSTOMER = {'monetdb-jdbc': 'MonetDB; dropped by the user on 2026-12-25 (CWBA-631)',
            'jaybird': 'Firebird; LGPL (CWBA-631, #505)',
            'jt400': 'IBM i; IBM Public License 1.0 (CWBA-631, #505)',
            'mysql-connector-j': 'MySQL; GPL', 'mysql-connector-java': 'MySQL; GPL',
            'mariadb-java-client': 'MariaDB; LGPL'}

# driver classes of drivers that have no service file
CLASSES = re.compile(r'^(nl/cwi/monetdb/jdbc/MonetDriver|org/monetdb/jdbc/MonetDriver|org/h2/Driver|'
                     r'net/sourceforge/jtds/jdbc/Driver|com/mysql/(cj/)?jdbc/Driver|org/mariadb/jdbc/Driver|'
                     r'com/microsoft/sqlserver/jdbc/SQLServerDriver|oracle/jdbc/(driver/)?OracleDriver|'
                     r'org/apache/derby/jdbc/(Embedded|Client)Driver|org/firebirdsql/jdbc/FBDriver|'
                     r'com/ibm/as400/access/AS400JDBCDriver|com/ibm/db2/jcc/DB2Driver|com/sap/db/jdbc/Driver|'
                     r'com/teradata/jdbc/TeraDriver|com/vertica/jdbc/Driver|com/exasol/jdbc/EXADriver|'
                     r'org/sqlite/JDBC|net/snowflake/client/jdbc/SnowflakeDriver|org/duckdb/DuckDBDriver)\.class$')
JAR = re.compile(r'^(.*?)-\d[^/]*\.jar$')


def name(jar):
    m = JAR.match(jar)
    return m.group(1) if m else jar[:-4]


def is_driver(data):
    try:
        with zipfile.ZipFile(io.BytesIO(data)) as j:
            names = j.namelist()
    except zipfile.BadZipFile:
        return False
    return 'META-INF/services/java.sql.Driver' in names or any(CLASSES.match(n) for n in names)


def problems(zip_path):
    with zipfile.ZipFile(zip_path) as z:
        entries = z.namelist()
        top = entries[0].split('/')[0] + '/'
        for entry in entries:
            path = entry[len(top):]
            for folder, allowed in ((TOMCAT_LIB, PLATFORM), (WEB_INF_LIB, set(OWN) | set(KEPT))):
                if path.startswith(folder) and path.endswith('.jar') and '/' not in path[len(folder):]:
                    jar = path[len(folder):]
                    if name(jar) in CUSTOMER:
                        yield (f'{path} is a driver the customer installs ({CUSTOMER[name(jar)]}): it is never '
                               f'shipped in the server zip')
                    elif name(jar) not in allowed and is_driver(z.read(entry)):
                        yield (f'{path} is a JDBC driver for customer data: it belongs in a connector plugin '
                               f'(rmansoor/helix-connectors), not in the server zip')


def main():
    if len(sys.argv) != 2:
        sys.exit(__doc__)
    found = list(problems(sys.argv[1]))
    for p in found:
        print(f'::error title=JDBC drivers::{p}')
    if found:
        sys.exit(f'{len(found)} JDBC driver(s) for customer data in the server zip')
    print('No JDBC driver for customer data in tomcat/lib or WEB-INF/lib (kept for now: '
          + ', '.join(f'{k}, {v}' for k, v in sorted(KEPT.items())) + ')')


if __name__ == '__main__':
    main()
