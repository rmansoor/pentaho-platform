#!/usr/bin/env python3
# SPDX-FileCopyrightText: 2026 CrossWalk Data
# SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary
"""Fails when a Pentaho Server zip (or an unpacked server folder) ships a library jar without our fixes (CWBA-400), or
the reporting plugin's stock web files instead of ours (CWBA-749), or a Tray worker plugin without its fixes (CWDI-635),
or no Plugin Manager command line for the bundled worker's plugin-sync (CWDI-636).

    check-patched-jars.py <pentaho-server-ce zip or folder>

The jars come from a Maven registry under one unchanging SNAPSHOT version, so a build can pick up the stock jar without
anyone noticing: that is how :8090 lost the JDBC protection on 2026-12-13. Every copy in the server is checked, also
those of the Kettle plugins: their class loaders prefer the plugin's own jar to the one in WEB-INF/lib. Needs javap (a
JDK) on the PATH.
"""
import fnmatch
import hashlib
import os
import re
import subprocess
import sys
import tempfile
import zipfile

CORE = 'org/pentaho/reporting/engine/classic/core/modules/'
SQL = CORE + 'misc/datafactory/sql/'
HTML = CORE + 'output/table/html/helper/'
OLAP4J = 'org/pentaho/reporting/engine/classic/extensions/datasources/olap4j/connections/'

CHARTS = 'org/pentaho/plugin/jfreereport/reportcharts/'

# The setting is read, and after the log call for "off" the method returns the chart it was given.
CHART_SETTING = re.compile(r'String org\.pentaho\.reporting\.engine\.classic\.core\.allowScriptEvaluation\n'
                           r'(?:(?!BSFManager).)*?Log\.error:\(Ljava/lang/Object;\)V\n'
                           r'\s+\d+: aload_1\n\s+\d+: areturn\n', re.DOTALL)

# The check for loops among a crosstab's columns keeps the ones it has visited, and doesn't call itself.
COLUMN_LOOPS = re.compile(r'void checkLoop\([^\n]*\n(?:(?!\n\n|Method checkLoop).)*?Method java/util/HashSet\.add:', re.DOTALL)

