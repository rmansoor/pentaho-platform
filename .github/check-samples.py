#!/usr/bin/env python3
"""Checks that no sample transformation or job defines a database connection (CWDI-231).

The samples' connections have one definition, in exportManifest.xml. Transformations and jobs only name them.
"""
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

SAMPLES = Path(__file__).resolve().parent.parent / "assemblies/pentaho-samples/src/main/resources/samples"


def defined(path):
    """Names of the connections the file defines: <connection> elements with a <name>, directly under the root."""
    return [c.findtext("name") for c in ET.parse(path).getroot().findall("connection") if c.find("name") is not None]


def main():
    files = sorted(p for p in SAMPLES.rglob("*") if p.suffix in (".ktr", ".kjb"))
    if not files:
        sys.exit(f"No sample transformations or jobs in {SAMPLES}: has the folder moved?")
    bad = {p.relative_to(SAMPLES): names for p in files if (names := defined(p))}
    for path, names in bad.items():
        print(f"{path} defines {', '.join(map(str, names))}. Remove the definition; the step only needs the name.")
    if bad:
        sys.exit(1)
    print(f"{len(files)} sample transformations and jobs: none defines a connection.")


if __name__ == "__main__":
    main()
