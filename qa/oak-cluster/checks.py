# SPDX-FileCopyrightText: 2027 CrossWalk Data
# SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary
"""CWBA-128: Oak cluster checks against nodes started by cluster.sh. Python 3 standard library only.

    python3 checks.py [--nodes 3] [--checks C1,C2,...] [--out results.json]

C1 content, C2 ACL change, C3 a new user, C4 writes from two nodes at once, C5 kill a node under load (lease and
recovery), C6 clean restart of a node under load, C7 a second node with a cluster id already in use. C5-C7 stop and
start nodes through cluster.sh. Every check prints one PASS/FAIL line with its numbers; --out keeps them all as JSON.
The test users get random passwords made here, used for this run only.
"""
import argparse
import base64
import concurrent.futures
import http.cookiejar
import json
import os
import re
import secrets
import statistics
import subprocess
import sys
import threading
import time
import urllib.error
import urllib.parse
import urllib.request

HERE = os.path.dirname(os.path.abspath(__file__))
BASE = int(os.environ.get("CLUSTER_PORT_BASE", "28080"))
ADMIN = (os.environ.get("CLUSTER_ADMIN_USER", "admin"), os.environ.get("CLUSTER_ADMIN_PASSWORD", "password"))
LIMIT_S = float(os.environ.get("CLUSTER_LIMIT_S", "5"))
RUN = time.strftime("%H%M%S")
FOLDER = f"/public/cwba128-{RUN}"
results = []


def url(node, path):
    return f"http://localhost:{BASE + 100 * node}/pentaho{path}"


def path_id(repo_path):
    return urllib.parse.quote(repo_path.replace("/", ":"), safe=":")


class Client:
    """One user's HTTP session on one node (cookies kept, so the server reuses its session)."""

    def __init__(self, node, user, password):
        self.node, self.user = node, user
        self.auth = "Basic " + base64.b64encode(f"{user}:{password}".encode()).decode()
        self.opener = urllib.request.build_opener(urllib.request.HTTPCookieProcessor(http.cookiejar.CookieJar()))

    def call(self, method, path, body=None, ctype=None, timeout=30):
        data = body.encode() if isinstance(body, str) else body
        req = urllib.request.Request(url(self.node, path), data=data, method=method)
        req.add_header("Authorization", self.auth)
        req.add_header("Accept", "application/json")
        if ctype:
            req.add_header("Content-Type", ctype)
        try:
            with self.opener.open(req, timeout=timeout) as r:
                return r.status, r.read()
        except urllib.error.HTTPError as e:
            return e.code, e.read()
        except (urllib.error.URLError, ConnectionError, TimeoutError, OSError) as e:
            return 0, str(e).encode()

    # repository
    def mkdir(self, p):
        return self.call("PUT", f"/api/repo/dirs/{path_id(p)}", b"")[0]

    def put(self, p, text):
        return self.call("PUT", f"/api/repo/files/{path_id(p)}", text, "text/plain")[0]

    def get(self, p):
        return self.call("GET", f"/api/repo/files/{path_id(p)}")

    def children(self, p):
        s, b = self.call("GET", f"/api/repo/files/{path_id(p)}/children")
        if s != 200:
            return s, []
        data = json.loads(b or b"{}")
        items = data.get("repositoryFileDto", []) if isinstance(data, dict) else []
        if isinstance(items, dict):
            items = [items]
        return s, sorted(i["name"] for i in items)

    def props(self, p):
        s, b = self.call("GET", f"/api/repo/files/{path_id(p)}/properties")
        return s, (json.loads(b) if s == 200 and b else {})

    def delete_permanent(self, file_id):
        return self.call("PUT", "/api/repo/files/deletepermanent", file_id, "text/plain")[0]

    def set_acl(self, p, aces, inheriting=False, owner="admin"):
        s, props = self.props(p)
        dto = {"id": props.get("id"), "owner": owner, "ownerType": 0, "entriesInheriting": inheriting,
               "aces": [{"recipient": r, "recipientType": t, "permissions": perms, "modifiable": True}
                        for r, t, perms in aces]}
        return self.call("PUT", f"/api/repo/files/{path_id(p)}/acl", json.dumps(dto), "application/json")

    # users and roles
    def create_user(self, name, password):
        return self.call("PUT", "/api/userroledao/createUser", json.dumps({"userName": name, "password": password}),
                         "application/json")[0]

    def delete_users(self, names):
        return self.call("PUT", "/api/userroledao/deleteUsers?userNames=" + urllib.parse.quote("\t".join(names)))[0]


