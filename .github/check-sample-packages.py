#!/usr/bin/env python3
# SPDX-FileCopyrightText: 2026 CrossWalk Data
# SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary
"""Checks the samples packages (CWBA-1118) against the samples they come from, independently of the code that built them.

  check-sample-packages.py <layout dir or zip> [<samples dir>]     (default: assemblies/pentaho-samples/src/main/resources/samples)
  check-sample-packages.py <package .hpk>... --hpk                  the same checks on built packages, without the samples

For each package (server/<id>/samples and manifests/<id>/helix-plugin.json in a layout; the .hpk itself with --hpk):
  - plugin.xml is a bare <plugin name="<id>"/>, so the Plugin Manager's health check sees the package load;
  - helix-plugin.json names the package's id, and samples.json too;
  - every group zip has an exportManifest.xml, every file entry in it is in the zip, and every file of the zip (but the
    manifest) has an entry or is a model or schema of the manifest;
  - every piece of samples.json has its file in its group's zip, with that SHA-256, and every file is a piece;
  - every path is inside the package's folder;
  - with the samples: the files of the package's folder are exactly its pieces, byte for byte, and its models, schemas and
    data sources are the samples' own.
"""
import gzip, re
import hashlib
import io
import json
import sys
import xml.etree.ElementTree as ET
import zipfile
from pathlib import Path

SAMPLES = Path(__file__).resolve().parent.parent / "assemblies/pentaho-samples/src/main/resources/samples"

# CWBA-1343: the pipelines Helix 1.0 put on servers (samples.zip), by SHA-256. On an upgraded server such a pipeline is
# kept ("kept user version": the server can't compare a pipeline it stores as nodes), and nothing refreshes a kept piece.
# So a package's pipeline must stay one of these until CWBA-1343's option 2 ("refresh kept pipelines" in Restore samples)
# is built. Frozen: don't add a new version here to make the check pass.
PIPELINES_1_0 = {
    "/public/Flowboard SaaS/Pipelines/MRR Movements by Month.ktr":
        {"708d9aa2cd8b362ad393360e99bddd8706d0e66e05eb732856312cd352d6bec7"},
    "/public/Meridian Health/Pipelines/Readmissions by Facility.ktr":
        {"f4fdb89b131c08b6aad3629db0b321daa2443a12e370e93d7e5c589acb7b9ebd"},
    "/public/Retail/Pipelines/Monthly Sales by Channel.ktr":
        {"02ad716b2325a4976d643762a0bc4d7605e1d5722f295e172fe86d89642226bb"},
}


def pipeline_problems(pid, pieces):
    """CWBA-1343: a 1.0 pipeline whose package version changed, which upgraded servers would never get."""
    out = []
    for piece in pieces:
        path = piece.get("path", "")
        if piece.get("kind") == "file" and path in PIPELINES_1_0 and piece.get("sha256") not in PIPELINES_1_0[path]:
            out.append(f"{pid}: the pipeline {path} changed since Helix 1.0. Servers upgraded from 1.0 keep their 1.0 copy "
                       "(a pipeline can't be compared, so it is 'kept user version') and nothing refreshes it. Build "
                       "CWBA-1343 option 2 ('refresh kept pipelines' in Restore samples) first, or keep the 1.0 version")
    return out
problems = []


def fail(msg):
    problems.append(msg)


def sha(b):
    return hashlib.sha256(b).hexdigest()


def check_plugin_xml(pid, data):
    """A bare <plugin name="<id>" .../> (CWBA-1118): the server registers it, so the Plugin Manager sees it load."""
    if data is None:
        fail(f"{pid}: no plugin.xml (the Plugin Manager's health check would report the package did not load)")
        return
    root = ET.fromstring(data)
    if root.tag != "plugin" or root.get("name") != pid or len(root):
        fail(f"{pid}: plugin.xml must be a bare <plugin name=\"{pid}\" .../>")


BUILT_IN_ROLES = {"Administrator", "Power User", "Report Author", "Business Analyst", "Schedule Power User", "Authenticated",
                  "Anonymous"}


def permissions_hash(perms):
    """As the server's SamplePackages.permissionsHash: sorted, without repeats, one per line."""
    return sha("\n".join(sorted(set(perms))).encode("utf-8"))


def model_roles(data):
    """The role names a Mondrian schema (<Role name>) or a metadata model (a security owner of type role) grants to."""
    text = data.decode("utf-8", "replace")
    names = set(re.findall(r'<Role\s+name="([^"]+)"', text))
    plain = text.replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&")
    names |= set(re.findall(r"<owner>\s*<type>role</type>\s*<name>([^<]+)</name>", plain))
    return names


