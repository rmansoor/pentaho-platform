# Tray and one worker come with the server

For administrators installing or upgrading the server.

Pipelines run on Tray workers, not inside the Pentaho server. So that a new server can run pipelines without any setup, it brings Tray and one worker in the `tray` folder. `start-pentaho` starts both with the server, and `stop-pentaho` stops them.

## Memory: plan for about 3 GB more

With the default sizes, the machine needs about **3 GB more** than the server alone:

| | Heap | Whole process |
|---|---|---|
| Worker, 3 pipelines at once | 2 GB | up to about 2.5 GB |
| Tray | 256 MB | about 300 MB |

The sizes were measured with a pipeline of 1 million rows, a sort in memory and a lookup in 100,000 rows. Three of them at once used about half of the worker's 2 GB. Wider rows, or bigger sorts in memory, need more.

On a small machine, set `worker.heap=1g` and `worker.slots=2` in `tray/bundled.properties`. Big pipelines then run out of memory sooner.

## Ports

Tray listens on `127.0.0.1:8099` and the worker on `127.0.0.1:8098`. Neither port can be reached from other machines. To use other ports, change `tray.port` and `worker.port` in `tray/bundled.properties`.

If a port is taken, the server starts anyway. Pipelines then wait, and the reason is shown in two places: on the Tray page, and in `tray/status.properties`.

## What happens at the first start

1. **Tokens are made.** The tokens that Tray, the worker and the server share are made with a secure random generator. They are written to `tray/data/secrets.properties`, which only the server's account can read. They are never logged, and a token that exists is never replaced.
2. **The worker's keys are made.** Tray approves exactly these keys, once, for runs of this server. If the keys change later, an administrator approves them on the Tray page, as for any other worker.
3. **Empty settings are filled in.** If the Tray page (`system/helix-tray/tray.properties`) and Studio Pipelines (`system/studio-pipelines/settings.xml`) have no Tray yet, they get this one. Settings an administrator already made are never changed.

The worker reads runs from the server at its `fully-qualified-server-url` (`system/server.properties`). That address must be https, or an address of this machine (`localhost` or `127.0.0.1`).

## Starting and stopping

- **Start:** `start-pentaho` starts Tray, waits up to 30 seconds for it, then starts the worker and the server. If Tray or the worker can't start, the server starts anyway.
- **While running:** if Tray or the worker stops by itself, it is started again. The wait between attempts grows each time, up to five minutes.
- **Stop:** `stop-pentaho` stops the worker first. Its running pipelines get `worker.stop-wait-seconds` (60) to finish. Then it stops the server, then Tray. Only the processes the launcher started are stopped; each is recognised by its process id and start time.

On Windows, the worker is stopped at once, without waiting for its pipelines.

## Using your own Tray, or none

In `tray/bundled.properties`:

- `mode=external`: this server uses a Tray set up elsewhere, and nothing starts here. Set that Tray's address and tokens on the Tray page's settings and in Studio Pipelines' settings.
- `mode=off`: nothing starts. Pipelines that must run on Tray wait, with a message saying why.

**Upgrading:** a server whose Tray page or Studio Pipelines already points to another Tray keeps it. At the first start, `mode` becomes `external` by itself, and nothing new starts.

## Security

The worker runs under the same account as the server. A pipeline can therefore read every file that account can read, including the server's settings and these tokens. For production, run the worker under an account of its own, or use workers on other machines (`mode=external`).