READ, WRITE, DELETE, ACL_MGMT, ALL = 0, 1, 2, 3, 4
USER = 0


def record(check, ok, detail, **numbers):
    results.append({"check": check, "pass": bool(ok), "detail": detail, **numbers})
    print(f"{'PASS' if ok else 'FAIL'} {check}: {detail} {json.dumps(numbers) if numbers else ''}", flush=True)


def wait_for(fn, limit, step=0.1):
    """Seconds until fn() is true, or None after limit seconds."""
    t0 = time.monotonic()
    while True:
        if fn():
            return round(time.monotonic() - t0, 3)
        if time.monotonic() - t0 > limit:
            return None
        time.sleep(step)


def cluster(*args):
    out = subprocess.run([os.path.join(HERE, "cluster.sh"), *args], capture_output=True, text=True)
    print(out.stdout.strip(), out.stderr.strip(), flush=True)
    return out.returncode


def check_started(admin, nodes):
    for n in nodes:
        s, _ = admin[n].call("GET", "/api/repo/files/:public/children")
        if s != 200:
            sys.exit(f"node {n} answers {s} for an admin listing /public: is it up?")


# C1: content written on one node is seen on the others
def c1(admin, nodes):
    a, others = nodes[0], nodes[1:]
    f = f"{FOLDER}/c1.txt"
    text = "written on node %d %s" % (a, secrets.token_hex(8))
    if admin[a].put(f, text) not in (200, 201):
        return record("C1 content", False, "could not write on node %d" % a)
    lags = {}
    for n in others:
        lags[n] = wait_for(lambda: admin[n].get(f) == (200, text.encode()), 30)
    b = others[0]
    text2 = "changed on node %d %s" % (b, secrets.token_hex(8))
    admin[b].put(f, text2)
    back = wait_for(lambda: admin[a].get(f) == (200, text2.encode()), 30)
    _, props = admin[a].props(f)
    admin[a].delete_permanent(props.get("id", ""))
    gone = {n: wait_for(lambda: admin[n].get(f)[0] == 404 or admin[n].get(f)[0] >= 400, 30) for n in others}
    worst = max([v for v in [*lags.values(), back, *gone.values()] if v is not None] or [0])
    ok = all(v is not None and v <= LIMIT_S for v in [*lags.values(), back, *gone.values()])
    record("C1 content", ok, f"write on {a} seen on {others}, change on {b} seen on {a}, delete seen",
           seen_s=lags, back_s=back, delete_s=gone, worst_s=worst)


# C2: an ACL change on one node is enforced on the others
def c2(admin, nodes, user):
    a, b = nodes[0], nodes[1]
    name, pw = user
    f = f"{FOLDER}/c2-acl.txt"
    admin[a].put(f, "secret for the ACL check")
    s, _ = admin[a].set_acl(f, [("admin", USER, [ALL]), (name, USER, [READ])])
    if s != 200:
        return record("C2 ACL", False, f"could not set the ACL on node {a}: HTTP {s}")
    readers = {n: Client(n, name, pw) for n in nodes}
    base = {n: wait_for(lambda: readers[n].get(f)[0] == 200, 30) for n in nodes}
    if any(v is None for v in base.values()):
        return record("C2 ACL", False, "the user could not read the file it was granted", baseline_s=base)
    # keep the user's session on b busy, so its repository session is a pooled, already open one
    for _ in range(20):
        readers[b].get(f)
    s, _ = admin[a].set_acl(f, [("admin", USER, [ALL])])
    revoke = {n: wait_for(lambda: readers[n].get(f)[0] != 200, 60) for n in nodes[1:]}
    leaks = 0
    for _ in range(50):
        for n in nodes[1:]:
            if readers[n].get(f)[0] == 200:
                leaks += 1
        time.sleep(0.05)
    fresh = Client(b, name, pw).get(f)[0]
    admin[a].set_acl(f, [("admin", USER, [ALL]), (name, USER, [READ])])
    grant = {n: wait_for(lambda: readers[n].get(f)[0] == 200, 60) for n in nodes[1:]}
    ok = all(v is not None and v <= LIMIT_S for v in [*revoke.values(), *grant.values()]) and leaks == 0 \
        and fresh != 200
    record("C2 ACL", ok, f"revoked on node {a}: refused on the others; granted again: readable",
           revoke_s=revoke, reads_after_revoke=leaks, fresh_session_after_revoke=fresh, grant_s=grant)


