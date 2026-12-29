#!/usr/bin/env python3
# Copyright (c) 2026 CrossWalk Data. All rights reserved.
"""Provenance check for a helix-10.1 branch: no code from upstream after its licence switch.

helix-10.1 is upstream 10.1 (open licence) plus our own changes. Upstream later moved to the Business
Source License. This check fails when the branch contains anything that only exists in upstream's
history after that switch.

Usage:
  scan.py --branch REF --t10 REF --pre REF --bsl SHA[,SHA...] --upstream-refs PATTERN[,PATTERN...]
          [--rebrand REF --post REF] [--json OUT]
  scan.py --added-headers --branch REF (--upstream-refs PATTERN[,PATTERN...] | --no-upstream)
          [--header-id ID] [--header-exceptions FILE] [--upstream-files FILE] [--notice-base REF] [--json OUT]

  --branch         the branch to check (for example HEAD)
  --t10            upstream's 10.1 branch (open licence)
  --pre            upstream's last commit before the licence switch
  --bsl            the commits that switched upstream to the Business Source License
  --upstream-refs  ref patterns for upstream's branches (for example refs/remotes/upstream/*)
  --rebrand        our other branch, which was built on upstream code after the switch (optional)
  --post           an upstream commit after the switch that --rebrand was imported from (with --rebrand)

Fails (exit 1) on:
  post-bsl-blob      a file whose content (blob) exists only in upstream commits after the switch,
                     at the same path
  post-bsl-patch     a commit on the branch whose patch-id equals an upstream commit after the switch,
                     unless it is a `cherry-pick -x` of an open upstream commit
  bsl-text           the text "Business Source License" in any file
  copied-whole       a file that exists in 10.1, was changed upstream after the switch, and is identical to
                     its --rebrand version, which differs from 10.1: such a file was copied whole from
                     --rebrand and carries upstream's post-switch changes under ours
Warns on:
  content-only       a blob found only after the switch, but under another path (empty or boilerplate files)
With --classes FILE (the provenance inventory, a JSON file with a "files" list of {"path", "class"}), it also reports,
as warnings for review, the files whose version on the branch is not the open one:
  class-differs      a file classed A or D-hdr (keep 10.1's version) that differs from --t10
  rename-differs     a file classed D-ns (10.1's version with our javax-to-jakarta rename, see RENAME_ROOTS) that
                     differs from --t10 after that rename
Such a file is fine when one of our own commits changed it on purpose; the list is for review, not a failure.

--added-headers checks only the files Helix added, and needs only --branch and --upstream-refs, so it also runs on
our branches that are built on upstream after the switch (where upstream's own files carry upstream's header). A file
Helix added is one that is in no upstream branch, neither now nor where our branch forked from it. Its header is its
leading comments, within its first {HEADER_LINES} lines (a licence named later, in code or a
test, is not a header). In a repository that is wholly ours, --no-upstream counts every file as one Helix added.
Fails on:
  added-upstream-header  a file Helix added whose header is upstream's: "Business Source License", or upstream's
                         file template (its copyright line names www.pentaho.com)
  added-missing-header   a file Helix added, of a type with comments ({HEADER_TYPES}), whose
                         header lacks "SPDX-License-Identifier: {HEADER_ID}" (or the identifier given with
                         --header-id, for example Apache-2.0 in our SDK repositories); the paths listed in
                         --header-exceptions (one per line, then "#" and the reason) are exempt from this check only
--upstream-files lists files under a path no upstream branch has that are upstream content all the same (a module
split into a new one, captured output of an upstream server): one per line, then "#" and their upstream source. They
are exempt from both checks. In both lists an entry that ends with "/" covers every file under that folder.
--notice-base REF also checks every file the branch changed since REF (its merge base with REF), wherever it is and
whatever the lists say. Fails on:
  removed-third-party-notice  a file whose header at REF is a third party's notice (one that names no Pentaho,
                         Hitachi, Webdetails or CrossWalk holder, or names the Apache Software Foundation, an MIT,
                         BSD, EPL, MPL, CDDL, GPL or Creative Commons licence, or a copyright holder other than
                         those), and that no longer has each line of that notice in its header (lines added around
                         them are fine). A file deleted or renamed away is not checked.
"""
import argparse
import json
import re
import subprocess
import sys