# jar name -> [(fix, class, text or pattern that javap -c -p must print for it)]
FIXES = {
    'classic-core': [
        ('CWBA-298 JDBC policy', SQL + 'DriverConnectionProvider', f'Method {SQL}JdbcPolicy.reason:'),
        ('CWBA-297 HTML link filter', HTML + 'WriterService', f'Method {HTML}LinkFilteringXmlWriter."<init>":'),
        ('CWBA-436 crosstabs with empty cells', 'org/pentaho/reporting/engine/classic/core/states/crosstab/DimensionNode',
         COLUMN_LOOPS),
        ('CWBA-436 crosstab values under their own column', 'org/pentaho/reporting/engine/classic/core/states/crosstab/SortedMergeCrosstabSpecification',
         'Method followRows:'),
        ('CWBA-453 no space inside an exported number', 'org/pentaho/reporting/engine/classic/core/modules/output/table/base/DefaultTextExtractor',
         'Method endsInsideWord:'),
        ('CWBA-531 a sub-report export under its own name', 'org/pentaho/reporting/engine/classic/core/states/datarow/ImportedVariablesDataRow',
         'Method org/pentaho/reporting/engine/classic/core/ParameterMapping.getName:'),
        ('CWBA-471 CSV keeps the whole value of a narrow field', 'org/pentaho/reporting/engine/classic/core/modules/output/table/csv/CSVPrinter',
         f'Method {CORE}output/table/base/DefaultTextExtractor.setWholeText:'),
        ('CWBA-1493 the PDF Creator from the report (the brand)', CORE + 'output/pageable/pdf/internal/PdfDocumentWriter',
         'String org.pentaho.reporting.engine.classic.core.modules.output.pageable.pdf.Creator'),
    ],
    'classic-extensions-olap4j': [
        ('CWBA-298 JDBC policy', OLAP4J + 'DriverConnectionProvider', f'Method {SQL}JdbcPolicy.olapReason:'),
    ],
    'classic-extensions-xpath': [
        ('CWBA-738 XPath parsing', 'org/pentaho/reporting/engine/classic/extensions/datasources/xpath/XPathTableModel',
         'javax.xml.parsers.DocumentBuilder builder(org.pentaho.reporting.libraries.base.config.Configuration)'),
    ],
    'classic-extensions-kettle': [
        ('CWBA-747 PDI data sources ask the server first', 'org/pentaho/reporting/engine/classic/extensions/datasources/kettle/AbstractKettleTransformationProducer',
         'Method org/pentaho/reporting/engine/classic/extensions/datasources/kettle/KettleRunPolicy.check:'),
    ],
    'legacy-charts': [
        ('CWBA-400 chart setting', CHARTS + 'AbstractChartExpression', CHART_SETTING),
    ],
    'libdocbundle': [
        ('CWBA-546 limit on what a report unpacks to', 'org/pentaho/reporting/libraries/docbundle/bundleloader/ZipResourceBundleLoader',
         'Method org/pentaho/reporting/libraries/docbundle/bundleloader/BundleUnpackLimit.check:'),
    ],
    'pentaho-metadata': [
        ('CWBA-339 SecurityOwner.hashCode', 'org/pentaho/metadata/model/concept/security/SecurityOwner',
         'public int hashCode();'),
    ],
    'mondrian': [
        ('CWBA-439 totals after a limited role', 'mondrian/rolap/RolapHierarchy$LimitedRollupSubstitutingMemberReader',
         'Method desubstitute:'),
        ('CWBA-547 a role is refused a cube whose limiting members no longer exist', 'mondrian/olap/RoleImpl',
         'Method isRefused:'),
    ],
    # Kettle's core, from rmansoor/pentaho-kettle. StagedPluginChanges is new with CWDI-361, so a stock jar lacks the
    # class and javap fails for it; vfsc's VFS options (CWBA-741) are the "vfsc" next to "pvfs" in getFileSystemOptions.
    'kettle-core': [
        ('CWDI-361 the Plugin Manager\'s staged changes are applied at start-up', 'org/pentaho/di/core/plugins/StagedPluginChanges',
         'public static void apply(org.pentaho.di.core.logging.LogChannelInterface);'),
        ('CWBA-741 vfsc:// files get the step\'s variables', 'org/pentaho/di/core/vfs/KettleVFSImpl',
         '// String vfsc'),
    ],
    # Kettle's engine, from rmansoor/pentaho-kettle. Both methods are new with the fix.
    'kettle-engine': [
        ('CWDI-342 shared object managers take the repository lock first', 'org/pentaho/di/shared/BaseSharedObjectsManager',
         'Method withLock:'),
        ('CWDI-342 repository shared objects take the node lock before the cache lock', 'org/pentaho/di/shared/RepositorySharedObjectsIO',
         'Method lockAll:()V'),
    ],
    # The scheduler plugin's core, from rmansoor/pentaho-scheduler-plugin. Both methods are new with the fix.
    'pentaho-scheduler-core': [
        ('CWBA-503 a failed blockout check does not lose the run', 'org/pentaho/platform/scheduler2/quartz/BlockingQuartzJob',
         'private boolean shouldFireNow(org.pentaho.platform.api.scheduler2.IBlockoutManager, org.quartz.JobExecutionContext);'),
        ('CWBA-503 a schedule deleted while the jobs are listed is left out', 'org/pentaho/platform/scheduler2/quartz/QuartzScheduler',
         'private java.util.Date getLastRun(org.quartz.JobDetail);'),
    ],
    # The Kettle PUR plugin, from rmansoor/pentaho-kettle. SharedObjectGuard is new with the fix, so a stock jar lacks
    # the class and javap fails for it.
    'pdi-pur-plugin-core': [
        ('PUR shared-object import/export rule', 'com/pentaho/repository/importexport/SharedObjectGuard',
         'applyInboundSharedObjects'),
        # CWBA-1254: an import refused for missing steps or job entries carries their plugin ids
        ('CWBA-1254 a refused transformation names its missing steps', 'com/pentaho/repository/importexport/StreamToTransNodeConverter',
         'KettleMissingPluginsException.addMissingPluginDetails:'),
        ('CWBA-1254 a refused job names its missing job entries', 'com/pentaho/repository/importexport/StreamToJobNodeConverter',
         'KettleMissingPluginsException.addMissingPluginDetails:'),
    ],
    # The reporting platform plugin, from rmansoor/pentaho-platform-plugin-reporting. The exception is new with the fix.
    'classic-core-platform-plugin': [
        ('CWBA-688 a failed report run answers an error status', 'org/pentaho/reporting/platform/plugin/ExecuteReportContentHandler',
         'org/pentaho/reporting/platform/plugin/ReportContentGenerator$ReportFailedException."<init>":'),
    ],
    # Oak's shaded Guava, rebuilt with Guava 33.7.2 by the patched-libraries workflow (CWBA-666). Nothing in it is
    # ours to find with javap, so the jar is checked by checksum (SHA256) and by the Guava it embeds.
    'oak-shaded-guava': [],
}
# jar name -> sha256 of the one published build, and the Guava version the jar must embed (CWBA-666). Drop both
# when an Oak release ships Guava 33.7.2 or newer and the server goes back to Apache's jar.
SHA256 = {
    'oak-shaded-guava': '265ad5f7f6b074eef5e219dd3b12c73a9432df03ad26b9b2a4371ebb242da94d',
}
EMBEDDED_GUAVA = {
    'oak-shaded-guava': '33.7.2-jre',
}
# where a copy must be found, so a renamed or moved jar doesn't pass by not being looked at. Most jars sit in the
# webapp's WEB-INF/lib; a platform plugin's jar ships in its plugin folder, which its class loader prefers.
PLUGIN_JAR = {
    'pentaho-scheduler-core': '*/pentaho-solutions/system/scheduler-plugin/lib/pentaho-scheduler-core-[0-9]*.jar',
    'pdi-pur-plugin-core': '*/pentaho-solutions/system/pdi-pur-plugin/pdi-pur-plugin-core-[0-9]*.jar',
    # CWBA-877: the Reporting engine is the reporting plugin's, in system/reporting/lib; none is in WEB-INF/lib
    **{name: f'*/pentaho-solutions/system/reporting/lib/{name}-[0-9]*.jar' for name in (
        'classic-core', 'classic-extensions-olap4j', 'classic-extensions-xpath', 'classic-extensions-kettle',
        'legacy-charts', 'libdocbundle', 'classic-core-platform-plugin')},
    # CWBA-885: the Kettle engine is the pipelines plugin's, in system/pipelines/lib; kettle-core stays in WEB-INF/lib
    'kettle-engine': '*/pentaho-solutions/system/pipelines/lib/kettle-engine-[0-9]*.jar',
}
REQUIRED = [PLUGIN_JAR.get(name, f'*/tomcat/webapps/pentaho/WEB-INF/lib/{name}-[0-9]*.jar') for name in FIXES]