# C3: a user created on one node signs in on another. Sign-ins with a password the node does not know yet count as
# failures and lock the account (and the address) for a while, so the sign-in waits until the node lists the user.
def c3(admin, nodes):
    a, others = nodes[0], nodes[1:]
    name, pw = f"cwba128r{RUN}", secrets.token_urlsafe(12)
    if admin[a].create_user(name, pw) not in (200, 204):
        return record("C3 new user", False, "could not create the user on node %d" % a)
    try:
        seen = {n: wait_for(lambda: f'"{name}"' in admin[n].call("GET", "/api/userroledao/users")[1]
                            .decode(errors="replace"), 30) for n in others}
        sign_in = {n: Client(n, name, pw).call("GET", "/api/repo/files/:public/children")[0] if seen[n] is not None
                   else None for n in others}
    finally:
        admin[a].delete_users([name])
    ok = all(v is not None and v <= LIMIT_S for v in seen.values()) and all(s == 200 for s in sign_in.values())
    record("C3 new user", ok, f"user created on node {a} signs in on {others}", listed_s=seen, sign_in=sign_in)


# C4: two nodes write into one folder at the same time
def c4(admin, nodes, per_node=50):
    folder = f"{FOLDER}/c4"
    admin[nodes[0]].mkdir(folder)
    wait_for(lambda: all(admin[n].children(FOLDER)[0] == 200 and "c4" in admin[n].children(FOLDER)[1]
                         for n in nodes), 30)
    writers = nodes[:2]
    errors, conflicts = [], []

    def write(n, i):
        s = admin[n].put(f"{folder}/n{n}-{i:03d}.txt", f"node {n} file {i}")
        if s not in (200, 201):
            errors.append((n, i, s))

    def same_file(n, i):
        s = admin[n].put(f"{folder}/shared.txt", f"node {n} round {i}")
        if s not in (200, 201):
            conflicts.append((n, i, s))

    t0 = time.monotonic()
    with concurrent.futures.ThreadPoolExecutor(8) as pool:
        list(pool.map(lambda a: write(*a), [(n, i) for i in range(per_node) for n in writers]))
        list(pool.map(lambda a: same_file(*a), [(n, i) for i in range(20) for n in writers]))
    took = round(time.monotonic() - t0, 1)
    want = sorted([f"n{n}-{i:03d}.txt" for n in writers for i in range(per_node)] + ["shared.txt"])
    seen = {}
    for n in nodes:
        seen[n] = wait_for(lambda: admin[n].children(folder)[1] == want, 30)
    final = {n: admin[n].get(f"{folder}/shared.txt")[1].decode(errors="replace") for n in nodes}
    ok = not errors and all(v is not None for v in seen.values()) and len(set(final.values())) == 1
    record("C4 concurrent writes", ok, f"{per_node} files each from nodes {writers} into one folder, "
           f"and 20 rounds each on one shared file", errors=len(errors), error_samples=errors[:5],
           shared_file_conflicts=len(conflicts), conflict_samples=conflicts[:5], seen_everywhere_s=seen,
           shared_file_same_everywhere=len(set(final.values())) == 1, took_s=took)


