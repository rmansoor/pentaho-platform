#!/usr/bin/env python3
# SPDX-FileCopyrightText: 2026 CrossWalk Data
# SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary
"""Fails when a Pentaho Server zip's provides.json is missing or doesn't match the zip (CWBA-554).

    check-provides.py <pentaho-server-ce zip>

pentaho-solutions/system/.plugin-manager/provides.json states the server's Helix, platform and Kettle versions and every
copy of the libraries we patch, with its SHA-256, and the plugins that come with the server; the Plugin Manager checks
a package's requirements against it, and the Plugins page lists those plugins as coming with Helix. The build writes it
(assemblies/pentaho-server, src/build/ServerProvides.java). This checks that it names every library
check-patched-jars.py knows, that its copies and checksums are exactly the jars in the zip, and that its plugins are
exactly the plugin folders (system/<id>/plugin.xml) in the zip, leaving out plugins the Plugin Manager installed, and
that its platformDrivers are exactly the JDBC drivers in tomcat/lib, with their checksums and driver classes (CWBA-631).
"""
import io
import hashlib
import importlib.util
import json
import os
import re
import sys
import zipfile

HERE = os.path.dirname(os.path.abspath(__file__))
PROVIDES = 'pentaho-solutions/system/.plugin-manager/provides.json'
# patched outside the jars check-patched-jars.py looks into (CWBA-400)
ALSO_PATCHED = {'pdi-pur-plugin-core'}


def patched_jars():
    spec = importlib.util.spec_from_file_location('check_patched_jars', os.path.join(HERE, 'check-patched-jars.py'))
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


def problems(zip_path):
    pj = patched_jars()
    names = set(pj.FIXES) | ALSO_PATCHED
    with zipfile.ZipFile(zip_path) as z:
        entries = z.namelist()
        top = entries[0].split('/')[0] + '/'
        if top + PROVIDES not in entries:
            yield f'no {PROVIDES} in the zip'
            return
        doc = json.loads(z.read(top + PROVIDES))
        for key in ('helix', 'platform', 'kettle'):
            if not isinstance(doc.get(key), str) or not re.match(r'^\d+\.\d+', doc[key]):
                yield f'{key} is not a version: {doc.get(key)!r}'
        if doc.get('schema') != 1 or doc.get('product') != 'helix-server':
            yield f'unexpected schema or product: {doc.get("schema")!r}, {doc.get("product")!r}'
        stated = {lib['path']: lib for lib in doc.get('libraries', [])}
        unknown = {lib['name'] for lib in stated.values()} - names
        if unknown:
            yield f'names libraries we do not patch: {", ".join(sorted(unknown))}'
        actual = {}
        for entry in entries:
            path = entry[len(top):]
            if pj.library(entry) or (os.path.basename(entry).startswith('pdi-pur-plugin-core-') and entry.endswith('.jar')):
                actual[path] = hashlib.sha256(z.read(entry)).hexdigest()
        for name in sorted(names):
            if not any(lib['name'] == name for lib in stated.values()):
                yield f'does not name {name}'
        for path, sha in sorted(actual.items()):
            if path not in stated:
                yield f'leaves out {path}'
            elif stated[path]['sha256'] != sha:
                yield f'has the wrong checksum for {path}'
            elif not path.endswith(f'{stated[path]["name"]}-{stated[path]["version"]}.jar'):
                yield f'has the wrong name or version for {path}'
        for path in sorted(set(stated) - set(actual)):
            yield f'names {path}, which is not in the zip'
        for p in plugin_problems(doc, entries, top):
            yield p
        for p in driver_problems(doc, z, entries, top):
            yield p


def driver_classes(data):
    """The driver classes a jar's META-INF/services/java.sql.Driver names, or None when it has none."""
    try:
        with zipfile.ZipFile(io.BytesIO(data)) as j:
            if 'META-INF/services/java.sql.Driver' not in j.namelist():
                return None
            text = j.read('META-INF/services/java.sql.Driver').decode('utf-8', 'replace')
    except zipfile.BadZipFile:
        return None
    return [c for c in (re.sub(r'#.*', '', line).strip() for line in text.splitlines()) if c]


def driver_problems(doc, z, entries, top):
    """provides.json's platformDrivers against the JDBC drivers in the zip's tomcat/lib (CWBA-631)."""
    stated = doc.get('platformDrivers')
    if not isinstance(stated, list):
        yield f'has no list of platformDrivers: {stated!r}'
        return
    stated = {d.get('path'): d for d in stated}
    actual = {}
    for entry in entries:
        path = entry[len(top):]
        if path.startswith('tomcat/lib/') and path.endswith('.jar') and path.count('/') == 2:
            data = z.read(entry)
            classes = driver_classes(data)
            if classes is not None:
                actual[path] = (hashlib.sha256(data).hexdigest(), classes)
    for path, (sha, classes) in sorted(actual.items()):
        d = stated.get(path)
        if d is None:
            yield f'platformDrivers leaves out {path}'
        elif d.get('sha256') != sha:
            yield f'platformDrivers has the wrong checksum for {path}'
        elif sorted(d.get('classes') or []) != sorted(classes):
            yield f'platformDrivers has the wrong driver classes for {path}'
        elif not path.endswith(f'{d.get("name")}-{d.get("version")}.jar'):
            yield f'platformDrivers has the wrong name or version for {path}'
    for path in sorted(set(stated) - set(actual)):
        yield f'platformDrivers names {path}, which is not a driver in the zip\'s tomcat/lib'


def plugin_problems(doc, entries, top):
    """provides.json's plugins against the zip's system/<id>/plugin.xml folders, Plugin Manager installs left out."""
    system = top + 'pentaho-solutions/system/'
    folders, installed = set(), set()
    for entry in entries:
        if not entry.startswith(system):
            continue
        parts = entry[len(system):].split('/')
        if len(parts) == 2 and parts[1] == 'plugin.xml':
            folders.add(parts[0])
        elif len(parts) >= 3 and parts[0] == '.plugin-manager' and parts[1] == 'installed' and parts[2]:
            installed.add(parts[2])
    stated = doc.get('plugins')
    if not isinstance(stated, list) or not all(isinstance(p, str) for p in stated):
        yield f'has no list of plugins: {stated!r}'
        return
    shipped = folders - installed
    for p in sorted(shipped - set(stated)):
        yield f'leaves out the plugin {p}, which comes with the server (the Plugins page would say "Added outside the Plugin Manager")'
    for p in sorted(set(stated) - shipped):
        yield f'names the plugin {p}, which is not in the zip'


def main():
    if len(sys.argv) != 2:
        sys.exit(__doc__)
    found = list(problems(sys.argv[1]))
    for p in found:
        print(f'::error title=provides.json::{PROVIDES} {p}')
    if found:
        sys.exit(f'{len(found)} problem(s) with {PROVIDES}')
    print(f'{PROVIDES} matches the zip')


if __name__ == '__main__':
    main()
