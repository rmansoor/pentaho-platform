#!/usr/bin/env python3
"""CWBA-525: a new server has none of the old samples: no SampleData database or connection, no Steel Wheels content
or models, and none of the old sample users (suzy, pat, tiffany, bob, joe).

Searches every file of a built server zip, and the files inside the zips, jars and wars in it, at any depth:

- "SampleData" (and "SampleDataAdmin") in any case, not as part of a longer word ("SampleDatasets", POI's
  "CTSampleData"), and "Steel Wheels" in any case and spacing ("SteelWheels", "steel-wheels");
- the old user names as whole words in the files that define users or sign-in lists (security and user
  configuration under pentaho-solutions/system, and the webapp's WEB-INF), not inside archives.

Class files are searched too: a string constant in code ("SampleData") is in the class file as it is. Comments and
Javadoc aren't, so they don't count.

ALLOWED lists what may keep a match, each with its reason. A match anywhere else fails the check, and so does an
ALLOWED entry that no longer matches anything (so the list can't go stale).

    check-old-samples.py <server zip>
"""
import fnmatch
import io
import re
import sys
import zipfile

# whole names only: "SampleDatasets" (the new samples' installer) and "CTSampleData" (POI) are other words
OLD = re.compile(rb'(?<![A-Za-z])sampledata(?:admin)?(?![A-Za-z])|steel[ _-]?wheels', re.I)
USERS = re.compile(rb'\b(suzy|pat|tiffany|bob|joe)\b')
# where a user name means a user: Spring security and default-user files, and the sign-in settings
USER_FILES = ('*/pentaho-solutions/system/*security*', '*/pentaho-solutions/system/defaultUser*',
              '*/pentaho-solutions/system/pentaho.xml', '*/pentaho-solutions/system/*user*', '*/WEB-INF/*.xml')
ARCHIVES = ('.zip', '.jar', '.war', '.kar', '.hpk')
# binary formats with no text in them worth searching
SKIP = ('.png', '.gif', '.jpg', '.jpeg', '.ico', '.svgz', '.woff', '.woff2', '.ttf', '.eot', '.otf', '.so', '.dll',
        '.dylib', '.exe', '.jnilib', '.gz', '.tgz', '.bz2', '.xz', '.7z', '.pdf', '.mp4', '.mp3')

