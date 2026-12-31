#!/usr/bin/env python3
# SPDX-FileCopyrightText: 2026 CrossWalk Data
# SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary
"""Writes legacy-samples-manifest.json: what the old samples were (CWBA-525 step 5), for the clean-up on updated servers.

    python3 legacy_manifest.py          # from the git history of this checkout

For every file of the old samples (public/Steel Wheels, without the CDF/CDE/CDA samples in Dashboards, which the legacy
dashboards keep, CWBA-773) it lists the SHA-256 of every version that ever shipped: a server keeps the version of the
build it was installed or last updated with, and any of them is "as shipped". Locale files aren't listed: the importer
keeps them as properties of their file, not as files.

The last build that shipped the old samples is the parent of LAST (step 4, platform #469). The models, connection,
users and database the clean-up may remove are listed here too, so the server has one place to read them from.
"""
import hashlib
import json
import os
import subprocess

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = subprocess.check_output(["git", "-C", HERE, "rev-parse", "--show-toplevel"], text=True).strip()
SAMPLES = "assemblies/pentaho-samples/src/main/resources/samples/"
OLD = SAMPLES + "public/Steel Wheels/"
KEEP = "public/Steel Wheels/Dashboards"
# step 4: the commit that removed the old samples from new servers
LAST = "new servers have no SampleData or Steel Wheels"
OUT = os.path.join(ROOT, "extensions/src/main/resources/com/crosswalkdata/platform/web/legacysamples/legacy-samples-manifest.json")


def git(*args):
    return subprocess.check_output(["git", "-C", ROOT, *args])


def main():
    removed = git("log", "--format=%H", "-1", "--grep", LAST, "HEAD").decode().strip()
    if not removed:
        raise SystemExit("can't find the step 4 commit (%r) in this checkout's history" % LAST)
    last = removed + "^"
    paths = [p for p in git("ls-tree", "-r", "--name-only", last, OLD).decode().splitlines()
             if not p[len(SAMPLES):].startswith(KEEP + "/") and not p.endswith(".locale")]
    files = {}
    for p in paths:
        hashes = []
        for rev in git("log", "--format=%H", last, "--", p).decode().split():
            try:
                data = git("show", "%s:%s" % (rev, p))
            except subprocess.CalledProcessError:
                continue  # the commit that deleted it from an earlier place
            h = hashlib.sha256(data).hexdigest()
            if h not in hashes:
                hashes.append(h)
        files["/" + p[len(SAMPLES):]] = hashes
    folders = set()
    for p in files:
        parts = p.split("/")
        for i in range(3, len(parts)):
            folders.add("/".join(parts[:i]))
    manifest = {
        "about": "CWBA-525: the old samples, as shipped up to %s. Written by "
                 "assemblies/pentaho-data/tools/sample-data/legacy_manifest.py." % git("rev-parse", "--short", last).decode().strip(),
        "files": dict(sorted(files.items())),
        # deepest first, so a folder is looked at after what was in it
        "folders": sorted(folders, key=lambda f: (-f.count("/"), f)),
        "keep": ["/" + KEEP],
        "catalogs": ["SteelWheels", "SampleData"],
        "domains": ["steel-wheels.xmi"],
        "connection": "SampleData",
        "users": ["suzy", "pat", "tiffany", "bob", "joe"],
        "database": "sampledata",
    }
    os.makedirs(os.path.dirname(OUT), exist_ok=True)
    with open(OUT, "w") as f:
        json.dump(manifest, f, indent=1)
        f.write("\n")
    print("wrote %s: %d files (%d versions), %d folders" % (os.path.relpath(OUT, ROOT), len(files),
                                                           sum(len(h) for h in files.values()), len(folders)))


if __name__ == "__main__":
    main()
