#!/usr/bin/env python3
# SPDX-FileCopyrightText: 2026 CrossWalk Data
# SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary
"""CWBA-991: the server zip ships no jar under a proprietary licence.

    check-licences.py <pentaho-server-ce zip>

Every jar in the zip is opened. The check fails when a jar's own pom (META-INF/maven/.../pom.xml) or its manifest's
Bundle-License names a proprietary licence, and when a jar refused by name is present, whatever it declares. The
review of everything else (unknown, weak copyleft, the Pentaho 11.1 code) is on the Confluence page "Server zip: jars
with a proprietary or unknown licence (CWBA-991)".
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
# libraries Helix added whose licence asks for its notice to be shipped: jar name -> the text
# THIRD-PARTY-NOTICES.txt must hold for it (CWBA-1494, CWBA-1495)
NOTICES = {
    'jsvg': 'JSVG 1.6.1 (com.github.weisj:jsvg) - MIT License',
    'dec': 'Brotli decoder 0.1.2 (org.brotli:dec) - MIT License',
}
NOTICES_FILE = 'THIRD-PARTY-NOTICES.txt'
JAR = re.compile(r'^(.*?)-\d[^/]*\.jar$')


def name(jar):
    base = jar.rsplit('/', 1)[-1]
    m = JAR.match(base)
    return m.group(1) if m else base[:-4]


def declared(data):
    """The licence names a jar declares in its own pom and manifest."""
    found = []
    try:
        z = zipfile.ZipFile(io.BytesIO(data))
    except zipfile.BadZipFile:
        return found
    for n in z.namelist():
        if n.startswith('META-INF/maven/') and n.endswith('/pom.xml'):
            pom = re.sub(r'<!--.*?-->', '', z.read(n).decode('utf-8', 'replace'), flags=re.S)
            block = re.search(r'<licenses>(.*?)</licenses>', pom, re.S)
            if block:
                found += re.findall(r'<name>\s*(.*?)\s*</name>', block.group(1), re.S)
        elif n == 'META-INF/MANIFEST.MF':
            mf = z.read(n).decode('utf-8', 'replace').replace('\r\n ', '').replace('\n ', '')
            found += re.findall(r'^Bundle-License:\s*(.+?)\s*$', mf, re.M)
    return found


def main():
    if len(sys.argv) != 2:
        sys.exit(__doc__)
    problems = []
    jars = 0
    with zipfile.ZipFile(sys.argv[1]) as z:
        # the server's own copy, next to LICENSE.TXT (not the one of system/helix-prompt-libs)
        notices = [e for e in z.namelist() if e.count('/') == 1 and e.endswith('/' + NOTICES_FILE)]
        notice_text = z.read(notices[0]).decode('utf-8', 'replace') if notices else ''
        for entry in z.namelist():
            if not entry.endswith('.jar'):
                continue
            jars += 1
            n = name(entry)
            if n in NOTICES and entry.endswith('/WEB-INF/lib/' + entry.rsplit('/', 1)[-1]) \
                    and NOTICES[n] not in notice_text:
                problems.append('%s: its notice is not in %s' % (entry, NOTICES_FILE))
            if n in REFUSED:
                problems.append('%s: refused (%s)' % (entry, REFUSED[n]))
                continue
            bad = [x for x in declared(z.read(entry)) if PROPRIETARY.search(x)]
            if bad:
                problems.append('%s: declares %s' % (entry, '; '.join(bad)))
    if problems:
        print('Jars under a proprietary licence, refused by name, or without their notice:\n  ' + '\n  '.join(problems))
        sys.exit(1)
    print('%d jars checked: none proprietary, none refused by name' % jars)


if __name__ == '__main__':
    main()
