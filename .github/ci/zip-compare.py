#!/usr/bin/env python3
# SPDX-FileCopyrightText: 2026 CrossWalk Data
# SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary
"""File list and per-file sha256 of a server zip, and the comparison of two zips (CWBA-1309).

usage:
  zip-compare.py manifest ZIP            print "<sha256>  <size>  <path>" for every file (the zip's top folder removed)
  zip-compare.py compare OLD.zip NEW.zip print the files only in one zip and the files whose sha256 differs; exit 1 on a difference

A jar (or war) that is only in one zip is paired with a jar of the same name without its version in the same folder, so a
version change shows as one line. For a pair of jars that differ, the entries are compared too (name and CRC, without
META-INF/MANIFEST.MF and META-INF/maven/): "same entries" means only the build metadata or the timestamps differ.
"""
import hashlib
import re
import sys
import zipfile
import io

SKIP = re.compile(r'^META-INF/(MANIFEST\.MF$|maven/)')
VERSIONED = re.compile(r'^(?P<base>.+?)-(?P<ver>\d[^/]*?)(?P<ext>\.(jar|war|zip))$')


def files(path):
    """{relative path: (sha256, size, reader)} with the top folder removed; reader() gives the bytes again"""
    z = zipfile.ZipFile(path)
    out = {}
    for i in z.infolist():
        if i.is_dir():
            continue
        name = i.filename.split('/', 1)[1] if '/' in i.filename else i.filename
        h = hashlib.sha256()
        with z.open(i) as s:
            for chunk in iter(lambda: s.read(1 << 20), b''):
                h.update(chunk)
        out[name] = (h.hexdigest(), i.file_size, (lambda i=i: z.read(i)))
    return out


def entries(data):
    try:
        z = zipfile.ZipFile(io.BytesIO(data))
    except zipfile.BadZipFile:
        return None
    return {i.filename: i.CRC for i in z.infolist() if not i.is_dir() and not SKIP.match(i.filename)}


def unversioned(path):
    folder, _, name = path.rpartition('/')
    m = VERSIONED.match(name)
    return (folder, m.group('base') + m.group('ext')) if m else None


def detail(a, b):
    ea, eb = entries(a), entries(b)
    if ea is None or eb is None:
        return 'content differs'
    if ea == eb:
        return 'same entries (only build metadata or timestamps differ)'
    only_a, only_b = set(ea) - set(eb), set(eb) - set(ea)
    changed = [k for k in set(ea) & set(eb) if ea[k] != eb[k]]
    return 'entries differ: %d only old, %d only new, %d changed (e.g. %s)' % (
        len(only_a), len(only_b), len(changed), sorted(changed or only_a or only_b)[:3])


def compare(old, new):
    a, b = files(old), files(new)
    only_a = sorted(set(a) - set(b))
    only_b = sorted(set(b) - set(a))
    lines = []
    # pair renamed (re-versioned) archives
    by_key = {}
    for p in only_b:
        k = unversioned(p)
        if k:
            by_key.setdefault(k, []).append(p)
    paired = set()
    for p in only_a:
        k = unversioned(p)
        if k and len(by_key.get(k, [])) == 1:
            q = by_key[k][0]
            paired.update((p, q))
            lines.append('renamed  %s -> %s: %s' % (p, q.rsplit('/', 1)[-1], detail(a[p][2](), b[q][2]())))
    lines += ['only old %s' % p for p in only_a if p not in paired]
    lines += ['only new %s' % p for p in only_b if p not in paired]
    for p in sorted(set(a) & set(b)):
        if a[p][0] != b[p][0]:
            lines.append('changed  %s: %s' % (p, detail(a[p][2](), b[p][2]()) if p.endswith(('.jar', '.war', '.zip')) else 'content differs'))
    print('old %s: %d files; new %s: %d files; %d same' % (old, len(a), new, len(b), sum(1 for p in set(a) & set(b) if a[p][0] == b[p][0])))
    for l in lines:
        print(l)
    if not lines:
        print('identical: same file list and the same sha256 for every file')
    return 1 if lines else 0


if __name__ == '__main__':
    if len(sys.argv) == 3 and sys.argv[1] == 'manifest':
        for p, (h, s, _) in sorted(files(sys.argv[2]).items()):
            print('%s  %d  %s' % (h, s, p))
    elif len(sys.argv) == 4 and sys.argv[1] == 'compare':
        sys.exit(compare(sys.argv[2], sys.argv[3]))
    else:
        sys.exit(__doc__)