def check_roles(pid, idx, read, names):
    """The package's roles (a set), or None when it has none."""
    pieces = [p for p in idx["pieces"] if p["kind"] == "role"]
    users = idx.get("sampleUsers", [])
    for u in users:
        if set(u) - {"name", "roles"}:
            fail(f"{pid}: sampleUsers {u.get('name')} has {sorted(set(u) - {'name', 'roles'})}: names and roles only")
        if not re.fullmatch(r"[a-z][a-z0-9_-]{0,30}", u.get("name", "")):
            fail(f"{pid}: sampleUsers names the user {u.get('name')!r}")
    if "roles.json" not in names:
        if pieces:
            fail(f"{pid}: samples.json has role pieces, but the package has no roles.json")
        if idx.get("formatVersion") != 1:
            fail(f"{pid}: a package without roles is samples.json format 1, not {idx.get('formatVersion')}")
        roles = set()
    else:
        if idx.get("formatVersion") != 2:
            fail(f"{pid}: a package with roles is samples.json format 2, not {idx.get('formatVersion')}")
        data = json.loads(read("roles.json"))
        if set(data) != {"roles"} or any(set(r) - {"name", "permissions"} for r in data["roles"]):
            fail(f"{pid}: roles.json has more than roles with a name and permissions")
        declared = {r["name"]: r.get("permissions", []) for r in data["roles"]}
        by_piece = {p["id"]: p.get("sha256") for p in pieces}
        if set(declared) != set(by_piece):
            fail(f"{pid}: roles.json has {sorted(declared)}, samples.json's role pieces {sorted(by_piece)}")
        for name, perms in declared.items():
            if not re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9 ._-]{0,63}", name) or name in BUILT_IN_ROLES:
                fail(f"{pid}: roles.json names the role {name!r}")
            for perm in perms:
                if not re.fullmatch(r"[a-z][a-z0-9_]*(\.[a-z0-9_]+)+", perm):
                    fail(f"{pid}: roles.json gives {name} the permission {perm!r}")
            if name in by_piece and by_piece[name] != permissions_hash(perms):
                fail(f"{pid}: the role {name} in roles.json doesn't have the SHA-256 samples.json gives")
        roles = set(declared)
    for u in users:
        for r in u.get("roles", []):
            if r not in roles and r not in BUILT_IN_ROLES:
                fail(f"{pid}: sampleUsers gives {u.get('name')} the role {r}, which is neither the package's nor the server's own")
    if re.search(r'"password', read("samples.json").decode("utf-8")) or "roles.json" in names and re.search(
            r'"password', read("roles.json").decode("utf-8")):
        fail(f"{pid}: samples.json or roles.json has a password field")
    return roles if "roles.json" in names else None


def check_datasets(pid, idx, read, names, zips, roles):
    """The package's datasets: each definition there, as samples.json describes it, with its id, on one of the package's
    connections, its row rules for the package's roles or the server's own, and no password. Returns the file names."""
    out = set()
    connections = set()
    for z in zips.values():
        root = ET.fromstring(z.read("exportManifest.xml"))
        connections |= {e.findtext("name") for e in root.findall("ExportManifestDatasource")}
    seen = set()
    for d in idx.get("datasets", []):
        did = d.get("id", "")
        if not re.fullmatch(r"[a-z0-9][a-z0-9-]{0,63}", did) or did in seen:
            fail(f"{pid}: samples.json's datasets name {did!r} (or twice)")
            continue
        seen.add(did)
        f = d.get("file")
        if f != f"datasets/{did}.json":
            fail(f"{pid}: the dataset {did}'s definition must be datasets/{did}.json, not {f}")
            continue
        if f not in names and "datasets" not in names:
            fail(f"{pid}: the dataset {did}'s definition {f} is not in the package")
            continue
        try:
            data = read(f)
        except (OSError, KeyError):
            fail(f"{pid}: the dataset {did}'s definition {f} is not in the package")
            continue
        if sha(data) != d.get("sha256"):
            fail(f"{pid}: {f} doesn't have the SHA-256 samples.json gives")
        definition = json.loads(data)
        if definition.get("id") != did:
            fail(f"{pid}: {f} is the dataset {definition.get('id')}, not {did}")
        conn = definition.get("source", {}).get("connection")
        if conn != d.get("connection") or conn not in connections:
            fail(f"{pid}: the dataset {did} is on {conn!r}, which isn't the package's connection ({sorted(connections)})")
        text = data.decode("utf-8")
        if re.search(r'"password', text):
            fail(f"{pid}: {f} has a password field")
        for r in sorted(set(re.findall(r'"role"\s*:\s*"([^"]+)"', text)) - roles - BUILT_IN_ROLES):
            fail(f"{pid}: the dataset {did} has a row rule for the role {r}, which is neither the package's nor the server's own")
        out |= {f, "datasets"}
    return out


