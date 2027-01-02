# The Helix console: user guide

The Helix console is the web page you work in after you sign in: Home, Files, Schedules, Datasets, Connections and
models, and Administration. This guide covers the console itself. The Studio tools (reports, analyses, dashboards,
models, pipelines), Datasets and single sign-on have guides of their own.

- [Who can do what](#who-can-do-what)
- [Signing in and out](#signing-in-and-out)
- [Finding your way around](#finding-your-way-around)
- [Home](#home)
- [Files](#files)
- [Opening and viewing content](#opening-and-viewing-content)
- [Sharing and permissions on files and folders](#sharing-and-permissions-on-files-and-folders)
- [Trash](#trash)
- [Schedules](#schedules)
- [Your account: language, appearance, password](#your-account-language-appearance-password)
- [Administration](#administration)
- [Troubleshooting and questions](#troubleshooting-and-questions)

## Who can do what

What you see in the console depends on the permissions your roles give you. An area you may not use is left out of the
left-hand menu. If you open its address anyway, the console says "You don't have access to this area".

| Area or action | What it needs |
| --- | --- |
| Home, Files | Any signed-in user. What you see in Files depends on each file's sharing. |
| Make folders, save content | **Create Content** |
| Upload files | **Read Content** and **Create Content**, plus **Publish Content** or **Administer Security**. In your own home folder you don't need Publish Content. |
| Download a file or folder as .zip | **Read Content** and **Create Content**, read access to the file, and one of: **Administer Security**, a role allowed to download (by default every signed-in user), or the file is in your own home folder. |
| Schedules (the area), Schedule… | **Schedule Content** |
| Run in background, see and run other people's schedules | **Execute Schedules** |
| Datasets, Connections and models | **Manage Data Sources**. Making a dataset or a connection also needs **Create Content**. |
| Administration | **Administer Security** |
| Installed plugins (changing them) | **Manage Plugins** |
| Branding (changing the server's name, logos and colours) | **Manage Branding** |

In Administration, a page or card you can't use stays in the side list with a lock. Opening it names the permission
it needs, for example "This page needs the Manage Plugins permission." (**Installed plugins**, **Plugins from the
portal**, **Connector drivers**), or "This needs the Manage Data Sources permission." (the **Uploaded files** and **API
connections** cards). The page asks the server nothing until you have the permission (CWBA-1231).

Every permission is explained in [The permissions table](#the-permissions-table).

## Signing in and out

### Sign in with a password

1. Open the Helix address your administrator gave you, for example `https://bi.example.com/pentaho`.
2. Enter your **User name** and **Password**, then choose **Sign in**.
3. You arrive on Home, or on the page whose address you opened.

If your organisation uses single sign-on, the page shows **Sign in with &lt;your organisation&gt;** buttons; see the
single sign-on user guide. **Use a password instead** opens the password form for local accounts, such as an
administrator's.

### Messages on the sign-in page

| Message | What it means | What to do |
| --- | --- | --- |
| "That user name and password do not match. Check them and try again." | The user name or password is wrong. | Check Caps Lock and try again. |
| "Too many failed sign-ins. This account is locked for a while: try again later, or ask your administrator." | After 5 failed sign-ins for one account, or 20 from one address within 15 minutes, sign-ins are refused for a while (see below). | Wait a few minutes, or sign in with single sign-on if your server has it. |
| "You have signed out." | You chose **Sign out**. | Sign in again when you need to. |
| "Sign-in through &lt;provider&gt; is not available right now…" | Single sign-on can't reach your organisation's sign-in service. | Try again in a few minutes. |

### When your session ends

After a while without activity, or when the server restarts, your session ends. The console doesn't throw your work
away: a small **Your session has ended** window asks you to sign in again. Your open pages and anything you were
changing are kept.

- Enter your user name and password and choose **Sign in**, or choose **Sign in with &lt;provider&gt;**.
- **Not now** closes the window. The console stays as it is, but nothing can be loaded or saved until you sign in.
- **Use the full sign-in page instead** leaves the console for the normal sign-in page. Unsaved changes are lost.

The window also appears when you open a part of the console you hadn't opened yet in this tab (for example
**Schedules**) after the session ended, for instance because you signed out in another tab. After you sign in, that page
opens.

### Failed sign-ins

Failed password sign-ins are counted for each account and for each address they come from.

- **An account** is locked for 1 minute after 5 failed sign-ins. The next failure after a lock locks it again for twice as long: 2, 4, 8, then 15 minutes at most. A successful sign-in clears the account's count.
- **An address** is locked for 5 minutes after 20 failed sign-ins (for any accounts) within 15 minutes, then 10, 20, 40, and 60 minutes at most. The limit is higher because many people can share one office or proxy address. A successful sign-in does not clear an address.
- While a lock lasts, sign-ins are refused without checking the password, and trying again does not make the lock longer.
- Counts start again after a day without failures. Restarting the server clears every lock.
- **Unlock:** in **Users and roles**, a locked account shows "Password sign-in is locked until …" with **Unlock**. Locked addresses are listed below the users, each with **Unlock**. Unlocking clears the lock and the count, so the next lock starts again at the shortest step. You need **Administer Security**. Each unlock is recorded in the audit trail with who did it.
- A name that does not exist is counted like a real one, so a lock says nothing about which accounts exist.
- **Every password sign-in counts and is refused the same way:** the sign-in form, a password in the `Authorization` header (scripts and the API), and a password in the address (`userid` and `password` parameters).
  - On the sign-in form, the page says when the lock ends, for example "Too many failed sign-ins. Try again after 14:32 (in about 4 min)". It does not say whether the account or the address is locked.
  - A script or API call gets `429 Too Many Requests` with a `Retry-After` header in seconds. A script whose session is already signed in as that user keeps working.
- Each new lock writes one `WARN` line to the `helix.audit.security` log, with how long it lasts and when it ends. The line names the account only if it exists, and never holds a password. Each refused sign-in is also recorded in the audit log as "blocked after repeated failures".
- **Single sign-on is not affected.** Someone who keeps failing a person's password can lock that account's password sign-in for up to 15 minutes at a time, but the person can still sign in through single sign-on.

**Behind a proxy or load balancer:** the address counted is the one Tomcat sees, never a header that the browser sends. Behind a proxy, every user then shares the proxy's address. To count each person's own address, set up Tomcat's `RemoteIpValve` in `tomcat/conf/server.xml` with the proxy's exact addresses, for example `internalProxies="10\.0\.4\.21|10\.0\.4\.22"`. Tomcat then takes the client's address from `X-Forwarded-For`, but only on requests from those proxies. Don't rely on the valve's default `internalProxies`: it trusts whole private networks, so any computer on them could choose its own address.

**Browser security headers over HTTPS:** the server tells browsers to use HTTPS only (`Strict-Transport-Security`, for a year) when the request reached Tomcat over HTTPS. Behind a proxy that ends TLS, Tomcat sees plain HTTP and sends no such header. To send it, add `protocolHeader="X-Forwarded-Proto"` to the same `RemoteIpValve` with the proxy's exact addresses, or let the proxy add the header itself. The length and `includeSubDomains` are init parameters of the Security Headers Filter in `WEB-INF/web.xml` (`hsts-max-age`, in seconds; `0` sends none; `hsts-include-subdomains`).

### Sign out

Open your user menu (your name at the bottom of the left-hand menu) and choose **Sign out**. With single sign-on this
also signs you out of your organisation's sign-in service.

## Finding your way around

![The console's Home page](images/console/home.png)

- **Left-hand menu:** Home, Files, Schedules, Datasets, Connections and models, Administration (only the ones you may
  use). **Collapse menu** at its foot, or Ctrl+B (⌘B on a Mac), narrows it to icons. Your choice is kept.
- **Go to…** (top bar, or Ctrl+K / ⌘K) is the command palette. Type to jump to an area, open a favourite or a recent
  file, make something new, or run a command such as **Theme: Dark**. Administrators also find **Refresh caches**
  commands here. From 3 letters, after a short pause in typing, it also lists **Files** whose names match, in any
  folder you may read (each with its folder; hidden files and system folders are left out), and **Datasets** whose names
  match (only for people who may use Datasets). It shows up to 20 files and 10 datasets, and says when there are more:
  type more of the name to narrow it down.

  ![Go to finds a dataset by name](images/console/go-to-search.png)
- **New** (top bar) lists what you may make: **New folder**, **Upload files**, **Dataset**, **Database connection**, and
  the Studio tools' new items. New folders and uploads go into the folder you're browsing in Files, otherwise into your
  home folder.
- **Open documents:** reports, dashboards and other content open as tabs above the page. Each tab's menu has
  **Reload**, **Open in new window**, **Close**, **Close others** and **Close all**.
- An open menu (the tab list, **New**, **More actions**) closes when you click anywhere else, also inside a Studio
  editor, or press Esc. Moving the pointer away leaves it open.
- **Keyboard shortcuts:** press **?** to see them all. The main ones:

| Keys | What they do |
| --- | --- |
| Ctrl+K (⌘K) | Open the command palette |
| / | Filter or search this page |
| ? | Show the shortcuts |
| Ctrl+B (⌘B) | Collapse or expand the menu |
| Esc | Close a dialog, menu or the palette (also while you work in a Studio editor) |
| ↑ ↓ Home End | Move between files |
| Shift+↑ Shift+↓ | Select a range of files |
| Space | Select or clear the file |
| Ctrl+A (⌘A) | Select all files |
| Enter | Open |
| F2 | Rename |
| Del | Move to the trash (in Files); close the tab (in the tab bar) |
| Ctrl+C / Ctrl+X / Ctrl+V | Copy, cut, paste here |
| Shift+F10 | Open the file's menu |
| ← → | Move between open document tabs |
| Alt+Shift+← → | Move a tab |

### When something goes wrong in the console

- **"Can't reach the server."** The server may be restarting. The console checks every few seconds and carries on by
  itself when the server answers.
- **"This area ran into a problem"** One area failed; the rest of the console still works. Choose **Reload area**. If it
  happens again, give your administrator the **Error ID** shown.
- **"Page not found"** The address doesn't match any part of the console. Use the menu to go on.

## Home

Home is where you start after signing in.

- **Create:** cards for what you may make, grouped as **Analyse and present**, **Prepare data** and **Files**. These are
  the same items as the **New** menu.
- **Quick actions:** **Browse files**, **Schedules**, **Connections and models** and **Trash**, each shown only if you
  may use it.
- **Favorites:** files and folders you starred. A card's **⋯** menu has **Show in folder**, **Remove from favorites**,
  and **Move up** / **Move down** to change the order.
- **Recent:** the last 10 files you opened, newest first, each shown by its file name (without the extension). **Remove from Recent** takes one off the list; the file stays.
- **Latest scheduled output:** the newest files your schedules made (up to 5). **Show in folder** opens the folder.

Favourites, recent files and your view settings are stored with your account on the server, so they follow you to other
browsers and computers.

Your organisation's brand (Administration > Branding > Layout) can add to Home and arrange it:

- a **banner** under the title, with a short text and an optional link;
- a **links card**, with up to 8 links to other sites (they open in a new tab) or to pages of this server;
- which sections show and in what order, for everyone, and per role through the role rules in the brand pack
  (Export, edit `brand.json`, Import).

Hiding a section is for comfort only: it doesn't change what you may do, and a section you may not use (for example
**Latest scheduled output** without the Schedule permission) stays hidden even when the brand lists it. Without a
brand, Home looks as described above.

## Files

Files shows the repository: the folders and files stored on the Helix server.

![Files](images/console/files.png)

### The folders

- **Home** holds one folder per user. Your own home folder is private to you by default.
- **Public** holds content shared with others.
- The folder tree is on the left; the breadcrumb above the list shows where you are. **View > Folder tree** hides or
  shows the tree.

### The list

The columns are **Name**, **Type**, **Modified** and **Size**. Click a column title to sort. The list loads 200 items at
a time; **Show more** loads the next ones. Sorting or filtering a large folder first loads the rest of it ("Loading the
rest of the folder to sort it…").

- **Filter this folder** (or press /) narrows the list to names that contain what you type. It looks only in the folder
  you're in, not its subfolders. "3 of 120 items" shows how many match.
- **View** menu:
  - **Hidden files**: shows files and folders marked hidden (they appear dimmed, marked **Hidden**).
  - **Descriptions as tooltips**: shows a file's description when you point at it, instead of its title.
  - **Folder tree**: shows or hides the tree.
- **Details panel** (button at the right of the toolbar): the selected item's details, or for several items how many
  there are and their total size. **Properties…** opens the full properties.

Your View choices are saved with your account.

### Select files

Click a row to select it, Ctrl-click (⌘-click) to add or remove one, Shift-click to select a range. With the keyboard,
use ↑ ↓ to move, Space to select, Shift+↑ ↓ to extend, Ctrl+A to select all. "3 selected" shows how many are selected.

### File actions

Each row has an **Actions** menu (**⋯**); the toolbar has the main actions and **More actions** for the rest.
Right-click or Shift+F10 also opens the menu. An action you can't use is greyed out, with the reason when you point at it
(for example "Select one item to rename it").

| Action | What it does |
| --- | --- |
| **Open** | Opens the file in a tab (see [Opening and viewing content](#opening-and-viewing-content)). Opening a folder goes into it. |
| **Edit** | Opens the file in its editor, where one is installed. |
| **Open in new window** | Opens the file in a new browser window. |
| **Run in background** | Runs a report on the server and saves its output to a folder. Needs **Execute Schedules**. |
| **Schedule…** | Makes a schedule for a report or transformation. See [Schedules](#schedules). Folders can't be scheduled. |
| **Download** | Downloads the file as it is stored. |
| **Download as .zip** | Downloads the file or folder as a .zip, with its permissions and owners. With nothing selected: **Download this folder as .zip**. With several selected: **Download 2 items as .zip** makes one .zip of them. If one of them was deleted or you can no longer open it, nothing is downloaded and the console says "One of these items is gone, or you can't open it any more. Refresh the folder and try again." |
| **Share…** | Opens the item's Sharing settings. |
| **Move…** | Moves the selected items to a folder you choose. |
| **Duplicate** | Makes a copy next to the original, named "Name (copy)". |
| **Rename** | Renames the item in place (or press F2). |
| **Add to favorites** / **Remove from favorites** | Stars the item for Home and the palette. |
| **Info** / **Properties** | Shows and changes the item's properties and sharing. |
| **Send to trash** | Moves the selected items to your trash (or press Del). **Undo** in the message puts them back. |
| **New folder…**, **Upload…** | On a folder: make a folder or upload files into it. |

### Make a folder

1. Go to the folder that should hold it, then choose **New > New folder** (or **New folder…** in a folder's menu).
2. Enter a **Name** and choose **Create**.

Names can't contain `/`, `\`, tabs or some other characters, and some names are reserved; the dialog says which
character is the problem. A name that already exists in the folder is refused.

### Upload files

1. Go to the folder, then choose **New > Upload files** (or **Upload…** in a folder's menu).
2. Drop files in the box, or choose them. Remove a file from the list with its ✕.
3. Choose options:
   - **Replace files that already have the same name.** Off by default: files with a name that already exists are then
     not uploaded.
   - **More import options:** **Character encoding** for text files, and the **Import log**: **Errors only**,
     **Warnings too**, **Each file imported** or **Everything (for support)**.
   - For a .zip downloaded from Helix: **Use the permissions saved in the .zip** (otherwise new files get this folder's
     permissions and replaced files keep theirs) and **Use the owners saved in the .zip** (otherwise you own new files
     and replaced files keep their owner).
4. Choose **Upload**. A bar shows the upload ("Sending… 40%"), then "Sent. The server is importing the files…".

A .zip is unpacked into the folder. **Show the server's import log** shows what the server did with each file.

**Which files can be uploaded?** (in the dialog) lists the file types the server keeps in Files, including the types
that installed plugins add. A file of any other type is marked "Can't be stored in Files: its type isn't one Helix keeps
here." as soon as you choose it, before anything is sent; remove it with its ✕ (or **Remove the files Files can't
store**) to upload the rest.

**Data files become datasets.** A .csv, .txt, .xlsx, .parquet or .json file shows **Make a dataset** beside its name
(for people who may use Datasets). It opens **New dataset** with that file already chosen, so the data can be used in
reports and analyses. A .csv kept in Files is only a file: reports can't read from it.

![The upload dialog: the types Files keeps, a .parquet file it can't keep, and Make a dataset](images/console/upload-types.png)

| Message | What to do |
| --- | --- |
| "Can't be stored in Files: its type isn't one Helix keeps here." | The type isn't in **Which files can be uploaded?**. For a data file, use **Make a dataset**; otherwise ask your administrator. |
| "That type of file can't be stored in the repository." | The file type isn't allowed on this server. Ask your administrator. |
| "You don't have permission to upload here." | Upload into your home folder, or ask for Publish Content or write access to the folder. |
| "Could not import: …" followed by a reason, for example "Could not import: this file uses the MongoDB steps MongoDbInput, which Helix no longer includes. Read MongoDB data through the MongoDB connector instead." | The server refused the file and says why: a transformation or job that uses steps Helix no longer ships or plugins the server doesn't have, or a name the repository doesn't allow. Do what the message says. When a .zip has several such files, each is named. |
| "The server could not import the file. It may be damaged or not a valid file of its type." | Choose **Show the server's import log**: it says what went wrong. Check that the file opens on your computer, then try again. |

### Rename, move, copy and paste

- **Rename:** select one item, choose **Rename** or press F2, type the new name, press Enter. "There is already an item
  called … here" means the name is taken.
- **Move…:** choose the target folder and **Move here**. A folder can't move into itself.
- **Cut, copy, paste:** Ctrl+X or Ctrl+C, go to another folder, Ctrl+V (or **Paste # items here** in the menu). You can
  also drag items onto a folder in the tree.
- **Duplicate:** makes "Name (copy)", then "Name (copy 2)" and so on.

When pasted items have the same names as items already there, Helix asks what to do with them:

- **Keep both:** paste with a number added to the name.
- **Replace:** overwrite what is there with what you paste.
- **Skip:** leave those items out and paste the rest.

**Moving can make content visible to more people.** Items that use their folder's permissions take the new folder's.
If that lets more people see them, Helix says who ("Moving makes 2 items visible to more people… they can also be seen
by: …") and asks you to **Move anyway** or cancel. Copies are checked the same way (**Copy anyway**).

If a schedule is saving its output into the folder at that moment, you see "A scheduled report is saving its output in
this folder right now". Try again a moment later, or pause the schedule.

### Properties

**Properties** (or **Info**) has two tabs.

**General** shows **Name**, **Type**, **Location**, **Owner**, **Size**, **Created** and **Modified**, and lets you
change:

- **Description:** shown as a tooltip when Descriptions as tooltips is on, and in pickers.
- **Hidden:** hides the item unless people turn on **View > Hidden files**. Hiding isn't security: use Sharing for that.
- **Allow scheduling:** off stops new schedules for this file. Existing schedules aren't changed; the tab lists the
  **Schedules that run this file**.

**Sharing** is described in [Sharing and permissions](#sharing-and-permissions-on-files-and-folders).

Choose **Save**. If you close the dialog with unsaved changes, Helix asks whether to **Discard changes** or
**Keep editing**.

### Versions

The console doesn't list earlier versions of a file: saving a file replaces it. Datasets and some Studio tools keep
versions of their own content and show them in the tool (for a dataset, its **Versions**).

## Opening and viewing content

Open a file from Files, Home, a favourite or the palette. It opens as a tab in the console.

- **Reports (.prpt)** open in the console's report viewer:
  - **Report parameters** on the left. Fill in the required ones (marked **Required**), then choose **View report**.
    **Hide parameters** gives the report more room.
  - **View as** chooses the format shown. **First page**, **Previous page**, **Next page** and **Last page** move through
    the pages.
  - **Download** saves the report in a format you choose; **Print** prints it.
  - **Copy link** copies an address that opens this report with these parameter values.
  - While it runs, **Progress** shows the step ("Running the query…", "Paginating…") and the rows done; you can cancel
    it. "This report reached its row limit: not every row is shown" means the server stopped at its row limit.
  - **Full report viewer** opens the reporting plugin's own viewer, for links between reports and other features this
    viewer doesn't have; **Built-in viewer** comes back.
- **Other content** (analyses, dashboards, Studio files, plugin pages) opens in its plugin's page inside the tab. The
  tab's toolbar has **Refresh**, **Edit** (where the plugin allows it), **Save**, **Save as…** and **Print**, as the
  content supports them.
  - **Save as…** asks for a **Name** and a **Folder**. If the name exists, Helix asks before it replaces the file.
  - Going back from **Edit** to viewing reloads the page, so unsaved changes are lost; Helix asks first.
- **Files no plugin opens** show "No viewer for .xyz files", with a **Download** button.

### When an engine plugin isn't installed

Reports, pipelines and analyses each need their engine plugin: **Reporting**, **Pipelines** or **Analysis**. A server can
run without any of them. Without one:

- Its **New** items are gone, and so are **Edit**, **Run in background** and **Schedule** for its files.
- Its files stay in **Files**, marked "Needs the Reporting plugin" (or Pipelines, or Analysis). Opening one shows "This
  needs the Reporting plugin." Administrators get **Install it**, which opens the plugin catalog; everyone else is asked
  to tell their administrator. **Download**, **Share**, **Move** and **Delete** still work, and nothing is deleted.
- Its schedules are paused, never failing: the Schedules list shows "Paused: needs the Reporting plugin", and they can't
  be resumed or run by hand. A schedule you paused yourself stays as you left it.
- Without **Pipelines**, a dataset whose rows come from a pipeline keeps the data it last loaded. Its editor says "This
  needs the Pipelines plugin." and that it can't be loaded again until then. New datasets don't offer a pipeline source.
- Without **Analysis**, **Connections and models** shows one line, "12 analysis models are kept. They need the Analysis
  plugin.", instead of listing them, and published datasets are marked "Needs the Analysis plugin". Publishing makes the
  metadata model only, until the plugin is installed.
- When the plugin is installed, at the server's next start, its schedules resume by themselves. Runs that were due
  while it was missing aren't made up: the list says "3 runs were missed while paused". A one-time schedule whose time
  passed while it was paused has nothing left to run, so it ends without running.
- Everything else comes back with the plugin too: the marks, the messages and the **New** items.
- If only the designer (Studio Reporting, Studio Pipelines) is missing, files open and run as usual, without **Edit**.

**Administration › Plugins** shows the three engines at the top, each installed or not.

## Sharing and permissions on files and folders

Each file and folder says who may do what with it. Open **Share…**, or **Properties > Sharing**.

![The Sharing tab of a folder](images/console/sharing.png)

### The four permissions

| Permission | Allows |
| --- | --- |
| **Read** | See the item and open it. On a folder: see what is inside. |
| **Write** | Change and save the item. On a folder: add, rename and replace items in it. |
| **Delete** | Move the item to the trash. |
| **Manage** | Change the item's sharing. Gives all of the above. |

The **owner** and the **Administrator** role always have full access ("Always has full access").

### Use the folder's permissions

By default a file or folder has **Use the folder's permissions** on: it has the same access as the folder it is in, and
changes to that folder reach it. The list then says "Set by the folder …" and can't be changed here.

To give an item its own access:

1. Turn off **Use the folder's permissions**. The current entries are copied, so nothing changes yet.
2. Under **Who has access**, change the ticks, remove people with their ✕, or add someone: type at least 2 letters of
   the name in **Find a user or role**, pick a user or role under **Add a user or role**, and **Add**. Up to 20 names
   that start with what you typed are offered. "Everyone who can sign in" is the Authenticated role.
3. Choose **Save**.

Turning **Use the folder's permissions** back on drops the item's own entries.

**Finding names:** only people with **Administer Security** get the full lists of users and roles
(`/api/userrolelist/users` and `/roles` answer 403 for everyone else). Everyone who may share finds names by typing
their start, as above (`/api/userrolelist/search?q=…`).

**For scripts:** the permissions API (`PUT /api/repo/files/<path>/acl`) switches an item back to its folder's
permissions when the body has `"entriesInheriting": true`, with or without the old entries, in any field order. A user
who may not change an item's permissions gets `403`, and nothing is stored.

### Apply a folder's permissions to everything inside

On a folder, **Apply to everything inside…** makes the items inside that have their own permissions use this folder's
instead.

1. Save the folder's permissions first.
2. Choose **Apply to everything inside…**. Helix reads the items you can see and shows a preview: which items change,
   and for each who **gains access** and who **loses access**. Items that become visible to more people are listed
   first.
3. Choose **Replace permissions on # items**. A bar shows the progress.
4. **Undo** in the result puts the items' own permissions back, as long as you stay on the page.

Limits: it isn't offered on the repository's top folder, on system folders under /etc, or on the folder of all home
folders (use it on one home folder). A folder with more than 2,000 items inside is refused: apply it to smaller folders.
Items you can't see are not changed. Items someone changed since the preview are left alone and listed. Owners don't
change.

## Trash

Items you send to the trash stay there until you delete them permanently. Each person has their own trash. Open it with
**Trash** at the foot of the folder tree in Files, the **Trash** quick action on Home, or **Go to Trash** in the palette.

![Trash](images/console/trash.png)

The list shows **Name**, **Original location** and **Deleted**.

- **Restore** puts the selected items back where they were.
  - If you may no longer write there, Helix offers **Restore to home folder**.
  - If your home folder already has items with those names, choose **Skip them**, **Replace** or **Keep both**.
- **Delete permanently** removes the selected items from the repository. This can't be undone.
- **Empty trash** deletes everything in your trash. This can't be undone.

Schedules of a file in the trash stay, but their runs fail until the file is restored.

## Schedules

A schedule runs a report, analysis, dashboard, transformation or job at set times. It saves the result to a Helix
folder, cloud storage or a database table, and can e-mail it. Each run runs as the schedule's **owner**, with the
owner's permissions.

You need **Schedule Content** to make schedules and to open the Schedules area. The file must allow scheduling
(**Properties > Allow scheduling**).

![Schedules](images/console/schedules.png)

### Make a schedule

1. In Files, select one report or transformation and choose **Schedule…** (toolbar or the file's menu). The **New
   schedule** sheet opens on the right.

   ![The New schedule sheet](images/console/schedule-sheet.png)

2. **When:** choose **Repeat**, then its fields. **Next runs** lists the coming run times, and a line below sums the
   schedule up ("Every day at 7:00 PM · America/New_York"), so you can check it.

   | Repeat | Fields |
   | --- | --- |
   | **Once** | Date and time |
   | **Daily** (the default) | Time |
   | **Weekly** | Days (**Weekdays** preset) and time |
   | **Monthly** | **Day** of the month, or **The** first, second, third, fourth or last weekday; time |
   | **More** shows | **Every few seconds**, **Every few minutes**, **Every few hours**, **Yearly** (month, day and time), **Cron expression**. **Fewer** hides them again. |

   - **Starting** (date) and **At** (time): the first run. A new schedule starts at the next whole hour.
   - **Ending (optional):** the last date it runs.
   - **Time zone:** your browser's time zone by default. Type to search, such as "Berlin". The schedule keeps its time
     in that zone, also across daylight saving changes.
   - **Cron expression** uses Quartz syntax: seconds minutes hours day-of-month month day-of-week [year], with days as
     numbers (1 = Sunday). Example: `0 0 7 ? * 2-6` is 07:00, Monday to Friday. A cron expression has at least six
     fields.
3. **Where:**
   - **Output file name:** the output's name, and the schedule's. Its extension comes from the output format. It can't
     contain `/`, `\` or tabs.
   - **Append a timestamp to the name**, with a **Timestamp format**: `yyyy-MM-dd`, `yyyyMMdd`, `yyyyMMddHHmmss`,
     `MM-dd-yyyy`, `MM-dd-yy` or `dd-MM-yyyy`.
   - Where the output is saved: see [Where the output goes](#where-the-output-goes).
4. **Report parameters:** for a report with parameters, the values each run uses. Required ones must be filled in.
5. **Email** (optional): turn on **Email the output**, then fill in **To** (addresses separated by commas), **Cc**,
   **Bcc**, **Subject**, **Message** and **Attachment name**. Each run sends the result as an attachment. This needs a
   mail server set up by an administrator; until then the sheet says so.
6. Choose **Create schedule**. "Scheduled "Sales" · Every day at 07:00" confirms it.

If a run falls in a **blockout time** (see below), the sheet warns: "This run falls in a blockout time, so it would be
skipped", or that every run would be skipped. Change when it runs.

### Where the output goes

**Save output to** offers up to three places:

- **Helix folder** (the default): **Folder** is your home folder at first; **Browse…** picks another. You must be able
  to write there ("You can't save output in … Choose another folder."). **Overwrite files with the same name** replaces
  the previous output; otherwise a number is added to the new file's name.
- **Cloud storage:** choose a **VFS connection** and a **Folder** under the connection's root (empty for the root). Type
  a path, or open folders in the list. A folder that doesn't exist yet is made by the first run. Output is saved as PDF,
  Excel, CSV, or for a report also as HTML (one page with its pictures in it). Links in the report back to the server
  don't work from there, and output saved to cloud storage isn't attached to e-mails. Only connections an
  administrator opened to the schedule's owner for **Scheduled output** are offered.
- **Database table** (reports): a **Connector connection** shared with you for **Write**, and a **Table** that already
  exists with matching columns. **Each run** either **Adds its rows** or **Replaces the table's rows** (in one
  transaction, so a failed run leaves the table as it was). Each run writes the rows of the report's main query, as the
  owner, up to a row limit.

### Run in background

**Run in background** (on a report in Files, or in the report viewer) runs a report once on the server while you carry
on working. Choose the **Output name**, whether to add the date to it, the folder (**Save in**), and **Replace a file
with the same name**, then **Run**. "Running "Sales" in the background; the output goes to …" confirms it, with **Open
folder**. It needs **Execute Schedules**.

### The Schedules list

- **Search by name or file**, and filter by **Owner**, **State** and **Next run** dates.
- Columns: **Schedule**, **Repeats**, **Next run**, **Last run**, **Owner**, **State** (Active, Paused, Finished, Error,
  Blocked).
- Each row's actions: **Run now**, **Pause** / **Resume**, **Edit**, **History**, **Delete**.
- Tick several schedules to **Delete # schedules** at once. Output they already made stays.
- Without **Execute Schedules** you see your own schedules. With it you see everyone's and can pause, resume and run
  them.

Notes under a schedule:

- **"Last run failed, &lt;time&gt;"**, with the reason in plain words where it is known. Only the owner and
  administrators see why. Without a reason, an administrator can look in the server log at that time.
- **"Waiting: you already have 2 runs going"**: each person can have only a few Studio analyses, reports or dashboards
  running in the background at once on a server (2 by default). The run starts when one of them finishes.
- **"The rows of the last run may not match the screen"**: open the file and save it again.
- **"Summary written by the AI assistant (&lt;date&gt;): …"**, or a **"Summary skipped"** line with the reason, on a report
  schedule that has a scheduled summary ticked (Studio Reporting). Only the schedule's owner sees it; it is kept from the
  last run, as plain text.
- For a transformation or job run on a worker: "A run was skipped, because the one before it hadn't ended", or why the
  last run wasn't started (no worker free in time, the file needs an administrator's approval, and so on).

**One-time schedules that failed** are listed below the schedules, because a one-time schedule leaves the list after it
runs. **Dismiss** one when you've dealt with it.

### Edit, run now, pause, delete

- **Edit** opens the same sheet. Choose **Save changes**. Changes apply from the next run.
- **Run now** starts a run at once, also for a paused schedule. It doesn't change the next run.
- **Pause** stops the schedule's runs until you **Resume** it.
- **Delete:** "The schedule stops and is removed. Output it already produced stays where it is."

### History

**History** shows what happened at each due time in the last 30 days, and on which server: **Ran** (Running, Finished,
Failed), **Skipped: the previous run was still going**, **Missed: no server ran it in time**, **Skipped: the scheduler
was paused for all servers**, **Interrupted, then run again on another server**, **Interrupted: its server stopped, and
it wasn't run again**, and **Queued** (waiting for a free server, or because the owner already has runs going). Every
server records the runs it made (**Ran**), and a failed run shows its reason in plain words. Skipped and missed due times
need the scheduler cluster setup; without it History says "This server doesn't record skipped runs".

When a run fails, the scheduler tries it once more at once. That second try is not listed as a schedule of its own: the
schedule shows one row, marked "Last run failed".

A schedule made through the API with a repeat count (`repeatCount` N in a `simpleJobTrigger`) runs N + 1 times (the
first run and N repeats) and then ends.

### Running a schedule from another scheduler

A tool such as Airflow, Control-M or cron can run a Helix schedule as a step of a larger flow. Make an access token with
**Can be used for: Running schedules from another scheduler** (user menu > **Access tokens**, where single sign-on is
installed). Such a token can only run your schedules now and list them. The tool then calls
`POST /pentaho/api/scheduler/jobs/run-now` with the schedule's id. The scheduler plugin's guide "Running a schedule from
an external scheduler" has the details.

### For administrators: scheduler, blockouts, owners

- **Pause scheduler** / **Start scheduler** (top of Schedules) pauses or starts every schedule on the server. Everyone
  sees "The scheduler is paused" until it is started again. Others only see whether it runs.
- **Blockout times:** times when no schedule runs, such as during database maintenance. **Add blockout time**, choose
  when it repeats and how long it **Lasts** (hours and minutes). The card says how many schedules it holds back in the
  coming weeks. Runs that fall inside a blockout are skipped, not delayed. A blockout that lasts as long as it repeats is
  refused, because nothing would ever run.
- **Change owner…:** tick schedules and choose the **New owner**. From the next run they run as that user, who must be
  able to write to the output folder. Schedules that weren't changed are listed with the reason.
- **Background runs per person:** `scheduler.per-person-background-runs` in `pentaho-solutions/system/pentaho.xml`
  (default 2). See [Limit on background runs per person](background-run-limit.md).

### Several Helix servers with one scheduler

Several Helix servers can share one schedule store: each run then runs on exactly one server, and the others take over
when one stops. It is off by default, and an administrator sets it up; see the administrator guide "Several Helix servers
with one scheduler" (scheduler plugin, `docs/cluster-admin-guide.md`). What you notice in the console:

- Schedules can be made, changed and listed on every server.
- **History** says which server ran each due time.
- Pausing the scheduler pauses it for all servers ("The scheduler is paused for all servers by … since …").
- Administration shows a **Scheduler cluster** card when something needs attention: a server whose clock is more than 5
  seconds off the database's (above 7.5 seconds it stops picking up runs until its clock is right), a server running a
  different scheduler version, or a server set not to run schedules.

## Your account: language, appearance, password

Open your user menu: your name at the bottom of the left-hand menu.

- **Language:** English, Deutsch, Español, Français or 简体中文. The console reloads in the language you choose; reports
  and other content use it too. Until you choose, the browser's language is used.
- **Appearance:** **Theme** (System, Light, Dark) and **Density** (Comfortable: more room around lists and forms;
  Compact: more rows on screen). Saved with your account, so it follows you to other browsers.
- **Change password:** your **Current password**, then the **New password** twice, then **Change password**. Not offered
  when your account comes from single sign-on or a directory. If the server has password rules, it says why it refused
  ("The server refused the new password: …").
- **Access tokens:** only where single sign-on is installed; see its guide.
- **Documentation**, **About Helix** (the version and licence), **Sign out**.

## Administration

Administration needs **Administer Security**. Its pages are grouped in a side list; **Find a setting** searches the pages
and their cards. A page that needs attention is marked.

- **People & access:** Users, Roles, Permissions, Single sign-on (with the plugin), Tokens for scripts, Audit.
- **Data & pipelines:** Pipeline runs, Tray (with the plugin), Connections, Data storage, AI providers, Connector
  drivers.
- **Server:** Mail server, Maintenance.
- **Plugins:** Installed plugins, and pages that plugins add.

![Administration: Users](images/console/admin-users.png)

### Users

- **Search users**, then select one to see **Roles this user has**. Tick or clear roles; each change saves at once
  ("Gave suzy the Power User role").
- **New user:** **User name**, **Password**, **Confirm password**, and roles. **Create**. A user name may use only
  letters, digits and `. _ - @ +`, starting with a letter or digit, up to 100 characters; **Create** stays greyed out
  with that hint until the name fits. The same rule applies to role names and to users made through the API (`400`
  with the message in the `PUC_VALIDATION_ERROR_MESSAGE` header).
- **Change password** for a user: the new password twice, and **Your password** to confirm. They use the new password
  the next time they sign in.
- **Delete user:** they can no longer sign in. Their files and schedules stay in the repository. You can't delete
  yourself. Tick several users to delete them at once.
- **Single sign-on users** are listed separately; see the single sign-on guides.
- When users come from LDAP or another directory, Users and Roles are read-only here ("Users and roles come from … on
  this server"). Change them in the directory.

**Sample users…** (on Maintenance) makes the users of the installed samples packages (power, analyst, author and
viewer, and regional with Meridian Health), with their roles and passwords you choose. It is offered only when a
samples package is installed and users are stored on this server; see
[Samples packages](plugin-manager-guide.md#samples-packages). No password ships with the server. Passwords need at least 10 characters, can't be a well-known
password, and can't contain the user name. **Remove sample users** removes them again.

### Roles

- **Search roles**, then select one to see its **Members**. Add or remove members; each change saves at once.
- **New role:** a **Role name**, then **Create**. A new role grants nothing until you tick permissions for it.
- **Delete role:** members lose what the role gave them, and sharing entries for the role are removed. Built-in roles
  (shown with a lock) can't be deleted. Deleting the Administrator role can lock everyone out of administration, and
  Helix warns first.

### The permissions table

**Permissions** shows what members of each role may do: one row per role, one column per permission, grouped as
Content, Data and Administration. Point at or focus a column name to see what it allows. Tick or clear a box; each
change saves that role at once. **Changes apply the next time a user signs in.**

![Administration: Permissions](images/console/admin-permissions.png)

| Permission | Group | What it allows |
| --- | --- | --- |
| **Read Content** | Content | See and open content in the repository. |
| **Create Content** | Content | Create, import, save and delete content, and see the data sources needed to build reports and dashboards. |
| **Execute** | Content | Run pipelines (transformations and jobs), directly or on a schedule. |
| **Schedule Content** | Content | Add, change and delete their own schedules. |
| **Publish Content** | Content | Publish reports and models from desktop tools such as Report Designer, and upload outside their home folder. |
| **Manage Data Sources** | Data | Create, change and delete data sources, datasets and connections. Needs Create Content too. |
| **Certify Datasets** | Data | Mark datasets as certified (trusted), and withdraw a certification. |
| **Write Report Queries** | Data | Write SQL or MDX queries for reports, on approved connections. Without it, queries are shown read-only. |
| **Use Shared Connections** | Data | Let PDI clients receive the passwords of the server's shared database connections (see below). |
| **Administer Security** | Administration | Full administration: every page, all content and all schedules, whatever else is ticked. |
| **Execute Schedules** | Administration | See every schedule, and pause, resume or run any of them now, including other people's; run reports in the background. |
| **Manage Plugins** | Administration | Install, upgrade, turn off and remove plugins. Changes apply at the next start of the server. |
| **Manage Branding** | Administration | Change the product name, logos, colours, sign-in page, links and legal texts (Administration > Branding), and publish, revert, export and import brand packs. Everyone sees the published brand; Administer Security alone does not give this. |

**Plugin permissions.** A plugin can add permissions of its own. They appear in a group named after the plugin, after
Data and Administration, in your language when the plugin translates them; point at one to see what it allows.

- **When the plugin is first installed**, its permissions go to the roles it names, if those roles exist. A role
  that doesn't exist isn't created.
- **When an upgrade adds a permission to a plugin that was already installed**, every role that had **Read Content**
  or **Execute Schedules** gets it, so nobody loses what they could do. Review the new column after the upgrade.
- **Administrator** always holds every plugin permission.
- **A permission is given only once.** Upgrading, reinstalling, or turning the plugin off and on gives nothing again,
  so a box you cleared stays cleared.

**What a plugin permission controls.** A plugin says which of its file types, pages and server addresses each of its
permissions guards. The server enforces it, whatever screen or tool the request comes from:

- **Files of a guarded type** are left out of Files, folder lists and search for someone without the permission to see
  them. Opening one by its address answers "You need the *name* permission". Running, scheduling and exporting it
  can need another permission, and so can editing and saving it. Folder and file permissions still apply on top: a
  plugin permission only takes away.
- **A plugin's server addresses** answer the same message to someone without the permission, through every route
  into the plugin (`/plugin/…`, `/content/…`, `/api/repos/<plugin>/…`). The message is a 403 answer with the code
  `permission-required`, the permission's id and its label in the user's language. An address the server can't
  read safely (for example with an encoded `/` or `..`) is refused with 400.
- **The console hides what the server would refuse:** the plugin's area in the side menu, its Administration page and
  its **New** items are left out for someone without the permission that guards them. A user whose role has only
  part of a plugin's permissions sees only that part (for example the area, but not the Administration page).
- **Schedules** of a file whose owner no longer has the permission to run it are paused, never deleted or failing.
  **Schedules** shows "Paused: needs the *name* permission", with a line above the list counting them. They resume by
  themselves within a few minutes of the owner getting the permission back; due times missed meanwhile aren't made up.
  Each pause and resume is in the audit log.
- **Turning a plugin off or removing it** takes its column group away, and nobody holds its permissions while it's
  gone. The ticks are kept and come back with the plugin. Only **Remove with its data** clears them.

Permissions a plugin defines in another way appear under **Other**.

- **Locked rows:** Administrator and SysAdmin can't be changed.
- **SysAdmin** is the role of the server's own system account, which it uses for start-up and maintenance tasks. No
  person has it, so it isn't listed under Roles.
- On a narrow screen the table scrolls sideways; the role column stays in place, and a shadow shows there is more.
- After an upgrade that adds a permission (such as Use Shared Connections or Write Report Queries), only administrators
  have it. Tick it for the roles that need it.

### Allowing connections in reports

With Studio Reporting installed, administrators see an **Allow in reports** switch on each database connection that
reports can use, in **Connections and models**. Connections that are on show **Allowed in reports**.

- Report authors who aren't administrators can write SQL queries only on allowed connections, and also need
  **Write Report Queries**.
- The switch changes the same list as **Approved data sources…** in the Report Designer, so both always agree.
- Turning a connection off leaves saved reports as they are. Their queries are refused when they run.
- A connection that is deleted or renamed leaves the list: one made later with the same name starts off not allowed.
- Users who aren't administrators don't see the switch.

### The "Use Shared Connections" permission

PDI clients (Spoon and the command-line tools) read the server's shared database connections (`/etc/pdi/databases`)
through the repository. **Use Shared Connections** decides who receives their stored passwords:

- With the permission, or as an administrator, a connection comes with its password.
- Without it, a connection comes without its password. Saving it back without a password, or with PDI's empty one, keeps
  the stored password. A new password that is sent is stored.
- The same holds for slave servers (`/etc/pdi/slaveServers`), and for connection options whose names say they hold a
  password, secret, token, credential or key (such as `sslKeyPassword`). Other options, such as the port or `useSSL`,
  come and are stored as before.
- Reports, schedules and pipelines that run on the server read connections directly and aren't affected.

### System folders under /etc

The repository folder `/etc` holds the server's and plugins' own files. Files shows it only with **View > Hidden
files** on.

**Changes under /etc are for administrators.** Users who aren't administrators can't create, change, move, copy into,
remove, lock or restore files there, or change their permissions, metadata or texts. They get "Only an administrator may
change …". Reading isn't affected. These folders stay open to such users, as before:

- `/etc/mondrian` and `/etc/metadata`: analysis models and metadata domains, which follow their data source's own
  permissions;
- `/etc/olap-servers`: remote OLAP servers, which data source managers add;
- `/etc/pdi`: the shared objects PDI clients save.

**System folders** stay with the system. Users who aren't administrators can't read, change, move, copy or remove files
there, by path or by id, and listings, trees, the trash and referrer lists leave these files out:

- `/etc/helix-sso`: single sign-on's users and access tokens;
- `/etc/plugin-manager`: the Plugin Manager's tokens for scripts;
- `/etc/datasets`: datasets' definitions, run logs, versions, refreshes, lineage, settings and secrets;
- `/etc/studio-dashboards` and `/etc/studio-reporting/sources.json`: Studio settings kept there before;
- `/etc/studio-pipelines`: Studio Pipelines' settings and run history;
- `/etc/studio-models/versions`: the versions Studio Models keeps.

Each plugin reads and writes its folder as the system, so nothing changes for people using it.

**Sealed records.** Single sign-on seals each stored access token and SSO user record with a key that stays on the
server (`pentaho-solutions/system/helix-sso/record.key`, made at the first start, readable only by the server's
account). A record without a valid seal is ignored and logged once. Servers that share one repository need the same key:
copy it to every server, owner-only, before you start them, and back it up with the server's other secrets.

### Tokens for scripts

Scripts and the `helix-plugins` command line use a **script account** and a token to work with the Plugin Manager. Such
a token works on the Plugin Manager only. Give the account a name (2 to 40 characters: lower-case letters, digits and -,
starting with a letter) and the token a name, then copy the token: it is shown only once. Use it with `--account` and
`--token-file`. **Revoke** stops a token at once.

### Audit

The audit trail shows who signed in or was refused, signed out, changed sharing, users, roles or system permissions, and
published, deleted or restored what, with the time, the outcome and the client's address. Narrow it by date (both days
included, in your time zone), exact user name, type and outcome; it shows 100 entries a page. **Download CSV** gets
everything the filters match, up to 100,000 rows. Opening the page and downloading it are recorded too.

- A refused sign-in names the user only if the account exists; otherwise it says *unknown user*. What was typed in the
  name field is never kept, since people sometimes type their password there.
- Sign-ins are recorded once per session; scripts that sign in with every call are recorded at most every 30 minutes
  per user and address.
- Passwords and file contents are never recorded. Session time-outs, reads and runs, and refused individual requests
  are not recorded.
- **Keep entries for** sets how many days entries are kept (1 to 3650, 180 at first); older ones are deleted once a day.
- If entries ever had to be dropped (the database was unavailable for a long time), one entry says how many; the server's
  `helix.audit` log still has them.
- Behind a proxy or load balancer, the address shown is the proxy's, unless Tomcat's `RemoteIpValve` is set up with
  the trusted proxies' addresses (`internalProxies`) so that it takes the client's address from `X-Forwarded-For`.

### Pipeline runs

Shows the transformations and jobs that run on this server itself (from Spoon, or from plugins that use Carte), and the
server's memory, CPU, load and uptime. **Open steps and log** shows each step's rows and the log (only the last lines).
A run can be **Stopped**, **Paused**, **Resumed**, or **Removed** from the list once it has ended. Runs on Tray workers
are on the Tray page instead. The server forgets runs after a while, and when it restarts.

### Connections, Data storage, AI providers, Connector drivers

These pages hold the settings that Datasets and connections use: **VFS connections** (cloud storage, with who may read
it, write to it or receive scheduled output), **API connections**, **File connections for datasets**, **Uploaded files**
(the database that CSV uploads are loaded into), **Transformations for datasets**, and the **Connector drivers** you
upload yourself. The Data access user guide describes them.

On **Connections**, administrators also find:
- **Server folders**: the folders of this server that VFS connections of type **Local folder** may use (an NFS share
  mounted on the server is such a folder). Nothing is offered until whoever runs the server sets the system property
  `vfs.local.roots` to the folders that may be chosen (separated by `:` on Linux and macOS, `;` on Windows) and restarts
  it; the card says so. Inside those, administrators choose folders; the server's own folders are always refused. Each
  choice is written to the audit log.
- **Connector data folders** (administrators only, CWBA-1371): the server folder each DuckDB or SQLite connection's
  files live in, where it comes from, and a field to choose another. The connector looks in this order, and the first
  one set wins: its system property (`-Dhelix.duckdb.root`, `-Dhelix.sqlite.root`), its environment variable
  (`HELIX_DUCKDB_ROOT`, `HELIX_SQLITE_ROOT`), the folder chosen here, then its default
  (`pentaho-solutions/system/connector-duckdb-data` or `connector-sqlite-data`). When the property or the variable is
  set, the card says it wins; the choice is kept and applies once it is removed. A choice needs no restart: new
  connections use it at once, and open ones keep their files. It must be a full path to an existing folder that the
  server can read and write, not a link, not the file system's root or the home folder (a folder inside it is fine), and
  not one of the server's own folders (pentaho-solutions, with the repository; the data folder, with HSQLDB; Tomcat;
  Java), a folder inside one, or a folder holding one. **Files aren't moved**: connections whose files stay in the old
  folder fail until the files are moved or the choice is changed back, so the card asks before it saves. **Use the
  default** clears the choice. Each change is written to the audit log with the old and new folder.
- **VFS connections**: deleting one that a dataset reads from first lists those datasets ("1 dataset reads from it and
  will fail to fetch:") and offers **Delete anyway**; **Cancel** keeps it.
- **VFS connections of type SMB (Windows and Samba shares)** (CWBA-1046): **Share** is the server and the share
  (`\\files.example.com\reports` or `//files.example.com/reports`), **Folder in the share** a folder in it. Sign-in is a
  **User name** (the account alone), an optional **Domain** and a **Password** (NTLM); SMB 2 and 3 only, and messages
  are always signed. **Encryption** *Required* refuses a server that doesn't encrypt the session. Changing the server or
  the port asks for the password again. On a **Samba** server the share needs `follow symlinks = no` and
  `wide links = no`: Samba follows a symbolic link on the server and shows clients the file it leads to, so without them
  a link in the share can lead outside the connection's folder; the form says so. Windows shares need no setting. The
  type is offered only when the server has Bouncy Castle 1.79 or later (Helix has it in `WEB-INF/lib`); otherwise the
  log says why.
- **Former cloud connections file**: after the upgrade to VFS connections, the old file stays so that the previous
  version could be put back. The card lists what it holds (names and types, never a secret) and when it last changed;
  **Remove the former file…** asks first and deletes it permanently.

**New database connection** lists each database once, and every installed connector plugin (CWBA-946). A connector
that reaches its source without a database driver (MongoDB, Elasticsearch, REST, Files ...) opens its own editor, the
one **Connector connections** below uses, and is saved there. For an administrator who may manage plugins, on a server
linked to the license portal, the list ends with the connectors the portal offers that aren't installed yet (shown, not
selectable), and a link to **Administration > Plugins from the portal**. Where a connector plugin and a built-in driver
both serve a database (PostgreSQL, Snowflake), the connector is used; tick **Use the server's built-in driver** for a JNDI data
source or a driver in the server's library folder. Connections made with the built-in driver open with that box
ticked. On a saved connection, **Test connection** uses the saved password, as long as the address is unchanged.
When the test fails it says why in plain words, never with the database's own text: the user name or password, a
database that isn't there, nothing answering at the address, no answer in time, no driver, the database refusing the
connection's TLS (change **TLS** under Advanced settings), the database refusing the connection for another reason
(check TLS and the server's access rules), or a database file outside the connector's folder (SQLite, DuckDB; use a path
such as `sales/sales.db`).

**Move to the REST connector** (under API connections, administrators only) moves datasets that read through an API
connection to the REST connector. The panel first lists what would move and why the rest can't, without calling
anything, and says how many external endpoints a check calls. **Check** asks first, then reads each dataset both ways,
one read at a time, and compares the rows; nothing changes, and the report shows only counts, column names and where
rows differ, never a value. **Move** makes a REST connection for each API connection, shared for reading with the owners
of its datasets only, and switches the datasets that read the same. **Undo the move** switches them back. **Finish**
names the API connections it will remove and asks before it does; undo is no longer possible afterwards.

**AI providers** (formerly Modeling assistant; old links still open it) sets the one AI provider and model that every
assistant uses: the modeling assistant in Datasets, the pipeline assistant in Studio Pipelines and the widget assistant
in Studio Dashboards. Choose Claude, OpenAI, Azure OpenAI, Google Gemini, AWS Bedrock or another OpenAI-compatible
endpoint and fill in its fields; keys and secrets are write-only. **Test** makes one small call and saves nothing. Below
it, **Modeling assistant** turns the Datasets assistant on or off. Only administrators can open the page.

### Mail server

The mail server sends scheduled output and other e-mail.

![Administration: Mail server](images/console/admin-mail.png)

| Field | What it is |
| --- | --- |
| **Mail server (SMTP host)** | Your mail server's host name. Required. |
| **Port** | 1 to 65535. 25 by default; usually 587 with STARTTLS, 465 with SSL. |
| **Protocol** | smtp or smtps. |
| **Use SSL** / **Use STARTTLS** | Encryption, as your mail server needs it. |
| **Sign-in** | **None**, **User name and password**, or **OAuth 2.0**. |
| **From address**, **From name** | Who the mail comes from. The From address is required. |

With **OAuth 2.0**, choose the **Grant type** (**Client credentials**, **Refresh token** or **Authorization code**) and
fill in **Client ID**, **Client secret**, **Token URL**, **Scope**, and the refresh token, or the redirect URI and
authorization code. The user name is the mailbox to send as, if the provider asks for one.

Saved passwords and secrets are never shown again ("Saved"). Type a new one to replace it, or **Remove** it. They are
stored encrypted for this server: after a move to another server, type them again.

**Send test email** sends a message to the From address with the settings on screen, before you save. Then choose
**Save**. Leaving with unsaved changes asks first.

### Maintenance

![Administration: Maintenance](images/console/admin-maintenance.png)

- **Refresh caches** makes the server read again what it keeps in memory, after a change made outside the console.
  **Refresh all**, or one at a time: **System settings** (the files in `pentaho-solutions/system`), **Reporting
  metadata**, **Global variables**, **Analysis schema cache** (reloads every analysis schema and drops its cached
  results), **Reporting data cache** (drops the query results reports keep), **Authorization cache** (forgets remembered
  permission decisions, so changed roles and permissions apply at once).
- **Delete generated files** removes output that reports and schedules produced, older than a number of days, from
  every user's folders. Not the reports themselves. This can't be undone.
- **Automatic clean-up** runs every day at the time you choose and deletes generated files older than the age you set.
  **Turn on** / **Turn off**.
- **Sample users:** see [Users](#users).
- **Old samples** shows only on a server updated from a version that had the Steel Wheels samples and the SampleData
  database. A new server never has them. See [Old samples](#old-samples).
- **1.0 business samples** shows only on a server updated from Helix 1.0 that still has unchanged Meridian Health,
  Flowboard SaaS or Retail samples of a business whose samples package isn't installed. It works as Old samples, after
  a preview: files still as shipped go to the trash, an edited one or one a schedule runs stays, a business whose
  package is installed shows as one line that stays. When it removes a sample database's connection, the database's
  files are renamed to `*.removed`. See also [Samples packages](plugin-manager-guide.md#samples-packages).

#### Old samples

**Old samples…** first shows a preview: what would be removed and what stays, each with its reason. Nothing is removed
until you choose **Remove**. The rules:

- **Files** in `/public/Steel Wheels` are removed only if they are still as shipped by one of the versions that had them.
  Transformations and jobs are removed only if they were never saved after they were imported. A file you changed or
  added, or one that a schedule runs, stays. A folder goes only when nothing is left in it. The CDF, CDE and CDA samples
  in `Steel Wheels/Dashboards` are never touched.
- **Removed files go to the trash**, where an administrator can still restore them. Transformations and jobs are
  deleted for good: in the trash they would still refer to the SampleData connection, which then couldn't go.
- **The SteelWheels and SampleData analysis models, the steel-wheels metadata model and the SampleData connection** are
  removed only if nothing that stays uses them: no file, dataset or other model names them, and no transformation or
  job refers to the connection (also one in a trash). The preview says what uses one that stays. If one can't be removed,
  the rest goes on, and the result says why.
- **The SampleData database** is not deleted: once its connection is gone, its files
  (`tomcat/bin/data/hsqldb/sampledatadb.*`) are renamed to `*.removed`. After the next restart the server no longer
  serves it. To bring it back, rename the files back and restart.
- **The old sample users** (suzy, pat, tiffany, bob, joe) are removed only if they own nothing, have no schedule, and
  still have the password they were shipped with. The server checks the password itself and never shows it. A user whose
  password was changed stays.

Each removal writes a line to the audit log (`org.pentaho.helix.audit.legacy-samples`).

### License: install or renew

**Administration > License** shows the license the server has read. Below it, **Install or renew** installs one
(Administer Security). The server uses it at once: no restart.

1. Paste the license key you received from CrossWalk Data and choose **Continue**. The page shows this server's
   request code: **Copy** it and send it to CrossWalk Data. It names this server's machine.
2. When the activation code comes back, paste it and choose **Install**. The request code stays on the page until then,
   also after you leave it; **Start over** forgets it, to use another key.

To renew, paste the new activation code where the key goes: it is installed at once, without step 1. If something is
refused, the page says why: the wrong kind of code, an activation for another machine, a license that has ended.

On the server, `helix-license.sh` (`helix-license.bat` on Windows) does the same from the command line, on the same
file: `request <key>`, `install <activation code>`, `status`, or `activate` for both steps with questions. Run it as the
user the server runs as. The license is kept in `pentaho-solutions/system/helix-license` unless `HELIX_LICENSE_FILE`
names another file; set it for the script too.
The key it checks licenses with is `license-public-key.der` in the same folder, which the package ships; to use another
key (for tests), start the server with `-Dcrosswalk.license.publicKeyFile=<file>`. An upgrade puts the shipped file back.

Each request, install and refusal writes a line to the audit log (security), with the license id but never a key or
code.

### Installed plugins

Lists the server's plugins with their version, where they come from, and their status (Running, Failed, Turned off,
Restart needed). With **Manage Plugins** you can **Install or upgrade…** from a package (.hpk), **Turn off**, **Turn
on**, **Roll back** and **Remove**. Most changes wait for the next start of the server, and can be cancelled until then.
The Plugin Manager's guide describes it in full.

### For administrators: settings files

| Setting | File | Default |
| --- | --- | --- |
| Failed sign-ins before a lock, and lock lengths | `loginAttemptService` (`SignInGuard`) in `pentaho-solutions/system/applicationContext-spring-security.xml` | Account: 5, then 1 to 15 minutes. Address: 20 within 15 minutes, then 5 to 60 minutes. Counts start again after 1,440 quiet minutes. |
| Roles that may download | `download-roles` in `pentaho-solutions/system/pentaho.xml` | `Administrator,Authenticated` |
| Background runs per person | `scheduler.per-person-background-runs` in `pentaho.xml` | 2 |
| Scheduler cluster | `pentaho-solutions/system/scheduler-plugin/quartz/quartz.properties` | off |
| Tomcat's own error pages (no server name or version) | `ErrorReportValve` with `showReport="false" showServerInfo="false"` in the `Host` of `tomcat/conf/server.xml` | on in new servers. A server upgraded in place keeps its old `server.xml`: add the valve by hand. |

Restart the server after changing these files.

## Troubleshooting and questions

**An area is missing from the menu.** Your roles don't give you its permission (see [Who can do what](#who-can-do-what)).
Ask an administrator.

**I ticked a permission, but the user still can't do it.** Permissions apply the next time the user signs in. An
administrator can also use **Refresh caches > Authorization cache**.

**Upload or New folder is greyed out.** You may not write in this folder, or you lack Create Content or Publish Content.
With Create Content, your home folder always works.

**I can't find a file.** Go to the right folder in Files and use **Filter this folder**; turn on **View > Hidden files**.
The palette finds areas, favourites and recent files, not every file.

**I moved a file, and now others can see it.** It uses its new folder's permissions. Open **Share…** and turn off **Use
the folder's permissions** to give it its own.

**My schedule didn't run.** Check its note on the Schedules list and its **History**. Common reasons: the scheduler is
paused, the run fell in a blockout time, the file was moved or deleted, the owner may no longer write to the output
folder, or the owner already had runs going ("Waiting").

**E-mail from schedules doesn't arrive.** An administrator checks **Administration > Mail server** and uses **Send test
email**.

**The console says "Can't reach the server".** Wait: it carries on by itself when the server is back.