# CWBA-689: Kettle plugin zips the server takes as built by rmansoor/pentaho-kettle, with its Guava. Each must carry
# the same Guava as the webapp; a stock zip from the registry carries an older one.
GUAVA = re.compile(r'guava-(\d[^/]*)\.jar$')
WEBAPP_GUAVA = '*/tomcat/webapps/pentaho/WEB-INF/lib/guava-[0-9]*.jar'
PLUGIN_ZIP_GUAVA = ['*/pdi-core-plugins/lib/guava-[0-9]*.jar']

# CWBA-749, CWBA-835: the reporting plugin's web files (system/reporting) come from classic-core-platform-plugin-package,
# which pentaho-platform-plugin-reporting builds from the stock upload with its own web files. The stock package has
# none of these fixes. (fix, file pattern, text the file must have or None, text it must not have or None)
REPORTING = '*/pentaho-solutions/system/reporting/'
WEB_FIXES = [
    ('CWBA-749 viewer saves with POST and the CSRF token', REPORTING + 'reportviewer/compressed/reportviewer-app.js',
     '_csrfPost', 'pentahoGet(e,"confirm='),
    ('CWBA-749 viewer saves with POST and the CSRF token', REPORTING + 'reportviewer/compressed/reportviewer-main-module.js',
     '_csrfPost', 'pentahoGet(e,"confirm='),
    ('CWBA-749 viewer saves with POST and the CSRF token', REPORTING + 'reportviewer/reportviewer.js',
     '_csrfPost', 'pentahoGet(urlSchedule'),
    ('CWBA-835 no pentaho-cdf style sheets', REPORTING + 'reportviewer/report.html', None, 'content/pentaho-cdf/'),
    ('CWBA-749 one-day browser cache', REPORTING + 'settings.xml', '<max-age>86400</max-age>', None),
]