def check_package(pid, read, names, manifest_json, samples):
    """read(relative path under server/<id>/samples) -> bytes; names: the files there."""
    meta = json.loads(manifest_json)
    if meta.get("id") != pid:
        fail(f"{pid}: helix-plugin.json says id {meta.get('id')}")
    idx = json.loads(read("samples.json"))
    if idx.get("id") != pid:
        fail(f"{pid}: samples.json says id {idx.get('id')}")
    folder = idx["folder"].lstrip("/")
    zips = {}
    for g in idx["groups"]:
        if g["zip"] not in names:
            fail(f"{pid}: group {g['id']} names {g['zip']}, which is not in the package")
            continue
        zips[g["id"]] = zipfile.ZipFile(io.BytesIO(read(g["zip"])))
    # CWBA-1122: the package's sample database: its gzipped seed, with the SHA-256 samples.json gives, and (against the
    # samples) the same rows as src/main/packages/<id>/database/<name>.script
    db = idx.get("database")
    known = {"samples.json"} | {g["zip"] for g in idx["groups"]}
    if db is not None:
        name, seed = db.get("name", ""), db.get("seed", "")
        if not re.fullmatch(r"[a-z][a-z0-9_]{0,30}", name) or seed != f"database/{name}.script.gz":
            fail(f"{pid}: samples.json's database is {db}, not a name and database/<name>.script.gz")
        elif seed not in names and "database" not in names:
            fail(f"{pid}: samples.json names the seed {seed}, which is not in the package")
        else:
            data = read(seed)
            if sha(data) != db.get("sha256"):
                fail(f"{pid}: {seed} doesn't have the SHA-256 samples.json gives")
            elif samples is not None:
                src = samples.parent.parent / "packages" / pid / "database" / f"{name}.script"
                try:
                    same = src.is_file() and gzip.decompress(data) == src.read_bytes()
                except (OSError, EOFError):
                    same = False
                if not same:
                    fail(f"{pid}: {seed} is not {src}, gzipped")
        known |= {seed, "database"}
    # CWBA-1123: the data roles (roles.json, one role piece each, format 2), the sample users (names and roles only),
    # and every role a model grants to is the package's or the server's own
    for problem in pipeline_problems(pid, idx["pieces"]):
        fail(problem)
    roles = check_roles(pid, idx, read, names)
    if roles is not None:
        known.add("roles.json")
    # CWBA-1126: the sample datasets (definitions in datasets/, listed in samples.json's top-level "datasets")
    known |= check_datasets(pid, idx, read, names, zips, roles or set())
    for extra in sorted(set(names) - known):
        fail(f"{pid}: {extra} is in the package but in no group")
    seen = set()
    for gid, z in zips.items():
        zn = set(z.namelist())
        if "exportManifest.xml" not in zn:
            fail(f"{pid}/{gid}: no exportManifest.xml")
            continue
        root = ET.fromstring(z.read("exportManifest.xml"))
        listed = set()
        for e in root.findall("ExportManifestEntity"):
            p = e.get("path")
            if p != folder and not p.startswith(folder + "/"):
                fail(f"{pid}/{gid}: manifest entry {p} is outside {folder}")
            md = e.find(".//EntityMetaData")
            if md is not None and md.get("isFolder") == "true":
                listed.add(p + "/")
                if p + "/" not in zn:
                    fail(f"{pid}/{gid}: folder {p} has no directory entry in the zip (its title wouldn't be applied)")
            if md is not None and md.get("isFolder") == "false":
                listed.add(p)
                if p not in zn:
                    fail(f"{pid}/{gid}: manifest entry {p} has no file in the zip")
        for tag in ("ExportManifestMetadata", "ExportManifestMondrian"):
            for e in root.findall(tag):
                listed.add(e.get("file"))
                if e.get("file") not in zn:
                    fail(f"{pid}/{gid}: {tag} names {e.get('file')}, which is not in the zip")
        for n in sorted(zn - {"exportManifest.xml"} - listed):
            fail(f"{pid}/{gid}: {n} is in the zip without a manifest entry")
    for gid, z in zips.items():
        for n in z.namelist():
            if n.endswith(".mondrian.xml") or n.endswith(".xmi"):
                for r in sorted(model_roles(z.read(n)) - (roles or set()) - BUILT_IN_ROLES):
                    fail(f"{pid}/{gid}: {n} grants to the role {r}, which is neither the package's nor the server's own")
    for piece in idx["pieces"]:
        if piece["kind"] == "role":
            continue
        z = zips.get(piece["group"])
        if z is None:
            fail(f"{pid}: piece {piece} is in no group")
            continue
        root = ET.fromstring(z.read("exportManifest.xml"))
        if piece["kind"] == "file":
            name = piece["path"].lstrip("/")
        elif piece["kind"] == "connection":
            if piece["id"] not in [e.findtext("name") for e in root.findall("ExportManifestDatasource")]:
                fail(f"{pid}: connection {piece['id']} is not in {piece['group']}.zip's manifest")
            continue
        else:
            tag = "ExportManifestMetadata" if piece["kind"] == "domain" else "ExportManifestMondrian"
            key = (lambda e: e.get("domainId")) if piece["kind"] == "domain" else (lambda e: e.findtext("catalogName"))
            match = [e.get("file") for e in root.findall(tag) if key(e) == piece["id"]]
            if len(match) != 1:
                fail(f"{pid}: {piece['kind']} {piece['id']} is not once in {piece['group']}.zip's manifest")
                continue
            name = match[0]
        if name not in z.namelist():
            fail(f"{pid}: piece {name} is not in {piece['group']}.zip")
            continue
        seen.add((piece["group"], name))
        if sha(z.read(name)) != piece.get("sha256"):
            fail(f"{pid}: {name} in {piece['group']}.zip doesn't have the SHA-256 samples.json gives")
    for gid, z in zips.items():
        for n in z.namelist():
            if n != "exportManifest.xml" and not n.endswith("/") and (gid, n) not in seen:
                fail(f"{pid}/{gid}: {n} is in the zip but not a piece of samples.json")
    if samples is not None:
        on_disk = {str(p.relative_to(samples)): p.read_bytes() for p in (samples / folder).rglob("*") if p.is_file()}
        packed = {}
        for gid, z in zips.items():
            for n in z.namelist():
                if n.startswith(folder + "/") and not n.endswith("/"):
                    packed[n] = z.read(n)
        if set(on_disk) != set(packed):
            fail(f"{pid}: the package's files and the samples of {folder} differ: "
                 f"missing {sorted(set(on_disk) - set(packed))}, extra {sorted(set(packed) - set(on_disk))}")
        for n in set(on_disk) & set(packed):
            if on_disk[n] != packed[n]:
                fail(f"{pid}: {n} differs from the samples' copy")
        for piece in idx["pieces"]:
            if piece["kind"] in ("domain", "catalog"):
                z = zips[piece["group"]]
                root = ET.fromstring(z.read("exportManifest.xml"))
                tag = "ExportManifestMetadata" if piece["kind"] == "domain" else "ExportManifestMondrian"
                for e in root.findall(tag):
                    f = e.get("file")
                    if (samples / f).read_bytes() != z.read(f):
                        fail(f"{pid}: {f} differs from the samples' copy")
    return len(idx["pieces"])


