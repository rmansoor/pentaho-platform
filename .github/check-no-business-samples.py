#!/usr/bin/env python3
# SPDX-FileCopyrightText: 2026 CrossWalk Data
# SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary
"""CWBA-1125: the production server zip carries no business samples.

  check-no-business-samples.py <pentaho-server-ce zip>

The business samples (Meridian Health, Flowboard SaaS, Retail) come only as samples packages that an administrator
installs (CWBA-1124 retired samples.zip). The zip must have:
- no system/default-content/samples.zip (or a renamed one);
- no samples package installed: no system/samples-*/ folder, and no Plugin Manager record of one;
- no wanted-state file (system/plugins.yaml) that names a samples package;
- no default-content zip with a business sample's folder in it;
- no business sample database (CWBA-1122: each comes with its package): no data/hsqldb/<db>.script seed, no
  hsqldb-databases entry in WEB-INF/web.xml (hsqldb-legacy-databases may name them: served only where their files
  exist, never seeded), no jdbc/<Connection> resource in META-INF/context.xml, no simple-jndi/jdbc.properties entry.
Exit 1, with one line per problem.
"""
import io, re, sys, zipfile

BUSINESS = ("public/Meridian Health/", "public/Flowboard SaaS/", "public/Retail/")
DATABASES = ("healthcare", "saas", "retail")
CONNECTIONS = ("Healthcare", "SaaS", "Retail")


def database_problems(n, z):
    """CWBA-1122: the server's own files that would serve or seed a business sample database."""
    out = []
    m = re.search(r"/data/hsqldb/([^/]+)\.script(\.gz)?$", n)
    if m and m.group(1) in DATABASES:
        out.append("%s: the %s seed comes with its samples package (CWBA-1122)" % (n, m.group(1)))
    if n.endswith("/webapps/pentaho/WEB-INF/web.xml"):
        text = z.read(n).decode("utf-8", "replace")
        m = re.search(r"<param-name>hsqldb-databases</param-name>.*?<param-value>(.*?)</param-value>", text, re.S)
        names = [e.split("@", 1)[0].strip() for e in m.group(1).split(",")] if m else []
        for d in DATABASES:
            if d in names:
                out.append("%s: hsqldb-databases serves %s, which its samples package brings (CWBA-1122)" % (n, d))
    if n.endswith("/webapps/pentaho/META-INF/context.xml"):
        text = z.read(n).decode("utf-8", "replace")
        for c in CONNECTIONS:
            if re.search(r'<Resource\s+name="jdbc/%s"' % c, text):
                out.append("%s: has the jdbc/%s resource (CWBA-1122)" % (n, c))
    if n.endswith("/system/simple-jndi/jdbc.properties"):
        text = z.read(n).decode("utf-8", "replace")
        for c in CONNECTIONS:
            if re.search(r"^%s/" % c, text, re.M):
                out.append("%s: has the %s data source (CWBA-1122)" % (n, c))
    return out


def main():
    problems = []
    with zipfile.ZipFile(sys.argv[1]) as z:
        names = z.namelist()
        for n in names:
            problems += database_problems(n, z)
            rel = n.split("/pentaho-solutions/system/", 1)
            if len(rel) != 2:
                continue
            path = rel[1]
            if re.fullmatch(r"default-content/samples\.zip.*", path):
                problems.append("%s: samples.zip is retired (CWBA-1124)" % n)
            elif re.match(r"samples-[a-z0-9-]+/", path):
                problems.append("%s: a samples package is pre-installed" % n)
            elif re.match(r"\.plugin-manager/(installed|pending)/samples-", path):
                problems.append("%s: the Plugin Manager has a samples package" % n)
            elif path == "plugins.yaml":
                text = z.read(n).decode("utf-8", "replace")
                if re.search(r"\bsamples-[a-z0-9-]+", text):
                    problems.append("%s: the wanted-state file names a samples package" % n)
            elif path.startswith("default-content/") and n.endswith(".zip"):
                with zipfile.ZipFile(io.BytesIO(z.read(n))) as inner:
                    hits = sorted({p for p in BUSINESS for e in inner.namelist() if e.startswith(p)})
                if hits:
                    problems.append("%s: has the business samples %s" % (n, ", ".join(hits)))
    for p in problems:
        print("PROBLEM " + p)
    if problems:
        sys.exit(1)
    print("The server zip has no business samples or sample databases: they come only as samples packages.")


if __name__ == "__main__":
    main()
