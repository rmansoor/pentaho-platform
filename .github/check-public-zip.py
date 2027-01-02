#!/usr/bin/env python3
# SPDX-FileCopyrightText: 2026 CrossWalk Data
# SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary
"""CWBA-692: the public server zip ships no pre-installed Helix plugins.
CWBA-877: and no Reporting engine in the web application (see engine_problems).

Until plugin packages are signed (CWBA-615) and the license lock exists, the zip published to helix-rebrand-latest
must be the plain build: pentaho-solutions/system/.plugin-manager holds provides.json and trusted-keys.json (as committed) and nothing else (no bundled/
packages, no state.json, no installed/ records, no plugin-manager.properties), none of the Helix plugins that ship
as packages has a folder in pentaho-solutions/system, and provides.json is the file the Maven build wrote, byte for
byte.

    check-public-zip.py <server zip> (--provides <provides.json> | --provides-sha256 <hex>)
    check-public-zip.py --self-test
"""
import argparse
import hashlib
import re
import sys
import zipfile

TRUSTED_KEYS = 'assemblies/pentaho-solutions/src/main/resources/pentaho-solutions/system/.plugin-manager/trusted-keys.json'
PM = re.compile(r'^[^/]+/pentaho-solutions/system/\.plugin-manager/(.*)$')
SYSTEM = re.compile(r'^[^/]+/pentaho-solutions/system/([^/]+)/')
# The Helix plugins that ship as packages (.hpk) and are installed through the Plugin Manager, never built into the
# zip. Built-in Helix folders (data-access, helix-cloud-storage) are not listed.
PACKAGED = {'analytics-studio', 'studio-reporting', 'studio-dashboards', 'studio-models', 'studio-pipelines',
            'helix-sso', 'helix-tray'}

# CWBA-877 (engine plugins, rule 2): the Reporting engine is the reporting plugin's. Its 25 jars (reporting library map,
# CWBA-874) are in pentaho-solutions/system/reporting/lib and none is in the web application's WEB-INF/lib, so the server
# starts without the engine. The libraries other parts of the server use too (libbase, libloader, libformula, libfonts,
# libxml, libcss, libpixie, POI, Batik, JFree...) stay in WEB-INF/lib.
ENGINE_JAR = re.compile(
    r'(classic-core|classic-core-platform-plugin|classic-extensions(-[a-z-]+)?|legacy-charts|legacy-functions|'
    r'pentaho-report-wizard-core|wizard-core|libdocbundle|librepository|libformat|libserializer|libswing|libsparkline|'
    r'barcode4j|bsh)-\d[^/]*\.jar$')
WEBAPP_LIB = re.compile(r'^[^/]+/tomcat/webapps/pentaho/WEB-INF/lib/([^/]+)$')
REPORTING_LIB = re.compile(r'^[^/]+/pentaho-solutions/system/reporting/lib/([^/]+)$')
# jars that must be in the reporting plugin's lib (a prefix of the file name, up to the version)
ENGINE_REQUIRED = ['classic-core-', 'classic-core-platform-plugin-', 'pentaho-platform-reporting-runtime-']


# CWBA-1150: RSS Input/Output, HL7 Input and the HL7 MLLP job entries are not shipped, nor their libraries (feed4j for
# RSS, the HAPI jars for HL7). A file that uses them opens with the steps shown as a missing plugin.
REMOVED_KETTLE_PLUGIN = re.compile(r'^[^/]+/pentaho-solutions/system/pipelines/plugins/(rss-plugins|kettle-hl7-plugin)/')
REMOVED_JAR = re.compile(r'/(feed4j|hapi(-[a-z0-9]+)+)-\d[^/]*\.jar$')


