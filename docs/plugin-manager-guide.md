# Plugin Manager: guide for server administrators

This guide is for administrators of a Helix server. It explains how to see, install, upgrade, roll back, turn off and
remove plugins, what the server does with them when it starts, and what to do when something goes wrong.

Plugins add features to Helix: Studio Reporting, Studio Dashboards, single sign-on, connectors to more data sources,
pipeline steps, and so on. The **Plugin Manager** is the part of Helix that installs and changes them. You use it from
the **Plugins** page in the console, from the `helix-plugins.sh` command line, or with a `plugins.yaml` file.

Other guides go into more detail on some parts:

- [Plugin Manager: administrator guide](https://github.com/rmansoor/helix-plugin-core/blob/main/docs/admin-guide.md)
  in helix-plugin-core: the full command line (`helix-plugins` and `pdi-plugins`) and PDI installations.
- [plugins.yaml reference](https://github.com/rmansoor/helix-plugin-core/blob/main/docs/wanted-state.md).
- [Connector plugins: administrator guide](https://github.com/rmansoor/helix-plugin-core/blob/main/docs/connector-admin-guide.md).
- [Legacy dashboards](legacy-dashboards.md): CDF, CDE, CDA and CGG.

## Contents

- [What to know first](#what-to-know-first)
- [Who can manage plugins](#who-can-manage-plugins)
- [The Plugins page](#the-plugins-page)
- [Install or upgrade a plugin](#install-or-upgrade-a-plugin)
- [Roll back a plugin](#roll-back-a-plugin)
- [Turn a plugin off or on](#turn-a-plugin-off-or-on)
- [Remove a plugin](#remove-a-plugin)
- [Waiting changes and cancelling them](#waiting-changes-and-cancelling-them)
- [Plugins that take part in signing in](#plugins-that-take-part-in-signing-in)
- [Available plugins and updates](#available-plugins-and-updates)
- [What happens when the server starts](#what-happens-when-the-server-starts)
- [Plugins that use other plugins](#plugins-that-use-other-plugins)
- [Why a plugin failed, and what to do](#why-a-plugin-failed-and-what-to-do)
- [Why a package is refused, and what to do](#why-a-package-is-refused-and-what-to-do)
- [plugins.yaml: the plugins a server must have](#pluginsyaml-the-plugins-a-server-must-have)
- [The command line](#the-command-line)
- [Tokens for scripts](#tokens-for-scripts)
- [Legacy dashboards](#legacy-dashboards)
- [Samples packages](#samples-packages)
- [Licences](#licences)
- [For administrators: settings and files](#for-administrators-settings-and-files)
- [Troubleshooting and questions](#troubleshooting-and-questions)

## What to know first

- **A plugin comes as one file.** Each version of a plugin is a package named `<id>-<version>.hpk`, for example
  `studio-reporting-1.1.0.hpk`. The package holds the plugin's files, a manifest that says what the plugin needs and
  adds, a list of checksums, and a signature over all of it.
- **Most changes apply at the next start.** The Plugin Manager doesn't change a plugin while the server has it loaded.
  When you install, upgrade, roll back, turn off or remove a plugin, the change is *staged*: it waits, and the server
  applies it at its next start, before any plugin loads. Until then the plugin shows **Restart needed**, and you can
  cancel the change.
- **A new connector is added at once.** Installing a plugin that only adds connectors (data source types) needs no
  restart. See [Install or upgrade a plugin](#install-or-upgrade-a-plugin).
- **Only checked packages install.** Every package is checked before anything is staged: its signature, its checksums,
  and its requirements (the Helix version, Java, server libraries and other plugins it needs). A package that fails a
  check is refused with the reason, and nothing changes.
- **One previous version is kept.** An upgrade or a removal keeps the version before it, so you can roll back.
- **Data is kept.** Removing a plugin keeps its data folders (settings, secrets, user data) unless you ask for them to
  be removed too.
- **The server always starts.** A change that can't be applied is undone and reported, and the server starts without
  it.

## Who can manage plugins

Everything in this guide needs the **Manage Plugins** permission (`org.pentaho.helix.plugins.manage`):

- the Plugins page, and every action on it;
- the Tokens for scripts page;
- the Plugin Manager's REST API.

By default only the **Administrator** role has it. You can give it to another role on **Administration > People &
access > Permissions**, where it is listed under *Administration*.

- **Administer Security alone is not enough.** A role with Administer Security but without Manage Plugins can't see
  the Plugins page. This keeps the right to change the server's code separate from the right to manage users.
- Without the permission, the page says "You need the Manage Plugins permission to see and change plugins.", and the
  API answers 403 Forbidden.
- **The command line** works on the server's folders, so what counts there is write access to those folders, not a
  Helix permission. Its changes are recorded as `os:<user name>`.
- **Scripts** that use the API sign in with a script account and a token. See [Tokens for scripts](#tokens-for-scripts).

Every change is written to the audit log with who made it. See [The audit log](#the-audit-log).

## The Plugins page

Open **Administration**, then **Installed plugins** under *Plugins*.

![The Plugins page](images/plugin-manager/plugins-page.png)

The page shows, from the top:

1. A line about when changes apply, and the **Install or upgrade…** button.
2. Messages, when there are any:
   - **Changes wait for the next start of the server.**: the changes the next start will make. See
     [Waiting changes](#waiting-changes-and-cancelling-them).
   - **Some changes couldn't be applied at the last start**: see
     [What happens when the server starts](#what-happens-when-the-server-starts).
   - **plugins.yaml couldn't be matched at the last start**: see
     [plugins.yaml](#pluginsyaml-the-plugins-a-server-must-have).
   - **This server has *n* CDF or CDE dashboards, …**: files on this server need the Legacy dashboards packages. See
     [Legacy dashboards](#legacy-dashboards).
3. The table of installed plugins.

### The table

| Column | What it shows |
|---|---|
| **Plugin** | The plugin's name and its id. Plugins that only add pipeline steps say "Pipeline steps, in the server's Kettle plugins". |
| **Version** | The installed version, or "—" when the plugin doesn't say. |
| **From** | Where the plugin came from (below). For a plugin the Plugin Manager installed: who installed it and when, the package file it came from, and the first 12 characters of the package's SHA-256 checksum. |
| **Status** | **Running**, **Failed**, **Turned off** or **Restart needed**. A failed plugin also says why. |
| **Actions** | **Turn off** or **Turn on**, **Roll back** and **Remove**, for plugins the Plugin Manager installed. |

**From** is one of:

- **Plugin Manager**: installed from a package. You can upgrade, roll back, turn off and remove it.
- **Comes with Helix**: part of the server you installed. It has no actions on this page; it is upgraded with the
  server.
- **Added outside the Plugin Manager**: copied into `pentaho-solutions/system` by hand. It has no actions on this page.
  To manage it with the Plugin Manager, take the folder out and install the plugin's package instead.

The platform's own parts (plugins the server itself needs) are hidden. **Show the platform's own parts** lists them.
Some say which plugin needs them ("Part of the platform, needed by …").

**Status** is one of:

| Status | Meaning |
|---|---|
| **Running** | The plugin loaded at the last start, or it is a connector plugin that was added while the server runs. |
| **Failed** | The plugin is there but didn't load at the last start. The reason is shown below the status. See [Why a plugin failed](#why-a-plugin-failed-and-what-to-do). |
| **Turned off** | The plugin is installed but doesn't load. See [Turn a plugin off or on](#turn-a-plugin-off-or-on). |
| **Restart needed** | A change to this plugin waits for the next start. |

The page doesn't refresh by itself while you look at it. Use the **Refresh** button (the circular arrows next to
**Install or upgrade…**) after a restart.

## Install or upgrade a plugin

You need the plugin's package, the `.hpk` file. The same button installs a new plugin and upgrades one that is already
installed: the page works out which from the package.

1. On the Plugins page, choose **Install or upgrade…** and pick the `.hpk` file.
2. The server checks the package. Nothing is staged yet. If the package fails a check, the page says
   "*file* can't be installed: *reason*", and nothing changes. The message stays until you close it, and **Copy** puts
   the reason on the clipboard:

   ![A refused package](images/plugin-manager/refused.png)

   See [Why a package is refused](#why-a-package-is-refused-and-what-to-do).
3. If it passes, a dialog shows what would change. For a new plugin:

   ![The check before an install](images/plugin-manager/install-preview.png)

   For an upgrade, the version shows both versions:

   ![The check before an upgrade](images/plugin-manager/upgrade-preview.png)

   - **Version**: the new version, or *old* → *new* for an upgrade.
   - **Requires**: the Helix version range and anything else the plugin needs, or "Nothing".
   - **Signature**: "Signed by *key*", or "Not signed" on a development server that allows unsigned packages.
   - **Data folders**: the folders where the plugin keeps its data.
   - Any warnings about the package.
   - For a plugin that takes part in signing in, a note that you will be asked to check a local administrator sign-in.
4. Choose **Install at the next start** or **Upgrade at the next start**, or **Cancel** to stage nothing.
5. The page says "*name* *version* is installed at the next start." (or "… is upgraded to … at the next start."), and
   the change appears under **Changes wait for the next start of the server.**
6. Restart the server when it suits you. The change is applied before any plugin loads.

Each plugin can have one waiting change at a time. To change your mind, cancel the waiting change first.

An upgrade must go to a newer version. To go back to an older version, use **Roll back**.

### Connector plugins are added at once

A plugin that only adds connectors (new kinds of data source) is added while the server runs, with no restart. The
check says so before you confirm:

![Installing a connector](images/plugin-manager/connector-install-now.png)

- The dialog says "This connector is added at once; no restart is needed." and the button reads **Install now**.
- Afterwards the page says "*name* *version* is installed and in use.", and the plugin shows **Running**. Its connectors
  are offered when you make a connection.
- If one of its connectors can't be used (for example, a driver it needs is missing), the message names it:
  "… is installed, but some of its connectors can't be used: …".

This applies only to a **new** plugin that adds nothing but connectors: no pages, menus, steps or other files. An
upgrade or removal of a connector plugin waits for the next start like any other change. An administrator can turn
this off with `live-connectors=false` (see [Settings](#for-administrators-settings-and-files)); a connector install then
waits for the next start too.

## Roll back a plugin

**Roll back** puts back the version that was kept when the plugin was last upgraded or removed. It is shown only when
there is a kept version, and when that version is different from the installed one.

1. On the plugin's row, choose **Roll back**.
2. A dialog names both versions: "*name* goes from *installed* back to *kept* at the next start of the server."

   ![Rolling back](images/plugin-manager/roll-back.png)

   If the kept version itself didn't load the last time it was used on this server, the dialog warns you: "*version*
   didn't load the last time it was used on this server." This happens after a failed upgrade was rolled back: the
   kept copy is then the version that failed.
3. Choose **Roll back at the next start**, or **Cancel**.

The roll back is applied at the next start. The plugin's settings go back with it. The version you rolled back from
becomes the kept version, so you can undo a roll back with another roll back.

## Turn a plugin off or on

**Turn off** keeps the plugin installed, with its files and data, but stops it loading from the next start. Use it to
rule a plugin out when you look for a problem, or to stop a feature for a while.

- The status changes to **Restart needed**, then to **Turned off** after the restart.
- **Turn on** reverses it, also from the next start.
- Turning off is not offered for plugins that only add pipeline steps.
- A turned-off connector plugin's connections stop working until it is turned on again.

## Remove a plugin

1. On the plugin's row, choose **Remove**.
2. The dialog says what happens:

   ![Removing a plugin](images/plugin-manager/remove.png)

   - The plugin is taken out at the next start, and you can cancel until then.
   - Its data stays in the listed **Data folders**, and is found again if you install the plugin later.
   - The removed version is kept, so **Roll back** can put it back.
3. To remove the data too, tick **Also remove its data. This can't be undone.** Then type the plugin's id in the box
   ("Type *id* to remove the data too"). The button stays greyed out until the id matches.
4. Choose **Remove at the next start** (or **Remove with its data**).

The plugin's permissions (CWBA-1114) leave the Roles screen with it, and nobody holds them while it's gone. The roles
keep their ticks, which come back if the plugin is installed again. **Remove with its data** also clears those ticks
from every role, once the removal has been applied at the next start; if the removal fails, they stay. Each tick that is
cleared is a line in the audit log.

The page says "*name* is removed at the next start. Its data is kept." (or "… and its data are removed at the next
start.").

A removal is refused when:

- **another installed plugin needs this one.** Remove that plugin first.
- **it is a connector plugin and saved connections use its connectors.** The message names up to 20 of them. Change or
  delete those connections first, or turn the plugin off instead (its connections then stop working until it is turned
  on again).

## Waiting changes and cancelling them

The box **Changes wait for the next start of the server.** lists every staged change, with who staged it, for example
"Install Chart pack 1.0.0 · by admin". Each has a **Cancel** button.

![Waiting changes](images/plugin-manager/waiting.png)

- Cancelling drops the change. Nothing on the server changes. A waiting install disappears from the list.
- A change that is waiting can't be replaced by another. Cancel it first.
- Changes made with the command line or `plugins.yaml` are listed here too, and can be cancelled the same way.

## Plugins that take part in signing in

Some plugins take part in signing in. Single sign-on (helix-sso) is one. A bad change to such a plugin could lock
everyone out, so before such a plugin is upgraded, rolled back, turned off or removed, you show that a local
administrator can still sign in without it.

1. Start the change as usual. The page asks you to **Check a local administrator sign-in**.
2. Enter the name and password of a local administrator account (one that doesn't sign in through single sign-on).
3. Choose **Check and continue**. If the account can sign in and is an administrator, the change goes ahead.

- The check is valid once, for you, for 10 minutes.
- After 5 failed checks within 15 minutes, the page says "Too many failed checks. Try again in 15 minutes."
- The command line and `plugins.yaml` can't make these changes. `plugins.yaml` can still install such a plugin when it
  is missing.

## Available plugins and updates

Administration > **Plugins from the portal** (CWBA-588) lists the plugins and updates in your company's license portal
that this server can run, and installs them through the same staged path as a package file.

**Link the server once.**
1. In the license portal, open **API tokens**, tick **Server link**, and create a token. A server link token only reads
   the plugin catalog and downloads plugin packages.
2. On **Plugins from the portal**, enter the portal address (`https://…`) and paste the token, then **Link**.
   - The server keeps the token in `.plugin-manager/portal-link.token`, readable by the server's own user only.
     It is never shown again.
   - Only a person can link or unlink: a script token can't change where packages come from.

**What the page shows.**
- **Updates** for installed plugins, and plugins **not installed yet**. Only versions this server can run are
  offered: each is checked against the Helix version, the Kettle line, Java, the server's libraries and the plugins
  installed.
- A newer version this server can't run is named, with the reason. So are plugins of which no version fits.
- Pre-releases show only with **Include pre-releases (beta)**.
- **Install** or **Update** downloads the package. The server checks it is the one the catalog names (SHA-256), then
  stages it exactly like a file: signature, checksums, requirements. It applies at the next start.
- A plugin that takes part in signing in asks for the local administrator check first, as on Installed plugins.

**License updates (CWDI-536).** A linked server also keeps its license in step with the portal. When CrossWalk Data
renews this server's license, ends it early or revokes it, the portal has a newer revision of the server's activation.
The server fetches it at start-up, every 6 hours (`license-update-check-hours`, below), or when an administrator clicks
**Check for a license update** on Administration > License. It installs the update as that page would: at once, with
no restart, only for this server's own license and organization, and never an older revision. Checks are spread by
±10% so that many servers don't ask together; while the portal answers errors or can't be reached, the wait doubles,
up to a day, and returns to normal after the next answer. A failed check never changes the installed license. Each install is in the audit log (`license-update`). If the portal can't be
reached or refuses the token, the license stays as it is and the server says why once. A server without a link installs
updates by hand, as before.

**When the portal refuses a call (CWBA-1233, CWBA-1434).** **Plugins from the portal** says why in its own words: a
revoked or wrong link token, a package or license that is gone, a portal that can't answer. When the portal refuses the
token for this call (HTTP 403), the page adds the portal's own reason, because it is about your account: for example
"The portal refused this server's link token for this request. The portal says: Your portal account is not linked to an
organization yet." Ask the person who manages your organization on the portal to fix what it says. The portal's text for
other refusals goes to the server log only (INFO).

**Withdrawn versions.** When the portal withdraws a version this server runs, **Installed plugins** and
**Plugins from the portal** show a warning with the portal's reason. Update to the version it names. A withdrawn
version is never offered or installed.

**Trust.** The catalog is accepted only when it is signed with a key in `.plugin-manager/catalog-keys.json`. That list
is separate from `trusted-keys.json` (packages), and holds the portal's catalog key, never its license key. Without
it, the page says so and nothing is offered.

Helix doesn't ship a `catalog-keys.json` yet. It will ship with the public catalog's signing key once the public
catalog is published (CWBA-1107); no such key exists before then. Until then, an administrator who links a server to
a portal writes the file with that portal's catalog key, in the format of `trusted-keys.json`.

**Servers without internet** keep using **Install or upgrade…** with package files, `plugins.yaml` and bundles. The
command line does the same from the same files: `helix-plugins --server <system> link | available | install <id>`
(helix-plugin-core `docs/command-line.md`).

### An internal mirror of the catalog

Use a mirror (CWBA-568) when the servers can't reach the portal but can reach an internal web server.

1. On one machine that can reach the portal, link a Helix installation, then run
   `helix-plugins --server <system> mirror --out <folder>`. It writes the portal's catalog unchanged, its signature,
   and every version that isn't withdrawn. Run it again on a schedule: it downloads only what is new, and versions
   withdrawn since the last copy stay installable from the mirror until then.
2. Serve the folder over https from the internal web server.
3. On each server, set `catalog-mirror=https://…` in `plugin-manager.properties`. **Plugins from the portal** says
   "This server reads the plugin catalog from the mirror …" and lists the catalog with no link. For servers started
   from `plugins.yaml`, put `catalog: https://…` in the file instead: wanted versions then come from the mirror as
   well as from `packages:`.

The mirror is trusted no more than the network. The catalog must be signed with a key in `catalog-keys.json`, as from
the portal. Every package must have the catalog's SHA-256 and passes the usual checks. A changed package is refused
(`BAD_CHECKSUM`), and so is a changed catalog. No token is sent to the mirror. A mirror address must be https, or http
to this computer only.

Before you rely on a mirror (checked live on 31 December 2026):

- The server needs the catalog's public key in `.plugin-manager/catalog-keys.json`. The server zip doesn't ship that
  file yet (CWBA-1107). Without it, **Plugins from the portal** says "This server trusts no catalog key
  (catalog-keys.json), so no catalog is accepted."
- If the mirror can't be reached, the page says "The catalog mirror *address* can't be reached. Check that it is
  running and that this server can reach it, or change catalog-mirror in plugin-manager.properties."
  `helix-plugins available` prints the same in one line.
- If the mirror's catalog doesn't match its signature (changed by hand, or signed with a key the server doesn't
  trust), nothing is offered: "The plugin catalog's signature matches none of the trusted catalog keys".
- An address that isn't allowed (http to another computer) is named with its rule, on the page and on the command line
  ("The mirror address must be https://host[/path] (http only to this computer)"). Fix `catalog-mirror` in
  `plugin-manager.properties`.
- Installing or updating from a mirror works like from the portal: **Update** downloads the package, checks it against
  the signed catalog and stages it for the next start.

## What happens when the server starts

At every start, before any plugin loads, the Plugin Manager:

1. **Reads `plugins.yaml`**, if there is one, and stages what it takes to match it. See
   [plugins.yaml](#pluginsyaml-the-plugins-a-server-must-have).
2. **Applies the waiting changes**, one plugin at a time. Each change is recorded in a journal as it goes, so if the
   server stops in the middle (a crash, a power cut), the next start finishes the change from where it stopped.
3. **Undoes a change that can't be applied.** For example, when a folder is in the way, or a file can't be written.
   The plugin is left as it was, the change is kept aside in `.plugin-manager/failed/`, and the server starts without
   it. The Plugins page then shows **Some changes couldn't be applied at the last start**:

   ![A change that couldn't be applied](images/plugin-manager/failed-change.png)

   Each entry names the change (for example "Install chart-pack 1.0.0") and the step that failed (here, a folder of
   that name was already in `pentaho-solutions/system`, copied in by hand). The box ends "Each was undone and the
   server started without it. Fix the cause and install the package again." **Dismiss** clears the message; it is also
   cleared when the same plugin is changed successfully later.

Then the plugins load. Afterwards the Plugin Manager checks **each plugin it put in place at this start**: did it
load? A plugin that didn't is shown as **Failed** with the reason, and the failure is recorded. If
`auto-rollback=true` is set, a failed upgrade is rolled back by itself at the following start.

The server keeps starting in every case. The log has a line for each problem, starting with "Plugin Manager:".

## Plugins that use other plugins

A plugin can use the classes of another plugin. It says so in its `plugin.xml`, directly under `<plugin>`:

```xml
<requires-plugin id="reporting"/>
<requires-plugin id="analysis" optional="true"/>
```

- **Required** (no `optional`): the other plugin loads first, and this plugin sees its classes. If the other plugin
  isn't installed or doesn't load, this plugin doesn't load either. It is shown as **Failed**, and the server log says
  "Plugin *x* was not loaded: it requires plugin *y*, which is not installed or could not be loaded".
- **Optional** (`optional="true"`): when the other plugin is installed and loads, it loads first and this plugin sees
  its classes, as for a required one. When it isn't there, this plugin loads without it. That is no error: the server
  writes an INFO line, which the standard log settings don't show.
- Several `<requires-plugin>` lines are allowed. When two plugins have a class of the same name, the one listed first
  wins.
- Plugins that require each other in a circle don't load. The log says "Plugins that require each other in a cycle were
  not loaded", with the circle. This holds for optional lines too.
- Installing a plugin that another one uses optionally takes effect at the next start, like every plugin change.

**Reserved ids.** The engine plugins have fixed ids, so other plugins can name them before they are installed:

| Id | Plugin |
|---|---|
| `reporting` | Reporting runtime (the report engine, viewer and exports) |
| `analysis` | Analysis runtime (Mondrian and olap4j) |
| `pipelines` | Pipelines runtime (the Kettle engine the server uses) |

The plugins that use the Kettle engine (`pdi-pur-plugin`, the PDI platform plugin) come as ready-made packages from the
registry. The server build adds `<requires-plugin id="pipelines"/>` to their `plugin.xml`, so they load after the
Pipelines plugin, and the build checks that it is there. Studio Pipelines declares it in its own `plugin.xml`.

Don't give another plugin one of these ids. The Reporting runtime plugin uses `analysis` and `pipelines` optionally, for
reports whose data comes from an analysis model or a pipeline.

## Why a plugin failed, and what to do

A **Failed** plugin shows a plain reason. **Details** shows the server's own message, with the server's folder written
as `system/…`. Give that text to support if you need help.

![A failed plugin](images/plugin-manager/failed-plugin.png)

| The page says | What it means | What to do |
|---|---|---|
| A class the plugin needs is missing: *class*. | The plugin was built for another version of Helix, or needs a library that isn't installed. | Check the plugin's requirements against your Helix version. Install a version built for it, or the plugin that provides the library. If it was an upgrade, roll back. |
| The plugin's plugin.xml can't be read. | The plugin's main file is damaged or isn't valid. | Install the package again. If it still fails, the package itself is broken: roll back and contact its vendor. |
| The plugin couldn't be started. | The plugin loaded, but failed while starting (for example, its settings are wrong or a service it needs isn't there). | Read **Details** and the server log from the last start. If it was an upgrade, roll back. |
| The plugin didn't load. The details below say why. | Another error. | Read **Details** and the server log. |
| The plugin didn't load. The server log from the last start says why. | The server recorded no message about this plugin. | Look in the server log for lines naming the plugin. |

A plugin that was turned off is **Turned off**, not Failed.

## Why a package is refused, and what to do

The page shows "*file* can't be installed: *reason*". The command line gives the same reason, with an exit code.

Every refused package is also listed on the Plugins page under **Refused packages**, newest first, with what was tried
(checked, install, upgrade, or from the portal), who tried it, when and why. The list keeps the last 20 until an
administrator chooses **Clear list**. Each refusal is a line in the audit log too, with the reason codes (see
[The audit log](#the-audit-log)).

| Reason | What it means | What to do |
|---|---|---|
| Not a package (`NOT_A_PACKAGE`) | The file isn't a readable plugin package. | Check you picked the `.hpk` file and that the download finished. |
| Bad manifest (`BAD_MANIFEST`) | The package's description is missing or not valid. | Get the package again from its source. |
| Bad checksum (`BAD_CHECKSUM`) | A file in the package was changed after it was built, or is missing or extra. | Get the package again. Don't edit packages. |
| Unsafe path (`UNSAFE_PATH`) | A file in the package would land outside its folder. | Don't install it. Report it to the vendor. |
| Too large (`TOO_LARGE`) | The package, a file in it, or the number of files is over the limit. | Contact the vendor. |
| Wrong id (`WRONG_ID`) | The file name, the plugin id and the version don't agree. | Use the file name the package was built with: `<id>-<version>.hpk`. |
| Helix version (`HELIX_VERSION`) | The plugin isn't built for this Helix version. | Get a version of the plugin for your Helix version. |
| Kettle line (`KETTLE_LINE`) | The plugin's pipeline steps aren't built for this server's pipeline engine. | Get a version for your Helix version. |
| Java version (`JAVA_VERSION`) | The server's Java is older than the plugin needs. | Upgrade Java, or use an older version of the plugin. |
| Library (`LIBRARY`) | A server library the plugin needs is missing, too old, or not an accepted build. | Upgrade Helix, or get a version of the plugin for this one. |
| Missing plugin (`MISSING_PLUGIN`) | A plugin it needs isn't installed, or is the wrong version. | Install or upgrade that plugin first. A plugin that is only waiting for the next start doesn't count: restart first. |
| Clash (`CLASH`) | It provides something another installed plugin already provides, or it isn't newer than the installed version, or a change to it is already waiting. Also when it declares a permission that is the server's own, another plugin's, or kept for a removed plugin, or replaces a plugin it may not (see below). | Read the message. Remove the other plugin, roll back instead of downgrading, or cancel the waiting change. |
| Unsigned (`UNSIGNED`) | The package has no signature, and this server accepts only signed packages. | Get the signed package. See `allow-unsigned` below for test servers. |
| Signature (`SIGNATURE`) | The signature doesn't match any key this server trusts, or the package was changed after signing. | Get the package again from its source. If it comes from a new vendor key, the key must be added to the trusted keys. |

**A renamed plugin** lists its old id in its manifest (`replaces`), and takes over that plugin's permissions with their
role assignments. Staging allows that only when:

- the package is signed with the same key the old plugin was installed with (its publisher), so an unsigned or built-in
  plugin can't be replaced;
- the old plugin is turned off, or removed already, or its removal waits for the same next start. Otherwise the message
  says to remove it first.

The handover is in the audit log, with both ids, the key and the permissions that passed.

The Plugins page can also refuse an action itself:

| Message | What to do |
|---|---|
| "To remove the data of *id* too, type the plugin id to confirm" | Type the id exactly in the remove dialog. |
| "… can't be removed: its connectors are used by …" | Change or delete those connections, or turn the plugin off. |
| "*admin* could not sign in without SSO as an administrator" | The account isn't a local administrator, or the password is wrong. Use a local administrator account. |
| "… already has a change waiting …" | Cancel the waiting change, or restart first. |

## plugins.yaml: the plugins a server must have

A `plugins.yaml` file lists the plugins and versions the server must have, and the folder their packages are in. Use it
to set up servers from a script, a container image or a configuration tool, so nobody has to click anything.

The server reads `pentaho-solutions/system/plugins.yaml`, or the file named by the `HELIX_PLUGINS_FILE` environment
variable, at **every start**. It stages what is needed to match the file, and applies it in the same start.

```yaml
packages: /opt/helix/packages        # folder of .hpk files; a relative path is from this file's folder
plugins:
  studio-reporting: 1.1.x            # 1.1.x, 1.x, ^1.2.0, ~1.2.0, ">=1.0.0 <2.0.0", "1.2.3" or "*"
  connector-mysql: ^1.0.0
  old-reports: { version: ^3.0.0, keep-installed: true }
remove-others: false                 # the default
```

- A listed plugin that is **missing** is installed from the newest package in its range.
- A plugin **outside its range** is upgraded to the newest package in range. A plugin already in range is left alone,
  even when a newer package in range exists.
- `plugins.yaml` **never goes back** to an older version. An installed version above the range is reported.
- `remove-others: true` removes Plugin Manager plugins that aren't listed, keeping their data. Plugins that come with
  Helix are never removed.
- `keep-installed: true` keeps the installed version when no package matches, without reporting a problem.
- A plugin with a change already waiting is left alone.
- Plugins that take part in signing in are installed when missing, but never changed this way.
- Every package is checked as for any install: signature, checksums and requirements.
- Write versions in quotes when YAML might read them as numbers (`"1.2"`). Unknown keys are refused. The file may be at
  most 256 KB.

When something can't be matched, the server starts anyway with what it has, logs why, and the Plugins page shows
**plugins.yaml couldn't be matched at the last start** with each problem. Fix the file or add the packages; the next
start tries again.

Check a file before you use it, with the server stopped or running:

```
./helix-plugins.sh plan plugins.yaml
```

It lists each step (`install`, `upgrade`, `remove`, `problem`) and changes nothing. The full rules are in the
[plugins.yaml reference](https://github.com/rmansoor/helix-plugin-core/blob/main/docs/wanted-state.md).

## The command line

`helix-plugins.sh` is in the server's folder, next to `start-pentaho.sh`. It works on the server's
`pentaho-solutions/system` folder directly, so it needs no network and no sign-in. It needs Java 17 or later.

Stage changes with the server **stopped**, then start it: the changes apply at that start. `apply` applies waiting
changes without a start, and only while the server is stopped. While the server runs, use the Plugins page, or the
command line's online mode with a [token for scripts](#tokens-for-scripts).

```
./helix-plugins.sh list                               # the plugins, and waiting changes
./helix-plugins.sh verify sales-widgets-1.2.0.hpk     # check a package; stages nothing
./helix-plugins.sh install sales-widgets-1.2.0.hpk    # also: upgrade <file>, remove <id>, rollback <id>, cancel <id>
./helix-plugins.sh status                             # waiting changes, and changes that failed
./helix-plugins.sh plan                               # what the next start will apply
./helix-plugins.sh --help
```

Add `--yes` to answer questions in advance (needed in scripts), and `--json` for output a script can read.

| Exit code | Meaning |
|---|---|
| 0 | Done. |
| 1 | Error: bad arguments, an apply that failed, or (online) a wrong, expired or revoked token. |
| 2 | Nothing to do. |
| 3 | Done; the change applies at the next start. |
| 4 | A requirement isn't met (Helix version, Java, a library, another plugin), or a clash. |
| 5 | The signature or a checksum failed, or the package is unsigned. |
| 6 | Refused by a safety rule: a plugin that takes part in signing in, or `apply` while the server runs. |

The server and the command line give the same reason for the same package. All commands, options and offline bundles
for sites without internet are in the
[administrator guide in helix-plugin-core](https://github.com/rmansoor/helix-plugin-core/blob/main/docs/admin-guide.md).

## Tokens for scripts

Scripts, CI jobs and the command line's online mode sign in to the Plugin Manager with a **script account** and a
**token**. Make tokens on **Administration > People & access > Tokens for scripts**.

![Tokens for scripts](images/plugin-manager/script-tokens.png)

1. Enter a **Script account** name, such as `deploy-bot`. Use a name for the script, not a person: 2 to 40 characters,
   lower-case letters, digits and `-`, starting with a letter.
2. Give the token a name, such as the script it is for (up to 80 characters).
3. Choose how long it is valid: 30, 90 (the default), 180 or 366 days.
4. Choose **Make token**. The token is shown **once**, with a **Copy** button: "You won't see it again. Keep it in a
   file only you can read, and use it with --account *account* and --token-file." Keep it in a file only you can read
   (`chmod 600`), or in the `HELIX_PLUGINS_TOKEN` environment variable.

- A token works on the Plugin Manager only. It can't sign in anywhere else, make tokens, or check a local
  administrator sign-in.
- The list shows each token's account and name, when it expires, and when it was last used ("Not used yet" until
  then). **Revoke** stops a token at once. An expired token stops working by itself.
- Changes a script makes are recorded as `script:<account>`.
- After 10 failed sign-ins for one account from one address within 15 minutes, that account is refused for a while.

Use it with the command line's online mode (`--url`, `--account`, `--token-file`), or call the REST API at
`/pentaho/api/plugin-manager/v1` with the account and token. Use HTTPS. The API is described in
[docs/api/plugin-manager-v1.openapi.yaml](api/plugin-manager-v1.openapi.yaml).

## Legacy dashboards

The community dashboard tools (CDF, CDE, CDA and CGG) are not part of a new Helix server. They are four optional
packages, together called **Legacy dashboards**, for sites upgraded from Pentaho that still have CDF or CDE
dashboards. Make new dashboards in Studio Dashboards.

When the repository has files that need them and the packages aren't installed, the Plugins page says so:

![The Legacy dashboards notice](images/plugin-manager/legacy-dashboards.png)

- The notice says "This server has *n* CDF or CDE dashboards, CDA queries or action sequences they use." It counts
  `.xcdf`, `.wcdf`, `.cdfde` and `.cda` files, and the action sequences (`.xaction`) that sit in the same folder as such
  a dashboard or use CDF, in `/public` and `/home` and all their folders.
- **Show the files** lists them with their kind, owner and last change. **Download as CSV** saves the list.
- The list stops at 2,000 files and then says "Only the first 2000 files are shown."; the CSV has the same list.
- Nothing is installed automatically. Install the packages to keep these files, or rebuild the dashboards in Studio
  Dashboards.

Install them in this order: `pentaho-cdf`, `cda`, `cgg`, restart, then `pentaho-cdf-dd` (CDE), and restart again.
CDE needs the other three to be in place, not just waiting. Remove them in the opposite order. The details, including
the samples they import and how to replace copies added by hand, are in [Legacy dashboards](legacy-dashboards.md).

## Samples packages

The demo content of three made-up businesses comes as three optional packages. A new server installs none of them;
install one for a demonstration, a training server or a trial.

| Package | Business | Folder | Also brings |
|---|---|---|---|
| `samples-meridian-health` | Meridian Health (a hospital group) | `/public/Meridian Health` | the roles Finance, Board, Regional Manager West, Regional Manager Midwest and Regional Analyst; a dataset |
| `samples-flowboard-saas` | Flowboard SaaS (a software company) | `/public/Flowboard SaaS` | a dataset |
| `samples-retail` | Retail (a shop chain) | `/public/Retail` | the role Regional Analyst; a dataset |

Each package also has its business's sample database and its connection, a metadata model and an analysis model.

### Add a samples package

Install it like any plugin (see [Install or upgrade a plugin](#install-or-upgrade-a-plugin)), then restart. At that
start the server imports the package's samples, in groups:

- **shared**: the folder, the database and its connection, the models, and the package's roles. It needs nothing else.
- **reports**, **analyses**, **dashboards** and **pipelines**: each needs a plugin that opens its files (`.prpt`,
  `.xview`, `.xboard`, `.ktr`). Reports and pipelines open with plugins that come with the server. Analyses need
  Analytics Studio, and dashboards need Studio Dashboards.
- **datasets**: they need data-access and an administrator. Each is installed and published as the administrator with
  the lowest name, who becomes its owner.

A group whose plugin isn't installed **waits**. Nothing fails. At the first start after you install that plugin, the
group is imported. For example, with Retail installed and no Analytics Studio, Retail's analyses come at the start after
you install Analytics Studio.

A role the package names is created with the package's permissions only when there is none of that name. An existing
role is never changed. The users for the samples aren't in the packages: make them with **Sample users…** on
**Administration > Maintenance**, with passwords you choose (see the console guide).

### See what a package did: Samples…

On the Plugins page, a samples package's menu has **Samples…**. It isn't offered while the package is turned off.

![The Samples dialog of the Retail package](images/plugin-manager/samples-dialog.png)

It shows:

- **Last change**: when a start last changed something, with what it imported, adopted, kept, replaced and removed.
- **Groups**: each group **imported**, **waiting for** a content type, or **at the next start** before the first one.
- **Kept**: samples the server leaves alone, and why: **edited** (changed since the import), **someone's own version:
  kept** (a file of that name was there before the package, or was edited before an upgrade), **a schedule runs it**.
- **Missing**: samples the package imported that aren't on the server any more, deleted or moved by someone.

Only users with Manage Plugins see it. It names the samples only: no file content and no connection details.

### Edits win, and a deleted sample stays deleted

- **A sample you change is never overwritten**, by an upgrade of the package or anything else.
- **A sample you delete doesn't come back** by itself, also after an upgrade.
- **An upgrade** of a package replaces the samples nobody changed, keeps the ones someone edited, and leaves deleted ones
  deleted. The audit log has a line for each (`action=replaced` or `action=kept`).

### Bring deleted samples back: Restore samples

In **Samples…**, **Restore samples…** lists what will come back, by kind, roles and connections first. Confirm with
**Restore at the next start**.

![The Restore samples confirmation](images/plugin-manager/samples-restore.png)

At the next start the missing samples come back as the package has them now:

- An edited sample stays as it is.
- A role comes back with the package's permissions and no members.
- A connection of that name that is there is never overwritten.
- A sample that was moved or renamed counts as missing, so it comes back as a second copy.
- What belongs to a waiting group, or a dataset while data-access isn't there, stays missing. Restore again once the
  plugin is there.
- A package that stopped after three failed starts is tried again.

Until that start, the dialog says who asked for it, and **Cancel restore** takes it back. The request and the start
that uses it are both in the audit log.

### Clear a package's record

Use **Restore samples…** first. **Clear record…** is for a record that can't be read (the dialog says so, and Restore
samples then can't work), or to start a package over. Only an administrator (Administer Security, as well as Manage
Plugins) sees it.

- The record is cleared at once. At the next start the server imports the package from nothing: a sample you deleted
  comes back, a sample you changed is kept as yours, and nothing is overwritten.
- A record that can be read keeps the entries of the package's datasets and pipelines, so an upgrade or removal of the
  package still handles them. A record that can't be read has nothing to keep: a dataset or pipeline that is there
  then becomes yours, and a later upgrade or removal of the package leaves it alone.
- A pending Restore samples request, and the stop after three failed starts, go with the record.
- The audit log has `action=clear-record package=<id> version=<v> user=<name>`. The call is
  `DELETE /api/plugin-manager/v1/plugins/<id>/samples/record`.

### Remove a samples package

Remove it like any plugin (see [Remove a plugin](#remove-a-plugin)), then restart. At that start the server removes
the samples it imported, in this order: the files, then the datasets, the models, the connection, the roles. It keeps:

- samples someone changed, and the models and connection they use;
- samples a schedule runs;
- a role that has members, that someone changed, or that another samples package also has;
- anything another package or your own content still uses.

The audit log names each removed and kept sample, and why.

**The sample database** is never deleted, and goes only when nothing is left that uses it:
- **A connection of the package stays** (a report or model you kept uses it, or you changed it): the database stays
  where it is and is served as before, so those reports keep their data. The audit log says `action=database-kept`.
- **No connection of the package is left:** the database's files (`tomcat/bin/data/hsqldb/<name>db.*`) are renamed to
  `*.removed`, and the server no longer serves it (`action=database-renamed`).
- **When:** at the start that removes the package. The server decides what to keep only after it has started, so the
  database is served for the first seconds of that start; when the decision is made, a database with no connection left
  is stopped and renamed at once. If the removal can't finish at that start (for example, the schedules can't be
  checked), the database stays served and is decided at the start that finishes it.

To bring a renamed database back, rename the files back and restart, or install the package again. The sample users
are never removed with a package: remove them with **Sample users…**.

### Where the server keeps track

- Each package has a record, `/etc/samples/<package id>.json`, in the repository. Only administrators and the server
  can read it. It is backed up and restored with the repository.
- Each import, adoption, kept sample, replacement, removal and Restore writes a line to the audit log
  `helix.audit.samples`: `action=<what> package=<id> version=<version> ...`. Restore samples and its cancelling are also
  in the Plugin Manager's log, with the user (`action=restore-samples`, `action=cancel-restore-samples`).
- The same state is at `GET /api/plugin-manager/v1/plugins/<id>/samples`. `POST` and `DELETE` on
  `.../samples/restore` ask for Restore samples and cancel it. See the
  [API description](api/plugin-manager-v1.openapi.yaml).

### Samples from an earlier version

A server upgraded from Helix 1.0 already has the three businesses' samples: 1.0 imported them all at its first start.
They stay as they are. See [Upgrading to Helix 1.1](helix-1.1-upgrade.md#samples-are-now-packages).

- **Install a business's package** to have the server look after its samples. Each 1.0 sample that is still as
  shipped is adopted: from then on, upgrades replace it and removal removes it. A 1.0 sample someone changed is kept
  as theirs. A 1.0 pipeline is always kept, because the server can't compare a pipeline with the package's. To have
  the package's pipeline, delete the 1.0 one, then use Restore samples.
- **For a business you don't want,** use **1.0 business samples…** on **Administration > Maintenance**. It removes the
  unchanged 1.0 samples of the businesses whose package isn't installed, after a preview (see the console guide).

## Licences

Each package names the licence that unlocks it (in its manifest, for example `helix.studio-reporting`, or `none`).

**One answer for every plugin (CWBA-576).** The server reads its licence (Administration > License) and answers, for
each installed plugin that names a licence, whether the plugin may be used: its state (`NOT_LICENSED`, `LICENSED`,
`ENDING`, `ENDED`, ...), whether it is usable, and the end date. Plugins ask this one service (through studio-common)
and never read licence files themselves, and the console uses the same answer:

    GET /pentaho/api/plugin-manager/v1/licenses
    {"licenses": [{"pluginId": "analytics-studio", "name": "Analytics Studio", "licenseId": "helix.analytics-studio",
                   "state": "NOT_LICENSED", "usable": false, "endsAt": null, "reason": "..."}]}

- Anyone signed in may ask. Only users with **Manage Plugins** get the `reason`; everyone else gets the same answer
  without it.
- Plugins that name no licence (`none`, every connector so far), built-in plugins, and plugins added outside the Plugin
  Manager (copied into `pentaho-solutions/system` by hand) are not listed, so on such a server the list can be empty.
- A licence installed or renewed while the server runs is seen by the plugins within seconds, without a restart.

As built so far, **nothing is locked yet**: the Plugin Manager installs a plugin whether or not a licence is there, and
the plugin runs as before. The free preview, trials and the read-only state after a licence ends are planned (CWBA-577,
CWBA-585); this guide will describe them when they ship.

## For administrators: settings and files

The Plugin Manager keeps its files in `pentaho-solutions/system/.plugin-manager/`.

### Settings

`plugin-manager.properties` in that folder. Changes are read at each use; no restart is needed.

| Setting | Default | What it does |
|---|---|---|
| `allow-unsigned` | `false` | `true` accepts packages without a signature. For test servers only. It never lets a package with a bad signature through. No page or API can turn it on. |
| `license-update-check-hours` | 6 | Hours between checks for a newer revision of this server's license on the linked portal (CWDI-536). `0` turns the regular checks off; **Check for a license update** still works. |
| `catalog-mirror` | none | The address of an internal mirror of the portal's plugin catalog (CWBA-568), such as `https://intranet.example/helix-mirror`. **Plugins from the portal** and `helix-plugins available` then read it instead of the portal, with no link. See [An internal mirror](#an-internal-mirror-of-the-catalog). |
| `auto-rollback` | `false` | `true` rolls back, at the following start, an upgrade whose plugin didn't load. |
| `live-connectors` | `true` | `false` makes a new connector plugin wait for the next start like any other install. |

`trusted-keys.json` in the same folder lists the public keys that packages may be signed with. When the file is
missing or can't be read, no key is trusted, and every signed package is refused with `SIGNATURE` (an unreadable
file is also logged).

A new server comes with a `trusted-keys.json` that trusts one key, `helix-plugin-signing-2026`: the Helix release
signing key (CWBA-615), kept in a key service so that no person or build machine holds its private half. Connector
packages that helix-connectors releases with signing set up are signed with it; such a package installs without `allow-unsigned`. The
file is only for packages: the portal's catalog key is in `catalog-keys.json` and isn't trusted for packages.

A server installed before this release has no `trusted-keys.json`, or one of its own. Copy the file from this release,
or add its key (the `id` and `publicKey` entry) to the server's own list. Packages from
the other current builds (including the Legacy dashboards packages) aren't signed yet, so a server accepts them only
with `allow-unsigned=true`.

### Files

| File or folder | What it holds |
|---|---|
| `pending/` | Changes waiting for the next start. |
| `previous/` | The kept previous version of each plugin. |
| `installed/` | The manifest of each plugin the Plugin Manager installed. |
| `failed/` | Changes that couldn't be applied, kept for you to look at. |
| `uploads/` | Packages being received from the page, before they are checked. Normally empty. |
| `state.json` | What is installed, from which package, by whom and when, and the history of changes. |
| `wanted.json` | What `plugins.yaml` couldn't match at the last start. |
| `journal.json` | The step reached while changes are applied, used to finish them after a crash. Empty otherwise. |
| `provides.json` | What this server provides (its version, libraries), which packages are checked against. Comes with Helix. |
| `trusted-keys.json`, `plugin-manager.properties` | See [Settings](#settings). |
| `catalog-keys.json` | The keys the portal's plugin catalog must be signed with (CWBA-588). Not shipped yet: it comes with the public catalog's key once that catalog is published (CWBA-1107). |
| `portal-link.json`, `portal-link.token` | The license portal this server is linked to, and its server link token (readable by the server's user only). Written by **Plugins from the portal** or `helix-plugins link`. |
| `record.key` | A key the server makes to protect its records of script tokens. Keep it private, and back it up with the rest of the folder. |

A turned-off plugin has a `.helix-disabled` file in its own folder. Don't edit these files by hand; use the page or the
command line.

### The audit log

Every Plugin Manager action is written to its own logger, `org.pentaho.helix.audit.plugins`. The shipped
`log4j2.xml` keeps it at INFO, so the lines appear in `pentaho.log` even though other Helix logging is quieter. Each line
has the action, the plugin, the version and who did it: a user name, `script:<account>`, `os:<user>` for the command
line, `plugins.yaml`, `plugin-manager (start-up)` for what the server did itself at a start, or
`plugin-manager (auto-rollback)`. For example:

```
INFO  [org.pentaho.helix.audit.plugins] action=apply-failed plugin=chart-pack version=1.0.0 user=plugin-manager (start-up) step 1 (move) failed: …
```

A refused package is `refuse-check`, `refuse-install`, `refuse-upgrade` or `refuse-portal-install`, with the plugin
id and version from the package when it can be read (otherwise the file name), the reason codes and the message:

```
INFO  [org.pentaho.helix.audit.plugins] action=refuse-check plugin=connector-duckdb version=2.0.0 user=admin reason=HELIX_VERSION file="connector-duckdb-2.0.0.hpk" why="connector-duckdb 2.0.0 needs Helix >=12.0.0"
```

## Troubleshooting and questions

**I installed a plugin but nothing changed.** Most changes apply at the next start. Check the box **Changes wait for
the next start of the server.**, and restart the server.

**After an upgrade, the plugin is Failed.** Read the reason and **Details**. Roll back to the kept version, which
applies at the next start. To have this done by itself next time, set `auto-rollback=true`.

**A change I staged is gone after the restart, and the plugin is unchanged.** The change couldn't be applied. The page
shows it under **Some changes couldn't be applied at the last start**, with the reason. Fix the cause and install the
package again.

**The page says "already has a change waiting".** Each plugin has one waiting change at a time. Cancel it, or restart
first.

**Roll back isn't offered.** There is no kept version, or the kept version is the same as the installed one (for
example, after removing a plugin and installing the same version again).

**After an upgrade, will browsers keep the old version's pages?** No. A plugin's files are sent with a tag made from
their contents, and browsers ask each time whether the file changed (mostly answered with a short "not modified").
After an upgrade and restart, the tag differs and the new file is sent; nobody has to clear the browser cache. The
plugin's `settings/max-age` setting no longer applies to these files.

**A plugin has no buttons.** Only plugins installed with the Plugin Manager can be changed on the page. A plugin that
comes with Helix is upgraded with the server. One added by hand can be replaced by its package.

**I don't understand why a package is refused.** Run `./helix-plugins.sh verify <file.hpk>`. It runs the same checks,
gives the same reason, and changes nothing.

**A samples package's samples didn't come.** Open **Samples…** on its row: a group that waits names the content type
it needs; install the plugin that opens it and restart. When the dialog says the package stopped after three failed
starts, the reason is there and in the server log. Fix the cause, then use **Restore samples…**, or install another
version of the package. Either tries it again. When the dialog says the package's record can't be read, an administrator
can clear it with **Clear record…**.

**The server stopped while applying a change.** Start it again. The change is finished from the step where it stopped.
`./helix-plugins.sh status` shows a change that was cut off.

**Can I install a plugin while users are working?** Yes. Staging a change doesn't affect the running server. Users
notice only the restart. A new connector plugin is added without a restart.

**Can I go back to an older version than the kept one?** Not with Roll back, which keeps one version, and not with
an upgrade, which must go to a newer version. Ask the plugin's vendor first: an older version may not read data a
newer one wrote.
