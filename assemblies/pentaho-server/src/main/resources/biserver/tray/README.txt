Tray and one worker come with this server (CWDI-330)
===================================================

Pipelines run on Tray workers, not inside the Pentaho Server. So that a new server runs pipelines without any setup,
this folder holds Tray (lib/tray-server.jar) and one worker: a Carte made from the server's own Kettle libraries and
plugins (../tomcat/webapps/pentaho/WEB-INF), with the Tray plugin (worker/plugins) and Jetty (worker/lib).

start-pentaho (and start-pentaho-debug) starts them before the server, and stop-pentaho stops them: the worker first,
so the pipelines it runs can finish (worker.stop-wait-seconds), then the server, then Tray. If they can't start, the server starts anyway; pipelines
then wait, and status.properties and the Tray page say why. Only the processes that the launcher started are stopped.

Settings: bundled.properties (mode, ports, memory, database).

Plugins the worker keeps in step (CWDI-636): plugins Tray wants on every worker go into data/worker-plugins (with the
worker service, worker-service/state/plugins), never into the server's own system/pipelines/plugins. The worker installs
them with the server's Plugin Manager command line (../plugin-manager/lib/helix-plugins.jar) and checks them against
the server's trusted keys (pentaho-solutions/system/.plugin-manager/trusted-keys.json), copied read-only at every start.
After a change the worker restarts itself to load it, and the launcher starts it again at once.

Memory: about 3 GB more than the server alone, with the default sizes (2 GB heap for the worker, 256 MB for Tray).

First start: data/secrets.properties gets the tokens that Tray, the worker and the server share. They are made with a
secure random generator, and only this account can read data/ and the settings that hold them. They are never logged, and a
token that exists is never replaced. The worker's keys are made at the same time, and Tray approves exactly those keys,
once, for runs of this server. Keys that change later need an administrator's approval on the Tray page.

Run logs: Tray keeps the log of every ended run for 14 days, encrypted with data/run-log-key, which is made at the first
start and never replaced (tray.keep.logs=false turns this off). Back the key up with data/: without it, the logs kept so
far can't be read.

By default the worker runs under the same account as the server. A pipeline can then read every file that this account
can read, including the server's settings and these tokens. For production, run the worker under an account of its
own: service/install-worker-service.sh (Linux, systemd) or service\install-worker-service.ps1 (Windows) sets that up
(worker.account=separate; the worker's kit is then in worker-service/). Or use workers on other machines
(mode=external with your own Tray).

Logs: logs/launcher.log, logs/tray.log, logs/worker.log.

Database drivers for the worker: those in ../tomcat/lib (HSQLDB, PostgreSQL, MySQL) are used; put others in
worker/drivers.

Commands (from the server folder; on Windows use the same with javaw or java):
  java -jar tray/lib/helix-tray-launcher.jar status .
  java -jar tray/lib/helix-tray-launcher.jar stop .
