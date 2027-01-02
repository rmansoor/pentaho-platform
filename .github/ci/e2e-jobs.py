#!/usr/bin/env python3
# SPDX-FileCopyrightText: 2026 CrossWalk Data
# SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary
"""Which end-to-end jobs a pull request runs, and which platform units it changes (CWBA-1310).

usage:
  e2e-jobs.py [FILE...]      the changed paths as arguments, or one per line on stdin; prints JSON
                             {"jobs": [...], "units": [...], "why": {"<path>": "<rule>"}}
  e2e-jobs.py --self-test    the sample pull requests of the test plan (section B6) and a few more; exit 1 on a mismatch
  e2e-jobs.py --table        print the table as Markdown

The table: each changed path takes the first row whose pattern matches; the jobs of all paths are added together. A path
that no row names runs every job (the safe default). An empty list of paths also runs every job.

The units: a path inside a module of the units helix-platform-api, helix-platform-server or helix-security-web (scripts/version.sh
modules) changes that unit. The PR assembly builds a changed unit at X.Y.Z-pr<N>-SNAPSHOT and
puts it in the BOM with -Dhelix.<unit>.version; every other artifact keeps the BOM's version. The parent unit (root pom,
build-utils, assemblies, ...) is not a BOM override: the server does not ship the parent pom, and a change there is
built from source like everything else.
"""
import json
import os
import re
import subprocess
import sys

ALL = ['oak-smoke', 'bundled-zip', 'connections-upgrade', 'console-e2e']

# (pattern, jobs, rule name). First match wins.
TABLE = [
    (r'(\.md|^LICENSE\.txt)$', [], 'documentation'),
    (r'^(repository[^/]*|core)/', ['oak-smoke', 'bundled-zip', 'connections-upgrade'], 'repository* and core'),
    (r'^extensions/', ALL, 'extensions'),
    (r'^helix-console/', ['console-e2e'], 'helix-console'),
]
UNMAPPED = 'unmapped (all jobs)'
OVERRIDABLE = ('helix-platform-api', 'helix-platform-server', 'helix-security-web')
ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))


def unit_dirs():
    """{module directory: unit} for the units a PR assembly can override (scripts/version.sh modules)"""
    out = {}
    for u in OVERRIDABLE:
        mods = subprocess.run([os.path.join(ROOT, 'scripts', 'version.sh'), 'modules', u],
                              capture_output=True, text=True, check=True).stdout.strip()
        for m in mods.split(','):
            out[m + '/'] = u
    return out


def plan(paths, dirs=None):
    dirs = unit_dirs() if dirs is None else dirs
    jobs, units, why = set(), set(), {}
    paths = [p.strip() for p in paths if p.strip()]
    if not paths:
        return {'jobs': list(ALL), 'units': [], 'why': {'(no changed path)': UNMAPPED}}
    for p in paths:
        for pattern, js, name in TABLE:
            if re.search(pattern, p):
                jobs.update(js)
                why[p] = name
                break
        else:
            jobs.update(ALL)
            why[p] = UNMAPPED
        for d, u in dirs.items():
            if p.startswith(d) and not re.search(TABLE[0][0], p):
                units.add(u)
    return {'jobs': [j for j in ALL if j in jobs], 'units': sorted(units), 'why': why}


SAMPLES = [
    # test plan B6: a PR that changes repository
    (['repository/src/main/java/org/pentaho/platform/repository2/unified/Foo.java'],
     ['oak-smoke', 'bundled-zip', 'connections-upgrade'], ['helix-platform-server']),
    (['repository-oak/pom.xml', 'core/src/main/java/A.java'],
     ['oak-smoke', 'bundled-zip', 'connections-upgrade'], ['helix-platform-server']),
    # a PR that changes helix-console only
    (['helix-console/src/App.tsx', 'helix-console/package.json'], ['console-e2e'], []),
    # a PR that touches an unmapped path
    (['helix-console/src/App.tsx', 'build-utils/pom.xml'], ALL, []),
    (['.github/workflows/build.yml'], ALL, []),
    (['api/src/main/java/org/pentaho/platform/api/X.java'], ALL, ['helix-platform-api']),
    (['extensions/src/main/java/Y.java'], ALL, ['helix-platform-server']),
    (['helix-security-web/src/main/java/Z.java'], ALL, ['helix-security-web']),
    # documentation only: no job, no unit
    (['README.md', 'repository/README.md'], [], []),
    ([], ALL, []),
]


def self_test():
    bad = 0
    dirs = unit_dirs()
    for paths, jobs, units in SAMPLES:
        got = plan(paths, dirs)
        ok = got['jobs'] == jobs and got['units'] == units
        bad += not ok
        print('%s %s -> jobs %s, units %s%s' % ('ok  ' if ok else 'FAIL', paths or '(none)', got['jobs'], got['units'],
                                                '' if ok else ' (expected %s, %s)' % (jobs, units)))
    print('%d of %d sample pull requests as the table says' % (len(SAMPLES) - bad, len(SAMPLES)))
    return 1 if bad else 0


def table():
    print('| changed path | e2e jobs |\n|---|---|')
    for pattern, js, name in TABLE:
        print('| %s (`%s`) | %s |' % (name, pattern.replace('|', '\\|'), ', '.join(js) or 'none'))
    print('| any other path | %s |' % ', '.join(ALL))


if __name__ == '__main__':
    if sys.argv[1:] == ['--self-test']:
        sys.exit(self_test())
    if sys.argv[1:] == ['--table']:
        table()
        sys.exit(0)
    print(json.dumps(plan(sys.argv[1:] if len(sys.argv) > 1 else sys.stdin.read().splitlines())))
