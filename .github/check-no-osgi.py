#!/usr/bin/env python3
# SPDX-FileCopyrightText: 2026 CrossWalk Data
# SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary
"""CWBA-1202: the server has no OSGi jar, in WEB-INF/lib or under pentaho-solutions/system.

    check-no-osgi.py <pentaho-server-ce zip>
    check-no-osgi.py --self-test

The server carries no OSGi framework, OSGi API or OSGi build of a library (osgi.core, osgi.cmpn, org.osgi.service.*,
osgi-resource-locator, *-osgi). A jar in tomcat/webapps/pentaho/WEB-INF/lib, or anywhere under
pentaho-solutions/system (platform plugins, Kettle plugins), fails the check when

- its file name contains "osgi", or
- it holds classes under org/osgi/ or org/glassfish/hk2/osgiresourcelocator/.

Libraries that only refer to OSGi classes (log4j, jersey-common, ehcache) hold none and pass.

ALLOWED lists the jars that only warn, by exact file name, each with the story that removes it.
If a library really needs OSGi classes, fix it by configuration, a newer version or another library. Do not add
org.osgi classes to the war.
"""
import io
import re
import sys
import zipfile

WEB_INF_LIB = 'tomcat/webapps/pentaho/WEB-INF/lib/'
SYSTEM = 'pentaho-solutions/system/'
NAME = re.compile(r'osgi', re.I)
# warn only, by exact file name: the story that removes the jar
ALLOWED = {'artemis-jms-client-osgi-2.33.0.jar':
           'the Kettle JMS plugin, until CWBA-736 builds it from our source on the plain artemis-jms-client'}
PACKAGES = ('org/osgi/', 'org/glassfish/hk2/osgiresourcelocator/')


def osgi_entries(data):
    try:
        with zipfile.ZipFile(io.BytesIO(data)) as j:
            return [n for n in j.namelist() if n.startswith(PACKAGES)]
    except zipfile.BadZipFile:
        return []


def checked(path):
    if path.startswith(WEB_INF_LIB):
        return '/' not in path[len(WEB_INF_LIB):]
    return path.startswith(SYSTEM)


def problems(zip_path):
    """(path, problem, allowed reason or None) for every OSGi jar"""
    with zipfile.ZipFile(zip_path) as z:
        entries = z.namelist()
        top = entries[0].split('/')[0] + '/'
        for entry in entries:
            path = entry[len(top):]
            if not (path.endswith('.jar') and checked(path)):
                continue
            jar = path.rsplit('/', 1)[-1]
            if NAME.search(jar):
                problem = f'{path} is an OSGi jar by its name'
            else:
                found = osgi_entries(z.read(entry))
                if not found:
                    continue
                problem = f'{path} holds OSGi classes ({found[0]}, {len(found)} entries)'
            yield path, problem, ALLOWED.get(jar)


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
    system = 'pentaho-server/' + SYSTEM
    jms = system + 'pipelines/plugins/pentaho-streaming-jms-plugin/lib/'
    # name -> (jars, failures, warnings)
    cases = {
        'clean': ({lib + 'log4j-core-2.0.jar': jar(['org/apache/logging/Foo.class']),
                   lib + 'jersey-common-3.jar': jar(['org/glassfish/jersey/Foo.class']),
                   system + 'x/lib/ehcache-3.jar': jar(['org/ehcache/Foo.class'])}, 0, 0),
        'by name': ({lib + 'osgi.core-8.0.0.jar': jar(['x/A.class'])}, 1, 0),
        'by org.osgi name': ({lib + 'org.osgi.service.log-1.5.0.jar': jar(['x/A.class'])}, 1, 0),
        'by content': ({lib + 'shaded-1.0.jar': jar(['org/osgi/framework/Bundle.class'])}, 1, 0),
        'resource locator': ({lib + 'locator-1.0.jar': jar(['org/glassfish/hk2/osgiresourcelocator/A.class'])}, 1, 0),
        'osgi build in a plugin': ({system + 'pipelines/plugins/x/lib/foo-client-osgi-1.0.jar': jar(['x/A.class'])}, 1, 0),
        'osgi classes in a platform plugin': ({system + 'p/lib/bar-1.0.jar': jar(['org/osgi/A.class'])}, 1, 0),
        'allowed by exact name': ({jms + 'artemis-jms-client-osgi-2.33.0.jar': jar(['org/osgi/A.class'])}, 0, 1),
        'another artemis version': ({jms + 'artemis-jms-client-osgi-2.34.0.jar': jar(['x/A.class'])}, 1, 0),
        'outside the checked folders': ({'pentaho-server/tomcat/lib/osgi-x-1.jar': jar(['org/osgi/A.class']),
                                         lib + 'sub/osgi-y-1.jar': jar(['org/osgi/A.class'])}, 0, 0)}
    for label, (jars, failures, warnings) in cases.items():
        with tempfile.TemporaryDirectory() as d:
            path = os.path.join(d, 'z.zip')
            with zipfile.ZipFile(path, 'w') as z:
                z.writestr('pentaho-server/start-pentaho.sh', '')
                for n, data in jars.items():
                    z.writestr(n, data)
            found = list(problems(path))
            got = (sum(1 for f in found if not f[2]), sum(1 for f in found if f[2]))
            assert got == (failures, warnings), f'{label}: {got[0]} failure(s), {got[1]} warning(s)'
    print(f'check-no-osgi self-test: {len(cases)} cases ok')


def main():
    if sys.argv[1:] == ['--self-test']:
        return self_test()
    if len(sys.argv) != 2:
        sys.exit(__doc__)
    found = list(problems(sys.argv[1]))
    failures = [p for _, p, why in found if not why]
    for _, p, why in found:
        if why:
            print(f'::warning title=OSGi jars::{p}: allowed for now, {why}')
    for p in failures:
        print(f'::error title=OSGi jars::{p}')
    if failures:
        sys.exit(f'{len(failures)} OSGi jar(s) in the server (CWBA-1202): fix the library that needs them, '
                 f'do not ship org.osgi classes')
    print('No OSGi jar in WEB-INF/lib or pentaho-solutions/system'
          + (f' ({len(found)} allowed for now, see the warnings)' if found else ''))


if __name__ == '__main__':
    main()
