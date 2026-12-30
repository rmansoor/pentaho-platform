#!/usr/bin/env python3
# Copyright (c) 2026 CrossWalk Data. All rights reserved.
"""Fails when a jar the build took from the helix-10.1 dependency registry differs from its pinned sha256, or is missing.

usage: check-registry-pins.py [--allow-missing] <registry-pins.txt>   (run after the build; reads the local Maven repository,
       $MAVEN_REPO or ~/.m2/repository). A pin may name a classifier: group:artifact:version:tests.
--allow-missing: a pin whose jar is not in the repository is reported but does not fail (a build that skipped modules).
"""
import hashlib
import os
import sys

args = [a for a in sys.argv[1:] if a != '--allow-missing']
allow_missing = len(args) != len(sys.argv) - 1
repo = os.environ.get('MAVEN_REPO') or os.path.expanduser('~/.m2/repository')
bad = []
n = 0
for line in open(args[0]):
    line = line.split('#', 1)[0].strip()
    if not line:
        continue
    gav, sha = line.split()
    parts = gav.split(':')
    group, artifact, version = parts[:3]
    classifier = '-' + parts[3] if len(parts) > 3 else ''
    path = os.path.join(repo, group.replace('.', '/'), artifact, version, '%s-%s%s.jar' % (artifact, version, classifier))
    n += 1
    if not os.path.isfile(path):
        if allow_missing:
            print('not resolved in this build: %s' % gav)
        else:
            bad.append('MISSING  %s: the build did not resolve it (remove the pin if it is no longer used)' % gav)
        continue
    actual = hashlib.sha256(open(path, 'rb').read()).hexdigest()
    if actual != sha:
        bad.append('CHANGED  %s: sha256 %s, pinned %s' % (gav, actual, sha))
print('%d pinned registry jars checked, %d problem(s)' % (n, len(bad)))
for b in bad:
    print(b)
sys.exit(1 if bad else 0)