def removed_problems(names):
    """The RSS and HL7 plugin folders or their libraries, anywhere in the zip (CWBA-1150)."""
    problems = set()
    for name in names:
        m = REMOVED_KETTLE_PLUGIN.match(name)
        if m:
            problems.add(f"pentaho-solutions/system/pipelines/plugins/{m.group(1)} is in the zip: removed by CWBA-1150")
        if REMOVED_JAR.search(name):
            problems.add(f"{name}: removed by CWBA-1150 (RSS and HL7 steps)")
    return sorted(problems)


# CWBA-1152: jars nothing in the server uses (CWBA-1149 inventory, group C) stay out of WEB-INF/lib. A name followed
# by its version, so a look-alike that is used (aopalliance-repackaged) doesn't match; fontbox and mvel2 only at the
# old versions, so a newer PDFBox fontbox or mvel2 can still come in.
UNUSED_JAR = re.compile(
    r'^(annogen|aopalliance|asm-attrs|castor-codegen|castor-xml-schema|enunciate-core-rt|gdata-analytics|'
    r'gdata-analytics-meta|gdata-client|gdata-client-meta|gdata-core|javacc|jaxrpc-api|jcifs|jempbox|jsonpath|kfs|'
    r'mstor|resolver|stax-api|wsdl4j-qname|xmlenc)-\d[^/]*\.jar$|^fontbox-0\.[^/]*\.jar$|^mvel2-2\.0\.[^/]*\.jar$')


def unused_problems(names):
    """The unused jars (CWBA-1152) in WEB-INF/lib."""
    out = []
    for name in names:
        w = WEBAPP_LIB.match(name)
        if w and UNUSED_JAR.match(w.group(1)):
            out.append(f"{name}: unused, dropped by CWBA-1152 (inventory CWBA-1149)")
    return out


# CWBA-1151a, CWBA-1210: jars that only one plugin uses ship in that plugin's folder, not in WEB-INF/lib (inventory
# CWBA-1149). (name, the folder it must be in, the story)
DROOLS_LIB = 'system/pipelines/plugins/kettle-drools8-plugin/lib'
# CWBA-885: the Pipelines runtime plugin's lib/: the Kettle engine, not in WEB-INF/lib (kettle-core and the base layer stay)
PIPELINES_LIB = 'system/pipelines/lib'
MOVED_JAR = [
    ('jxl', 'system/pipelines/plugins/excel-plugins/lib', 'CWBA-1151a'),
    ('castor-core', 'system/reporting/lib', 'CWBA-1151a'),
    ('castor-xml', 'system/reporting/lib', 'CWBA-1151a'),
    ('jakarta-regexp', 'system/reporting/lib', 'CWBA-1151a'),
    ('rsyntaxtextarea', 'system/reporting/lib', 'CWBA-1151a'),
    ('kettle-engine', PIPELINES_LIB, 'CWBA-885'),
    ('kettle-ui-swt', PIPELINES_LIB, 'CWBA-885'),
    ('pdi-engine-configuration-api', PIPELINES_LIB, 'CWBA-885'),
    ('pentaho-kettle-repository-locator-api', PIPELINES_LIB, 'CWBA-885'),
    ('pentaho-platform-pipelines-runtime', PIPELINES_LIB, 'CWBA-885'),
    ('drools-core', DROOLS_LIB, 'CWBA-1210'),
    ('drools-compiler', DROOLS_LIB, 'CWBA-1210'),
    ('drools-ruleunits-engine', DROOLS_LIB, 'CWBA-1210'),
]


def moved_problems(names):
    """A moved jar back in WEB-INF/lib, or missing from its plugin folder (CWBA-1151a, CWBA-1210)."""
    problems = []
    for jar, folder, story in MOVED_JAR:
        rx = re.compile(r'^' + re.escape(jar) + r'-\d[^/]*\.jar$')
        in_webapp = [n for n in names if (w := WEBAPP_LIB.match(n)) and rx.match(w.group(1))]
        in_folder = [n for n in names if re.match(r'^[^/]+/pentaho-solutions/' + re.escape(folder) + '/', n)
                     and rx.match(n.rsplit('/', 1)[-1])]
        problems += [f"{n}: {jar} ships in pentaho-solutions/{folder} ({story}), not in WEB-INF/lib" for n in in_webapp]
        if not in_folder:
            problems.append(f"pentaho-solutions/{folder} has no {jar}-<version>.jar ({story})")
    return problems


