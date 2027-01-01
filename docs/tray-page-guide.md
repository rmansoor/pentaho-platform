# The Tray page: workers, queue and runs

Helix runs transformations and jobs (pipelines) on **workers**: Carte servers that register with **Tray**. Tray keeps the list of workers, queues each run and sends it to a worker that can take it. The console's **Tray** page shows all of this and lets administrators manage it.

This guide has two parts:

- [For users](#for-users-when-a-run-waits-or-is-refused): what you see in the console, in schedules and in Studio Pipelines when a run waits, fails or is refused, and what to do.
- [For administrators](#for-administrators-the-tray-page): every part of the Tray page.

Related guides:

- [Install guide: the Tray and worker that come with the server](bundled-tray.md)
- [Transformations and jobs on workers](scheduled-pipelines-on-workers.md): may pipelines run inside the server, schedules, "Run" on a file, the runs API
- The Tray administrator guide (`docs/admin-guide.md` in the kettle-tray repository): Tray's own settings, adding workers, fair sharing, allowed folders

## Who can do what

| What | Permission needed |
|---|---|
| Open the Tray page and everything on it, including its settings | **Administer Tray** |
| Run a transformation or job, on a worker or in the server | **Execute** (Run pipelines) |
| Schedule a transformation or job | **Execute** and **Schedule Content** |
| See and stop your own runs, and read their logs | **Execute**; you see only runs you started |
| See and stop anyone's runs, read any run's log | **Administer Tray** |

Users without Administer Tray who open the Tray page see "You can't see Tray" and "Tray administration needs the Administer Tray permission."

**Administer Tray** (`tray.admin`) is the Tray plugin's own permission (CWBA-1191), granted in Users & Roles. When the server first reads the plugin, every role with **Administer Security** gets it, so administrators keep the page. The server learns of the permission from the plugin's `helix-plugin.json`, in `pentaho-solutions/system/helix-tray/`. A server package and the Plugin Manager put it there. If you copy the plugin in by hand, copy `helix-plugin.json` too, then restart the server: without it, no role has Administer Tray, and even the administrator sees "You can't see Tray".

---

# For users: when a run waits or is refused

A run on a worker can wait before it starts. That is normal when all workers are busy. The run starts by itself as soon as a worker can take it. You can leave the page; the run goes on.

## "Run" on a transformation or job in the console

When you open a transformation or job, a panel says "It runs on a worker, not on this server. You can leave this page; the run goes on." Press **Run**. The panel shows:

| Field | What it shows |
|---|---|
| **State** | One of the states below |
| **Started by** | Who started it, and when |
| **Running since** | When a worker started it |
| **Ended** | When it ended |
| **Worker** | The worker that runs it |
| **Run id** | Give this to your administrator when you ask about a run |
| **Log** | **Show log**, **Refresh log**, **Hide log**. "The last {lines} lines. Each time a log is opened or refreshed, the server records who read it." |

### Run states

| State | What it means |
|---|---|
| Waiting | No worker has taken it yet. The reason is shown below the state |
| Preparing | A worker is getting it ready |
| Running | A worker runs it |
| Paused | An administrator paused it |
| Stopping | It is being stopped. Steps first finish what they are in the middle of |
| Finished | "It ended without errors." |
| Failed | "It ended with errors." Open the log |
| Stopped | "It was stopped before it was done." |
| Lost | "Nobody knows how far it got. Check what it wrote before you run it again." |
| Not started | "It waited longer than it may." |

### Why a run waits or can't start

| Message | What it means | What to do |
|---|---|---|
| No worker is connected. An administrator can check the Tray page. | No worker is registered or online | Ask an administrator |
| All workers are busy. It starts when one is free. | Every worker that can run it is full | Wait |
| The workers are finishing their runs and take no new ones for now. | Workers are being drained, for example before maintenance | Wait, or ask an administrator |
| The workers haven't answered for a moment. | Workers missed their heartbeats | Wait a minute. If it stays, tell an administrator |
| No connected worker has the labels this run needs. An administrator can check them on the Tray page. | The run needs a worker with certain labels | Ask an administrator |
| The connected workers are too old for this run. An administrator can update them. | The workers lack a feature this run needs | Ask an administrator to update the workers |
| It has script or file steps, and no worker may run those for you. An administrator can allow it. | Steps that run code are only allowed for some people or schedules | Ask an administrator |
| The connected workers aren't approved yet. An administrator does that on the Tray page. | New workers wait for approval | Ask an administrator |
| The workers can't reach this server. An administrator can check their connection. | Workers fetch each run from the server, and can't | Tell an administrator |
| The workers don't trust this server's certificate. An administrator can correct it. | https certificate problem between workers and server | Tell an administrator |
| The workers aren't connected over https, which this run needs. An administrator can set it up. | The run carries values that are only sent over https | Tell an administrator |
| No Tray is set up on this server. An administrator can set it up. | The server has no Tray | Ask an administrator |
| Tray doesn't answer. Try again shortly, or tell an administrator. | Tray is down or restarting | Try again in a minute |
| The worker restarted before it reported how this run ended. | The run is lost | Check what it wrote, then run it again |
| The worker stopped answering before it reported how this run ended. | The run is lost | As above |
| The worker never reported that it started this run. | The run is lost | As above |

When you press **Run** and the server can't take the run at all, the panel says "It can't run now:" followed by one of these:

| Message | What to do |
|---|---|
| Running on workers is switched off on this server. | Ask an administrator |
| No place to run transformations and jobs is set up on this server. Ask an administrator. | Ask an administrator |
| The server can't reach its workers. Try again shortly, or tell an administrator. | Try again later |
| You need the right to run transformations and jobs. An administrator can grant it in Users & Roles. | Ask for the **Execute** permission |
| The file isn't there any more, or you may not read it. | Check the file and its permissions |
| The file can't run as it is. Open it and check its connections. | Open the file and fix it |
| Too many runs are waiting or running. Try again when some have ended. | Wait, then try again |
| The file needs an administrator's approval first. | Ask an administrator to approve it |
| The server gave no reason this page knows. | Try again, or give the run id to an administrator |

Other messages in the panel:

- "The server didn't say whether this file can run." Press **Try again**.
- "This run isn't there any more, or it isn't yours." You can only see runs you started.
- "The state of this run couldn't be loaded. It isn't affected." The run goes on; reload the page.
- "There are no log lines yet.", "The log couldn't be loaded."

## Schedules

A schedule's **Last run** is when the schedule started the run. The run may still be waiting or running. When a run fails or can't start, the schedule gets a note for its owner, with the time and "Run id, for your administrator: {id}". The next run that ends well removes the note.

| Note | What to do |
|---|---|
| A run was skipped, because the one before it hadn't ended. | Nothing, or make the schedule less frequent |
| The last run ended with errors. | Open the file and check its log |
| The last run was stopped. | Someone stopped it. Run it again if needed |
| The last run was interrupted, because its worker stopped answering. | Check what it wrote, then run it again |
| The last run wasn't started, because no worker was free in time. | Ask an administrator to add capacity, or move the schedule |
| The last run wasn't started: you need the right to run transformations and jobs. An administrator can grant it. | Ask for the **Execute** permission |
| The last run wasn't started: the file isn't there any more, or you may not read it. | Fix the schedule's file |
| The last run wasn't started: the file can't run as it is. Open it and check its connections. | Open the file and fix it |
| The last run wasn't started: too many runs were waiting or running. | Wait; the next due time runs again |
| The last run wasn't started: no worker is set up on this server. Ask an administrator. | Ask an administrator |
| The last run wasn't started: the server couldn't reach its workers. | Tell an administrator if it happens again |
| The last run wasn't started: the file needs an administrator's approval first. | Ask an administrator |
| The last run failed. | Give the run id to an administrator |

## Studio Pipelines

In the pipeline designer, the **Run** dialog asks where to run under **Run on**:

- **This server (for trying things out)**: "Runs here are for trying things out: at most 2 minutes and 10,000 input rows. Steps that run code need a worker."
- **A worker**: "Runs on a worker have no 2-minute or row limit. Steps that run code or commands run on workers only for administrators, or in a schedule an administrator approved."

If the server runs pipelines only on workers, the dialog says "This server runs pipelines only on workers."

The run panel shows these states: Starting, Queued, Waiting, Preparing, Running, Paused, Stopping, Finished, Failed, Stopped, Lost, Not started. While a run waits, the reason is shown beside the state. The reasons are the same as in the console table above. Studio Pipelines also shows these:

| Message | What it means | What to do |
|---|---|---|
| Waiting: no worker is connected yet. | No worker is online | Ask an administrator |
| Waiting: every worker that can run it is busy. It starts when one is free. | All slots are full | Wait |
| Waiting: no connected worker can run this pipeline yet. | No worker has the right labels or version | Ask an administrator |
| Waiting: other runs for the same person or project go first, so everyone gets a turn. | Fair sharing holds it back | Wait |
| Waiting: the workers didn't start it. They are asked again in a few minutes. | Workers refused it; often a setting or file is missing on them. The reason may follow: "each for the same reason: …" | Wait, or tell an administrator |
| Waiting: an administrator must first allow workers to run it. | A worker needs approval for runs of the server, or a Tray setting is missing | Ask an administrator |
| Waiting: no connected worker has the plugins this pipeline needs ({plugins}). An administrator must install them on a worker. | A step's plugin is missing on every worker | Ask an administrator to install the plugin on a worker |
| No worker could reach this server. | Workers can't fetch the run | Tell an administrator |

When a run has ended, it may say:

| Message | What to do |
|---|---|
| The run ended with errors. Its log says which. | Open the log. **Explain this error** asks the assistant |
| The run was stopped on the worker. / The run was stopped. | Run it again if needed |
| The worker couldn't load the pipeline. | Open the pipeline, fix it and save it |
| A worker didn't start the run, so another one is tried. | Wait |
| The run took longer than it may and was stopped. | Make it faster, or ask about the time limit |
| The worker restarted during the run, so nobody knows how far it got. | Check what it wrote, then run it again |
| The worker went away during the run, so nobody knows how far it got. | As above |
| The worker never said what became of the run. | As above |
| No worker was free in the time the run may wait, so it never started. | Run it again later |
| No worker was connected in the time the run may wait, so it never started. | Ask an administrator |
| No worker that can run this pipeline was connected in the time the run may wait, so it never started. | Ask an administrator |
| The run never started: an administrator must first allow workers to run it. | Ask an administrator |
| The run never started: no worker had the plugins this pipeline needs ({plugins}) in the time the run may wait. | Ask an administrator to install them |
| No worker started it in the time the run may wait: each one refused it. | Tell an administrator; the reason is in each worker's log |
| The worker was lost during the run, and no other one was free in the time the run may wait. | Run it again |
| Tray didn't accept the run. | Tell an administrator |
| The server stopped before the run was queued, so it never started. | Run it again |
| The run couldn't start. / The pipeline couldn't start on the worker. The worker's log says why. | Tell an administrator |
| A step of the pipeline needs a plugin the worker doesn't have. Install it on the workers, or run the pipeline on this server. | Ask an administrator |
| The worker couldn't read the pipeline. Open it in the designer, fix it and save it, then run it again. | Fix and save the pipeline |
| A step couldn't start on the worker, for example a database it couldn't reach. The worker's log says which. | Check the connection; ask an administrator for the log |
| The run couldn't start: connector type {type} isn't available, because its plugin is turned off or removed on this server. Turn the plugin on again, or ask an administrator. | Ask an administrator |
| The run couldn't start: connector type {type} isn't on the worker, and the worker couldn't get it from this server. … | Use only connections marked **Usable by workers**; ask an administrator |

---

# For administrators: the Tray page

Open **Administration > Tray** in the console. The page refreshes every 10 seconds. Use the **Refresh** button for an update now.

From top to bottom, the page has:

1. [Where pipelines run](#where-pipelines-run)
2. [Execution environment](#execution-environment) and its banners
3. [Workers](#workers), with a details sheet for each worker
4. [Queue](#queue)
5. [Runs](#runs), with a sheet for each run
6. [Before you switch: what reads rows from a transformation](#before-you-switch-what-reads-rows-from-a-transformation)

## When Tray isn't set up

The page shows "Tray isn't set up on this server" and a form (CWBA-901):

- **Use Tray on this server**: turns the page on.
- **Tray address**: such as `https://tray.internal:8443`.
- **Admin key**: Tray's `tray.admin-token`. It is stored encrypted (`ENC:`) and never shown again. The field only says "A key is saved. Type to replace it." **Remove the saved key** clears it.

**Test connection** tries the address and key without saving, and says what's wrong in plain words:
- "Connected to Tray. It knows {n} workers.";
- "Nothing answers at {url}. Check the address and that Tray is running.";
- "This server doesn't know the host {host}.";
- "Something answers at {url}, but it isn't Tray. Check the address.";
- "Tray refused the key. Copy tray.admin-token from Tray's settings again.";
- the secure connection failed (certificate, or http/https);
- the address sends this server somewhere else.

**Save** writes `pentaho-solutions/system/helix-tray/tray.properties`, readable by the server's account only, and keeps its other lines and comments. It applies at once, with no restart.

A new address needs the key typed again: a saved key is only used, and only tested, with the address it was saved for. Once Tray is set up, the form is behind **Change Tray settings** at the bottom of the page. When Tray can't be reached or refuses the key, it opens under the banner. Only users with Tray administration can see or change the settings. Each save and test is written to the audit log (`org.pentaho.platform.tray.audit`), without the key.

A server with the bundled Tray fills the settings in by itself at its first start. The file can still be edited by hand:

| Setting | Default | What it does |
|---|---|---|
| `tray.enabled` | `false` | `true` turns the page on |
| `tray.url` | empty | Tray's address, such as `https://tray.internal:8443` |
| `tray.adminToken` | empty | Tray's admin token (`tray.admin-token` in Tray). Store it encrypted: an administrator gets the `ENC:` form from `/pentaho/api/password/encrypt` |
| `tray.timeoutMs` | `5000` | How long the server waits for Tray on each call, in milliseconds (at least 100). Reading a run's log waits at least 10,000 |

If a setting is wrong, the page says "Tray settings are incomplete" and "Fix the settings below: {problem}." The problem is one of: `tray.url is not set`, `tray.url must be an http or https URL`, `tray.url is not a valid URL`, `tray.adminToken is not set`, `tray.adminToken is empty`, `tray.timeoutMs must be at least 100`, `tray.timeoutMs is not a number`.

## Where pipelines run

This card decides whether pipelines may still run inside the server.

- **Inside this server and on workers**: "As before this version. Each run inside the server is logged."
- **Only on workers**: "The default. Nothing runs inside this server. Without a connected worker, runs wait or are refused, and say why."

Choose one and press **Save**. "Saved. It counts from now on." No restart is needed. Below the choice, the page says where the current value comes from: "Chosen by {by} on {date}.", "Set in pentaho.xml (pipelines/server-runs).", or "Set by the older pipelines/use-run-service in pentaho.xml." "Not chosen yet" means nobody has chosen; the default applies. See [Transformations and jobs on workers](scheduled-pipelines-on-workers.md).

## Execution environment

The summary card shows:

| Figure | What it counts |
|---|---|
| Online | Workers that take runs |
| Stale | Workers that missed heartbeats |
| Offline | Workers whose lease has run out |
| Draining | Workers that finish their runs and take no new ones |
| Waiting for approval | Workers waiting for an administrator. Shown when approval is required or a worker waits |
| Slots in use | "{used} of {total}" across all workers |
| Queued jobs | Runs waiting in Tray's queue |
| Failed runs, 24 h | Runs that failed in the last 24 hours. Select the number to show them in **Runs** |
| Oldest heartbeat | How long ago the least recent heartbeat came |

### Banners

| Banner | What to do |
|---|---|
| "{n} workers have missed heartbeats. Check them before sending work." | Open the stale workers. Check the machine, the network and the worker's log |
| "{n} workers get no jobs from Tray. Open a worker marked "No jobs" to see why." | See [No jobs](#no-jobs) |
| "Tray can't be reached" / "The server couldn't contact Tray at {url}. Workers keep running; this page fills in again when Tray answers." | Check that Tray runs and that the address in **Tray settings** (open under the banner) is right; **Test connection** says what's wrong. With the bundled Tray, the page adds why it doesn't run |
| "Tray refused this server" / "Tray rejected this server's admin key. Enter Tray's tray.admin-token again in Tray settings below." | Enter the key again in **Tray settings** under the banner |

## Workers

The table lists every worker Tray knows. "No workers registered yet" means none has registered: start a Carte worker with the Tray plugin. It appears within seconds.

**Filters:** **Search workers** (name, id or address) and **State** (**All states** or one state). Select a label to show only workers with it; select it again to stop filtering. **Clear filters** resets them. Select a column heading to sort by it.

| Column | What it shows |
|---|---|
| Name | The worker's name. Select it to open its details |
| State | See the states below |
| Address | The address Tray uses to reach the worker |
| Slots | Runs in use and the worker's total |
| CPU load | Load average |
| Heap | Java memory in use |
| Running | Runs now |
| Last heartbeat | How long ago. "Late: missed {n} heartbeats" when it is late, "Never" before the first one |
| PDI version | The worker's engine version |
| Labels | `key=value` pairs the worker was started with |

### Worker states

| State | What it means | Gets new runs? |
|---|---|---|
| Pending | Registered, waiting for an administrator's approval | No |
| Online | Working normally | Yes |
| Draining | Finishes its runs, takes no new ones | No |
| Stale | Missed 3 heartbeats (45 seconds with the defaults). Usually comes back | No |
| Offline | Silent for its whole lease (60 seconds with the defaults). Its runs are lost after 24 hours | No |
| Deregistered | Shut down and told Tray so | No |

### Badges

- **Legacy**: "Registered through the old '<masters>' setting: no live figures." Such a worker never gets runs.
- **No jobs**: Tray sends this worker no jobs. See [No jobs](#no-jobs).
- **Resting**: the worker failed several runs in a row. See [Resting workers](#resting-workers).
- **Shared login**: "This worker's Tray plugin can't check Tray's signature, so Tray signs in with the shared Carte account (tray.carte.username). Upgrade its Tray plugin so it has no shared password."

### No jobs

When a worker is marked **No jobs**, its sheet says "Tray sends this worker no jobs" and one of these:

- "Its Tray plugin is too old for signed calls, so Tray would need a Carte account to start jobs on it, and none is set."
- "… Tray does that only when it knows which addresses your workers use, and no ranges are set."
- "… Its address is not https, so that account would travel unencrypted."

"Best fix: upgrade the Tray plugin and Carte on this worker. Then Tray needs no shared account for it."

## A worker's details

Select a worker to open its sheet. It has these parts.

**Worker:** Worker id, Address (with **Copy the address**), PDI version, Java, Operating system, CPU cores, Up for, Registered, Labels.

**Right now:** Heap, Load average, Threads, Slots in use, Running. "No figures yet" means it hasn't sent a heartbeat, or it registered the old way.

### Actions

The buttons depend on the state:

| State | Buttons |
|---|---|
| Pending | **Approve**, **Reject** |
| Online, Stale | **Drain** |
| Draining | **Resume** |
| Offline, Deregistered | **Remove** |
| Shutting down | none: "This worker is shutting down. It finishes what it runs and gets no new jobs, so it can't be resumed. When it starts again, it registers with Tray by itself." |

| Button | What it does | It asks first |
|---|---|---|
| **Approve** | Tray starts sending it runs. It stays approved when it registers again | "Approve {name}? …" → **Approve worker** |
| **Reject** | Tray forgets it. If it keeps running it registers again and waits for approval | "Reject {name}? …" → **Reject worker** |
| **Drain** | "Stop sending new jobs here; it finishes what it runs." Stays until you resume it, also across restarts | "Drain {name}? …" → **Drain worker** |
| **Resume** | Tray sends it runs again | No |
| **Remove** | "Forget this worker in Tray." Its state history goes too. If it starts again it registers as new | "Remove {name} from Tray, with its state history? …" → **Remove worker** |

**Keep as is** closes the question. If an action fails: "That didn't work: {message}".

Drain a worker before maintenance. Wait until **Running** is 0, then stop it.

### Resting workers

A worker that fails 3 runs in a row through its own fault (it restarted, went away, or couldn't be reached) rests. "Resting until {time} after {n} failed runs." While it rests, "Tray sends it new jobs only when no other worker can take them. A run that finishes here ends the rest." Failures of the pipeline itself, such as a step error, don't count. **Clear** ends the rest now, for instance after you fixed the worker.

### Runs of the Pentaho Server

Runs started from this server (schedules, "Run", Studio Pipelines) go only to workers approved for them. This part shows:

| State | What it means |
|---|---|
| Not offered | The worker doesn't take runs of the server |
| Not secure | The worker's address or connection isn't https (or on this machine), so it can't get them |
| Needs approval | The worker offers keys; an administrator must approve them |
| Approved | It gets runs of the server. **Approved by** says who, or "bundled setup" for the worker that comes with the server |

**To approve:**

1. Find the fingerprint in the worker's log. It writes: "Fingerprint of its keys, to compare in Tray before approving it: …".
2. Compare it with the **Key fingerprint** shown here.
3. Type or paste the worker's fingerprint into **Fingerprint from the worker's log** and press **Approve server runs**. A different fingerprint is refused.

**To end it:** press **End approval**. "Tray sends this worker no new runs of the Pentaho Server. Runs it holds now go on until they end or you stop them." The sheet then lists the runs still going (Pipeline, Started by, State, Since), with **Stop** and **Stop all**.

The approval also ends by itself when the worker comes back with other keys, another address or other labels, or after its secret is reset. Approve it again then.

### Running now and Recent runs

The runs the worker has now, and its ended runs. Select one to open it.

### Plugins

The plugins the worker reports, besides those built into the engine: **Plugin**, **Version**, **Installed by** (**Plugin Manager** or **Plugin folder**) and **Provides** (its step and job entry ids). Tray sends a run only to a worker that has the plugins the run needs.

- "Not reported": the worker's Tray plugin is too old to report plugins, or couldn't read them. Tray doesn't check such workers.
- "No plugins installed besides the ones PDI comes with."

### State history

Each change of state, with the reason and who caused it. Kept for 90 days.

### Over time

Charts of **Load average**, **Heap used**, **Slots in use** and **Threads**, for an **Hour**, a **Day** or a **Week**. Each shows the latest value, the average and the peak. Gaps are times with no heartbeat. **Show as a table** shows the figures as a table. Tray keeps minute figures for 7 days and hourly figures for 90 days.

## Queue

The runs Tray has not finished: "{queued} waiting · {held} sent to workers". "Nothing queued or running" when empty.

| Column | What it shows |
|---|---|
| Job | Name and type (Transformation or Job) |
| State | Queued, Sent, Running |
| Priority | 0–9; higher goes first |
| Worker | Where it was sent |
| Time | "Waiting {time}", "Sent {time}" or "Running {time}" |
| Placement | Why it waits, or where it would go: see below |
| Attempts | "{done} of {max}". "Before: {error}" shows why an earlier attempt ended |
| Actions | **Cancel** |

**Placement** gives Tray's own explanation: which workers were passed over and why, and which setting to change. It may also show:

- "Probably starts on the next free slot", "Probably starts in {min} to {max}", "Probably starts in about {time}", "Probably starts in at least {min}". "An estimate from the last runs of each pipeline ahead of it. It changes as other work arrives."
- "Usually {typical}, usually at most {most}" and "Estimate: {memory} memory, {cpu} processor time", "From the last {runs} finished runs of this pipeline". Shown after 3 finished runs.
- "Placed on the next dispatch pass": a worker is free; it goes within 2 seconds.

**Cancel** asks first: **Remove from queue** for a queued run, **Stop on worker** for one that was sent or runs. **Keep** leaves it. If it fails: "Couldn't cancel {name}: {message}".

### How Tray picks a worker

A worker can take a run when it is **Online**, has every label the run requires, has the plugins it needs, and has a free slot. Among those, Tray prefers the one with the most free slots, the lowest load and the most free heap. A run never fails for want of a worker: it waits and says why.

### Fair sharing

Within one priority, the queue takes turns between owners, so one person can't fill the workers. Tray can also limit how many runs one owner or project has going at once. A run held back shows it under **Placement**; its owner sees "Waiting: other runs for the same person or project go first". These are Tray settings (`tray.fairness.*`), see the Tray administrator guide.

All runs from one Helix server reach Tray under that server's name, so Tray counts them as one owner. A per-owner limit in Tray therefore limits all of one server's runs together.

### Allowed folders

Tray can limit which files and repository folders each caller may run (`tray.sources.allowed.*`). With none set, Tray runs repository objects and no local files; `tray.sources.allowed.default=any` allows everything. Runs from a Helix server are never limited by them: they come from the server's repository, which checks its own permissions. The limits apply to other callers, such as scripts that send `.ktr` files to Tray. A refused request gets "Not allowed: …". See the Tray administrator guide.

## Runs

Every run that workers have run, newest first. Tray keeps runs for 14 days unless set otherwise.

**Filters:** **Run state**, **Worker**, **Started** (**Any time** or **Last 24 hours**). **Show more** loads older runs.

| Column | What it shows |
|---|---|
| Run | Name. "via Tray" when Tray sent it |
| State | Waiting, Running, Paused, Stopped, Finished, Failed, Lost |
| Worker | Where it runs. "Worker not reachable" when Tray can't reach it |
| Started | When |
| Took | How long |

### A run's sheet

Select a run to open it.

- **Why it failed** or **Error**, with **Copy the error**. "The worker reported no reason. The log may tell more." when there is none. For lost runs: "How this run ended isn't known", with one of: "The worker restarted before it reported how this run ended.", "The worker stopped answering before it reported how this run ended.", "The worker never reported that it started this run."
- **Type**, **Started**, **Ended**, **Started by** (**Tray**, or "Something other than Tray").
- **Diagram** and a table of **Steps** (transformation) or **Job entries** (job): Read, Written, Input, Output, Rejected, Errors, Time, Rows/s, Result, Took. Select a step or entry to show its log lines; select a job entry that ran a transformation or job to look inside it: the sheet then shows that run's diagram and steps, under a path such as "nightly-load › Run child". Select the job's name in the path to go back. When the sheet opens on a failed run, the failed step or entry is chosen and in view.
- **Log**: see [Logs](#logs).

### Stopping, pausing and resuming

**Stop**, **Pause** (transformations only) and **Resume** work on any run, whoever started it. Each asks first:

- Stop: "Stop {name}? It can't be continued afterwards, and rows it has already written stay where they are." If Tray started it: "Tray's job for it is cancelled too, so it isn't tried again." → **Stop the run**
- Pause: "Pause {name}? Until you resume it, it keeps its memory and its database connections." → **Pause the run**
- Resume: "Resume {name}? It carries on where it paused." → **Resume the run**

**Leave it as it is** closes the question. Possible answers:

| Answer | What it means |
|---|---|
| The worker is stopping the run. Steps and entries first finish what they are in the middle of. | Wait |
| The worker has paused the run. / The run carries on. | Done |
| The run has ended. Its state: {state}. | It ended before your request |
| The worker changed nothing. The run's state: {state}. | Nothing to do |
| No clear answer came back, so it isn't known whether this happened. The state above shows it soon. | Wait and look again |
| The worker can't be reached, so nothing has changed. | Check the worker |
| The worker no longer has this run, so there was nothing to change. | Nothing to do |
| Nothing has changed: Tray, or Carte with its Tray plugin on this worker, is too old for this. | Update Tray and the worker |
| The worker refused, or gave an answer that Tray can't use. … | Check the worker's log |
| This worker isn't approved, or has deregistered, so Tray didn't ask it. | Approve it first |

To stop a run in the server itself (not on a worker), use **Administration > Pipeline runs**. It says "Only runs on this server are listed here. Runs on Tray workers are stopped on the Tray page." with an **Open Tray** button.

## Logs

**Who can read them:** on the Tray page, only users with Administer Security. A user who started a run reads its log in the run panel; nobody else but administrators can. Each reading is recorded in the audit log: who, which run, which part.

While a run is going: "Running: new lines appear every few seconds". **Go to the first error** jumps to it. With a step chosen, you see "Only the lines of {name}"; **Show the whole log** shows everything.

Logs come from the worker, which keeps a run only for a while. To read logs after that, Tray can **keep** them (encrypted, for 14 days by default). This needs a key in Tray's settings (`tray.runs.logs.key` or `tray.runs.logs.key-file`). The run's sheet then shows **Kept logs**.

| Message | What it means | What to do |
|---|---|---|
| Logs aren't kept: no key is set | Tray has no key | Give Tray a key (32 random bytes in Base64), restart Tray, and back the key up |
| Logs aren't kept: the key can't be used | The key is wrong | Tray's own log says why. Fix it and restart Tray |
| Kept by Tray until {time}. | The log is kept | |
| Tray is getting this log to keep it. | | Wait |
| Tray couldn't get this log to keep it yet, and tries again for up to 24 hours. | | Wait |
| Tray doesn't keep this log: the run ended before logs were kept. | | |
| Tray has deleted this log: logs are kept for {days} days. | | |
| Tray deleted this log early, because kept logs took more space than tray.runs.logs.total-size allows. | | Raise the limit in Tray |
| Tray keeps this log but can't read it, because key {key} isn't set any more. | The key was changed | Add the old key to `tray.runs.logs.old-keys`, restart Tray |
| The audit log is turned off, and kept logs are only shown when each reading is recorded. | | Turn the audit logger on again |
| It was too long to keep whole: its start and its end are here … | Over 5 MB of text | |

Messages when a log or the steps can't be shown:

| Message | What to do |
|---|---|
| Tray doesn't know this run any more. | It was older than the run history |
| The worker no longer has this run. Carte keeps a finished run and its log only for a while. | Use kept logs |
| This worker doesn't offer its logs to Tray. Update Carte and its Tray plugin on this worker together, then restart Carte. | Update the worker |
| The log isn't sent over plain http. Give the worker an https address, or allow http both in Tray and on the worker. | Use https |
| The worker didn't give Tray the log. Its Carte may be older than its Tray plugin, or the two clocks may differ. … | Update Carte; sync the clocks (NTP) |
| Tray couldn't reach the worker, or it took too long to answer. | Check the worker |
| The worker isn't approved or has deregistered, so Tray doesn't ask it for logs. | Approve the worker |
| This Tray is too old to show logs. Update Tray. | Update Tray |
| Lines are missing here, or may be: the worker only keeps the newest ones … | Normal for long logs |

"No logs from this worker" appears on a worker's sheet when the worker registered the old way, its Tray plugin is too old, Tray is too old, it waits for approval, it deregistered, or it is no longer registered. Each case says what to do.

## Before you switch: what reads rows from a transformation

Reports, CDA files, dashboards and action sequences can read rows from a transformation. They keep running that transformation inside the server, also when pipelines run only on workers. Press **Scan the repository** to list them before you switch. The scan reads files only, and lists the files you may read.

The list has **File**, **Kind** (Report, CDA file, Dashboard, Action sequence), **Owner** and **Reads**. Under Reads, a transformation may be marked "kept inside the file", "name set while it runs", "outside the repository", "not found" or "through this CDA file".

| Message | What it means |
|---|---|
| Another administrator's scan is running. Try again in a moment. | Only one scan runs at a time |
| The scan failed. The server log has the reason. | Check the server log |
| The repository holds more files than one scan looks at; the list is incomplete. | Check the rest yourself |
| {n} files couldn't be read / {n} files are too large to check; look at them yourself | |

## Troubleshooting and FAQ

**The page says "You can't see Tray".** You need Administer Security.

**The page says "Tray isn't set up on this server".** Fill in the form on the page (see [When Tray isn't set up](#when-tray-isnt-set-up)), or use the bundled Tray.

**A worker is Pending.** Approval is required. Check that you expect this worker, then **Approve** it.

**A worker is Online, but runs of the server wait with "an administrator must first allow workers to run it".** Approve it under **Runs of the Pentaho Server**.

**Runs wait with "no connected worker has the plugins this pipeline needs".** Install the plugin on at least one worker (with the Plugin Manager or in its plugin folder) and restart that worker.

**Runs wait although slots are free.** Look at **Placement**. Common reasons: a missing label, a missing plugin, fair sharing, a worker that is resting, or a worker that refused the run (it is asked again after 2 minutes).

**A worker is Stale or Offline.** Check the machine, the network and the worker's log. A Stale worker usually comes back with its runs still going. Runs on an Offline worker end as Lost after 24 hours.

**I removed a worker by mistake.** If it still runs, it registers again by itself as new (and waits for approval if approval is required).

**Where do I change Tray's settings?** In Tray itself, not in the console. See the Tray administrator guide.

## Screenshots to add

None of these are in the guide yet. Take them on a test server with sample data and at least two workers.

1. The whole Tray page with the summary, two **Online** workers and some runs. File: `docs/images/tray-page/overview.png`.
2. The **Where pipelines run** card with **Only on workers** chosen and "Chosen by …". File: `docs/images/tray-page/where-pipelines-run.png`.
3. The workers table with a **Pending** worker and a **Draining** worker, and a label filter on. File: `docs/images/tray-page/workers-table.png`.
4. A worker's sheet, top part: Worker, Right now, and the **Approve** / **Reject** buttons. File: `docs/images/tray-page/worker-sheet-pending.png`.
5. **Runs of the Pentaho Server** in state **Needs approval**, with the fingerprint field filled in. File: `docs/images/tray-page/server-runs-approve.png`.
6. The worker's **Plugins** list with one Plugin Manager plugin. File: `docs/images/tray-page/worker-plugins.png`.
7. The **Over time** charts for a Day. File: `docs/images/tray-page/worker-metrics-day.png`.
8. A worker marked **Resting**, with the **Clear** button. File: `docs/images/tray-page/worker-resting.png`.
9. The **Queue** with a waiting run whose **Placement** shows a wait estimate, and the **Cancel** question open. File: `docs/images/tray-page/queue-placement.png`.
10. A failed run's sheet: **Why it failed**, the diagram, the steps table and the log. File: `docs/images/tray-page/run-failed.png`.
11. The **Stop** question on a running run. File: `docs/images/tray-page/run-stop-confirm.png`.
12. **Kept logs** with "Logs aren't kept: no key is set". File: `docs/images/tray-page/kept-logs-no-key.png`.
13. The console's run panel on a .ktr, in state **Waiting** with "All workers are busy. It starts when one is free.". File: `docs/images/tray-page/user-run-waiting.png`.
14. A schedule with a note "The last run wasn't started, because no worker was free in time.". File: `docs/images/tray-page/schedule-note.png`.
15. Studio Pipelines' **Run** dialog with **Run on: A worker**. File: `docs/images/tray-page/studio-run-dialog.png`.

<!-- ![The Tray page](images/tray-page/overview.png) -->
