# Oak cluster checks (CWBA-128)

Starts two or three Helix servers on one Mac, sharing one Oak document store in a PostgreSQL container, and checks
that they behave as one repository. The results and what is supported are in
[`repository-oak/docs/cluster.md`](../../repository-oak/docs/cluster.md).

Needs: Docker (image `postgres:16`), Java 21, Python 3, a `pentaho-server-ce` zip (the CI build of the branch, from
the `pentaho-server-ce` workflow's artifacts), about 2 GB of disk for the unzipped server (the nodes are APFS clones
of it) and 2 GB of memory per node.

```sh
cluster.sh setup pentaho-server-ce-11.1.0.0-SNAPSHOT.zip 3   # unzip, one folder per node, configure
cluster.sh db-up                                              # PostgreSQL on 127.0.0.1:25432
cluster.sh start 1; cluster.sh start 2; cluster.sh start 3    # node 1 first: it creates the repository
python3 checks.py --nodes 3 --out results.json                # C1-C7, one PASS/FAIL line each
cluster.sh clean                                              # stop everything, remove the container and folder
```

- Node n listens on HTTP `28080 + 100n` (28180, 28280, 28380), shutdown `+25`, its own HSQLDB `+1021`; move them
  with `CLUSTER_PORT_BASE`. The work folder is `CLUSTER_WORK` (default `~/Developer/worktrees/cwba128/work`).
- `setup` sets, per node: `oak.store=document` and `oak.clusterId=n` in `repository.spring.properties`,
  `jdbc/jackrabbit` in `context.xml` pointing at the container, the ports (including `server.properties`' own URL,
  without which every request is refused), an INFO logger for Oak's cluster messages, and no bundled Tray.
- `start` waits for the start-up lines in the logs and sends no request before that (requests with credentials while
  a server starts count as failed sign-ins). `stop` waits until the listening process is gone; `kill` is `kill -9`.
- The checks use the default `admin` account (`CLUSTER_ADMIN_USER` / `CLUSTER_ADMIN_PASSWORD` to change it) and make
  their own test users with random passwords. They sign in as a new user on a node only after that node lists the
  user: failed sign-ins lock the account and the address for a while.

| Check | What it does |
| --- | --- |
| C1 content | write on node 1, read on 2 and 3; change on 2, read on 1; delete on 1 |
| C2 ACL | revoke and grant a user's read permission on node 1; measure when 2 and 3 enforce it |
| C3 new user | a user created on node 1 signs in on nodes 2 and 3 |
| C4 concurrent writes | 50 files each from nodes 1 and 2 into one folder, and 20 rounds each on one shared file |
| C5 kill under load | load on node 2 (6 threads, reads, lists, writes) while node 1 is killed, recovered and started |
| C6 restart under load | the same with a clean stop and start of node 1 |
| C7 duplicate cluster id | node 3 started with node 1's cluster id while node 1 runs |