# CWBA-1204: dead Pentaho jars that nothing in the server uses (no class links to them, no file names their classes):
# the capability manager, the version checker, the Swing and HTML XUL bindings, and Doug Lea's concurrent library
# (pentaho-concurrent, and the original concurrent jar the poms already exclude). CWBA-1209: pentaho-registry, the Agile BI
# metadata registry.
DEAD_JAR = re.compile(r'^(pentaho-capability-manager|pentaho-versionchecker|commons-xul-html|commons-xul-swing|'
                      r'pentaho-concurrent|concurrent|pentaho-registry)-\d[^/]*\.jar$')


def dead_problems(names):
    """The dead jars (CWBA-1204) in WEB-INF/lib."""
    return [f"{n}: unused, removed by CWBA-1204" for n in names if (w := WEBAPP_LIB.match(n)) and DEAD_JAR.match(w.group(1))]


# CWBA-1264: the scheduler plugin ships without its retired GWT UI: nothing under resources/gwt, and its plugin.xml no
# longer names schedulerplugin.nocache.js for the old console (context "mantle").
SCHEDULER_GWT = re.compile(r'^[^/]+/pentaho-solutions/system/scheduler-plugin/resources/gwt/')
SCHEDULER_PLUGIN_XML = re.compile(r'^[^/]+/pentaho-solutions/system/scheduler-plugin/plugin\.xml$')


# CWBA-1401: plugins register only with the platform's own security-web namespace; the server build no longer rewrites
# the proprietary one (com.hitachivantara, swm:) in unpacked plugins, so a stock plugin zip coming back shows up here.
SPRING_XML = re.compile(r'^[^/]+/pentaho-solutions/system/.+\.spring\.xml$')
OLD_SECURITY_WEB = re.compile(r'hitachivantara\.com/schema/security|com\.hitachivantara\.security\.web|<swm:')


def security_web_problems(spring_files):
    """Spring files that still name the proprietary security-web namespace or classes; spring_files: {name: text}."""
    return [f"{n}: names the proprietary security-web namespace or classes; plugins must use the platform's own "
            f"(http://www.pentaho.com/schema/security-web, CWBA-1401)" for n, t in sorted(spring_files.items())
            if OLD_SECURITY_WEB.search(t)]


def scheduler_ui_problems(names, plugin_xml):
    """The scheduler's GWT UI in the zip, or its plugin.xml line (CWBA-1264); plugin_xml is that file's text or None."""
    problems = []
    if any(SCHEDULER_GWT.match(n) for n in names):
        problems.append("pentaho-solutions/system/scheduler-plugin/resources/gwt is in the zip: the retired GWT UI (CWBA-1264)")
    if plugin_xml is not None and 'schedulerplugin.nocache.js' in plugin_xml:
        problems.append("scheduler-plugin/plugin.xml still names schedulerplugin.nocache.js (CWBA-1264)")
    return problems


# CWBA-885: the plugins that use the Kettle engine, which is the Pipelines runtime plugin's (system/pipelines), say so
REQUIRES_PIPELINES = ['pdi-pur-plugin', 'pentaho-pdi-platform-plugin']
REQUIRES_PIPELINES_TAG = re.compile(r'<requires-plugin\s+id="pipelines"\s*/>')