# The scan's own files contain the licence name they search for. Exactly these paths are skipped by the
# bsl-text check; any other file, in .github or elsewhere, is still checked.
BSL_TEXT_SELF = frozenset({
    '.github/provenance/scan.py',
    '.github/provenance/test_scan.py',
    '.github/workflows/provenance.yml',
})

# How far into a file its header is looked for, in lines.
HEADER_LINES = 40
# The licence identifier every file Helix added carries, and the file types that can carry it (they have comments).
HEADER_ID = 'LicenseRef-CrossWalk-Proprietary'
HEADER_TYPES = ('.java', '.js', '.mjs', '.cjs', '.jsx', '.ts', '.tsx', '.css', '.scss', '.html', '.xml', '.py', '.sh', '.bat',
                '.cmd', '.yml', '.yaml', '.properties', '.service')
# upstream's file template names its site on the copyright line; the site alone also appears in XML namespaces
UPSTREAM_HEADER = re.compile(r'Business Source License|Copyright.{0,80}https?://www\.pentaho\.com')
# Headers we may replace on files Helix added: upstream's own (Pentaho, Hitachi, Webdetails) and ours. Any other
# notice is a third party's and stays (Apache-2.0 section 4, MIT, BSD and the rest require it).
OWN_HOLDERS = re.compile(r'pentaho|hitachi|webdetails|crosswalk', re.I)
NOTICE_WORDS = re.compile(r'licen[cs]e|copyright|\(c\)|\u00a9|SPDX-', re.I)
THIRD_PARTY = re.compile(r'Apache Software Foundation|Permission is hereby granted|Redistribution and use in source|'
                         r'Eclipse Public License|Mozilla Public License|GNU General Public License|\bBSD\b|MIT License|'
                         r'Common Development and Distribution License|Creative Commons', re.I)
COPYRIGHT_LINE = re.compile(r'(?:copyright|\(c\)|\u00a9)[^\n]*\d{4}[^\n]*', re.I)
__doc__ = (__doc__.replace('{HEADER_LINES}', str(HEADER_LINES)).replace('{HEADER_ID}', HEADER_ID)
           .replace('{HEADER_TYPES}', ', '.join(t[1:] for t in HEADER_TYPES)))


def git(*args, text=True, stdin=None):
    r = subprocess.run(['git', *args], capture_output=True, text=text, input=stdin)
    if r.returncode != 0:
        raise SystemExit(f"git {' '.join(args[:3])} failed: {r.stderr if text else r.stderr.decode()}")
    return r.stdout


def refs_matching(patterns):
    out = []
    for p in patterns:
        out += [l for l in git('for-each-ref', '--format=%(refname)', p).split() if not l.endswith('/HEAD')]
    if not out:
        raise SystemExit(f'no refs match {patterns}')
    return out


def tree(ref):
    d = {}
    for line in git('ls-tree', '-r', '-z', ref).split('\0'):
        if line:
            meta, path = line.split('\t', 1)
            d[path] = meta.split()[2]
    return d


def build_index(upstream, bsl, pre, t10):
    """tainted: upstream commits after a licence-switch commit; openset: commits of 10.1 and pre-switch history;
    idx: blob -> [(commit, path)] over all upstream commits."""
    tainted = set()
    for c in bsl:
        for r in upstream:
            tainted |= set(git('rev-list', '--ancestry-path', f'{c}^..{r}').split())
    openset = set(git('rev-list', pre, t10).split())
    idx = {}
    commit = None
    for line in git('log', '--raw', '-m', '--no-abbrev', '--no-renames', '--root', '--format=C%H', *upstream).splitlines():
        if line.startswith('C'):
            commit = line[1:]
        elif line.startswith(':'):
            meta, path = line.split('\t', 1)
            blob = meta.split()[3]
            if blob != '0' * 40:
                idx.setdefault(blob, []).append((commit, path))
    return tainted, openset, idx


