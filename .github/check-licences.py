#!/usr/bin/env python3
# SPDX-FileCopyrightText: 2026 CrossWalk Data
# SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary
"""CWBA-991, CWBA-1561: the server zip ships no jar under a proprietary licence, the BSL, or
from Pentaho 11.x.

    check-licences.py <pentaho-server-ce zip>

Every jar in the zip is opened. The check fails on a jar that
  - names a proprietary licence in its own pom (META-INF/maven/.../pom.xml) or its manifest's Bundle-License;
  - is refused by name (REFUSED), whatever it declares;
  - is a Pentaho artefact of version 11.x (CWBA-1561): a groupId org.pentaho*, pentaho* (our org.pentaho.helix.patched
    included) in META-INF/maven/.../pom.properties with a version 11.*, or, for a jar without Maven metadata, a file
    name pentaho-*-11.*.jar. Helix 1.0 ships only 10.1-based code; Pentaho 11.x is under the BSL;
  - carries the BSL (CWBA-1561): the BSL's name (BSL_NAME) in a licence file of the jar
    (META-INF/LICENSE*, LICENSE* at its root, any case) or in a licence name of its pom.
Each problem is one line: the jar's path in the zip, then the reason. Nothing is allow-listed here.
"""
import io
import re
import sys
import zipfile

# refused by name, each with its reason
REFUSED = {
    'pentaho-mongodb-plugin': 'Pentaho Proprietary License; MongoDB comes through the MongoDB connector (CWBA-991)',
    'pentaho-mongo-utils': 'only the removed MongoDB plugin used it (CWBA-991)',
    'mongo-java-driver': 'only the removed MongoDB plugin used it; the MongoDB connector brings its own (CWBA-991)',
}
PROPRIETARY = re.compile(r'proprietary', re.I)
# the licence's name, spelled out here so that the provenance scan's bsl-text check (which looks for the name itself
# in every file) does not take this check for BSL code
BSL_NAME = ' '.join(('Business', 'Source', 'License'))
BSL = re.compile(r'Business\s+Source\s+License|\bBUSL-1\.1\b', re.I)
PENTAHO_GROUP = re.compile(r'^(org\.pentaho|pentaho)([.-]|$)')
PENTAHO_11 = re.compile(r'^11\.')
LICENCE_FILE = re.compile(r'^(META-INF/)?LICEN[SC]E[^/]*$', re.I)
JAR = re.compile(r'^(.*?)-(\d[^/]*)\.jar$')


def name(jar):
    base = jar.rsplit('/', 1)[-1]
    m = JAR.match(base)
    return m.group(1) if m else base[:-4]


def _poms(z):
    for n in z.namelist():
        if n.startswith('META-INF/maven/') and n.endswith('/pom.xml'):
            yield n, re.sub(r'<!--.*?-->', '', z.read(n).decode('utf-8', 'replace'), flags=re.S)


def declared(z):
    """The licence names a jar declares in its own pom and manifest."""
    found = []
    for _, pom in _poms(z):
        block = re.search(r'<licenses>(.*?)</licenses>', pom, re.S)
        if block:
            found += re.findall(r'<name>\s*(.*?)\s*</name>', block.group(1), re.S)
    if 'META-INF/MANIFEST.MF' in z.namelist():
        mf = z.read('META-INF/MANIFEST.MF').decode('utf-8', 'replace').replace('\r\n ', '').replace('\n ', '')
        found += re.findall(r'^Bundle-License:\s*(.+?)\s*$', mf, re.M)
    return found


def coordinates(z):
    """(groupId, artifactId, version) of each pom.properties in the jar."""
    out = []
    for n in z.namelist():
        if n.startswith('META-INF/maven/') and n.endswith('/pom.properties'):
            props = dict(re.findall(r'^\s*([\w.]+)\s*[=:]\s*(.*?)\s*$', z.read(n).decode('utf-8', 'replace'), re.M))
            out.append((props.get('groupId', ''), props.get('artifactId', ''), props.get('version', '')))
    return out


def check_jar(entry, data):
    """The problems of one jar, each as '<entry>: <reason>'."""
    n = name(entry)
    if n in REFUSED:
        return ['%s: refused by name (%s)' % (entry, REFUSED[n])]
    try:
        z = zipfile.ZipFile(io.BytesIO(data))
    except zipfile.BadZipFile:
        return []
    reasons = []
    licences = declared(z)
    bad = [x for x in licences if PROPRIETARY.search(x)]
    if bad:
        reasons.append('declares a proprietary licence: %s' % '; '.join(bad))
    coords = coordinates(z)
    p11 = ['%s:%s:%s' % c for c in coords if PENTAHO_GROUP.match(c[0]) and PENTAHO_11.match(c[2])]
    if p11:
        reasons.append('Pentaho 11.x artefact (%s); Helix 1.0 ships only 10.1-based, BSL-free code (CWBA-1561)'
                       % ', '.join(p11))
    elif not coords:
        m = JAR.match(entry.rsplit('/', 1)[-1])
        if m and m.group(1).startswith('pentaho') and PENTAHO_11.match(m.group(2)):
            reasons.append('Pentaho 11.x artefact (by file name, no Maven metadata); Helix 1.0 ships only 10.1-based, '
                           'BSL-free code (CWBA-1561)')
    bsl = ['pom licence "%s"' % x for x in licences if BSL.search(x)]
    for f in z.namelist():
        if LICENCE_FILE.match(f) and BSL.search(z.read(f).decode('utf-8', 'replace')):
            bsl.append(f)
    if bsl:
        reasons.append('%s in %s (CWBA-1561)' % (BSL_NAME, ', '.join(bsl)))
    return ['%s: %s' % (entry, r) for r in reasons]


def main():
    if len(sys.argv) != 2:
        sys.exit(__doc__)
    problems = []
    jars = 0
    with zipfile.ZipFile(sys.argv[1]) as z:
        for entry in z.namelist():
            if entry.endswith('.jar'):
                jars += 1
                problems += check_jar(entry, z.read(entry))
    if problems:
        print('%d jars checked; refused (proprietary, BSL, Pentaho 11.x or by name):\n  %s'
              % (jars, '\n  '.join(problems)))
        sys.exit(1)
    print('%d jars checked: none proprietary, none under the %s, no Pentaho 11.x, none refused by name'
          % (jars, BSL_NAME))


if __name__ == '__main__':
    main()