def requires_problems(names, read):
    """A plugin of REQUIRES_PIPELINES without <requires-plugin id="pipelines"/> in its plugin.xml (CWBA-885).

    read(name) gives the file's text."""
    problems = []
    for folder in REQUIRES_PIPELINES:
        found = [n for n in names if re.match(r'^[^/]+/pentaho-solutions/system/' + re.escape(folder) + r'/plugin\.xml$', n)]
        if not found:
            problems.append(f"pentaho-solutions/system/{folder}/plugin.xml is not in the zip (CWBA-885)")
        for n in found:
            if not REQUIRES_PIPELINES_TAG.search(read(n)):
                problems.append(f'{n}: no <requires-plugin id="pipelines"/> (CWBA-885)')
    return problems


def engine_problems(names):
    """The Reporting engine jars in the web application, or missing from the reporting plugin's lib."""
    problems, in_plugin = [], []
    for name in names:
        w = WEBAPP_LIB.match(name)
        if w and ENGINE_JAR.match(w.group(1)):
            problems.append(f"{name}: the Reporting engine is the reporting plugin's (system/reporting/lib), not the web application's")
        r = REPORTING_LIB.match(name)
        if r:
            in_plugin.append(r.group(1))
    for prefix in ENGINE_REQUIRED:
        if not any(j.startswith(prefix) and j.endswith('.jar') and j[len(prefix):len(prefix) + 1].isdigit() for j in in_plugin):
            problems.append(f"pentaho-solutions/system/reporting/lib has no {prefix}<version>.jar")
    return problems


