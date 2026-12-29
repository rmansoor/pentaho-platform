#!/usr/bin/env python3
# SPDX-FileCopyrightText: 2026 CrossWalk Data
# SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary
"""CWBA-1205: the server's WEB-INF/lib has no desktop UI.

    check-no-desktop-ui.py <pentaho-server-ce zip>
    check-no-desktop-ui.py --self-test

Spoon and its toolkit belong to the desktop client, not the server: kettle-ui-swt, kettle-dbdialog, SWT (any
platform), JFace, Eclipse core commands, Equinox, commons-xul-swt and pentaho-vfs-browser. A jar in
tomcat/webapps/pentaho/WEB-INF/lib fails the check when

- its file name is one of those (NAMES), or
- it holds classes of SWT, JFace, Equinox, XUL's SWT tags or the VFS browser (PACKAGES).

Step dialogs inside a Kettle plugin jar (pentaho-mongodb-plugin has some) are not flagged: Kettle loads them only in
Spoon. Kettle plugins under pentaho-solutions/system keep their own dialogs for the same reason.
"""
import io
import re
import sys
import zipfile

WEB_INF_LIB = 'tomcat/webapps/pentaho/WEB-INF/lib/'
NAMES = re.compile(r'^(kettle-ui-swt|kettle-dbdialog|org\.eclipse\.swt|org\.eclipse\.jface|org\.eclipse\.core\.commands|'
                   r'org\.eclipse\.equinox|commons-xul-swt|pentaho-vfs-browser)[-.]')
PACKAGES = ('org/eclipse/swt/', 'org/eclipse/jface/', 'org/eclipse/core/runtime/', 'org/eclipse/core/commands/',
            'org/eclipse/equinox/', 'org/pentaho/ui/xul/swt/', 'org/pentaho/vfs/ui/')


def ui_entries(data):
    try:
        with zipfile.ZipFile(io.BytesIO(data)) as j:
            return [n for n in j.namelist() if n.startswith(PACKAGES)]
    except zipfile.BadZipFile:
        return []


def problems(zip_path):
    with zipfile.ZipFile(zip_path) as z:
        entries = z.namelist()
        top = entries[0].split('/')[0] + '/'
        for entry in entries:
            path = entry[len(top):]
            if not (path.startswith(WEB_INF_LIB) and path.endswith('.jar') and '/' not in path[len(WEB_INF_LIB):]):
                continue
            jar = path[len(WEB_INF_LIB):]
            if NAMES.match(jar):
                yield f'{path} is desktop UI by its name'
            else:
                found = ui_entries(z.read(entry))
                if found:
                    yield f'{path} holds desktop UI classes ({found[0]}, {len(found)} entries)'


def jar(entries):
    buf = io.BytesIO()
    with zipfile.ZipFile(buf, 'w') as j:
        for e in entries:
            j.writestr(e, b'')
    return buf.getvalue()


def self_test():
    import os
    import tempfile
    lib = 'pentaho-server/' + WEB_INF_LIB
    cases = {
        'clean': ({lib + 'kettle-engine-11.1.jar': jar(['org/pentaho/di/trans/Trans.class']),
                   lib + 'pentaho-mongodb-plugin-11.1.jar': jar(['org/pentaho/di/ui/trans/steps/mongodbinput/D.class'])}, 0),
        'kettle-ui-swt': ({lib + 'kettle-ui-swt-11.1.0.0-SNAPSHOT.jar': jar(['x/A.class'])}, 1),
        'kettle-dbdialog': ({lib + 'kettle-dbdialog-11.1.0.0-SNAPSHOT.jar': jar(['x/A.class'])}, 1),
        'swt, any platform': ({lib + 'org.eclipse.swt.cocoa.macosx.aarch64-3.124.jar': jar(['x/A.class']),
                               lib + 'org.eclipse.swt-3.124.100.jar': jar(['about.html'])}, 2),
        'jface, commands, equinox': ({lib + 'org.eclipse.jface-3.31.0.jar': jar(['x/A.class']),
                                      lib + 'org.eclipse.core.commands-3.11.jar': jar(['x/A.class']),
                                      lib + 'org.eclipse.equinox.common-3.18.jar': jar(['x/A.class'])}, 3),
        'xul swt, vfs browser': ({lib + 'commons-xul-swt-11.1.jar': jar(['x/A.class']),
                                  lib + 'pentaho-vfs-browser-11.1.jar': jar(['x/A.class'])}, 2),
        'swt classes in another jar': ({lib + 'shaded-1.0.jar': jar(['org/eclipse/swt/SWT.class'])}, 1),
        'vfs browser classes in another jar': ({lib + 'other-1.0.jar': jar(['org/pentaho/vfs/ui/Dialog.class'])}, 1),
        'commons-xul-swing stays (CWBA-1206)': ({lib + 'commons-xul-swing-11.1.jar': jar(['org/pentaho/ui/xul/swing/A.class'])}, 0),
        'a Kettle plugin folder': ({'pentaho-server/pentaho-solutions/system/kettle/plugins/x/x-ui-1.jar':
                                    jar(['org/eclipse/swt/SWT.class'])}, 0)}
    for label, (jars, expected) in cases.items():
        with tempfile.TemporaryDirectory() as d:
            path = os.path.join(d, 'z.zip')
            with zipfile.ZipFile(path, 'w') as z:
                z.writestr('pentaho-server/start-pentaho.sh', '')
                for n, data in jars.items():
                    z.writestr(n, data)
            got = len(list(problems(path)))
            assert got == expected, f'{label}: {got} problem(s), expected {expected}'
    print(f'check-no-desktop-ui self-test: {len(cases)} cases ok')


def main():
    if sys.argv[1:] == ['--self-test']:
        return self_test()
    if len(sys.argv) != 2:
        sys.exit(__doc__)
    found = list(problems(sys.argv[1]))
    for p in found:
        print(f'::error title=Desktop UI::{p}')
    if found:
        sys.exit(f'{len(found)} desktop UI jar(s) in WEB-INF/lib (CWBA-1205): Spoon and SWT belong to the desktop client')
    print('No desktop UI in WEB-INF/lib')


if __name__ == '__main__':
    main()