def patch_ids(revs):
    out = {}
    for i in range(0, len(revs), 200):
        show = git('show', '--no-color', '--format=commit %H', *revs[i:i + 200], text=False)
        pid = subprocess.run(['git', 'patch-id', '--stable'], input=show, capture_output=True).stdout.decode()
        for line in pid.splitlines():
            p, c = line.split()
            out[c] = p
    return out


# The javax packages our rename moves to jakarta (CWBA-906, D-ns).
RENAME_ROOTS = ('activation', 'jws', 'mail', 'servlet', 'transaction', 'websocket', 'ws.rs', 'xml.bind', 'xml.ws')
RENAME = re.compile(r'\bjavax\.(' + '|'.join(re.escape(r) for r in RENAME_ROOTS) + r')\b')


def class_check(a, branch):
    """Files the inventory says keep the open (10.1) version, but whose branch version is something else."""
    with open(a.classes) as f:
        files = json.load(f)['files']
    t10 = tree(a.t10)
    out = {'class-differs': [], 'rename-differs': []}
    for e in files:
        path, cls = e['path'], e['class']
        if cls not in ('A', 'D-hdr', 'D-ns') or path not in branch or path not in t10 or branch[path] == t10[path]:
            continue
        if cls == 'D-ns':
            old = git('cat-file', 'blob', t10[path], text=False).decode('utf-8', 'replace')
            new = git('cat-file', 'blob', branch[path], text=False).decode('utf-8', 'replace')
            if RENAME.sub(lambda m: 'jakarta.' + m.group(1), old) != new:
                out['rename-differs'].append(path)
        else:
            out['class-differs'].append(path)
    return out


def scan(a):
    upstream = refs_matching(a.upstream_refs.split(','))
    bsl = a.bsl.split(',')
    for c in bsl:
        for base in (a.t10, a.pre):
            if subprocess.run(['git', 'merge-base', '--is-ancestor', c, base]).returncode == 0:
                raise SystemExit(f'{c} (a licence-switch commit) is in {base}: --t10 and --pre must be open history')
    tainted, openset, idx = build_index(upstream, bsl, a.pre, a.t10)
    branch = tree(a.branch)
    res = {'branch': a.branch, 'files': len(branch), 'post-bsl-blob': [], 'post-bsl-patch': [], 'bsl-text': [],
           'copied-whole': [], 'content-only': []}
    if getattr(a, 'classes', None):
        res.update(class_check(a, branch))

    for path, blob in branch.items():
        hits = idx.get(blob)
        if not hits or any(c in openset or c not in tainted for c, _ in hits):
            continue
        if any(p == path for _, p in hits):
            res['post-bsl-blob'].append(path)
        else:
            res['content-only'].append(path)

    res['bsl-text'] = [f for f in (l.split(':', 1)[1] for l in
                       subprocess.run(['git', 'grep', '-l', '-I', 'Business Source License', a.branch],
                                      capture_output=True, text=True).stdout.splitlines())
                       if f not in BSL_TEXT_SELF]

    branch_only = [c for c in git('rev-list', '--no-merges', a.branch).split() if c not in openset]
    post_only = [c for c in tainted if c not in openset]
    bp = patch_ids(branch_only)
    pp = {v: k for k, v in patch_ids(post_only).items()}
    for c, p in bp.items():
        if p not in pp:
            continue
        msg = git('log', '-1', '--format=%B', c)
        picked = [git('rev-parse', s).strip() for s in
                  [w.split()[-1].rstrip(')') for w in msg.splitlines() if 'cherry picked from commit' in w]]
        if not any(s in openset for s in picked):
            res['post-bsl-patch'].append({'commit': c[:10], 'equals': pp[p][:10]})

    if a.rebrand:
        t10, post, ours = tree(a.t10), tree(a.post), tree(a.rebrand)
        for path, blob in branch.items():
            if path in t10 and path in post and path in ours and blob == ours[path] \
                    and t10[path] != post[path] and ours[path] != t10[path]:
                res['copied-whole'].append(path)
    return res