class Load:
    """Reads and writes against one node from several threads until stopped; counts failures and latency."""

    def __init__(self, node, threads=6):
        self.node, self.threads, self.stop = node, threads, threading.Event()
        self.lat, self.fail, self.lock = [], [], threading.Lock()
        self.folder = f"{FOLDER}/load-{node}-{secrets.token_hex(3)}"

    def __enter__(self):
        c = Client(self.node, *ADMIN)
        c.mkdir(self.folder)
        c.put(f"{self.folder}/seed.txt", "seed")
        self.pool = [threading.Thread(target=self.work, args=(i,), daemon=True) for i in range(self.threads)]
        for t in self.pool:
            t.start()
        return self

    def work(self, i):
        c, k = Client(self.node, *ADMIN), 0
        while not self.stop.is_set():
            k += 1
            t0 = time.monotonic()
            if k % 3 == 0:
                s = c.put(f"{self.folder}/t{i}-{k % 40}.txt", f"thread {i} round {k}")
                what = "write"
            elif k % 3 == 1:
                s, _ = c.get(f"{self.folder}/seed.txt")
                what = "read"
            else:
                s, _ = c.children(self.folder)
                what = "list"
            dt = time.monotonic() - t0
            with self.lock:
                self.lat.append(dt)
                if s not in (200, 201):
                    self.fail.append((round(time.time(), 1), what, s))

    def __exit__(self, *exc):
        self.stop.set()
        for t in self.pool:
            t.join(60)

    def summary(self, since=0):
        lat = sorted(self.lat[since:]) or [0]
        return {"requests": len(self.lat[since:]), "failed": len([f for f in self.fail]),
                "p50_ms": round(1000 * statistics.median(lat)), "p95_ms": round(1000 * lat[int(0.95 * (len(lat) - 1))]),
                "max_ms": round(1000 * lat[-1])}


def quiet_baseline(node, seconds=20):
    with Load(node) as load:
        time.sleep(seconds)
    return load.summary()


# C5: kill -9 one node while another takes load: lease expiry, recovery, restart with the same id
def c5(admin, nodes):
    a, b = nodes[0], nodes[1]
    quiet = quiet_baseline(b)
    marks = {}
    with Load(b) as load:
        time.sleep(10)
        t_kill = time.monotonic()
        cluster("kill", str(a))
        written = f"{FOLDER}/c5-written-while-{a}-down.txt"
        time.sleep(5)
        s = admin[b].put(written, "written while the other node was down")
        marks["write_while_down"] = s
        # Oak recovers the dead node's last revisions once its lease (120 s) has run out
        deadline = time.monotonic() + 240
        while time.monotonic() < deadline and "recovered_s" not in marks:
            if recovered(a):
                marks["recovered_s"] = round(time.monotonic() - t_kill, 1)
            time.sleep(5)
        t_start = time.monotonic()
        rc = cluster("start", str(a))
        marks["restart_rc"] = rc
        marks["restart_s"] = round(time.monotonic() - t_start, 1)
        time.sleep(10)
    during = load.summary()
    admin[a] = Client(a, *ADMIN)
    seen = admin[a].get(written)[0] == 200 if rc == 0 else False
    ok = during["failed"] == 0 and "recovered_s" in marks and rc == 0 and seen
    record("C5 kill under load", ok, f"node {a} killed with -9 while node {b} took load, then started again",
           quiet=quiet, during=during, failures=load.fail[:5], write_seen_after_restart=seen, **marks)


def recovered(dead):
    """True once Oak has recovered the dead node: its entry in the shared table is no longer ACTIVE. The RDB store
    keeps a document as JSON followed by the updates made since, so the last "state" written wins."""
    q = f"select data from oak_clusternodes where id='{dead}'"
    out = subprocess.run(["docker", "exec", os.environ.get("CLUSTER_NAME", "cwba128") + "-pg", "psql", "-U", "oak",
                          "-d", "oak", "-At", "-c", q], capture_output=True, text=True).stdout
    states = re.findall(r'"state"[:,](null|"[A-Z]+")', out)
    return bool(states) and states[-1] != '"ACTIVE"'


# C6: a clean stop and start of one node while another takes load
def c6(admin, nodes):
    a, b = nodes[0], nodes[1]
    quiet = quiet_baseline(b)
    with Load(b) as load:
        time.sleep(10)
        t0 = time.monotonic()
        cluster("stop", str(a))
        stopped = round(time.monotonic() - t0, 1)
        time.sleep(10)
        rc = cluster("start", str(a))
        started = round(time.monotonic() - t0, 1)
        time.sleep(15)
    during = load.summary()
    admin[a] = Client(a, *ADMIN)
    ok = during["failed"] == 0 and rc == 0 and during["p95_ms"] <= max(2 * quiet["p95_ms"], 250)
    record("C6 restart under load", ok, f"node {a} stopped and started while node {b} took load",
           quiet=quiet, during=during, failures=load.fail[:5], stop_s=stopped, back_up_s=started)


