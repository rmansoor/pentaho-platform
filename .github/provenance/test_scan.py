#!/usr/bin/env python3
# Copyright (c) 2026 CrossWalk Data. All rights reserved.
"""Tests for scan.py on a small repository made up for the purpose.

History:
  base      10.1 version of Helper.java and HelperTest.java (open licence); the 10.1 branch and the last
            commit before the switch
  switch    upstream changes the licence header to the Business Source License (the switch commit)
  later     upstream changes HelperTest.java after the switch
  rebrand   our branch, imported from `later`, adds our own line to HelperTest.java
  helix     our 10.1 branch, from base

Run: python3 .github/provenance/test_scan.py
"""
import json
import os
import subprocess
import sys
import tempfile
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import scan  # noqa: E402

OPEN = '/* Licensed under the GNU Lesser General Public License 2.1 */\n'
BSL = '/* Use of this software is governed by the Business Source License */\n'
OURS = '/* SPDX-FileCopyrightText: 2026 CrossWalk Data\n * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */\n'
TEMPLATE = '/* Copyright (C) 2026 by Upstream : http://www.pentaho.com\n * Licensed under the Apache License */\n'


def run(*args, cwd):
    subprocess.run(args, cwd=cwd, check=True, capture_output=True)


def write(root, path, text):
    full = os.path.join(root, path)
    os.makedirs(os.path.dirname(full), exist_ok=True)
    with open(full, 'w') as f:
        f.write(text)


def commit(root, msg):
    run('git', 'add', '-A', cwd=root)
    run('git', '-c', 'user.name=t', '-c', 'user.email=t@t', 'commit', '-q', '-m', msg, cwd=root)
    return subprocess.run(['git', 'rev-parse', 'HEAD'], cwd=root, capture_output=True, text=True).stdout.strip()


class ScanTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        r = self.root = self.tmp.name
        run('git', 'init', '-q', '-b', 'main', cwd=r)
        self.helper_10 = OPEN + 'class Helper { int a() { return 1; } }\n'
        self.test_10 = OPEN + 'class HelperTest { void t1() {} }\n'
        write(r, 'src/Helper.java', self.helper_10)
        write(r, 'src/HelperTest.java', self.test_10)
        self.base = commit(r, 'base')
        run('git', 'branch', 'up/10.1', cwd=r)
        run('git', 'branch', 'helix', cwd=r)
        write(r, 'src/Helper.java', BSL + 'class Helper { int a() { return 1; } }\n')
        write(r, 'src/HelperTest.java', BSL + 'class HelperTest { void t1() {} }\n')
        self.switch = commit(r, 'switch licence')
        self.test_post = BSL + 'class HelperTest { void t1() {} void upstreamLater() {} }\n'
        write(r, 'src/HelperTest.java', self.test_post)
        self.later = commit(r, 'upstream change after the switch')
        run('git', 'branch', 'up/master', cwd=r)
        run('git', 'checkout', '-q', '-b', 'rebrand', cwd=r)
        self.test_ours = self.test_post.replace('void t1() {}', 'void t1() {} void ours() {}')
        write(r, 'src/HelperTest.java', self.test_ours)
        commit(r, 'our change')
        run('git', 'checkout', '-q', 'helix', cwd=r)
        self.cwd = os.getcwd()
        os.chdir(r)

    def tearDown(self):
        os.chdir(self.cwd)
        self.tmp.cleanup()

    def scan(self, **extra):
        args = ['--branch', 'HEAD', '--t10', 'up/10.1', '--pre', self.base, '--bsl', self.switch,
                '--upstream-refs', 'refs/heads/up/*']
        for k, v in extra.items():
            args += ['--' + k, v]
        return scan.main(args)

    def test_clean_branch_passes(self):
        write(self.root, 'src/HelperTest.java', self.test_10.replace('void t1() {}', 'void t1() {} void ours() {}'))
        commit(self.root, 'our change on 10.1')
        self.assertEqual(0, self.scan(rebrand='rebrand', post=self.later))

    def test_file_copied_whole_from_rebrand_fails(self):
        # the case the copied-whole check exists for: a 10.1 test file taken whole from our other branch carries
        # upstream's post-switch method under our own change, and its header says BSL
        write(self.root, 'src/HelperTest.java', self.test_ours.replace(BSL, OPEN))
        commit(self.root, 'took the file from rebrand, fixed only the header')
        res = scan.scan(scan_args(self, rebrand='rebrand', post=self.later))
        self.assertEqual([], res['bsl-text'])
        self.assertEqual([], res['copied-whole'], 'header changed, so the blob differs from rebrand')
        # the same file copied byte for byte is caught by copied-whole even though its blob is unique
        write(self.root, 'src/HelperTest.java', self.test_ours)
        commit(self.root, 'took the file from rebrand as it is')
        res = scan.scan(scan_args(self, rebrand='rebrand', post=self.later))
        self.assertEqual(['src/HelperTest.java'], res['copied-whole'])
        self.assertEqual(1, self.scan(rebrand='rebrand', post=self.later))

    def test_post_switch_blob_fails(self):
        write(self.root, 'src/HelperTest.java', self.test_post)
        commit(self.root, 'took upstream post-switch file')
        res = scan.scan(scan_args(self))
        self.assertIn('src/HelperTest.java', res['post-bsl-blob'])
        self.assertEqual(1, self.scan())

    def test_bsl_text_fails(self):
        write(self.root, 'src/New.java', BSL + 'class New {}\n')
        commit(self.root, 'new file with the wrong header')
        res = scan.scan(scan_args(self))
        self.assertEqual(['src/New.java'], res['bsl-text'])

    def test_bsl_text_only_own_files_skipped(self):
        # the scan's own three files are skipped; the same text anywhere else in .github still fails
        for f in sorted(scan.BSL_TEXT_SELF):
            write(self.root, f, BSL)
        write(self.root, '.github/provenance/other.py', BSL)
        write(self.root, '.github/workflows/other.yml', BSL)
        write(self.root, '.github/scan.py', BSL)
        commit(self.root, 'licence text in .github')
        res = scan.scan(scan_args(self))
        self.assertEqual(['.github/provenance/other.py', '.github/scan.py', '.github/workflows/other.yml'],
                         sorted(res['bsl-text']))
        self.assertEqual(1, self.scan())

    def test_post_switch_commit_patch_fails(self):
        # the licence-switch commit itself, cherry-picked without -x: its patch-id equals an upstream commit after
        # the switch
        run('git', '-c', 'user.name=t', '-c', 'user.email=t@t', 'cherry-pick', self.switch, cwd=self.root)
        res = scan.scan(scan_args(self))
        self.assertEqual(1, len(res['post-bsl-patch']))
        self.assertEqual(1, self.scan())

    # --added-headers: files Helix added, on a branch built on upstream after the switch (rebrand)

    def added_headers(self):
        return scan.main(['--added-headers', '--branch', 'HEAD', '--upstream-refs', 'refs/heads/up/*'])

    def test_added_file_with_upstream_header_fails(self):
        run('git', 'checkout', '-q', 'rebrand', cwd=self.root)
        write(self.root, 'src/Ours.java', BSL + 'class Ours {}\n')
        commit(self.root, 'ours, with the template header')
        res = scan.added_headers(scan_ns(branch='HEAD'))
        self.assertEqual(res['added-upstream-header'], ['src/Ours.java'])
        self.assertEqual(self.added_headers(), 1)

    def test_added_file_with_our_header_passes(self):
        # upstream's own files on this branch carry upstream's header; only files Helix added are checked
        run('git', 'checkout', '-q', 'rebrand', cwd=self.root)
        write(self.root, 'src/Ours.java', OURS + 'class Ours {}\n')
        commit(self.root, 'ours, with our header')
        res = scan.added_headers(scan_ns(branch='HEAD'))
        self.assertEqual(res['added'], 1)
        self.assertEqual(res['added-upstream-header'], [])
        self.assertEqual(self.added_headers(), 0)

    def test_licence_name_below_the_header_passes(self):
        run('git', 'checkout', '-q', 'rebrand', cwd=self.root)
        body = '# notes\n' + 'x\n' * scan.HEADER_LINES + '# Business Source License\n'
        write(self.root, 'docs/notes.md', body)
        commit(self.root, 'a note that names the licence further down')
        self.assertEqual(self.added_headers(), 0)

    def test_file_upstream_removed_after_our_fork_is_not_ours(self):
        # upstream had src/Old.java where rebrand forked, then removed it: it stays upstream's file
        run('git', 'checkout', '-q', 'up/master', cwd=self.root)
        write(self.root, 'src/Old.java', BSL + 'class Old {}\n')
        commit(self.root, 'upstream adds Old')
        run('git', 'checkout', '-q', '-b', 'rebrand2', cwd=self.root)
        run('git', 'checkout', '-q', 'up/master', cwd=self.root)
        run('git', 'rm', '-q', 'src/Old.java', cwd=self.root)
        commit(self.root, 'upstream removes Old')
        run('git', 'checkout', '-q', 'rebrand2', cwd=self.root)
        self.assertEqual(scan.added_headers(scan_ns(branch='HEAD'))['added-upstream-header'], [])

    def test_added_file_without_our_header_fails(self):
        run('git', 'checkout', '-q', 'rebrand', cwd=self.root)
        write(self.root, 'src/Bare.java', 'class Bare {}\n')
        write(self.root, 'run.sh', '#!/bin/sh\necho hi\n')
        write(self.root, 'README.md', 'no header needed for this type\n')
        commit(self.root, 'ours, without a header')
        res = scan.added_headers(scan_ns(branch='HEAD'))
        self.assertEqual(res['added-missing-header'], ['run.sh', 'src/Bare.java'])
        self.assertEqual(self.added_headers(), 1)

    def test_added_file_with_upstream_template_fails(self):
        run('git', 'checkout', '-q', 'rebrand', cwd=self.root)
        write(self.root, 'src/Tmpl.java', TEMPLATE + 'class Tmpl {}\n')
        commit(self.root, 'ours, with the older template header')
        res = scan.added_headers(scan_ns(branch='HEAD'))
        self.assertEqual(res['added-upstream-header'], ['src/Tmpl.java'])

    def test_site_in_an_xml_namespace_is_not_upstreams_header(self):
        run('git', 'checkout', '-q', 'rebrand', cwd=self.root)
        spring = ('<?xml version="1.0"?>\n<!-- SPDX-FileCopyrightText: 2026 CrossWalk Data\n'
                  '     SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary -->\n'
                  '<beans xmlns:pen="http://www.pentaho.com/schema/pentaho-system"/>\n')
        write(self.root, 'plugin/plugin.spring.xml', spring)
        commit(self.root, 'a plugin descriptor with the platform namespace')
        res = scan.added_headers(scan_ns(branch='HEAD'))
        self.assertEqual(res['added-upstream-header'], [])

    def test_exceptions_cover_only_a_missing_header(self):
        run('git', 'checkout', '-q', 'rebrand', cwd=self.root)
        write(self.root, 'pom.xml', '<project/>\n')
        write(self.root, 'src/Tmpl.java', TEMPLATE + 'class Tmpl {}\n')
        commit(self.root, 'a copy of an upstream pom, and a template header')
        exc = os.path.join(self.root, 'exceptions.txt')
        with open(exc, 'w') as f:
            f.write('pom.xml  # started as a copy of an upstream pom\nsrc/Tmpl.java  # listed, but still fails\n')
        res = scan.added_headers(scan_ns(branch='HEAD', header_exceptions=exc))
        self.assertEqual(res['added-missing-header'], [])
        self.assertEqual(res['added-upstream-header'], ['src/Tmpl.java'])

    def test_no_upstream_checks_every_file(self):
        # a repository that is wholly ours: every file needs our header
        res = scan.added_headers(argparse_ns(branch='HEAD', no_upstream=True, upstream_refs=None))
        self.assertEqual(res['added'], 2)
        self.assertEqual(res['added-upstream-header'], [])
        self.assertEqual(res['added-missing-header'], ['src/Helper.java', 'src/HelperTest.java'])
        write(self.root, 'web/app.tsx', OURS + 'export const a = 1;\n')
        write(self.root, 'web/page.html', '<p>no header</p>\n')
        commit(self.root, 'web files')
        res = scan.added_headers(argparse_ns(branch='HEAD', no_upstream=True, upstream_refs=None))
        self.assertIn('web/page.html', res['added-missing-header'])
        self.assertNotIn('web/app.tsx', res['added-missing-header'])

    def test_header_id_sets_the_expected_licence(self):
        # an SDK repository of ours: Apache-2.0 instead of the proprietary identifier
        apache = '/* SPDX-FileCopyrightText: 2026 CrossWalk Data\n * SPDX-License-Identifier: Apache-2.0 */\n'
        write(self.root, 'src/Helper.java', apache + 'class Helper {}\n')
        write(self.root, 'src/HelperTest.java', OURS + 'class HelperTest {}\n')
        commit(self.root, 'headers')
        res = scan.added_headers(argparse_ns(branch='HEAD', no_upstream=True, upstream_refs=None, header_id='Apache-2.0'))
        self.assertEqual(res['added-missing-header'], ['src/HelperTest.java'])
        res = scan.added_headers(argparse_ns(branch='HEAD', no_upstream=True, upstream_refs=None))
        self.assertEqual(res['added-missing-header'], ['src/Helper.java'])

    def test_added_headers_needs_one_source_of_upstream(self):
        with self.assertRaises(SystemExit):
            scan.main(['--added-headers', '--branch', 'HEAD'])
        with self.assertRaises(SystemExit):
            scan.main(['--added-headers', '--branch', 'HEAD', '--no-upstream', '--upstream-refs', 'refs/heads/up/*'])

    def test_upstream_files_are_exempt_from_both_checks(self):
        # a module split into a new path: upstream's content and header, under a path no upstream branch has
        run('git', 'checkout', '-q', 'rebrand', cwd=self.root)
        write(self.root, 'split/Moved.java', BSL + 'class Moved {}\n')
        write(self.root, 'captured/a/body', 'Business Source License, as the server returned it\n')
        write(self.root, 'captured/b/body.xml', '<x/>\n')
        write(self.root, 'src/Ours.java', 'class Ours {}\n')
        commit(self.root, 'a split module, captured responses, one file of ours')
        lst = os.path.join(self.root, 'upstream.txt')
        with open(lst, 'w') as f:
            f.write('split/Moved.java  # src/Helper.java@up/master\ncaptured/  # responses of the upstream server\n')
        res = scan.added_headers(scan_ns(branch='HEAD', upstream_files=lst))
        self.assertEqual(res['upstream-listed'], 3)
        self.assertEqual(res['added-upstream-header'], [])
        self.assertEqual(res['added-missing-header'], ['src/Ours.java'])

    def test_upstream_entry_needs_its_source(self):
        lst = os.path.join(self.root, 'upstream.txt')
        with open(lst, 'w') as f:
            f.write('split/Moved.java\n')
        with self.assertRaises(SystemExit):
            scan.added_headers(scan_ns(branch='HEAD', upstream_files=lst))

    def test_exceptions_accept_a_folder(self):
        run('git', 'checkout', '-q', 'rebrand', cwd=self.root)
        write(self.root, 'gen/a.ts', 'export const a = 1;\n')
        write(self.root, 'gen/sub/b.ts', 'export const b = 1;\n')
        commit(self.root, 'generated sources')
        exc = os.path.join(self.root, 'exceptions.txt')
        with open(exc, 'w') as f:
            f.write('gen/  # generated\n')
        res = scan.added_headers(scan_ns(branch='HEAD', header_exceptions=exc))
        self.assertEqual(res['added-missing-header'], [])

    def test_a_licence_named_in_code_is_not_a_header(self):
        run('git', 'checkout', '-q', 'rebrand', cwd=self.root)
        write(self.root, 'web/About.test.tsx', OURS + "expect(text).toMatch(/Business Source License 1.1/);\n")
        write(self.root, 'tool/strings.py', '#!/usr/bin/env python3\n# SPDX-FileCopyrightText: 2026 CrossWalk Data\n'
              '# SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary\nPATTERN = "Business Source License"\n')
        write(self.root, 'web/i18n.ts', '// Machine translation, not reviewed.\n' + OURS + 'export const de = {};\n')
        write(self.root, 'web/index.html', '<!DOCTYPE html>\n<!-- SPDX-FileCopyrightText: 2026 CrossWalk Data\n     SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary -->\n<html></html>\n')
        commit(self.root, 'files that name the licence in code, and a note above the header')
        res = scan.added_headers(scan_ns(branch='HEAD'))
        self.assertEqual(res['added-upstream-header'], [])
        self.assertEqual(res['added-missing-header'], [])

    # --notice-base: a third party's notice stays, on any file the branch changed
    ASF = ('<!--\n  Licensed to the Apache Software Foundation (ASF) under one or more\n'
           '  contributor license agreements.  See the NOTICE file distributed with\n'
           '  this work for additional information regarding copyright ownership.\n-->\n')

    def notices(self):
        return scan.added_headers(scan_ns(branch='HEAD', notice_base='base-of-pr'))['removed-third-party-notice']

    def test_removed_third_party_notice_fails(self):
        run('git', 'checkout', '-q', 'rebrand', cwd=self.root)
        write(self.root, 'patched/pom.xml', '<?xml version="1.0"?>\n' + self.ASF + '<project/>\n')
        write(self.root, 'lib/mit.js', '// Copyright (c) 2019 Jane Doe\n// Permission is hereby granted, free of charge\nvar a;\n')
        write(self.root, 'src/Up.java', '/* Copyright (C) 2002-2017 by Hitachi Vantara : http://www.pentaho.com */\nclass Up {}\n')
        commit(self.root, 'a patched third-party pom, an MIT file, an upstream file')
        run('git', 'branch', 'base-of-pr', cwd=self.root)
        # the PR replaces all three headers with ours
        write(self.root, 'patched/pom.xml', '<?xml version="1.0"?>\n<!-- SPDX-FileCopyrightText: 2026 CrossWalk Data\n'
              '     SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary -->\n<project/>\n')
        write(self.root, 'lib/mit.js', OURS + 'var a;\n')
        write(self.root, 'src/Up.java', OURS + 'class Up {}\n')
        commit(self.root, 'headers replaced')
        self.assertEqual(['lib/mit.js', 'patched/pom.xml'], self.notices())
        self.assertEqual(1, scan.main(['--added-headers', '--branch', 'HEAD', '--upstream-refs', 'refs/heads/up/*',
                                       '--notice-base', 'base-of-pr']))
        # put back, with our lines added above: fine; an edited notice line still fails
        write(self.root, 'patched/pom.xml', '<?xml version="1.0"?>\n<!-- Changed by CrossWalk Data: one version -->\n'
              + self.ASF + '<project/>\n')
        write(self.root, 'lib/mit.js', '// Copyright (c) 2019 Jane Doe\n// Permission is hereby granted\nvar a;\n')
        commit(self.root, 'notices back, one shortened')
        self.assertEqual(['lib/mit.js'], self.notices())

    def test_no_notice_base_no_notice_check(self):
        res = scan.added_headers(scan_ns(branch='HEAD'))
        self.assertNotIn('removed-third-party-notice', res)

    # --classes: files that keep 10.1's version (A, D-hdr) or get only our rename (D-ns)
    def test_class_check_reports_files_that_are_not_the_open_version(self):
        r = self.root
        run('git', 'checkout', '-q', 'up/10.1', cwd=r)
        run('git', 'checkout', '-q', '-b', 'tenone', cwd=r)
        write(r, 'web/Ns.java', OPEN + 'import javax.servlet.Filter;\nclass Ns {}\n')
        write(r, 'web/NsMore.java', OPEN + 'import javax.ws.rs.GET;\nclass NsMore {}\n')
        write(r, 'web/Keep.java', OPEN + 'class Keep {}\n')
        commit(r, '10.1 files')
        run('git', 'checkout', '-q', '-b', 'h101', cwd=r)
        write(r, 'web/Ns.java', OPEN + 'import jakarta.servlet.Filter;\nclass Ns {}\n')
        write(r, 'web/NsMore.java', OPEN + 'import jakarta.ws.rs.GET;\nclass NsMore { void more() {} }\n')
        write(r, 'web/Keep.java', OPEN + 'class Keep { int changed; }\n')
        commit(r, 'our rename, plus two more changes')
        inv = os.path.join(r, 'inventory.json')
        with open(inv, 'w') as f:
            json.dump({'files': [{'path': 'web/Ns.java', 'class': 'D-ns'}, {'path': 'web/NsMore.java', 'class': 'D-ns'},
                                 {'path': 'web/Keep.java', 'class': 'D-hdr'}, {'path': 'src/Helper.java', 'class': 'A'}]}, f)
        res = scan.class_check(argparse_ns(classes=inv, t10='tenone'), scan.tree('HEAD'))
        self.assertEqual(res['rename-differs'], ['web/NsMore.java'])
        self.assertEqual(res['class-differs'], ['web/Keep.java'])

    def test_full_scan_still_needs_its_arguments(self):
        with self.assertRaises(SystemExit):
            scan.main(['--branch', 'HEAD', '--upstream-refs', 'refs/heads/up/*'])


def argparse_ns(**kw):
    import argparse
    return argparse.Namespace(**kw)


def scan_ns(**kw):
    import argparse
    return argparse.Namespace(upstream_refs='refs/heads/up/*', **kw)


def scan_args(t, **extra):
    import argparse
    return argparse.Namespace(branch='HEAD', t10='up/10.1', pre=t.base, bsl=t.switch, upstream_refs='refs/heads/up/*',
                              rebrand=extra.get('rebrand'), post=extra.get('post'), json=None)

if __name__ == '__main__':
    unittest.main()