# (pattern on the path, reason). A path inside an archive is written "outer.zip!/inner.jar!/file".
ALLOWED = [
    # --- kept on purpose
    # The old database is served on servers updated from a build that had it, while their old content uses it (step 5
    # of CWBA-525 removes it with that content). A new server has no such files, so it isn't served.
    ('*/tomcat/webapps/pentaho/WEB-INF/web.xml', 'hsqldb-legacy-databases: served only where its files exist'),
    # CDF/CDE/CDA samples belong to the legacy dashboards lane (CWBA-773): listed in CWBA-525's step 4, not changed.
    ('*/default-content/samples.zip!/public/Steel Wheels/Dashboards/*', 'CDF/CDE/CDA sample (CWBA-773)'),
    ('*/default-content/samples.zip!/public/Steel Wheels/index*.locale', 'the folder of the CDF/CDE/CDA samples (CWBA-773)'),
    ('*/default-content/samples.zip!/exportManifest.xml', 'the entries of the CDF/CDE/CDA samples (CWBA-773)'),
    # The old samples' clean-up on updated servers (CWBA-525 step 5) names what it removes: its manifest of the shipped
    # files, and the console's messages for the removal preview (Administration > Server > Maintenance > Old samples).
    ('*/WEB-INF/lib/pentaho-platform-extensions-*.jar!/org/pentaho/platform/web/legacysamples/legacy-samples-manifest.json',
     "step 5's manifest of the old samples as shipped"),
    ('*/tomcat/webapps/pentaho/console/assets/admin-*.js', "the console's Old samples messages (the admin pages only)"),
    # --- libraries: their own names, not the server's samples
    ('*/classic-extensions-sampledata-*.jar', "Pentaho Reporting's Sample Data data source (an engine module)"),
    ('*/classic-extensions-sampledata-*.jar!/*', "Pentaho Reporting's Sample Data data source (an engine module)"),
    ('*/classic-core-*.jar!/*/config-description.xml', "Pentaho Reporting: the Sample Data module's settings"),
    ('*/classic-extensions-mondrian-*.jar!/sql/sampledata.*', "Pentaho Reporting's Mondrian module test database"),
    ('*/actionsequence-dom-*.jar!/*', 'action sequence library: an example data source name'),
    ('*/kettle-engine-*.jar!/org/pentaho/di/trans/steps/olapinput/OlapInputMeta.class', 'PDI OLAP Input: its default'),
    ('*/mondrian-*.jar!/META-INF/maven/*', "Mondrian's build file"),
    ('*/poi-ooxml-*.jar!/org/apache/poi/schemas/*', 'OOXML schema: the drawing type CT_SampleData'),
    # --- old code and pages that name them, left for a clean-up of their own (listed in CWBA-525's step 4)
    ('*/pentaho-platform-core-*.jar!/org/pentaho/platform/uifoundation/contentgen/ChartContentGenerator.class',
     'legacy chart content generator, queries SampleData'),
    ('*/pentaho-platform-extensions-*.jar!/org/pentaho/platform/plugin/action/jfreereport/JFreeReportGeneratorComponent.class',
     'legacy JFreeReport generator, names SampleData'),
    ('*/pentaho-platform-extensions-*.jar!/META-INF/maven/*', 'the build file: depends on classic-extensions-sampledata'),
    ('*/pentaho-solutions/system/common-ui/resources/chartseriescolor/mdx.json', 'common-ui: chart colours example'),
]


def allowed(path):
    for i, (pattern, _) in enumerate(ALLOWED):
        if fnmatch.fnmatchcase(path, pattern):
            return i
    return None


def search(archive, prefix, hits):
    for name in archive.namelist():
        if name.endswith('/'):
            continue
        path = prefix + name
        lower = name.lower()
        # the path itself: a file or folder named after the old samples
        if OLD.search(name.encode('utf-8')):
            hits.append((path, 'path', name.rsplit('/', 1)[-1]))
        if lower.endswith(ARCHIVES) or '.zip.' in lower.rsplit('/', 1)[-1]:
            try:
                inner = zipfile.ZipFile(io.BytesIO(archive.read(name)))
            except zipfile.BadZipFile:
                continue
            search(inner, path + '!/', hits)
            continue
        if lower.endswith(SKIP):
            continue
        data = archive.read(name)
        m = OLD.search(data)
        if m:
            hits.append((path, 'text', m.group(0).decode('latin-1')))
        if not prefix and any(fnmatch.fnmatchcase(path, p) for p in USER_FILES):
            u = USERS.search(data)
            if u:
                hits.append((path, 'user', u.group(0).decode('latin-1')))


def main():
    if len(sys.argv) != 2:
        sys.exit(__doc__)
    hits = []
    with zipfile.ZipFile(sys.argv[1]) as z:
        search(z, '', hits)
    used, bad = set(), []
    for path, kind, what in hits:
        i = allowed(path)
        if i is None:
            bad.append((path, kind, what))
        else:
            used.add(i)
    for path, kind, what in bad:
        print(f"{path}: {kind} {what!r}")
    stale = [ALLOWED[i] for i in range(len(ALLOWED)) if i not in used]
    for pattern, reason in stale:
        print(f"ALLOWED entry matches nothing any more, remove it: {pattern} ({reason})")
    if bad or stale:
        print(f"{len(bad)} files still have the old samples; {len(stale)} stale ALLOWED entries.")
        sys.exit(1)
    print(f"No old samples in {sys.argv[1]} ({len(hits)} allowed matches).")


if __name__ == '__main__':
    main()