def from_layout(layout, samples):
    if layout.suffix == ".zip":
        z = zipfile.ZipFile(layout)
        ids = sorted({n.split("/")[1] for n in z.namelist() if n.startswith("server/") and n.count("/") >= 3})
        for pid in ids:
            base = f"server/{pid}/samples/"
            names = [n[len(base):] for n in z.namelist() if n.startswith(base) and not n.endswith("/")]
            check_plugin_xml(pid, z.read(f"server/{pid}/plugin.xml") if f"server/{pid}/plugin.xml" in z.namelist() else None)
            n = check_package(pid, lambda r, b=base: z.read(b + r), names, z.read(f"manifests/{pid}/helix-plugin.json"), samples)
            print(f"{pid}: {n} pieces")
        return ids
    ids = sorted(p.name for p in (layout / "server").iterdir())
    for pid in ids:
        base = layout / "server" / pid / "samples"
        names = [p.name for p in base.iterdir()]
        px = layout / "server" / pid / "plugin.xml"
        check_plugin_xml(pid, px.read_bytes() if px.is_file() else None)
        n = check_package(pid, lambda r, b=base: (b / r).read_bytes(), names,
                          (layout / "manifests" / pid / "helix-plugin.json").read_bytes(), samples)
        print(f"{pid}: {n} pieces")
    return ids


def from_hpk(hpk):
    z = zipfile.ZipFile(hpk)
    manifest = json.loads(z.read("helix-plugin.json"))
    pid = manifest["id"]
    base = "server/samples/"
    names = [n[len(base):] for n in z.namelist() if n.startswith(base) and not n.endswith("/")]
    check_plugin_xml(pid, z.read("server/plugin.xml") if "server/plugin.xml" in z.namelist() else None)
    n = check_package(pid, lambda r: z.read(base + r), names, z.read("helix-plugin.json"), None)
    print(f"{hpk}: {pid}, {n} pieces")


def main(argv):
    if "--hpk" in argv:
        for a in [x for x in argv if x != "--hpk"]:
            from_hpk(Path(a))
    else:
        if not argv:
            sys.exit(__doc__)
        ids = from_layout(Path(argv[0]), Path(argv[1]) if len(argv) > 1 else SAMPLES)
        if not ids:
            fail("no package in the layout")
    for p in problems:
        print("PROBLEM " + p)
    if problems:
        sys.exit(1)
    print("The samples packages agree with the samples.")


if __name__ == "__main__":
    main(sys.argv[1:])