def leading_comments(text):
    """A file's header: its comments before the first line of content (after a #! line, an XML declaration or a doctype)."""
    out, block = [], None
    for i, line in enumerate(text.split('\n')[:HEADER_LINES]):
        s = line.strip()
        if block:
            out.append(line)
            if block in s:
                block = None
            continue
        if not s or (i == 0 and s.startswith('#!')) or s.startswith('<?xml') or s.lower().startswith('<!doctype') \
                or s.lower() == '@echo off':
            continue
        if s.startswith('/*'):
            out.append(line); block = None if '*/' in s[2:] else '*/'; continue
        if s.startswith('<!--'):
            out.append(line); block = None if '-->' in s[4:] else '-->'; continue
        if s.startswith(('//', '#', ';')) or s.upper().startswith('REM ') or s.upper() == 'REM':
            out.append(line); continue
        break
    return '\n'.join(out)


def third_party_notice(head):
    """True when a header is a third party's notice: see OWN_HOLDERS."""
    if not NOTICE_WORDS.search(head):
        return False
    if THIRD_PARTY.search(head) or not OWN_HOLDERS.search(head):
        return True
    return any(not OWN_HOLDERS.search(m.group(0)) for m in COPYRIGHT_LINE.finditer(head))


def notice_lines(head):
    """A header's lines of text, without comment markers or spacing, for comparing two headers."""
    out = []
    for line in head.split('\n'):
        t = re.sub(r'^\s*(?:/\*+!?|\*+/?|//+|#+|;+|<!--|REM\b)', '', line, flags=re.I)
        t = re.sub(r'(?:\*+/|-->)\s*$', '', t)
        t = ' '.join(t.split())
        if t.strip('*-=#/ '):
            out.append(t)
    return out


def blob_text(sha):
    data = git('cat-file', 'blob', sha, text=False)
    return None if b'\0' in data[:8000] else data.decode('utf-8', 'replace')


def removed_notices(branch, base):
    """Files the branch changed since its merge base with `base` whose third-party notice lost a line."""
    fork = git('merge-base', branch, base).strip()
    out = []
    for line in git('diff', '--no-renames', '--name-only', '--diff-filter=M', fork, branch).split('\n'):
        path = line.strip()
        if not path:
            continue
        old = blob_text(git('rev-parse', f'{fork}:{path}').strip())
        new = blob_text(git('rev-parse', f'{branch}:{path}').strip())
        if old is None or new is None:
            continue
        old_head = leading_comments(old)
        if not third_party_notice(old_head):
            continue
        kept = set(notice_lines(leading_comments(new)))
        if any(l not in kept for l in notice_lines(old_head)):
            out.append(path)
    return out


def path_list(name, need_reason=False):
    """The paths of a list file: one per line, then "#" and why; an entry ending with "/" covers a folder."""
    out = set()
    if not name:
        return out
    with open(name) as f:
        for n, line in enumerate(f, 1):
            entry, _, why = line.partition('#')
            entry = entry.strip()
            if not entry:
                continue
            if need_reason and not why.strip():
                raise SystemExit(f'{name}:{n}: {entry} names no upstream source (after "#")')
            out.add(entry)
    return out


def listed(path, entries):
    return path in entries or any(e.endswith('/') and path.startswith(e) for e in entries)