# CWDI-635: the Tray worker plugin of the worker that comes with the server (tray/worker/plugins), from
# rmansoor/pentaho-kettle helix/11.1 through the registry (pentaho-tray-plugin zip). It is a Kettle plugin of the
# worker, not of the server, so it is checked here on its own and is not one of the server's patched libraries in
# provides.json. (fix, class, text javap -c -p must print for it)
WORKER_PLUGIN_JAR = '*/tray/worker/plugins/pentaho-tray-plugin/pentaho-tray-plugin-core-[0-9]*.jar'
WORKER_FIXES = [
    # pentaho-kettle #84: the pipeline's parameters are active before the step fields are read
    ('CWDI-617 a Table input that names a pipeline parameter', 'org/pentaho/di/plugins/tray/KettleRowOpener',
     'Method org/pentaho/di/trans/TransMeta.activateParameters:'),
    # pentaho-kettle #91/#92: the bundled worker keeps its plugins in step, with its Kettle line (CWDI-636)
    ('CWDI-636 plugin-sync for the worker that comes with the server', 'org/pentaho/di/plugins/tray/PdiPluginsCli',
     'String --kettle-line'),
]

# CWDI-636: the Plugin Manager's command line the bundled worker runs (TRAY_PLUGIN_SYNC_CLASSPATH, set by the launcher):
# the server's own, all its dependencies inside. Without it the worker offers no plugin-sync.
PLUGIN_MANAGER_JAR = 'plugin-manager/lib/helix-plugins.jar'
PLUGIN_MANAGER_MAIN = 'org/pentaho/helix/plugins/cli/Main.class'


def plugin_manager_problems(root):
    """The bundled worker's command line jar, missing or without its main class."""
    found = [p for p in names(root) if p.split('/', 1)[-1] == PLUGIN_MANAGER_JAR]
    if not found:
        return [f'no {PLUGIN_MANAGER_JAR}: the worker that comes with the server can\'t keep its plugins in step']
    problems = []
    with tempfile.TemporaryDirectory() as tmp:
        jar = os.path.join(tmp, 'helix-plugins.jar')
        for p in found:
            with open(jar, 'wb') as f:
                f.write(read_bytes(root, p))
            with zipfile.ZipFile(jar) as z:
                ok = PLUGIN_MANAGER_MAIN in z.namelist()
            print('ok' if ok else 'MISSING the command line', p, sep='\t')
            if not ok:
                problems.append(f'{p} has no {PLUGIN_MANAGER_MAIN}')
    return problems


def worker_problems(root):
    """The Tray worker plugin jars that lack a fix, or none found."""
    found = [p for p in names(root) if fnmatch.fnmatch('/' + p, WORKER_PLUGIN_JAR)]
    if not found:
        return [f'no jar matches {WORKER_PLUGIN_JAR}']
    problems = []
    with tempfile.TemporaryDirectory() as tmp:
        jar = os.path.join(tmp, 'worker.jar')
        for p in found:
            with open(jar, 'wb') as f:
                f.write(read_bytes(root, p))
            lost = []
            for fix, cls, expected in WORKER_FIXES:
                r = subprocess.run(['javap', '-c', '-p', '-cp', jar, cls.replace('/', '.')], capture_output=True, text=True)
                if r.returncode != 0 or expected not in r.stdout:
                    lost.append(fix)
            with open(jar, 'rb') as f:
                digest = hashlib.sha256(f.read()).hexdigest()[:12]
            print(('MISSING ' + ', '.join(lost)) if lost else 'ok', digest, p, sep='\t')
            problems += [f'{p} lacks {fix}' for fix in lost]
    return problems


def read_bytes(root, path):
    """A file's bytes, by its path from names()."""
    if os.path.isdir(root):
        with open(os.path.join(os.path.dirname(os.path.abspath(root)), path), 'rb') as f:
            return f.read()
    with zipfile.ZipFile(root) as z:
        return z.read(path)


def read(root, path):
    """A file's text, by its path from names()."""
    return read_bytes(root, path).decode('utf-8')


def web_problems(root):
    """The reporting web files that lack their fix, or are missing."""
    paths = list(names(root))
    problems = []
    for fix, pattern, must, must_not in WEB_FIXES:
        found = [p for p in paths if fnmatch.fnmatch('/' + p, pattern)]
        if not found:
            problems.append(f'no file matches {pattern}')
        for p in found:
            text = read(root, p)
            ok = (must is None or must in text) and (must_not is None or must_not not in text)
            print('ok' if ok else f'MISSING {fix}', p, sep='\t')
            if not ok:
                problems.append(f'{p} lacks {fix}')
    return problems


