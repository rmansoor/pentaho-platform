#!/usr/bin/env python3
# SPDX-FileCopyrightText: 2026 CrossWalk Data
# SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary
"""CWBA-1124: the 1.0 business samples, as the Legacy samples dialog's second set reads them.

  business-samples-manifest.py <samples packages layout> <out json>

Reads the layout the CWBA-1118 tool writes (server/<id>/samples/samples.json and the group zips' manifests) and writes,
per business, what the old first-start import (samples.zip) put on servers:
- the files, each with the SHA-256 of every version a server may have (the package's and its earlierVersions);
- the folders, deepest first, and the business folder last;
- the Mondrian catalogs and metadata models (stored as <id>.xmi), and the connection;
- the database the package declares (CWBA-1122): a server updated from a build that served it serves its files as a
  legacy database, and removing the business's 1.0 samples renames them once the connection is gone.

No user is named: the business samples ship none.

The output is committed (extensions/src/main/resources/com/crosswalkdata/helix/samples/
business-samples-1.0-manifest.json); sample-packages.yml writes it again and fails when it differs.
"""
import io, json, sys, zipfile
from pathlib import Path
from xml.etree import ElementTree


def folders_of(zip_path, business_folder):
    out = set()
    with zipfile.ZipFile(zip_path) as z:
        root = ElementTree.fromstring(z.read("exportManifest.xml"))
    for e in root.iter():
        if e.tag.endswith("ExportManifestEntity"):
            md = next((m for m in e.iter() if m.tag.endswith("EntityMetaData")), None)
            if md is not None and md.get("isFolder") == "true":
                p = "/" + e.get("path")
                if p == business_folder or p.startswith(business_folder + "/"):
                    out.add(p)
    return out


def main():
    layout, out = Path(sys.argv[1]), Path(sys.argv[2])
    sets = []
    for index_path in sorted(layout.glob("server/*/samples/samples.json")):
        samples = index_path.parent
        index = json.loads(index_path.read_text("utf-8"))
        folder = index["folder"]
        earlier = index.get("earlierVersions", {})
        files, catalogs, domains, connections = {}, [], [], []
        for p in index["pieces"]:
            kind = p["kind"]
            if kind == "file":
                files[p["path"]] = [p["sha256"]] + [h for h in earlier.get(p["path"], []) if h != p["sha256"]]
            elif kind == "catalog":
                catalogs.append(p["id"])
            elif kind == "domain":
                domains.append(p["id"] if p["id"].endswith(".xmi") else p["id"] + ".xmi")
            elif kind == "connection":
                connections.append(p["id"])
        if len(connections) != 1:
            raise SystemExit("%s: %d connections; the dialog's rules take one per business" % (index["id"], len(connections)))
        folders = set()
        for g in index["groups"]:
            folders |= folders_of(samples / g["zip"], folder)
        folders.add(folder)
        ordered = sorted(folders, key=lambda f: (-f.count("/"), f))   # deepest first, the business folder last
        sets.append({
            "package": index["id"],
            "business": index.get("business", ""),
            "files": dict(sorted(files.items())),
            "folders": ordered,
            "keep": [],
            "catalogs": sorted(catalogs),
            "domains": sorted(domains),
            "connection": connections[0],
            "users": [],
            "database": index.get("database", {}).get("name", ""),
        })
    if not sets:
        raise SystemExit("no samples.json under %s/server" % layout)
    doc = {
        "about": "CWBA-1124: the 1.0 business samples that samples.zip put on servers, per business. Written by "
                 ".github/business-samples-manifest.py from the samples packages' layout; do not edit.",
        "sets": sets,
    }
    out.write_text(json.dumps(doc, indent=2, ensure_ascii=False) + "\n", "utf-8")
    print("%s: %s" % (out, ", ".join("%s (%d files, %d folders)" % (s["package"], len(s["files"]), len(s["folders"])) for s in sets)))


if __name__ == "__main__":
    main()
