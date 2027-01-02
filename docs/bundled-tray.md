# Install guide: the Tray and worker that come with the server

For administrators who install, run or upgrade the Helix server.

Helix runs transformations and jobs (pipelines) on **workers**, not inside the server. **Tray** is the service that keeps the list of workers and hands each run to one of them. So that a new server can run pipelines with no extra setup, it brings Tray and one worker in its `tray` folder. `start-pentaho` (and `start-pentaho-debug`) starts both with the server, and `stop-pentaho` stops them.

- To see the workers, the queue and the runs, use the console's Tray page: see the [Tray page guide](tray-page-guide.md).
- To add more workers on other machines, or run Tray on a machine of its own, see the administrator guide in the Tray repository (`docs/admin-guide.md` in kettle-tray).
- To choose whether pipelines may still run inside the server, see [Transformations and jobs on workers](scheduled-pipelines-on-workers.md).

## Who can do what

| Task | Who |
|---|---|
| Change `tray/bundled.properties`, start and stop the server | Whoever runs the server: the operating-system account that owns the server folder |
| See the Tray page, approve workers, stop runs, read run logs | Users with the **Administer Security** permission |
| Run pipelines on the worker | Users with the **Execute** permission (Run pipelines). Schedules also need **Schedule Content** |

## What is in the `tray` folder