def node_props(n):
    return os.path.join(os.environ.get("CLUSTER_WORK", os.path.expanduser("~/Developer/worktrees/cwba128/work")),
                        f"node{n}", "pentaho-server", "pentaho-solutions", "system", "repository.spring.properties")


def set_cluster_id(n, cid):
    p = node_props(n)
    lines = [f"oak.clusterId={cid}" if line.startswith("oak.clusterId=") else line for line in open(p).read().split("\n")]
    open(p, "w").write("\n".join(lines))


def pentaho_log(n):
    return os.path.join(os.path.dirname(node_props(n)), "..", "..", "tomcat", "logs", "pentaho.log")


# C7: a node configured with the cluster id of a live node
def c7(admin, nodes):
    a, c = nodes[0], nodes[-1]
    cluster("stop", str(c))
    log = pentaho_log(c)
    size = os.path.getsize(log) if os.path.exists(log) else 0
    set_cluster_id(c, a)
    env = dict(os.environ, CLUSTER_START_TIMEOUT="300")
    t0 = time.monotonic()
    out = subprocess.run([os.path.join(HERE, "cluster.sh"), "start", str(c)], capture_output=True, text=True, env=env)
    took = round(time.monotonic() - t0, 1)
    started = out.returncode == 0
    with open(log, errors="replace") as fh:
        fh.seek(size)
        said = [line.strip()[:300] for line in fh if "clusterId" in line or "cluster node id" in line.lower()
                or "ClusterNodeInfo" in line]
    a_ok = admin[a].call("GET", "/api/repo/files/:public/children")[0]
    cluster("stop", str(c))
    set_cluster_id(c, c)
    rc = cluster("start", str(c))
    admin[c] = Client(c, *ADMIN)
    ok = not started and a_ok == 200 and rc == 0
    record("C7 duplicate cluster id", ok, f"node {c} started with node {a}'s cluster id while node {a} runs",
           refused=not started, took_s=took, node_a_still_serves=a_ok, restored_rc=rc, log=said[:6],
           start_output=(out.stdout + out.stderr).strip()[-300:])


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--nodes", type=int, default=3)
    ap.add_argument("--checks", default="C1,C2,C3,C4,C5,C6,C7")
    ap.add_argument("--out")
    args = ap.parse_args()
    nodes = list(range(1, args.nodes + 1))
    admin = {n: Client(n, *ADMIN) for n in nodes}
    check_started(admin, nodes)
    for n in nodes[:1]:
        if admin[n].mkdir(FOLDER) not in (200, 201):
            sys.exit(f"could not create {FOLDER} on node {n}")
    wait_for(lambda: all(admin[n].props(FOLDER)[0] == 200 for n in nodes), 30)
    want = set(args.checks.split(","))
    user = (f"cwba128u{RUN}", secrets.token_urlsafe(12))
    if "C2" in want:
        admin[nodes[0]].create_user(*user)
        # no sign-in before every node knows the user: failed sign-ins lock the account
        wait_for(lambda: all(f'"{user[0]}"' in admin[n].call("GET", "/api/userroledao/users")[1].decode(errors="replace")
                             for n in nodes), 30)
    try:
        if "C1" in want:
            c1(admin, nodes)
        if "C2" in want:
            c2(admin, nodes, user)
        if "C3" in want:
            c3(admin, nodes)
        if "C4" in want:
            c4(admin, nodes)
        if "C5" in want:
            c5(admin, nodes)
        if "C6" in want:
            c6(admin, nodes)
        if "C7" in want:
            c7(admin, nodes)
    finally:
        if "C2" in want:
            admin[nodes[-1]].delete_users([user[0]])
        if args.out:
            with open(args.out, "w") as fh:
                json.dump({"run": RUN, "folder": FOLDER, "nodes": nodes, "results": results}, fh, indent=1)
    sys.exit(0 if all(r["pass"] for r in results) else 1)


if __name__ == "__main__":
    main()
