#!/usr/bin/env python3
"""CWBA-692: the public server zip ships no pre-installed Helix plugins.

Until plugin packages are signed (CWBA-615) and the license lock exists, the zip published to helix-rebrand-latest
must be the plain build: pentaho-solutions/system/.plugin-manager holds provides.json and trusted-keys.json (as committed) and nothing else (no bundled/
packages, no state.json, no installed/ records, no plugin-manager.properties), none of the Helix plugins that ship
as packages has a folder in pentaho-solutions/system, and provides.json is the file the Maven build wrote, byte for
byte.

    check-public-zip.py <server zip> (--provides <provides.json> | --provides-sha256 <hex>)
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


def main():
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
