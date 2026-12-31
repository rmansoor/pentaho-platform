#!/usr/bin/env python3
# SPDX-FileCopyrightText: 2026 CrossWalk Data
# SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary
"""Live check 2026-12-31 (group M): run the server-zip packaging checks against an installed server folder.

    check-deployed-server.py <pentaho-server folder>
    check-deployed-server.py --self-test

The zip checks (check-public-zip.py, check-no-osgi.py, check-licences.py) only read zips. A running server can differ
from its zip (a deploy kit keeps some files, plugins are installed later), so this runs the same rules on the folder
itself, read-only:

- CWBA-877: no Reporting engine jar in WEB-INF/lib; system/reporting/lib has the engine;
- CWBA-1152: none of the unused unknown-licence jars in WEB-INF/lib;
- CWBA-1151a/CWBA-1210: moved jars are in their plugin folder, not in WEB-INF/lib;
- CWBA-1204: none of the dead Pentaho jars in WEB-INF/lib;
- CWBA-1150: no RSS/HL7 plugin folders or libraries;
- CWBA-1202: no OSGi jar in WEB-INF/lib or pentaho-solutions/system (the allowed list only warns);
- CWBA-991: no jar refused by name or declaring a proprietary licence (WEB-INF/lib and pentaho-solutions/system),
  and no Kettle MongoDB plugin folder;
- CWBA-1104: no Open Flash Chart (ofc4j jar, openflashchart folder, .swf file) in the web application.

The Helix plugin folders the Plugin Manager installed (check-public-zip's PACKAGED) are expected on a real server and
are not checked.
"""
import importlib.util
import os
import re
import sys
import tempfile
import zipfile

HERE = os.path.dirname(os.path.abspath(__file__))


def load(name):
    spec = importlib.util.spec_from_file_location(name.replace('-', '_'), os.path.join(HERE, name + '.py'))
    mod = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mod)
    return mod


PUBLIC = load('check-public-zip')
OSGI = load('check-no-osgi')
LICENCES = load('check-licences')

OFC = re.compile(r'(^|/)(ofc4j-[^/]*\.jar|openflashchart(/|$)|[^/]+\.swf$)', re.I)
MONGO_KETTLE = re.compile(r'^pentaho-solutions/system/pipelines/plugins/[^/]*mongo[^/]*/', re.I)


def names(root):
    """Every file under root as 'x/<relative path>', the shape the zip checks expect (one top folder)."""
    out = []
    for d, dirs, files in os.walk(root):
        # the repository, logs and temporary folders hold no jars the checks are about, and can be big
        dirs[:] = [x for x in dirs if x not in ('jackrabbit', 'logs', 'temp', 'work', 'tmp')]
        for f in files:
            out.append('x/' + os.path.relpath(os.path.join(d, f), root).replace(os.sep, '/'))
    return out


def scanned_jar(rel):
    return rel.endswith('.jar') and OSGI.checked(rel)


def problems(root):
    """(check, problem, warning-only) for the server folder at root"""
    all_names = names(root)
    found = []
    for check, fn in (('CWBA-877 engine', PUBLIC.engine_problems), ('CWBA-1150 removed steps', PUBLIC.removed_problems),
                      ('CWBA-1152 unused jars', PUBLIC.unused_problems), ('CWBA-1151a/1210 moved jars', PUBLIC.moved_problems),
                      ('CWBA-1204 dead jars', PUBLIC.dead_problems)):
        found += [(check, p, False) for p in fn(all_names)]
    for n in all_names:
        rel = n[2:]
        if OFC.search(rel) and rel.startswith('tomcat/webapps/pentaho/'):
            found.append(('CWBA-1104 Open Flash Chart', rel, False))
        if MONGO_KETTLE.match(rel):
            found.append(('CWBA-991 MongoDB', f'{rel}: the Kettle MongoDB plugin is not shipped', False))
        if not scanned_jar(rel):
            continue
        jar = rel.rsplit('/', 1)[-1]
        path = os.path.join(root, rel)
        data = None
        if OSGI.NAME.search(jar):
            why = OSGI.ALLOWED.get(jar)
            found.append(('CWBA-1202 OSGi', f'{rel} is an OSGi jar by its name' + (f' (allowed for now: {why})' if why else ''),
                          bool(why)))
        else:
            with open(path, 'rb') as f:
                data = f.read()
            hits = OSGI.osgi_entries(data)
            if hits:
                why = OSGI.ALLOWED.get(jar)
                found.append(('CWBA-1202 OSGi', f'{rel} holds OSGi classes ({hits[0]})', bool(why)))
        base = LICENCES.name(rel)
        if base in LICENCES.REFUSED:
            found.append(('CWBA-991 licences', f'{rel}: refused ({LICENCES.REFUSED[base]})', False))
            continue
        if data is None:
            with open(path, 'rb') as f:
                data = f.read()
        bad = [x for x in LICENCES.declared(data) if LICENCES.PROPRIETARY.search(x)]
        if bad:
            found.append(('CWBA-991 licences', f'{rel}: declares {"; ".join(bad)}', False))
    return found


