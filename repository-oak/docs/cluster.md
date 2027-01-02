# Several servers on one Oak repository: certification (CWBA-128)

Several Helix servers can share one repository: Oak's document store (`oak.store=document`) in one database, each
server with its own `oak.clusterId`. This note says what was checked, what is supported, and the known limits.

## What was checked

- **Build:** the `pentaho-server-ce` zip CI built from helix-rebrand `5aef8fa69a` (Oak 2.8.0), unchanged apart from
  ports and the settings below.
- **Setup:** three servers on one Mac (Apple silicon, 32 GB), each in its own folder with its own Tomcat, ports and
  HSQLDB (hibernate, quartz), 1.5 GB heap each; one PostgreSQL 16 container (collation `C`) holding only the
  repository. `oak.store=document`, `oak.clusterId` 1, 2 and 3, garbage collection off on every server (the default
  once `oak.clusterId` is set).
- **How:** `qa/oak-cluster/cluster.sh` and `checks.py` (see `qa/oak-cluster/README.md`), over the REST API, on
  2027-01-01. Rerun them after changes to the repository module or an Oak upgrade.

| Check | Result | Numbers |
| --- | --- | --- |
| C1 Content written on one server is seen on the others | Pass | new file seen on the others in 0.2–1.4 s, a change in 1.1–1.6 s, a delete in 0.2–1.3 s (two runs) |
| C2 A permission change on one server is enforced on the others | Pass | user's read taken away: refused on the others in 0.1–0.9 s, 0 reads got through afterwards (100 tries, open sessions included); given back: readable in 0.2–1.6 s (two runs) |
| C3 A user created on one server signs in on another | Pass | listed on the other servers in 0.4–0.9 s, then signs in |
| C4 Two servers writing into one folder at once | Pass, with bugs | 100 files from two servers: all saved, the same list on all three servers within 1–5 s. Saving one file from both at once: most saves fail (CWBA-1519, also on a single server) |
| C5 A server killed (`kill -9`) while another takes load | Fail (CWBA-1517); serving passed | 7,713 and 8,493 requests (two runs) on the other server during kill, lease expiry and restart: 0 failed (p50 about 215 ms, p95 604–681 ms). The killed server started again with its id and saw what was written meanwhile. **The other servers never recovered it** (CWBA-1517) |
| C6 A server stopped and started cleanly while another takes load | Pass | 1,059 and 895 requests, 0 failed; p95 2.3–2.7 s against 1.4–1.5 s quiet (the slow ones are writes); back up in 66–68 s |
| C7 A server started with the cluster id of a running one | Pass | refused in 18 s: "Configured cluster node id 1 already in use"; the running server unaffected |

Measured also (same setup):

- **Write speed.** Creating one file takes about 0.6 s on this setup (reads about 20 ms). 100 new files from 8
  threads: 60 s on one server; 83–104 s spread over two servers. Writes from several servers slow each other down:
  they update the same index entries, and each server must wait for the other's change before it can commit its own.
  A cluster adds read capacity and availability, not write capacity.
- **Lag between servers.** About 1 s (Oak's background read): a change made on one server is seen on the others
  within about 1–2 s. A save made on another server within that second can conflict (CWBA-1518).
- **Restart after a crash.** A server started again before its old lease ran out waits for it (up to 2 minutes),
  recovers, and starts: 140 s instead of the usual 35–45 s.

## Supported

- Two or three servers on one document store in PostgreSQL (checked here). MySQL and the other databases the document
  store supports were checked on a single server only (CWBA-185); they should behave the same, but are not certified
  for a cluster.
- Each server: its own `oak.clusterId` (1, 2, 3 ...; never two servers with the same id), the same
  `jdbc/jackrabbit` database, its own Tomcat folder. Its own databases for the rest, or the scheduler cluster set up
  as the scheduler documents say.
- Garbage collection on one server only: set `oak.gc.intervalHours=24` on that one and leave it unset (off) on the
  others.
- `oak.leaseCheckMode=LENIENT` (the default) on servers that never sleep. Choose `STRICT` where a server could be
  paused for more than a minute (a suspended VM): a server whose lease ran out then stops using the repository
  instead of going on.
- Start the first server alone on an empty database, and the others once it is up: the first start creates the
  repository.

## Not supported, or not checked

- Saving the same file from several servers, or several requests, at the same moment (CWBA-1518, CWBA-1519).
- Servers on separate machines: network splits and clock differences were not checked. Keep the clocks in step
  (NTP); Oak's leases depend on them.
- Changes to existing users and roles made on one server, as seen by the others, beyond a new user signing in.
- Caches above the repository (Mondrian schemas, metadata models, plugin caches) are per server and are not refreshed
  when another server changes the files behind them: refresh them on each server, as on a single server after a
  change made outside it.
- A load balancer, sticky sessions and sharing HTTP sessions between servers: each server was reached directly.
  Use sticky sessions: a user's session lives on one server.
- The segment store (`oak.store=segment`): one server only; it cannot be shared.

## Known issues

- **CWBA-1517:** when a server stops suddenly, the others do not recover it; it recovers itself when started again.
  Until then, changes it saved in its last second may not show on the others. Start a crashed server again soon, from
  the same folder on the same machine: Oak refuses to start another server with the crashed one's `oak.clusterId`
  ("needs recovery and machineId/instanceId do not match"), so a crashed server whose machine is gone cannot be
  recovered until this is fixed.
- **CWBA-1518:** a save on one server within about a second of a save of the same file on another can fail with a
  server error, and sometimes keeps its content anyway.
- **CWBA-1519:** many saves of the same file at the same moment fail with a server error (on a single server too).
