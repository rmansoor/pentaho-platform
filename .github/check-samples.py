#!/usr/bin/env python3
# SPDX-FileCopyrightText: 2026 CrossWalk Data
# SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary
"""Checks that no sample transformation or job defines a database connection (CWDI-231, CWDI-339).

The samples' connections have one definition, in exportManifest.xml. Transformations and jobs only name them.

  check-samples.py                    the samples in this checkout (assemblies/pentaho-samples)
  check-samples.py <zip or .hpk>...   the samples a new server imports from a built server zip or a plugin package:
                                      every .ktr and .kjb in the zips under a default-content folder (the server's
                                      system/default-content, a package's server/default-content, such as the Legacy
                                      dashboards' CDF, CDE and CDA samples, CWBA-773, and a samples package's
                                      server/samples, CWBA-1118), and the samples folders of the Kettle plugins under
                                      system/pipelines/plugins (CWDI-370)
"""
import io
import sys
import xml.etree.ElementTree as ET
import zipfile
from pathlib import Path

SAMPLES = Path(__file__).resolve().parent.parent / "assemblies/pentaho-samples/src/main/resources/samples"
KINDS = (".ktr", ".kjb")


def defined(source):
    """Names of the connections a file defines: <connection> elements with a <name>, directly under the root."""
    return [c.findtext("name") for c in ET.parse(source).getroot().findall("connection") if c.find("name") is not None]


def report(bad, count, where):
    for path, names in bad.items():
        print(f"{path} defines {', '.join(map(str, names))}. Remove the definition; the step only needs the name.")
    if bad:
        sys.exit(1)
    print(f"{count} sample transformations and jobs in {where}: none defines a connection.")


def check_checkout():
    files = sorted(p for p in SAMPLES.rglob("*") if p.suffix in KINDS)
    if not files:
        sys.exit(f"No sample transformations or jobs in {SAMPLES}: has the folder moved?")
    report({p.relative_to(SAMPLES): names for p in files if (names := defined(p))}, len(files), SAMPLES)


# CWBA-1118: a samples package imports the zips of its server/samples folder
IMPORTED = ("/default-content/", "/server/samples/")


def walk(archive, prefix, found):
    """Every sample .ktr and .kjb: inside a default-content zip or in a Kettle plugin's samples folder. A
    default-content zip can carry a date after .zip."""
    for name in archive.namelist():
        lower = name.lower()
        if lower.endswith(KINDS):
            if prefix or any(part in "/" + lower for part in IMPORTED) or (
                    "/system/pipelines/plugins/" in "/" + lower and "/samples/" in lower):
                found[prefix + name] = archive.read(name)
        elif (lower.endswith(".zip") or ".zip." in lower.rsplit("/", 1)[-1]) and (
                prefix or any(part in "/" + lower for part in IMPORTED)):
            try:
                inner = zipfile.ZipFile(io.BytesIO(archive.read(name)))
            except zipfile.BadZipFile:
                continue
            with inner:
                walk(inner, f"{prefix}{name}!/", found)


def check_zip(path):
    found = {}
    with zipfile.ZipFile(path) as archive:
        walk(archive, "", found)
    bad = {name: names for name, data in sorted(found.items()) if (names := defined(io.BytesIO(data)))}
    report(bad, len(found), Path(path).name)


def main():
    if len(sys.argv) > 1:
        for path in sys.argv[1:]:
            check_zip(path)
    else:
        check_checkout()


if __name__ == "__main__":
    main()