def self_test():
    def jar(entries):
        return OSGI.jar(entries)
    with tempfile.TemporaryDirectory() as d:
        lib = os.path.join(d, 'tomcat/webapps/pentaho/WEB-INF/lib')
        sol = os.path.join(d, 'pentaho-solutions/system')
        good = {lib + '/libbase-11.1.jar': jar(['org/pentaho/A.class']),
                sol + '/reporting/lib/classic-core-11.1.jar': jar(['a/A.class']),
                sol + '/reporting/lib/classic-core-platform-plugin-11.1.jar': jar(['a/A.class']),
                sol + '/reporting/lib/pentaho-platform-reporting-runtime-11.1.jar': jar(['a/A.class'])}
        for jar_name, folder in [(j, f) for j, f, _ in PUBLIC.MOVED_JAR]:
            good[os.path.join(d, 'pentaho-solutions', folder, jar_name + '-1.0.jar')] = jar(['a/A.class'])
        for p, data in good.items():
            os.makedirs(os.path.dirname(p), exist_ok=True)
            open(p, 'wb').write(data)
        assert problems(d) == [], problems(d)
        bad = {lib + '/osgi.core-8.0.0.jar': jar(['org/osgi/A.class']),
               lib + '/pentaho-mongodb-plugin-11.1.jar': jar(['a/A.class']),
               lib + '/pentaho-versionchecker-11.1.jar': jar(['a/A.class']),
               lib + '/annogen-0.1.0.jar': jar(['a/A.class']),
               lib + '/classic-core-11.1.jar': jar(['a/A.class']),
               lib + '/ofc4j-1.0.jar': jar(['a/A.class']),
               d + '/tomcat/webapps/pentaho/openflashchart/open-flash-chart.swf': b'',
               sol + '/pipelines/plugins/pentaho-mongodb-plugin/version.xml': b''}
        for p, data in bad.items():
            os.makedirs(os.path.dirname(p), exist_ok=True)
            open(p, 'wb').write(data)
        checks = sorted({c for c, _, warn in problems(d) if not warn})
        assert checks == ['CWBA-1104 Open Flash Chart', 'CWBA-1152 unused jars', 'CWBA-1202 OSGi', 'CWBA-1204 dead jars',
                          'CWBA-877 engine', 'CWBA-991 MongoDB', 'CWBA-991 licences'], checks
    print('check-deployed-server self-test passed')


def main():
    if sys.argv[1:] == ['--self-test']:
        self_test()
        return 0
    if len(sys.argv) != 2 or not os.path.isdir(sys.argv[1]):
        sys.exit(__doc__)
    found = problems(sys.argv[1])
    for check, p, warn in found:
        print(f"{'WARN' if warn else 'FAIL'} [{check}] {p}")
    failures = [f for f in found if not f[2]]
    lib = os.path.join(sys.argv[1], 'tomcat/webapps/pentaho/WEB-INF/lib')
    print(f"{len(os.listdir(lib))} jars in WEB-INF/lib; {len(failures)} problem(s), {len(found) - len(failures)} warning(s)")
    return 1 if failures else 0


if __name__ == '__main__':
    sys.exit(main())
