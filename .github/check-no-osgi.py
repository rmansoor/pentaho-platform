#!/usr/bin/env python3
"""CWBA-1202: the server's WEB-INF/lib has no OSGi jar.

    check-no-osgi.py <pentaho-server-ce zip>
    check-no-osgi.py --self-test

The war carries no OSGi framework or OSGi API jar (osgi.core, osgi.cmpn, org.osgi.service.*, osgi-resource-locator).
A jar in tomcat/webapps/pentaho/WEB-INF/lib fails the check when

- its file name starts with osgi or org.osgi, or
- it holds classes under org/osgi/ or org/glassfish/hk2/osgiresourcelocator/.

Libraries that only refer to OSGi classes (log4j, jersey-common, ehcache) hold none and pass. Only WEB-INF/lib is
checked: Kettle plugins keep their own libraries (artemis-jms-client-osgi in the JMS plugin, for one).
If a library really needs OSGi classes, fix it by configuration, a newer version or another library. Do not add
org.osgi classes to the war.
"""
import io
import re
import sys
import zipfile

WEB_INF_LIB = 'tomcat/webapps/pentaho/WEB-INF/lib/'
NAME = re.compile(r'^(osgi|org\.osgi)', re.I)
PACKAGES = ('org/osgi/', 'org/glassfish/hk2/osgiresourcelocator/')


def osgi_entries(data):
    try:
        with zipfile.ZipFile(io.BytesIO(data)) as j:
            return [n for n in j.namelist() if n.startswith(PACKAGES)]
    except zipfile.BadZipFile:
        return []


def problems(zip_path):
    with zipfile.ZipFile(zip_path) as z:
        entries = z.namelist()
        top = entries[0].split('/')[0] + '/'
        for entry in entries:
            path = entry[len(top):]
            if not (path.startswith(WEB_INF_LIB) and path.endswith('.jar') and '/' not in path[len(WEB_INF_LIB):]):
                continue
            jar = path[len(WEB_INF_LIB):]
            if NAME.match(jar):
                yield f'{path} is an OSGi jar by its name'
            else:
                found = osgi_entries(z.read(entry))
                if found:
                    yield f'{path} holds OSGi classes ({found[0]}, {len(found)} entries)'


def jar(entries):
    buf = io.BytesIO()
    with zipfile.ZipFile(buf, 'w') as j:
        for e in entries:
            j.writestr(e, b'')
    return buf.getvalue()


def self_test():
    import os
    import tempfile
    lib = 'pentaho-server/' + WEB_INF_LIB
    cases = {
        'clean': ({'log4j-core-2.0.jar': jar(['org/apache/logging/Foo.class']),
                   'jersey-common-3.jar': jar(['org/glassfish/jersey/Foo.class'])}, 0),
        'by name': ({'osgi.core-8.0.0.jar': jar(['x/A.class'])}, 1),
        'by org.osgi name': ({'org.osgi.service.log-1.5.0.jar': jar(['x/A.class'])}, 1),
        'by content': ({'shaded-1.0.jar': jar(['org/osgi/framework/Bundle.class'])}, 1),
        'resource locator': ({'locator-1.0.jar': jar(['org/glassfish/hk2/osgiresourcelocator/A.class'])}, 1),
        'other folder': ({}, 0)}
    for label, (jars, expected) in cases.items():
        with tempfile.TemporaryDirectory() as d:
            path = os.path.join(d, 'z.zip')
            with zipfile.ZipFile(path, 'w') as z:
                z.writestr('pentaho-server/start-pentaho.sh', '')
                for n, data in jars.items():
                    z.writestr(lib + n, data)
                if label == 'other folder':
                    z.writestr('pentaho-server/pentaho-solutions/system/kettle/plugins/x/lib/artemis-osgi-1.jar',
                               jar(['org/osgi/Foo.class']))
            got = len(list(problems(path)))
            assert (got > 0) == bool(expected), f'{label}: {got} problem(s)'
    print('check-no-osgi self-test: ok')


def main():
    if sys.argv[1:] == ['--self-test']:
        return self_test()
    if len(sys.argv) != 2:
        sys.exit(__doc__)
    found = list(problems(sys.argv[1]))
    for p in found:
        print(f'::error title=OSGi jars::{p}')
    if found:
        sys.exit(f'{len(found)} OSGi jar(s) in WEB-INF/lib (CWBA-1202): fix the library that needs them, '
                 f'do not ship org.osgi classes')
    print('No OSGi jar in WEB-INF/lib')


if __name__ == '__main__':
    main()