def self_test():
    """The engine check on file names, without a zip (CWBA-877)."""
    lib = 'x/tomcat/webapps/pentaho/WEB-INF/lib/'
    plugin = 'x/pentaho-solutions/system/reporting/lib/'
    good = [lib + 'libbase-11.1.0.0-SNAPSHOT.jar', lib + 'poi-5.5.1.jar', lib + 'libformula-11.1.0.0-SNAPSHOT.jar',
            plugin + 'classic-core-11.1.0.0-SNAPSHOT.jar', plugin + 'classic-core-platform-plugin-11.1.0.0-SNAPSHOT.jar',
            plugin + 'pentaho-platform-reporting-runtime-11.1.0.0-SNAPSHOT.jar']
    assert engine_problems(good) == [], engine_problems(good)
    bad = [lib + n for n in ('classic-extensions-kettle-11.1.0.0-SNAPSHOT.jar', 'bsh-2.1.1.jar', 'wizard-core-11.1.0.0-SNAPSHOT.jar',
                             'libsparkline-11.1.0.0-SNAPSHOT.jar', 'pentaho-report-wizard-core-11.1.0.0-SNAPSHOT.jar')]
    assert len(engine_problems(good + bad)) == 5, engine_problems(good + bad)
    assert len(engine_problems([n for n in good if 'platform-plugin' not in n])) == 1
    for shared in ('libbase', 'libloader', 'libformula', 'libfonts', 'libxml', 'libcss', 'libpixie', 'jfreechart',
                   'batik-svg-dom', 'poi-ooxml', 'pentaho-chartbeans', 'commons-math3'):
        assert not ENGINE_JAR.match(shared + '-1.0.jar'), shared
    k = 'x/pentaho-solutions/system/pipelines/plugins/'
    assert removed_problems([k + 'excel-plugins/excel.jar', lib + 'libbase-11.1.0.0-SNAPSHOT.jar']) == []
    assert len(removed_problems([k + 'rss-plugins/rss-plugins-impl-11.1.jar', k + 'rss-plugins/version.xml'])) == 1
    assert len(removed_problems([k + 'kettle-hl7-plugin/lib/hapi-base-2.3.jar'])) == 2
    assert len(removed_problems([lib + 'hapi-structures-v21-1.1.jar'])) == 1
    assert len(removed_problems([lib + 'feed4j-1.0.jar'])) == 1
    assert removed_problems([lib + 'hapiness-1.0.jar', lib + 'feed4jx-1.0.jar']) == []
    drop = ['annogen-0.1.0.jar', 'aopalliance-1.0.jar', 'asm-attrs-2.2.3.jar', 'castor-codegen-1.4.1.jar',
            'castor-xml-schema-1.4.1.jar', 'enunciate-core-rt-1.27.jar', 'fontbox-0.1.0.jar', 'gdata-analytics-2.1.jar',
            'gdata-analytics-meta-2.1.jar', 'gdata-client-1.41.4.jar', 'gdata-client-meta-1.0.jar', 'gdata-core-1.41.4.jar',
            'javacc-5.0.jar', 'jaxrpc-api-1.1.jar', 'jcifs-1.3.3.jar', 'jempbox-0.2.0.jar', 'jsonpath-1.0.jar',
            'kfs-0.3.jar', 'mstor-0.9.13.jar', 'resolver-20050927.jar', 'stax-api-1.0-2.jar', 'wsdl4j-qname-1.6.1.jar',
            'xmlenc-0.52.jar', 'mvel2-2.0.10.jar']
    assert len(unused_problems([lib + d for d in drop])) == 24
    kept = ['aopalliance-repackaged-3.0.6.jar', 'castor-xml-1.4.1.jar', 'castor-core-1.4.1.jar',
            'enunciate-core-annotations-1.27.jar', 'enunciate-jersey-rt-1.27.jar', 'fontbox-2.0.33.jar', 'mvel2-2.5.2.Final.jar',
            'json-path-2.9.0.jar', 'sjsxp-1.0.jar', 'pentaho-vfs-1.0.jar', 'xml-resolver-1.2.jar', 'geronimo-stax-api_1.0_spec-1.0.1.jar']
    assert unused_problems([lib + k for k in kept]) == [], unused_problems([lib + k for k in kept])
    assert unused_problems(['x/pentaho-solutions/system/pipelines/plugins/p/lib/mstor-0.9.13.jar']) == []
    sol = 'x/pentaho-solutions/'
    placed = [sol + 'system/pipelines/plugins/excel-plugins/lib/jxl-2.6.12.jar', sol + 'system/reporting/lib/castor-core-1.4.1.jar',
              sol + 'system/reporting/lib/castor-xml-1.4.1.jar', sol + 'system/reporting/lib/jakarta-regexp-1.2.jar',
              sol + 'system/reporting/lib/rsyntaxtextarea-1.3.2.jar'] + [
        sol + DROOLS_LIB + '/' + d + '-8.44.0.Final.jar' for d in ('drools-core', 'drools-compiler', 'drools-ruleunits-engine')] + [
        sol + PIPELINES_LIB + '/' + d + '-11.1.0.0-SNAPSHOT.jar' for d in ('kettle-engine', 'kettle-ui-swt',
        'pdi-engine-configuration-api', 'pentaho-kettle-repository-locator-api', 'pentaho-platform-pipelines-runtime')]
    assert moved_problems(placed + [lib + 'castor-xml-schema-1.4.1.jar']) == [], moved_problems(placed)
    assert len(moved_problems(placed + [lib + 'jxl-2.6.12.jar', lib + 'rsyntaxtextarea-1.3.2.jar'])) == 2
    assert len(moved_problems(placed[1:])) == 1  # no jxl in the Excel plugin
    assert moved_problems(placed + [sol + 'system/pipelines/plugins/pdi-core-plugins/lib/rsyntaxtextarea-1.3.2.jar']) == []
    assert len(moved_problems(placed + [lib + 'drools-core-8.44.0.Final.jar'])) == 1
    assert len(moved_problems(placed + [lib + 'kettle-engine-11.1.0.0-SNAPSHOT.jar'])) == 1
    plugins = ['x/pentaho-solutions/system/pdi-pur-plugin/plugin.xml', 'x/pentaho-solutions/system/pentaho-pdi-platform-plugin/plugin.xml']
    ok = '<plugin name="a">\n  <requires-plugin id="pipelines"/>\n</plugin>'
    assert requires_problems(plugins, lambda n: ok) == []
    assert len(requires_problems(plugins, lambda n: '<plugin name="a"></plugin>')) == 2
    assert len(requires_problems(plugins[:1], lambda n: ok)) == 1  # the other plugin is not in the zip
    assert len(requires_problems(plugins, lambda n: '<requires-plugin id="pipelines-x"/>')) == 2
    assert len(moved_problems([p for p in placed if 'kettle-ui-swt' not in p])) == 1  # not in the Pipelines plugin
    # the Kettle base layer stays in WEB-INF/lib
    assert moved_problems(placed + [lib + j for j in ('kettle-core-11.1.0.0-SNAPSHOT.jar', 'kettle-dbdialog-11.1.0.0-SNAPSHOT.jar',
                                                     'metastore-11.1.0.0-SNAPSHOT.jar', 'pdi-engine-api-11.1.0.0-SNAPSHOT.jar',
                                                     'pentaho-encryption-support-11.1.0.0-SNAPSHOT.jar')]) == []
    assert len(moved_problems([p for p in placed if 'drools-compiler' not in p])) == 1  # not in the Drools plugin
    assert moved_problems(placed + [lib + 'drools-corex-1.0.jar']) == []
    dead = ['pentaho-capability-manager-11.1.0.0-SNAPSHOT.jar', 'pentaho-versionchecker-11.1.0.0-SNAPSHOT.jar',
            'commons-xul-html-11.1.0.0-SNAPSHOT.jar', 'commons-xul-swing-11.1.0.0-SNAPSHOT.jar', 'pentaho-concurrent-1.0.0.jar',
            'concurrent-1.3.4.jar', 'pentaho-registry-11.1.0.0-SNAPSHOT.jar']
    assert len(dead_problems([lib + d for d in dead])) == 7
    alive = ['commons-xul-core-11.1.0.0-SNAPSHOT.jar', 'commons-xul-swt-11.1.0.0-SNAPSHOT.jar', 'concurrentlinkedhashmap-lru-1.4.2.jar',
             'pentaho-platform-core-11.1.0.0-SNAPSHOT.jar']
    assert dead_problems([lib + a for a in alive]) == [], dead_problems([lib + a for a in alive])
    sp = 'x/pentaho-solutions/system/scheduler-plugin/'
    clean_xml = '<external-resources>\n    <file context="requirejs">content/scheduler-plugin/resources/scheduler-plugin-require-js-cfg.js</file>\n</external-resources>'
    assert scheduler_ui_problems([sp + 'plugin.xml', sp + 'resources/messages/messages.properties'], clean_xml) == []
    assert len(scheduler_ui_problems([sp + 'resources/gwt/schedulerplugin.nocache.js'], clean_xml)) == 1
    assert len(scheduler_ui_problems([sp + 'plugin.xml'], clean_xml.replace(
        '</external-resources>', '<file context="mantle">content/scheduler-plugin/resources/gwt/schedulerplugin.nocache.js</file></external-resources>'))) == 1
    assert scheduler_ui_problems(['x/pentaho-solutions/system/other/resources/gwt/a.js'], None) == []
    own = '<beans xmlns:hsw="http://www.pentaho.com/schema/security-web"><hsw:regex-request-matcher pattern="x"/></beans>'
    assert security_web_problems({sp + 'plugin.spring.xml': own}) == []
    assert len(security_web_problems({
        sp + 'plugin.spring.xml': own.replace('http://www.pentaho.com/schema/security-web',
                                              'http://www.hitachivantara.com/schema/security/web/model/spring'),
        'x/pentaho-solutions/system/data-access/plugin.spring.xml':
            '<bean class="com.hitachivantara.security.web.impl.model.csrf.CsrfRequestSetConfigurationPojo"/>',
        'x/pentaho-solutions/system/p/plugin.spring.xml': '<swm:regex-request-matcher pattern="x"/>'})) == 3
    print('check-public-zip self-test passed')