def added_headers(a):
    """Files that are in no upstream branch and carry upstream's licence name in their header."""
    # A path is upstream's when an upstream branch has it now, or had it where our branch forked from that branch
    # (upstream may have moved or removed a module since).
    upstream_paths = set()
    for r in ([] if getattr(a, 'no_upstream', False) else refs_matching(a.upstream_refs.split(','))):
        upstream_paths |= set(tree(r))
        fork = subprocess.run(['git', 'merge-base', a.branch, r], capture_output=True, text=True).stdout.strip()
        if fork:
            upstream_paths |= set(tree(fork))
    branch = tree(a.branch)
    added = sorted(p for p in branch if p not in upstream_paths and p not in BSL_TEXT_SELF)
    exempt = path_list(getattr(a, 'header_exceptions', None))
    upstream_listed = path_list(getattr(a, 'upstream_files', None), need_reason=True)
    expected = getattr(a, 'header_id', None) or HEADER_ID
    res = {'branch': a.branch, 'files': len(branch), 'added': len(added), 'header-id': expected, 'added-upstream-header': [],
           'added-missing-header': []}
    res['upstream-listed'] = 0
    for path in added:
        if listed(path, upstream_listed):
            res['upstream-listed'] += 1
            continue
        data = git('cat-file', 'blob', branch[path], text=False)
        if b'\0' in data[:8000]:
            continue  # binary
        head = leading_comments(data.decode('utf-8', 'replace'))
        if UPSTREAM_HEADER.search(head):
            res['added-upstream-header'].append(path)
        if path.endswith(HEADER_TYPES) and 'SPDX-License-Identifier: ' + expected not in head and not listed(path, exempt):
            res['added-missing-header'].append(path)
    if getattr(a, 'notice_base', None):
        res['removed-third-party-notice'] = removed_notices(a.branch, a.notice_base)
    return res


def main(argv=None):
    ap = argparse.ArgumentParser(description=__doc__.split('\n')[0])
    ap.add_argument('--added-headers', action='store_true')
    ap.add_argument('--header-exceptions')
    ap.add_argument('--header-id')
    ap.add_argument('--upstream-files')
    ap.add_argument('--notice-base')
    ap.add_argument('--branch', required=True)
    ap.add_argument('--upstream-refs')
    ap.add_argument('--no-upstream', action='store_true')
    for name in ('t10', 'pre', 'bsl'):
        ap.add_argument('--' + name)
    ap.add_argument('--rebrand')
    ap.add_argument('--post')
    ap.add_argument('--json')
    ap.add_argument('--classes')
    a = ap.parse_args(argv)
    if a.added_headers:
        if bool(a.upstream_refs) == bool(a.no_upstream):
            ap.error('--added-headers needs either --upstream-refs or --no-upstream')
        res = added_headers(a)
        if a.json:
            with open(a.json, 'w') as f:
                json.dump(res, f, indent=1)
        print(json.dumps({k: (len(v) if isinstance(v, list) else v) for k, v in res.items()}))
        checks = ('added-upstream-header', 'added-missing-header', 'removed-third-party-notice')
        for k in checks:
            for item in res.get(k, []):
                print(f'FAIL {k}: {item}')
        return 1 if any(res.get(k) for k in checks) else 0
    missing = [n for n in ('t10', 'pre', 'bsl', 'upstream_refs') if not getattr(a, n)]
    if missing:
        ap.error('the full scan needs --' + ', --'.join(missing))
    if bool(a.rebrand) != bool(a.post):
        ap.error('--rebrand and --post go together')
    res = scan(a)
    if a.json:
        with open(a.json, 'w') as f:
            json.dump(res, f, indent=1)
    failing = ('post-bsl-blob', 'post-bsl-patch', 'bsl-text', 'copied-whole')
    print(json.dumps({k: (len(v) if isinstance(v, list) else v) for k, v in res.items()}))
    for k in failing + ('content-only', 'class-differs', 'rename-differs'):
        if k not in res:
            continue
        for item in res[k][:50]:
            print(f"{'FAIL' if k in failing else 'WARN'} {k}: {item}")
    return 1 if any(res[k] for k in failing) else 0


if __name__ == '__main__':
    sys.exit(main())
