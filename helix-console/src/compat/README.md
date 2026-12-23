# Plugin compatibility: the classic console's JavaScript API

Plugin pages written for the classic console (GWT, "Mantle") call functions on `window.parent` or `window.top`. The Helix console installs the same names (`mantle-bridge.ts`, `installMantleBridge`) on every window that shows plugin content, and forwards each call to the console.

This page lists every function the classic console exported: what Helix does with it, and which plugins are known to call it. It's for plugin authors and for the plugin compatibility pass (CWBA-52). `mantle-bridge.test.tsx` fails if a function is added to the bridge without a row here.

**How callers were found** (CWBA-15, 2026-11-28): searched every plugin deployed on the 11.1 test server (`pentaho-solutions/system`), plus the checked-out sources of data-access, reporting, interactive-reporting and scheduler. Unminified sources of other plugins weren't searched.

**Status**
- **Supported**: does what the classic console did, in the Helix console's own way.
- **Accepted**: allowed and harmless, but does nothing visible, because Helix handles it itself.
- **Stub**: no known caller. Calling it logs one warning (`[helix] … is not available`) per page, so a plugin that relies on it fails visibly in QA instead of silently.

## Supported and accepted

| Function | Status | In the Helix console | Known callers |
|---|---|---|---|
| `mantle_initialized` | Supported | Always `true`. | common-ui, data-access |
| `mantle_repository_loaded` | Supported | Always `true`: the file chooser is always ready. | Dashboard Designer |
| `openFileDialog(callback, title, okText, fileTypes)` | Supported | Opens the console's file chooser, which shows only the given types, then calls `callback.fileSelected(file, path, name, title)`. | Dashboard Designer, CDE |
| `openFileDialogWithPath(callback, path, title, okText, fileTypes)` | Supported | The same, starting in `path`. | Dashboard Designer |
| `mantle_addHandler(type, handler)` | Supported | Registers a handler and returns a registration with `removeHandler()`. | reporting, data-access ("GenericEvent") |
| `mantle_removeHandler(registration)` | Supported | Removes it. | reporting, data-access |
| `mantle_fireEvent(type, params)` | Supported | Calls every handler of that type; a failing handler is logged and doesn't stop the others. | reporting, data-access |
| `addGlassPaneListener(listener)` | Supported | Calls `glassPaneShown` / `glassPaneHidden` while a modal dialog is open. Returns an id. | reporting, data-access |
| `removeGlassPaneListenerById(id)` | Supported | Removes the listener. | reporting, data-access |
| `mantle_notifyGlasspaneListeners(isShown)` | Supported | A plugin reports its own modal opening or closing. Counted, so nested dialogs work. While a plugin's dialog is open the console dims its own chrome (top bar, menu, tabs, the page header) and makes it inert; the frame stays live (CWBA-829). The count resets when the page leaves the frame or the session ends. | common-ui `Glasspane.js` |
| `mantle_loadOverlay(id)` | Accepted | Recorded. A loaded overlay's menu items that open a page join the command palette (CWBA-41). Menus aren't changed otherwise. | data-access (`startup.dataaccess`) |
| `mantle_removeOverlay(id)` | Accepted | Forgets the overlay. | — |
| `registerContentOverlay(id)` | Supported | The overlay's commands show on that page's toolbar. | plugin content pages with toolbar overlays |
| `mantle_registerSysAdminPanel(panel)` | Supported | The plugin's admin page becomes an Administration tab. Its `passivate` is asked before leaving it (CWBA-41). | test-plugin-perspective, plugin admin pages |
| `mantle_activateWaitingSecurityPanel(ok)` | Supported | The admin panel's answer to `passivate`: `true` lets the console leave. | plugin admin pages |
| `executeCommand(name, params)` | Supported | `RunInBackgroundCommand` opens Run in background. `NewScheduleCommand` / `ScheduleCommand` open the schedule sheet. `RefreshRepositoryCommand` refreshes Files. `ShowBrowserCommand` goes to Files. `ChangePasswordCommand` opens Change password. `SessionExpiredCommand` is accepted (the console signs in again itself, CWBA-364). Any other name warns once. | reporting (RunInBackgroundCommand), common-ui (SessionExpiredCommand) |
| `mantle_openRepositoryFile(path, mode)` | Supported | Opens the file. `SCHEDULE_NEW` / `SCHEDULE_EDIT` schedule it, `BACKGROUND` runs it in the background, and `NEWWINDOW` opens it in a new browser tab. Paths may be `/a/b`, `:a:b` or URL-encoded. | reporting, data-access |
| `mantle_openTab(name, title, url)` | Supported | Opens the URL as a document tab. | CDA, CDE, reporting |
| `mantle_openNamedFrameTab(name, title, frame, url)` | Supported | The same; the frame name isn't used. | — |
| `openURL(name, tooltip, url)` | Supported | Opens the URL as a document tab. | — |
| `urlCommand(url, title)` | Supported | Opens the URL as a document tab. | reporting |
| `closeTab(url?)` | Supported | Closes that tab, or the current one. | reporting, data-access |
| `mantle_setPerspective(id)` | Supported | `home.perspective`, `browser.perspective`, `opened.perspective`, `schedules.perspective` and `admin.perspective` go to that area. A plugin perspective's id opens its area at `/p/{id}`. Anything else warns once. | test-plugin-perspective |
| `mantle_getPerspectives()` | Supported | The built-in ids above, plus the plugin perspectives that are areas. | — |
| `mantle_refreshRepository()` | Supported | Refreshes Files. | data-access |
| `mantle_addFavorite(path, title)` | Supported | Adds a favourite (shared with Home). | — |
| `mantle_removeFavorite(path)` | Supported | Removes it. | — |
| `mantle_isSupportedExtension(ext)` | Supported | Whether the console can open that file type (with or without the dot). | — |
| `enableContentEdit(enable)` | Supported | Shows Edit on the document toolbar (CWBA-361). The toolbar calls back `editContentToggled`. | data-access, reporting |
| `setContentEditSelected(selected)` | Supported | Marks Edit as on. | data-access |
| `enableSave(enable)` | Supported | Turns Save on the document toolbar on or off. The toolbar calls back `handle_puc_save`. | reporting |
| `enableSaveForFrame(id, enable)` | Supported | The same; the id isn't used. | — |
| `mantle_setIsRepoDirty(dirty)` | Supported | `true` refreshes Files. | — |
| `mantle_isBrowseRepoDirty()` | Accepted | Always `false`: Files refreshes itself. | — |
| `showLoadingIndicator()` / `hideLoadingIndicator()` | Supported | The busy bar over the content. | reporting |
| `mantle_showMessage(title, message)` | Supported | A console dialog. | — |
| `mantle_showConfirmDlg(title, message, ok, cancel, callback)` | Supported | A console confirm dialog. It calls `callback.onOk()` or `callback.onCancel()`. | — |
| `authenticate(callback)` | Supported | If the session is alive, calls `callback` (or `callback.loginCallback`). Otherwise the console's sign-in dialog opens (CWBA-364). | reporting |
| `mantle_openChangePasswordDialog()` | Supported | Opens Change password. | — |
| `pho.runAdhocInBackground(path, jobId, recalculateFinished)` | Supported | The report viewer's "run in background" from its progress screen (CWBA-365). | reporting |

