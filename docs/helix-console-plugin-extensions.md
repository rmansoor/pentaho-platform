# What a plugin adds to the Helix console

The Helix console names no plugin. Everything a plugin adds comes from overlays in its `plugin.xml`, which the
console reads from `GET /pentaho/api/plugin-manager/overlays`. Removing the plugin removes its entries, with no
console change. Every address is relative to `/pentaho/` and must stay on the server; an entry with any other
address is left out.

| What | Overlay id | Declared with | Since |
|---|---|---|---|
| New menu | `startup.*` | `<menubar id="newmenu"><menuitem label command="mantleXulHandler.openUrl(…,'url')"/>` | CWBA-41 |
| Home "Create new" | `launch` | `<button label command="Home.openFile(…,'url')"/>` | CWBA-41 |
| Administration panel | `admin.perspective.overlay.*` | `<treechildren id="adminCatTreeChildren"><treeitem command="mantleXulHandler.loadAdminContent('id','url')">` | CWBA-41 |
| Tools › Refresh cache | `startup.*` | `<menubar id="refreshmenu"><menuitem …/>` | CWBA-362 |
| Command palette | `startup.*` | other `<menubar>` items and `<toolbarbutton>`s that open a URL | CWBA-41 |
| A console screen, model editor | `helix.console.<plugin id>` | see below | CWBA-590 |

## `helix.console.<plugin id>`

The rest of the id names the declaring plugin. That id is what the console asks about the plugin's state.

```xml
<overlays>
  <overlay id="helix.console.helix-sso">
    <admin-tab view="sso"/>
  </overlay>
</overlays>
```

- `<admin-tab view="…">` turns on an Administration tab whose screen the console has. Today the only view is
  `sso`, the single sign-on settings. The tab also needs the plugin's settings API to answer. Unknown views are
  ignored.

```xml
<overlays>
  <overlay id="helix.console.studio-models">
    <model-editor home="content/studio-models/resources/web/index.html#/"
                  analysis="content/studio-models/resources/web/index.html#/analysis/{id}"
                  metadata="content/studio-models/resources/web/index.html#/metadata/{id}"
                  access="plugin/studio-models/api/analysis/access"
                  analysis-models="plugin/studio-models/api/analysis/catalogs?access=true"
                  metadata-models="plugin/studio-models/api/metadata/domains?access=true"/>
  </overlay>
</overlays>
```

- `<model-editor>` is where Data sources' "New model" and "Edit model" open. `home` and `access` are required.
  - `access` answers `{"canDesign": true|false}`. Without `true`, the console shows no model actions.
  - `analysis-models` answers `{"catalogs": [{"name", "canSave"?}]}`, and `metadata-models` answers
    `{"domains": [{"id", "canSave"?}]}`. "Edit model" shows only on the models listed there with `canSave` not
    `false`.
  - In `analysis` and `metadata`, `{id}` is replaced by the model's name or domain id, URL-encoded.
  - When several plugins declare one, the first is used.

## Locked plugins

Each entry carries its plugin's id. `entryState(plugin)` in `helix-console/src/api/plugin-extensions.ts` says how
the entry shows. Today every entry is `open`. The license answer (CWBA-576, CWBA-577) plugs in there: a locked
plugin's entries are then expected to show a lock and open the license prompt.