def names(root):
    """Every file path in the server zip or folder."""
    if os.path.isdir(root):
        root = os.path.abspath(root)
        for folder, _, files in os.walk(root):
            for f in files:
                yield os.path.relpath(os.path.join(folder, f), os.path.dirname(root))
    else:
        with zipfile.ZipFile(root) as z:
            yield from z.namelist()


def guava_problems(root):
    """The plugin zips whose Guava isn't the webapp's."""
    paths = ['/' + p for p in names(root) if GUAVA.search(p)]
    webapp = {GUAVA.search(p).group(1) for p in paths if fnmatch.fnmatch(p, WEBAPP_GUAVA)}
    if len(webapp) != 1:
        return [f'expected one Guava in WEB-INF/lib, found {sorted(webapp) or "none"}']
    want, problems = webapp.pop(), []
    for pattern in PLUGIN_ZIP_GUAVA:
        found = [p for p in paths if fnmatch.fnmatch(p, pattern)]
        for p in found:
            print('ok' if GUAVA.search(p).group(1) == want else 'OLD GUAVA', p[1:], sep='\t')
        if not found:
            problems.append(f'no jar matches {pattern}')
        problems += [f'{p[1:]} is not Guava {want}' for p in found if GUAVA.search(p).group(1) != want]
    return problems


def library(path):
    """The patched library a file is a copy of, or None."""
    return next((n for n in FIXES if fnmatch.fnmatch(os.path.basename(path), f'{n}-[0-9]*.jar')), None)


def copies(root):
    """(path in the server, jar bytes) for every copy of the patched libraries."""
    if os.path.isdir(root):
        root = os.path.abspath(root)
        for folder, _, files in os.walk(root):
            for f in filter(library, files):
                with open(os.path.join(folder, f), 'rb') as jar:
                    yield os.path.relpath(jar.name, os.path.dirname(root)), jar.read()
    else:
        with zipfile.ZipFile(root) as z:
            for path in filter(library, z.namelist()):
                yield path, z.read(path)


def missing(jar, name):
    """The fixes the jar doesn't have."""
    if name in SHA256:
        with open(jar, 'rb') as f:
            digest = hashlib.sha256(f.read()).hexdigest()
        if digest != SHA256[name]:
            yield f'the published build (sha256 {SHA256[name][:16]}, got {digest[:16]})'
        with zipfile.ZipFile(jar) as z:
            props = z.read('META-INF/maven/com.google.guava/guava/pom.properties').decode() \
                if 'META-INF/maven/com.google.guava/guava/pom.properties' in z.namelist() else ''
        if f'version={EMBEDDED_GUAVA[name]}' not in props.splitlines():
            yield f'Guava {EMBEDDED_GUAVA[name]} inside'
    for fix, cls, expected in FIXES[name]:
        p = subprocess.run(['javap', '-c', '-p', '-cp', jar, cls.replace('/', '.')], capture_output=True, text=True)
        found = expected.search(p.stdout) if isinstance(expected, re.Pattern) else expected in p.stdout
        if p.returncode != 0 or not found:
            yield fix


def main():
    if len(sys.argv) != 2:
        sys.exit(__doc__)
    found, problems = [], []
    with tempfile.TemporaryDirectory() as tmp:
        jar = os.path.join(tmp, 'checked.jar')
        for path, data in copies(sys.argv[1]):
            with open(jar, 'wb') as f:
                f.write(data)
            lost = list(missing(jar, library(path)))
            found.append(path)
            problems += [f'{path} lacks {fix}' for fix in lost]
            print(('MISSING ' + ', '.join(lost)) if lost else 'ok', hashlib.sha256(data).hexdigest()[:12], path, sep='\t')
    for pattern in REQUIRED:
        if not any(fnmatch.fnmatch('/' + path, pattern) for path in found):
            problems.append(f'no jar matches {pattern}')
    problems += guava_problems(sys.argv[1])
    problems += web_problems(sys.argv[1])
    problems += worker_problems(sys.argv[1])
    problems += plugin_manager_problems(sys.argv[1])
    for p in problems:
        print(f'::error title=Patched jar missing::{p}')
    if problems:
        sys.exit('The server would ship without fixes. Publish the jars and packages (patched-libraries workflow), then '
                 'build again.')
    print(f'{len(found)} jars have the fixes')


if __name__ == '__main__':
    main()