## Stubs (no known caller)

Each logs one warning per page and does nothing.

| Function | Classic behaviour | Why it isn't supported |
|---|---|---|
| `PluginOptionHelper_hasPlugin` | Asked whether a plugin's content type had an opener | No caller. Use `mantle_isSupportedExtension`. |
| `closeUserDropDownMenu` | Closed the user menu | The Helix account menu closes itself. |
| `mantle_buildFavoritesAndRecent` | Rebuilt the Home lists | Home is a Helix page. |
| `mantle_doesMenuItemExist` | Checked the GWT menu bar | There's no GWT menu bar. |
| `mantle_doesToolbarButtonExist` | Checked the GWT toolbar | The same. |
| `mantle_enableUsersRolesTreeItem` | The classic admin tree | Administration is a Helix page. |
| `mantle_execute_url_in_new_tab` | Opened a URL in a browser tab | No caller. A plugin can use `window.open`. |
| `mantle_isMenuItemEnabled` | Checked a GWT menu item | There's no GWT menu bar. |
| `mantle_isNavigatorShowing` | The classic file browser | Helix's Files has its own folder tree. |
| `mantle_isToolbarButtonEnabled` | Checked a GWT toolbar button | There's no GWT toolbar. |
| `mantle_selectAdminCatTreeTreeItem` | Selected a classic admin category | Administration is a Helix page. |
| `mantle_setDashboardsFilter` | The classic dashboards filter | No caller. |
| `mantle_setMenuBarEnabled` | Enabled the GWT menu bar | There's no GWT menu bar. Called only by the sample test-plugin-perspective. |
| `mantle_setMenuItemEnabled` | Enabled a GWT menu item | The same. |
| `mantle_setNavigatorShowing` | Showed the classic file browser | The same. |
| `mantle_setToolbarButtonEnabled` | Enabled a GWT toolbar button | There's no GWT toolbar. Called only by the sample test-plugin-perspective. |
| `mantle_showPluginError` | Showed a plugin error dialog | No caller. Use `mantle_showMessage`. |

## Adding a function

1. Implement it in `createMantleBridge` (`mantle-bridge.ts`), taking whatever the console must do from `BridgeDeps`.
2. Remove it from `UNSUPPORTED`, if it is there.
3. Add a row above, with its known callers.
4. Test it in `mantle-bridge.test.tsx`.