def main():
    if sys.argv[1:] == ['--self-test']:
        self_test()
        return 0
    ap = argparse.ArgumentParser()
    ap.add_argument('zip')
    want = ap.add_mutually_exclusive_group(required=True)
    want.add_argument('--provides', help="the provides.json the Maven build wrote")
    want.add_argument('--provides-sha256', help="its SHA-256")
    a = ap.parse_args()

    expected = a.provides_sha256
    if a.provides:
        with open(a.provides, 'rb') as f:
            expected = hashlib.sha256(f.read()).hexdigest()
    expected = expected.strip().lower()

    problems, provides, folders = [], None, set()
    with zipfile.ZipFile(a.zip) as z:
        for name in z.namelist():
            s = SYSTEM.match(name)
            if s and s.group(1) in PACKAGED:
                folders.add(s.group(1))
            m = PM.match(name)
            if not m or m.group(1) == '':
                continue
            if m.group(1) == 'provides.json':
                provides = hashlib.sha256(z.read(name)).hexdigest()
            elif m.group(1) == 'trusted-keys.json':
                # CWBA-615: the signing keys the server trusts ship with it, exactly as committed in the source tree
                if z.read(name) != open(TRUSTED_KEYS, 'rb').read():
                    problems.append(f"{name} differs from {TRUSTED_KEYS}")
            else:
                problems.append(f"unexpected {name}")
    problems += [f"pentaho-solutions/system/{f} is in the zip: a Helix plugin package, installed" for f in sorted(folders)]
    with zipfile.ZipFile(a.zip) as z:
        engine = engine_problems(z.namelist())
        requires = requires_problems(z.namelist(), lambda n: z.read(n).decode('utf-8', 'replace'))
        removed = removed_problems(z.namelist())
        unused = unused_problems(z.namelist())
        moved = moved_problems(z.namelist())
        dead = dead_problems(z.namelist())
        xml = next((z.read(n).decode('utf-8', 'replace') for n in z.namelist() if SCHEDULER_PLUGIN_XML.match(n)), None)
        scheduler_ui = scheduler_ui_problems(z.namelist(), xml)
        security_web = security_web_problems({n: z.read(n).decode('utf-8', 'replace') for n in z.namelist()
                                              if SPRING_XML.match(n)})
    for e in removed:
        print(f"::error title=Removed steps in the zip (CWBA-1150)::{e}")
    problems += removed
    for e in unused:
        print(f"::error title=Unused jar in the web application (CWBA-1152)::{e}")
    problems += unused
    for e in moved:
        print(f"::error title=Jar in the wrong place (CWBA-1151a, CWBA-1210)::{e}")
    problems += moved
    for e in dead:
        print(f"::error title=Dead jar in the web application (CWBA-1204)::{e}")
    problems += dead
    for e in scheduler_ui:
        print(f"::error title=Retired scheduler UI in the zip (CWBA-1264)::{e}")
    problems += scheduler_ui
    for e in requires:
        print(f"::error title=A plugin that uses the Kettle engine doesn't require it (CWBA-885)::{e}")
    problems += requires
    for e in security_web:
        print(f"::error title=Proprietary security-web namespace in a plugin (CWBA-1401)::{e}")
    problems += security_web
    for e in engine:
        print(f"::error title=Reporting engine in the web application (CWBA-877)::{e}")
    problems += engine
    if provides is None:
        problems.append("no .plugin-manager/provides.json")
    elif provides != expected:
        problems.append(f"provides.json differs from the build's (sha256 {provides}, expected {expected})")

    for p in problems:
        print(f"::error title=Public zip (CWBA-692)::{p}")
    if problems:
        print("The public zip must ship no pre-installed plugins until signing (CWBA-615) and the license lock exist.")
        return 1
    print(f"Public zip check passed: .plugin-manager holds only provides.json (sha256 {provides}) and the committed trusted-keys.json")
    return 0


if __name__ == '__main__':
    sys.exit(main())
