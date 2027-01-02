#!/usr/bin/env python3
# SPDX-FileCopyrightText: 2027 CrossWalk Data
# SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary
"""Tests for check-licences.py (CWBA-991, CWBA-1561), on jars and a zip made up for the purpose.

    python3 .github/test_check_licences.py
"""
import importlib.util
import io
import os
import subprocess
import sys
import tempfile
import unittest
import zipfile

HERE = os.path.dirname(os.path.abspath(__file__))
SCRIPT = os.path.join(HERE, 'check-licences.py')
spec = importlib.util.spec_from_file_location('check_licences', SCRIPT)
cl = importlib.util.module_from_spec(spec)
spec.loader.exec_module(cl)

BSL = cl.BSL_NAME
APACHE = '<licenses><license><name>Apache License, Version 2.0</name></license></licenses>'


def jar(group=None, artifact=None, version=None, licences='', files=None, manifest=None):
    buf = io.BytesIO()
    with zipfile.ZipFile(buf, 'w') as z:
        if group:
            base = 'META-INF/maven/%s/%s/' % (group, artifact)
            z.writestr(base + 'pom.properties', 'groupId=%s\nartifactId=%s\nversion=%s\n' % (group, artifact, version))
            z.writestr(base + 'pom.xml', '<project><groupId>%s</groupId><artifactId>%s</artifactId><version>%s</version>'
                       '%s</project>' % (group, artifact, version, licences))
        if manifest:
            z.writestr('META-INF/MANIFEST.MF', manifest)
        for n, text in (files or {}).items():
            z.writestr(n, text)
    return buf.getvalue()