| Path | What it is |
|---|---|
| `bundled.properties` | Your settings: mode, ports, memory, database. See [Settings](#settings-in-traybundledproperties) |
| `README.txt` | A short version of this guide |
| `lib/tray-server.jar` | Tray |
| `lib/helix-tray-launcher.jar` | The launcher that starts, watches and stops Tray and the worker |
| `worker/plugins` | The Tray plugin for the worker |
| `worker/lib` | The web server the worker needs |
| `worker/drivers` | Put extra database drivers for the worker here (you create this folder) |
| `data/` | Made at the first start: tokens, the run log key, Tray's database, the worker's home folder and keys. Only the server's account can read it |
| `logs/` | `launcher.log`, `tray.log`, `worker.log` |
| `status.properties` | What the launcher is doing now. See [The status file](#the-status-file) |

The worker is a Carte server built from the server's own libraries and plugins (`tomcat/webapps/pentaho/WEB-INF`). So it has the same steps and job entries as the server, without a second installation.

## Before you start

### Memory: plan for about 3 GB more

With the default sizes, the machine needs about **3 GB more** than the server alone:

| | Heap | Whole process |
|---|---|---|
| Worker, 3 pipelines at once | 2 GB | up to about 2.5 GB |
| Tray | 256 MB | about 300 MB |

The sizes were measured with a pipeline of 1 million rows, a sort in memory and a lookup in 100,000 rows. Three of them at once used about half of the worker's 2 GB. Wider rows, or bigger sorts in memory, need more.

On a small machine, set `worker.heap=1g` and `worker.slots=2`. Big pipelines then run out of memory sooner.

The [worker for long runs](#a-second-worker-for-long-runs), when turned on, needs about **2.5 GB more** (a 2 GB heap, 2 pipelines at once).

### Ports

Tray listens on `127.0.0.1:8099` and the worker on `127.0.0.1:8098`. Neither port can be reached from other machines. To use other ports, change `tray.port` and `worker.port`. They must differ, and be between 1024 and 65535.

If a port is taken by another program, the server starts anyway. Pipelines then wait, and the reason is shown in two places: on the Tray page, and in `tray/status.properties`.

### The server's address

The worker reads each run from the server at the server's `fully-qualified-server-url` (in `pentaho-solutions/system/server.properties`). That address must be:

- **https**, or
- an address of this machine: `localhost` or `127.0.0.1`.

If it is plain http to another host name, Tray and the worker don't start, and the status file says why. The server itself starts anyway.

## What happens at the first start

1. **Tokens are made.** The tokens that Tray, the worker and the server share are made with a secure random generator. They are written to `tray/data/secrets.properties`, which only the server's account can read. They are never logged, and a token that exists is never replaced.
2. **The run log key is made.** Tray keeps the logs of ended runs encrypted with this key, in `tray/data/run-log-key`, which only the server's account can read. It is never logged, and it is never replaced: the logs kept so far can only be read with it.
3. **The worker's keys are made.** The worker gets a pair of keys for runs of the server. Their fingerprint is written to `logs/launcher.log`. Tray approves exactly these keys, once, for runs of this server. If the approval ends later, an administrator approves the keys on the Tray page, as for any other worker.
4. **Empty settings are filled in.** If the Tray page (`pentaho-solutions/system/helix-tray/tray.properties`) and Studio Pipelines (`pentaho-solutions/system/studio-pipelines/settings.xml`) have no Tray yet, they get this one. Settings an administrator already made are never changed.
5. **Tray starts, then the worker.** The worker registers with Tray under the id `helix-bundled-worker`, takes up to `worker.slots` runs at once, and takes only runs of this server.

You don't need to restart anything after the first start. Open **Administration > Tray** in the console to check that the worker is **Online**.

## Settings in `tray/bundled.properties`

Changes take effect at the next start of the server. A value that isn't valid stops Tray and the worker from starting (the server still starts), and the status file names the setting.

| Setting | Default | Allowed values | What it does |
|---|---|---|---|
| `mode` | `bundled` | `bundled`, `external`, `off` | `bundled` starts Tray and the worker. `external` starts nothing: this server uses a Tray set up elsewhere. `off` starts nothing, and pipelines that must run on Tray wait with a message saying why |
| `tray.port` | `8099` | 1024–65535 | Tray's port on 127.0.0.1 |
| `worker.port` | `8098` | 1024–65535, not the same as `tray.port` | The worker's port on 127.0.0.1 |
| `tray.heap` | `256m` | A number followed by `m` or `g`, such as `512m` or `1g` | The most memory Tray's Java heap may use |
| `worker.heap` | `2g` | As above | The most memory the worker's Java heap may use |
| `worker.slots` | `3` | 1–64 | How many pipelines the worker runs at once |
| `worker.stop-wait-seconds` | `60` | 0–3600 | When the server stops, how long the worker's running pipelines may take to finish |
| `worker.connector-rescan-seconds` | `30` | 0–3600 | How often the worker looks for connector plugins that were installed, turned off or removed on the server. `0`: only when it starts |
| `tray.start-wait-seconds` | `30` | 5–600 | How long `start-pentaho` waits for Tray before it starts the server anyway |
| `tray.keep.logs` | `true` | `true`, `false` | Tray keeps the log of every ended run for 14 days, encrypted with `tray/data/run-log-key`. See [Run logs](#run-logs). `false`: Tray keeps none, and a run's log is gone once the worker drops the run; the key stays |
| `tray.database.url` | empty | A JDBC address | Tray's own database. Empty: a file in `tray/data` (H2). See [Tray's database](#trays-database) |
| `tray.database.username` | empty | | The user name for that database |
| `tray.scans.max-rows` | `1000000` | 1–10,000,000 | The most rows one Helix Data Services scan may read. A query that needs more fails with a message naming this setting. Report previews keep Tray's own limit (100,000) |
| `tray.scans.max-bytes` | `1073741824` (1 GB) | 1–2147483648 | The most bytes one scan may read |
| `tray.scans.max-seconds` | `600` | 1–3600 | The most time one scan may take |
| `long-worker.enabled` | `false` | `true`, `false` | Starts a second worker for long runs. See [A second worker for long runs](#a-second-worker-for-long-runs) |
| `long-worker.port` | empty | 1024–65535, not `tray.port` or `worker.port` | Its port on 127.0.0.1. Empty: the next free port after `worker.port`, chosen at its first start and kept in `tray/data/worker-long.port` |
| `long-worker.heap` | `2g` | As `worker.heap` | The most memory its Java heap may use |
| `long-worker.slots` | `2` | 1–64 | How many long runs it runs at once |

### Tray's database

Tray keeps its list of workers, the queue and the run history in a database. Out of the box this is a file in `tray/data`. For production, PostgreSQL is recommended:

```properties
tray.database.url=jdbc:postgresql://db.internal:5432/tray
tray.database.username=tray
```

Put the password as `database-password=...` in `tray/data/secrets.properties`, which only the server's account can read. Never put it in `bundled.properties`.

### Database drivers for the worker

The worker uses the drivers in `tomcat/lib` for HSQLDB, PostgreSQL and MySQL. For any other database, put its driver jar in `tray/worker/drivers` (create the folder) and restart the server.

### Connectors

The worker uses the connector plugins installed on this server. It reads only each connector's description and driver files, and checks them against what the Plugin Manager installed. Connectors that are turned off on the server are not used. Connections can only be used on workers when **Usable by workers** is on for them.

### A second worker for long runs

A long or looping pipeline shares the worker's memory with every other pipeline there. When it runs out of memory, the worker stops, and the other pipelines on it stop with it. With `long-worker.enabled=true`, the launcher starts a second worker for long runs (CWDI-652):

- it has its own heap (`long-worker.heap`, 2 GB), slots (`long-worker.slots`, 2), port, keys and folders in `tray/data` (`worker-long-*`), and its own log, `tray/logs/worker-long.log`;
- it has the label `pool=long`. Tray sends long runs only to it, and keeps all other runs off it, even when it is idle. A run is long when it is submitted as long (`longRun` in Tray's job API), or when its pipeline's last runs took longer than Tray's `tray.long-runs.hours` (4) at the median. A long run waits while this worker isn't running, with the reason `no_long_run_worker`;
- Tray approves it for runs of this server by itself, as it does the first worker, with the fingerprint of its own keys;
- when it runs out of memory, only it stops, and the launcher starts it again. The first worker and its pipelines go on.

It runs under the same account as the first worker and the server (`worker.account=server`), so its pipelines can read what the first worker's can. With `worker.account=separate` it isn't supported yet: the settings check says so.

## Starting and stopping

- **Start:** `start-pentaho` starts Tray, waits up to `tray.start-wait-seconds` (30) for it, then starts the worker and the server. If Tray or the worker can't start, the server starts anyway.
- **While running:** if Tray or the worker stops by itself, the launcher starts it again. The wait between attempts doubles each time, up to five minutes. A process that ran for ten minutes starts the count over.
- **Stop:** `stop-pentaho` stops the worker first. Its running pipelines get `worker.stop-wait-seconds` (60) to finish, and it takes no new ones. Then it stops the server, then Tray. Only the processes that the launcher started are stopped; each is recognised by its process id and start time.

The launcher asks the worker to stop by creating the file `tray/data/worker.stop` (only the server's account can write there), and also sends SIGTERM on Linux and macOS. So on Windows too, where there is no SIGTERM, running pipelines get `worker.stop-wait-seconds` to finish (CWDI-391). The worker exits by itself once its pipelines are done. If it hasn't ended 15 seconds after that wait, it is stopped at once. A `worker.stop` file left over from a crash is removed when the worker starts.

### Commands

Run these from the server folder (on Windows, the same with `java` or `javaw`):

```sh
java -jar tray/lib/helix-tray-launcher.jar status .
java -jar tray/lib/helix-tray-launcher.jar stop .
```

- `status` prints one line, such as `Bundled Tray: running` or `Bundled Tray: not_running - <reason>`.
- `stop` stops the worker (both workers, with the worker for long runs), then Tray, without stopping the server. They start again at the next `start-pentaho`.

## The status file

The launcher keeps `tray/status.properties` up to date. Don't edit it. It has three lines: `state`, `at` (when it was written) and, when something is wrong, `reason`.

| State | What it means |
|---|---|
| `starting` | The launcher is starting Tray and the worker |
| `running` | Tray answers and the worker runs |
| `not_running` | Something stopped them; `reason` says what (see [Troubleshooting](#troubleshooting)) |
| `stopped` | They were stopped with the server, or with the `stop` command |
| `external` | `mode=external`: this server uses a Tray set up elsewhere |
| `off` | `mode=off`: nothing runs here |

When Tray can't be reached or isn't set up, the Tray page adds this state to its message, for example "The Tray that comes with this server doesn't run: port 8099 on 127.0.0.1 is taken by another program".

## Using your own Tray, or none

In `tray/bundled.properties`:

- `mode=external`: this server uses a Tray set up elsewhere, and nothing starts here. Set that Tray's address and tokens in two places:
  - the Tray page: `pentaho-solutions/system/helix-tray/tray.properties` (`tray.enabled`, `tray.url`, `tray.adminToken`), and
  - Studio Pipelines: `pentaho-solutions/system/studio-pipelines/settings.xml` (`tray-url`, `tray-submit-token`).
- `mode=off`: nothing starts. Pipelines that must run on Tray wait, with a message saying why.

You can also keep `mode=bundled` and add more workers on other machines to the same Tray. Because the bundled Tray only listens on 127.0.0.1, workers on other machines can't reach it. For more than one machine, run Tray on its own (see the Tray administrator guide) and switch to `mode=external`.

## Run logs

The Tray page shows each run's log. Where it comes from:

- **While a run runs, and for an hour after it ended,** from the worker. The worker keeps an ended run's log in a file in its home folder (`tray/data/worker-home/.kettle/tray-run-logs`, or under `state/` when the worker runs under its own account; only that account can read it), not in memory.
- **After that,** from Tray's kept logs (`tray.keep.logs`, on by default), for 14 days. With `tray.keep.logs=false`, the log is gone once the worker drops the run.
- **The worker's own status page** (`/kettle/status`) lists the runs the worker still has, but shows an empty log for a run whose log has moved to its file. Use the Tray page.

## Upgrading

- **A server that already uses another Tray keeps it.** At the first start after the upgrade, if the Tray page or Studio Pipelines already points to another Tray, `mode` becomes `external` by itself, and nothing new starts.
- **Keep `tray/data` and `tray/bundled.properties`.** They hold the tokens, the run log key, Tray's database, and the worker's keys. Without the run log key, the logs Tray kept so far can't be read; new ones are kept with a new key. If you copy a new server package over the old one, copy these two back. Without them:
  - new tokens are made, but the Tray page and Studio Pipelines keep the old ones (settings that exist are never changed). The Tray page then says "Tray refused this server". Clear `tray.adminToken` in `tray.properties` and `tray-url` and `tray-submit-token` in Studio Pipelines' `settings.xml`, and restart, so they are filled in again;
  - the worker gets new keys. Check the worker on the Tray page under **Runs of the Pentaho Server**.
- **Pipelines inside the server.** After an upgrade, pipelines may stop running inside the server. See "Upgrading" in [Transformations and jobs on workers](scheduled-pipelines-on-workers.md).

## Security

- Tray and the worker listen on 127.0.0.1 only, and the tokens are in files only the server's account can read.
- By default the worker runs under the same operating-system account as the server. A pipeline can then read every file that account can read, including the server's settings and Tray's tokens. For production, run the worker under an account of its own (next section), or use workers on other machines (`mode=external`).
- Back up `tray/data` with the server. Treat it like a password file. Back up `tray/data/run-log-key` apart from Tray's database too: the kept logs can't be read without it.
- Fair sharing counts runs and scans per person. Only Studio Pipelines' token (and Tray's admin token) may tell Tray which person a run or scan is for (`tray.fairness.submit-on-behalf`). Any other token that names a person is ignored, and the run counts as that token's own.

## Run the worker under its own account

With `worker.account=separate` the worker runs as its own service under an account that can read only what it loads (CWDI-392). The launcher still starts Tray and approves the worker. It no longer starts the worker; at each start it writes the worker's **kit** to `tray/worker-service/`:

| Folder | Written by | Holds |
|---|---|---|
| `env/` | the launcher (the server's account); the worker can only read it | `worker.properties` (ports, memory, slots, stop wait, the server's address, the **registration token** and the worker's Carte password; never Tray's admin or submit token), `keys/` (the worker's keys, so they match what Tray approved), `connector-plugins.txt` (the server plugins with connectors) |
| `state/` | the worker's account only | its Kettle home, working folder, `logs/worker.log`, and its stop file |

The worker reads nothing else of the server folder: no `tray/data`, no `bundled.properties`, nothing in `pentaho-solutions/system` other than the Kettle plugins and each plugin's `connectors/` folder. It is told which plugins to look at (`HELIX_CONNECTOR_PLUGINS`), so it never lists `system/`.

### Linux (systemd)

Stop the server, then, as root:

```sh
sudo tray/service/install-worker-service.sh          # --user NAME, --java PATH if needed
./start-pentaho.sh                                   # as the server's account: writes the kit
sudo systemctl start helix-tray-worker
```

The script:
- creates the system account `helix-worker`, with no login and no home;
- **closes the server folder to every other account**: `chmod -R o-rwx`, plus a default access list so files added later (a plugin, an upgrade) are closed too;
- uses access lists (`setfacl`, from the `acl` package; the script refuses without it) to give `helix-worker` read access to:
  - `WEB-INF/lib` and `WEB-INF/classes`;
  - the database drivers in `tomcat/lib`;
  - `tray/worker` and the launcher jar;
  - `pentaho-solutions/system/pipelines/plugins`;
  - each plugin's `connectors/` folder and its checksum file;
  - the folders above them, which it can pass through but not list;
- installs `helix-tray-worker.service`:
  - `User=helix-worker`;
  - `KillMode=mixed`, so a stop lets running pipelines finish (`worker.stop-wait-seconds`);
  - `Restart=on-failure`;
  - `ProtectSystem=strict`, so only `tray/worker-service/state` is writable;
  - `PrivateTmp`, `NoNewPrivileges`;
- sets `worker.account=separate`.

After installing a connector plugin, run `sudo tray/service/install-worker-service.sh --refresh` so the worker can read it.

`--uninstall` removes the service, the account, its access lists and the kit, and sets `worker.account=server` again. It does **not** give other accounts back their access to the server folder: the install removed it, and that is usually what you want anyway.

`stop-pentaho.sh` doesn't stop the worker service; stop it with `systemctl stop helix-tray-worker`. It keeps running while the server restarts and reconnects to Tray by itself.

### Windows

Stop the server, then, in an elevated PowerShell:

```powershell
tray\service\install-worker-service.ps1                 # -Java C:\path\to\bin\java.exe if needed
start-pentaho.bat                                        # writes the kit
Start-Service HelixTrayWorker
```

The script:
- installs the service `HelixTrayWorker` under the virtual account `NT SERVICE\HelixTrayWorker`, which has no password to manage. The service wrapper is Tomcat's procrun, copied to `tray\service\helix-tray-worker.exe`.
- Its stop runs `worker-stop`, which asks the worker through its stop file to let running pipelines finish.
- It removes Users, Authenticated Users and Everyone from the server folder, and keeps the server's account, Administrators and SYSTEM.
- It grants the worker read access to the same folders as on Linux, and modify access to `tray\worker-service\state`.

`-Refresh` and `-Uninstall` work as on Linux.

## Troubleshooting

| What you see | Why | What to do |
|---|---|---|
| Status `not_running`: "port 8099 on 127.0.0.1 is taken by another program" (or 8098) | Another program uses the port | Stop that program, or set another `tray.port` or `worker.port`, then restart the server |
| Status `not_running`: "fully-qualified-server-url isn't set" or "must be https, or an address of this machine" | The worker can't fetch runs from that address | Set `fully-qualified-server-url` in `server.properties` to an https address or to `http://localhost:<port>/pentaho`, then restart |
| Status `not_running`: "... is missing; this server package has no bundled Tray" | The package was built without Tray | Use a full server package, or `mode=external` |
| Status `not_running`: "... must be a number from ... to ..." or "must look like 512m or 2g" or "mode must be bundled, external or off" | A value in `bundled.properties` isn't valid | Correct it and restart |
| Status `not_running`: "the worker's keys couldn't be made or read" | The worker's key file in `tray/data` can't be read | See `logs/launcher.log`. Check that the server's account owns `tray/data` |
| Status `not_running`: "Tray didn't answer within 30 s" or "Tray stopped while starting" | Tray failed to start | See `logs/tray.log`. A slow machine may need a higher `tray.start-wait-seconds` |
| Status `not_running`: "Tray stopped by itself" or "the worker stopped by itself; it starts again soon" | The process ended. The launcher starts it again | See `logs/tray.log` or `logs/worker.log`. A process that runs out of memory ends (exit code 3) and the launcher's log says so: raise `worker.heap` or lower `worker.slots` |
| Tray page: "Tray refused this server" | The admin token in `tray.properties` doesn't match Tray's | See [Upgrading](#upgrading): clear `tray.adminToken` and restart |
| Tray page: "Tray can't be reached" | Tray doesn't run, or the address in `tray.properties` is wrong | Check `status.properties` and `logs/tray.log` |
| Users see "No worker is connected" | The worker hasn't registered | Check the Tray page and `logs/worker.log` |
| The worker is **Online** but runs of the server wait with "an administrator must first allow workers to run it" | Its approval for runs of the server ended | Open the worker on the Tray page and approve it under **Runs of the Pentaho Server** |
| A pipeline fails with a missing driver | The worker lacks the driver | Put the jar in `tray/worker/drivers` and restart |
| Out of memory errors in `worker.log` | Pipelines need more heap | Raise `worker.heap`, or lower `worker.slots` |

### FAQ

**Do I have to use the bundled Tray?** No. Set `mode=external` to use your own Tray, or `mode=off` to run nothing.

**Can I stop Tray without stopping the server?** Yes: `java -jar tray/lib/helix-tray-launcher.jar stop .`. Pipelines then wait until Tray runs again, after the next server start.

**Where do I see why a run waits?** On the Tray page, in the **Queue**, under **Placement**. The person who started the run sees a short reason too.

**Can other machines use this Tray?** No. It listens on 127.0.0.1 only. Run Tray on its own for several machines.
The launcher starts it in evaluation mode (`tray.mode=evaluation`). Run on its own, Tray starts in production mode,
which needs https, strong tokens and approval of new workers; see Tray's admin guide.

## Screenshots to add

None of these are in the guide yet. Take them on a test server with sample data.

1. The console's **Administration > Tray** page right after a first start, with `helix-bundled-worker` **Online** and 0 of 3 slots in use. File: `docs/images/bundled-tray/tray-page-first-start.png`.
2. The worker's details sheet, showing **Runs of the Pentaho Server** as **Approved** with "Approved by: bundled setup". File: `docs/images/bundled-tray/bundled-worker-approved.png`.
3. The Tray page's red banner "Tray can't be reached" with the bundled Tray's status added (for example a port taken). File: `docs/images/bundled-tray/tray-unreachable-port-taken.png`.
4. A terminal with `java -jar tray/lib/helix-tray-launcher.jar status .` printing `Bundled Tray: running`. File: `docs/images/bundled-tray/launcher-status.png`.

<!-- ![The Tray page after the first start](images/bundled-tray/tray-page-first-start.png) -->
