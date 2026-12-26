#!/usr/bin/env python3
# Copyright (c) 2026 CrossWalk Data. All rights reserved.
"""Fails when a test failed or errored that is not in the known-failures list, and when a listed test now passes.

usage: check-known-failures.py <known-failures.txt>   (run from the repository root after the build)
"""
import glob
import sys
import xml.etree.ElementTree as ET

known = {}
for line in open(sys.argv[1]):
    line = line.strip()
    if line and not line.startswith('#'):
        key, _, reason = line.partition('  ')
        known[key] = reason.strip()

failed, passed = set(), set()
for report in glob.glob('**/target/surefire-reports/TEST-*.xml', recursive=True):
    for case in ET.parse(report).getroot().iter('testcase'):
        name = f"{case.get('classname')}#{case.get('name')}"
        if case.find('failure') is not None or case.find('error') is not None:
            failed.add(name)
        elif case.find('skipped') is None:
            passed.add(name)

def listed(name):
    cls = name.split('#')[0]
    return name in known or f'{cls}#*' in known

unknown = sorted(n for n in failed if not listed(n))
fixed = sorted(k for k in known if not k.endswith('#*') and k in passed)
fixed += sorted(k for k in known if k.endswith('#*') and any(p.startswith(k[:-1]) for p in passed)
                and not any(f.startswith(k[:-1]) for f in failed))
print(f'{len(failed)} failing tests, {len(failed) - len(unknown)} of them known')
for n in unknown:
    print(f'NEW FAILURE: {n}')
for k in fixed:
    print(f'NOW PASSING, remove from the list: {k}')
sys.exit(1 if unknown or fixed else 0)