class CheckJar(unittest.TestCase):
    def test_pentaho_11_refused(self):
        p = cl.check_jar('lib/pentaho-platform-core-11.1.0.0-SNAPSHOT.jar',
                         jar('org.pentaho', 'pentaho-platform-core', '11.1.0.0-SNAPSHOT', APACHE))
        self.assertEqual(1, len(p))
        self.assertIn('Pentaho 11.x', p[0])
        self.assertIn('org.pentaho:pentaho-platform-core:11.1.0.0-SNAPSHOT', p[0])

    def test_pentaho_group_variants_11_refused(self):
        for g in ('pentaho', 'pentaho-kettle', 'org.pentaho.reporting.library', 'org.pentaho.helix.patched'):
            self.assertTrue(cl.check_jar('x.jar', jar(g, 'a', '11.0.0.0-237')), g)

    def test_pentaho_10_1_allowed(self):
        self.assertEqual([], cl.check_jar('lib/pentaho-platform-core-10.1.0.0-317.jar',
                                          jar('org.pentaho', 'pentaho-platform-core', '10.1.0.0-317', APACHE)))
        self.assertEqual([], cl.check_jar('x.jar', jar('org.pentaho.helix.patched', 'mondrian', '10.1.0.0-317')))

    def test_other_group_11_allowed(self):
        # only Pentaho's 11.x is refused; another project's version 11 is not
        self.assertEqual([], cl.check_jar('x.jar', jar('org.eclipse.jetty', 'jetty-server', '11.0.20', APACHE)))
        self.assertEqual([], cl.check_jar('x.jar', jar('org.pentahoish', 'a', '11.0')))

    def test_pentaho_11_by_file_name_without_maven_metadata(self):
        p = cl.check_jar('lib/pentaho-metadata-11.1.0.0-SNAPSHOT.jar', jar())
        self.assertEqual(1, len(p))
        self.assertIn('Pentaho 11.x', p[0])
        self.assertEqual([], cl.check_jar('lib/pentaho-metadata-10.1.0.0-317.jar', jar()))

    def test_bsl_licence_file_refused(self):
        for f in ('META-INF/LICENSE', 'META-INF/LICENSE.txt', 'LICENSE', 'LICENSE.md', 'META-INF/license.txt'):
            p = cl.check_jar('lib/foo-1.0.jar', jar(files={f: BSL + ' 1.1\n\nLicensor: X'}))
            self.assertEqual(1, len(p), f)
            self.assertIn(BSL, p[0])
            self.assertIn(f, p[0])

    def test_bsl_pom_licence_refused(self):
        p = cl.check_jar('lib/foo-1.0.jar', jar('com.example', 'foo', '1.0',
                                                 '<licenses><license><name>' + BSL + ' 1.1</name>'
                                                 '</license></licenses>'))
        self.assertEqual(1, len(p))
        self.assertIn(BSL, p[0])

    def test_bsl_in_other_file_is_not_a_licence(self):
        # a class or notice file that mentions the name is not the jar's licence
        self.assertEqual([], cl.check_jar('x.jar', jar(files={'docs/README': 'not the ' + BSL})))

    def test_apache_allowed(self):
        self.assertEqual([], cl.check_jar('lib/commons-lang3-3.14.0.jar', jar(
            'org.apache.commons', 'commons-lang3', '3.14.0', APACHE,
            files={'META-INF/LICENSE.txt': 'Apache License\nVersion 2.0, January 2004'})))

    def test_proprietary_still_refused(self):
        p = cl.check_jar('x.jar', jar('com.example', 'x', '1.0',
                                      '<licenses><license><name>Pentaho Proprietary License</name></license></licenses>'))
        self.assertEqual(1, len(p))
        self.assertIn('Proprietary', p[0])
        p = cl.check_jar('x.jar', jar(manifest='Manifest-Version: 1.0\nBundle-License: Proprietary\n'))
        self.assertEqual(1, len(p))

    def test_refused_by_name_still_refused(self):
        p = cl.check_jar('lib/pentaho-mongodb-plugin-10.1.0.0-317.jar', jar())
        self.assertEqual(1, len(p))
        self.assertIn('CWBA-991', p[0])

    def test_several_reasons_each_named(self):
        p = cl.check_jar('lib/p-11.1.0.0.jar', jar('org.pentaho', 'p', '11.1.0.0',
                                                    files={'LICENSE.txt': BSL + ' 1.1'}))
        self.assertEqual(2, len(p))
        for line in p:
            self.assertTrue(line.startswith('lib/p-11.1.0.0.jar: '), line)


class Main(unittest.TestCase):
    def run_on(self, jars):
        with tempfile.TemporaryDirectory() as d:
            path = os.path.join(d, 'server.zip')
            with zipfile.ZipFile(path, 'w') as z:
                for n, data in jars.items():
                    z.writestr(n, data)
            return subprocess.run([sys.executable, '-I', SCRIPT, path], capture_output=True, text=True)

    def test_clean_zip_passes(self):
        r = self.run_on({'pentaho-server/tomcat/webapps/pentaho/WEB-INF/lib/pentaho-platform-core-10.1.0.0-317.jar':
                         jar('org.pentaho', 'pentaho-platform-core', '10.1.0.0-317', APACHE)})
        self.assertEqual(0, r.returncode, r.stdout + r.stderr)
        self.assertIn('1 jars checked', r.stdout)

    def test_refused_zip_fails_naming_jar_and_reason(self):
        entry = 'pentaho-server/tomcat/webapps/pentaho/WEB-INF/lib/pentaho-platform-core-11.1.0.0-SNAPSHOT.jar'
        r = self.run_on({entry: jar('org.pentaho', 'pentaho-platform-core', '11.1.0.0-SNAPSHOT', APACHE),
                         'pentaho-server/lib/ok-1.0.jar': jar('com.example', 'ok', '1.0', APACHE)})
        self.assertEqual(1, r.returncode)
        self.assertIn(entry + ': Pentaho 11.x artefact', r.stdout)
        self.assertNotIn('ok-1.0.jar', r.stdout)


if __name__ == '__main__':
    unittest.main()
