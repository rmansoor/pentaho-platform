# The Helix console replaces the classic user console

**Release notes and "where things moved"** (CWBA-1, cutover CWBA-57, removal CWBA-58)

The Pentaho User Console, the GWT application at `/pentaho/Home`, is gone. Signing in now opens the
**Helix console** at `/pentaho/console/`. It shows the same repository, reports, dashboards, schedules
and settings, with a new layout.

There is no switch back. To return to the classic console, redeploy the previous release.

## For everyone: where things moved

| Classic console | Helix console |
|---|---|
| Home perspective | **Home** (left menu) |
| Browse Files | **Files** (left menu); the folder tree, search, **View** menu for hidden files and columns |
| File › New | **New** (top right) |
| File › Open, Recent, Favorites | **Files**, **Home**'s recent and favourite lists, or **Search Helix** (Ctrl/⌘ K) |
| Opened perspective: tabs of open documents | **Tabs above the content**; right-click a tab for Close others, Close all, Reload |
| Edit button on open content | **Edit** on the document's toolbar: CDE dashboards, CDA and Studio content open in their editor |
| File › Save, Save As | **Save**, **Save as…** on the document's toolbar, shown when the content can be saved this way. CDE and Studio save from their own toolbar, as before |
| File › Print | **Print** on the document's toolbar |
| Schedules perspective | **Schedules** (left menu) |
| Administration perspective | **Administration** (left menu): users, roles, permissions, settings, PDI status, mail server, single sign-on, and panels plugins add (such as Tray) |
| Tools › Refresh › (system settings, reporting metadata, global variables, Mondrian schema cache, reporting data cache, CDA cache) | **Administration › Settings › Refresh caches**, or type "refresh" in the command palette (Ctrl/⌘ K). For administrators only |
| Tools › Change password, language | The **account menu** at the foot of the left menu |
| Help › Documentation, About | The **account menu**: **Documentation** and **About Helix** |
| Report viewer | The console's report viewer: parameters, paging, formats, downloads, progress with **Cancel** for long reports. **Classic viewer** switches to the reporting plugin's own viewer |
| Session expired: sign-in dialog | **"Your session has ended"** over the page: sign in again and carry on; open tabs and unsaved changes are kept |

Old bookmarks still work. `/pentaho/Home`, links with `?startup-url=` or a perspective, and
`/pentaho/mantle/Mantle.jsp` now open the matching page of the Helix console.

## Not in the Helix console yet

These classic features are still to come. Each has a story labelled `cutover-gap` in Jira.

- **Run in background** for a report (CWBA-31). Use a one-time schedule meanwhile.
- **Plugin perspectives**: areas that plugins added to the classic console's perspective bar (CWBA-41).
  Panels that plugins add to Administration already show.

## For administrators: what the upgrade changes

- **Removed from the web application:**
  - `/pentaho/mantle/`, the GWT console and its own themes (`mantle/themes`) and pages (`mantle/home`, `mantle/browser`);
  - the default plugin's Home and Browse perspectives, which pointed at those pages.
- **Unchanged:**
  - plugin themes (Crystal, Ruby, Sapphire and the others come from `common-ui`);
  - the GWT-RPC endpoints plugins use (`/gwtrpc`, `/ws/gwt`, for example the Data Source Wizard);
  - every REST API, including `/api/mantle/*`;
  - the sign-in page (`/Login`), single sign-on and access tokens.
- **Plugins written for the classic console:**
  - The Helix console answers the classic console's JavaScript functions (`mantle_openTab`,
    `mantle_openRepositoryFile`, `executeCommand`, `enableSave`, `handle_puc_save` and the others
    plugins call). A function it does not support yet logs `[helix] … is not supported by the Helix
    console yet` in the browser console, so a plugin relying on it shows up in testing.
  - A customisation that changed the classic console's own files or themes under `mantle/` no
    longer applies.
- **Rollback:** redeploy the previous release. Repository content, schedules and settings are the same in
  both, so nothing needs migrating either way.

## For developers

- **Build:**
  - `helix-console` is part of the default build; `-Pnew-console` is gone.
  - The `user-console` module and the `assemblies/pentaho-user-console` package are deleted, and with them the
    browser-side GWT SDK, gwtx, GWT-FX, gwt-incubator, commons-gwt-widgets and the XUL GWT bindings.
  - The server keeps `gwt-servlet-jakarta` (for the RPC endpoints above) and `commons-xul-core` (the plugin
    overlay model).
- **The war:** the console's files come from the `helix-console` war (`console/**`, without source maps).
  The R5 guard on the old console's message bundles (`helix-check-console-messages`) is gone with them.
- **Server-side redirects** (`ClassicConsoleRedirectServlet`) answer the classic entry points; they stay
  so old bookmarks keep working.
