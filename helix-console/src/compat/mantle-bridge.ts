/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { t } from '../i18n';
import { isConsoleCall, pluginModalChanged } from './plugin-modal';
import type { ContentState } from './content-state';
import { answerAdminPanelLeave, loadOverlay, registerAdminPanel, removeOverlay, type SysAdminPanel } from './plugin-state';
/*
 * Compatibility layer for plugin pages written for the GWT console (Mantle).
 *
 * Plugin content shown in the console's frame calls functions on window.parent / window.top that
 * the GWT console defined (MantleApplication, SolutionBrowserPanel, ...). The new console installs
 * the same names and forwards them. Installed plugins actually call: mantle_addHandler/
 * mantle_removeHandler/mantle_fireEvent ("GenericEvent"), mantle_initialized, executeCommand
 * ("RunInBackgroundCommand"), mantle_openRepositoryFile, mantle_openTab, urlCommand, authenticate,
 * show/hideLoadingIndicator (reporting) and enableContentEdit, setContentEditSelected,
 * mantle_refreshRepository (data-access), addGlassPaneListener/removeGlassPaneListenerById
 * (reporting, data-access), mantle_notifyGlasspaneListeners (common-ui Glasspane.js) and
 * mantle_loadOverlay (data-access, at startup). Everything else the GWT console exported gets a
 * stub that warns once, so a plugin relying on it fails visibly in QA instead of silently.
 */

export interface MantleEvent {
  eventSubType?: string;
  stringParam?: string;
  [key: string]: unknown;
}

export type MantleHandler = (event: MantleEvent) => void;

/** What plugins pass to addGlassPaneListener; GWT's GlassPaneNativeListener calls these. */
export interface GlassPaneListener {
  glassPaneShown?: () => void;
  glassPaneHidden?: () => void;
}

export interface HandlerRegistration {
  readonly type: string;
  readonly handler: MantleHandler;
  /** GWT's HandlerRegistration exposes removeHandler(); some pages call it directly. */
  removeHandler(): void;
}

/** What the bridge needs from the console. */
export interface BridgeDeps {
  openFile(path: string, title?: string): void;
  openFolder(path: string): void;
  /** Opens any same-origin URL in the content frame. */
  openUrl(url: string, title: string): void;
  /** Opens the schedule sheet; `once` means "run in background" (one run, now). */
  schedule(path: string, once: boolean): void;
  closeContent(url?: string): void;
  goToArea(area: 'home' | 'files' | 'schedules' | 'admin'): void;
  refreshRepository(): void;
  addFavorite(path: string, title: string): void;
  removeFavorite(path: string): void;
  isSupportedExtension(ext: string): boolean;
  showMessage(title: string, message: string): void;
  confirm(title: string, message: string, ok: string, cancel: string): Promise<boolean>;
  setBusy(busy: boolean): void;
  isSignedIn(): Promise<boolean>;
  signIn(): void;
  changePassword(): void;
  /** The report viewer's feedback screen moving a running report to the background. */
  runAdhocInBackground(solutionPath: string, jobId: string, recalculateFinished: string): void;
  warn(message: string): void;
  /** What the page says it can do, for the content toolbar's Edit and Save. */
  contentState(patch: Partial<ContentState>): void;
  /** The file chooser (openFileDialog); null when cancelled. */
  chooseFile(request: { path?: string; title?: string; okText?: string; types: string[] }): Promise<{ id: string; path: string; name: string; title: string } | null>;
  /** A plugin perspective's area: false when there is none with that id. */
  openPerspective(id: string): boolean;
  /** The ids of the plugin perspectives that are areas of the console. */
  pluginPerspectives(): string[];
  /** A content page registered an overlay for its toolbar. */
  addContentOverlay(id: string): void;
}

const PERSPECTIVES: Record<string, 'home' | 'files' | 'schedules' | 'admin'> = {
  'home.perspective': 'home',
  'browser.perspective': 'files',
  'opened.perspective': 'files',
  'schedules.perspective': 'schedules',
  'admin.perspective': 'admin',
};

/** Names the GWT console exported that the new console does not implement (yet). */
const UNSUPPORTED = [
  'PluginOptionHelper_hasPlugin',
  'closeUserDropDownMenu',
  'mantle_buildFavoritesAndRecent',
  'mantle_doesMenuItemExist',
  'mantle_doesToolbarButtonExist',
  'mantle_enableUsersRolesTreeItem',
  'mantle_execute_url_in_new_tab',
  'mantle_isMenuItemEnabled',
  'mantle_isNavigatorShowing',
  'mantle_isToolbarButtonEnabled',
  'mantle_selectAdminCatTreeTreeItem',
  'mantle_setDashboardsFilter',
  'mantle_setMenuBarEnabled',
  'mantle_setMenuItemEnabled',
  'mantle_setNavigatorShowing',
  'mantle_setToolbarButtonEnabled',
  'mantle_showPluginError',
] as const;

/** Repository path from the forms plugins pass: "/a/b.prpt", ":a:b.prpt" or URL-encoded. */
export function normalizeRepoPath(raw: string): string {
  let path = raw;
  try {
    path = decodeURIComponent(raw);
  } catch {
    // Already decoded.
  }
  if (!path.includes('/') && path.includes(':')) path = path.replace(/:/g, '/');
  return path.startsWith('/') ? path : `/${path}`;
}

/** Builds the window functions. Kept separate from installation so it can be tested directly. */
export function createMantleBridge(deps: BridgeDeps) {
  const handlers = new Set<HandlerRegistration>();
  const warned = new Set<string>();
  const warnOnce = (name: string) => {
    if (warned.has(name)) return;
    warned.add(name);
    deps.warn(`[helix] ${name} is not supported by the Helix console yet; the calling plugin may not work fully.`);
  };

  // Same contract as GWT's GlassPane: dialogs nest, so listeners hear "shown" when the first one
  // opens and "hidden" when the last one closes. A listener that throws is dropped, as GWT did.
  const glassPane = { listeners: new Map<string, GlassPaneListener>(), dialogs: 0, shown: false, nextId: 1 };
  const notifyGlassPane = (method: 'glassPaneShown' | 'glassPaneHidden') => {
    for (const [id, listener] of [...glassPane.listeners]) {
      const callback = listener[method];
      if (typeof callback !== 'function') continue;
      try {
        callback.call(listener);
      } catch (e) {
        glassPane.listeners.delete(id);
        deps.warn(`[helix] a glass pane listener failed and was removed: ${String(e)}`);
      }
    }
  };

  /** What openFileDialog's callback hears: fileSelected(repositoryFile, filePath, fileName, title), as GWT called it. */
  const openFile = (callback: unknown, path: string | undefined, title?: string, okText?: string, fileTypes?: string) => {
    const types = String(fileTypes ?? '')
      .split(',')
      .map((x) => x.trim())
      .filter(Boolean);
    void deps.chooseFile({ path, title, okText, types }).then((file) => {
      const listener = callback as { fileSelected?: (file: unknown, path: string, name: string, title: string) => void } | null;
      if (!file || typeof listener?.fileSelected !== 'function') return;
      try {
        listener.fileSelected({ id: file.id, path: file.path, name: file.name, title: file.title, folder: false }, file.path, file.name, file.title);
      } catch (e) {
        deps.warn(`[helix] the plugin's file chooser callback failed: ${String(e)}`);
      }
    });
  };

  const api = {
    mantle_initialized: true,
    /** Plugins check this before opening the file chooser (Dashboard Designer); the Helix console's is always ready. */
    mantle_repository_loaded: true,

    /** TAB-04: the console's file chooser for plugin pages. */
    openFileDialog(callback: unknown, title?: string, okText?: string, fileTypes?: string) {
      openFile(callback, undefined, title, okText, fileTypes);
    },
    openFileDialogWithPath(callback: unknown, path?: string, title?: string, okText?: string, fileTypes?: string) {
      openFile(callback, path ? normalizeRepoPath(path) : undefined, title, okText, fileTypes);
    },

    mantle_addHandler(type: string, handler: MantleHandler): HandlerRegistration {
      const registration: HandlerRegistration = {
        type,
        handler,
        removeHandler: () => void handlers.delete(registration),
      };
      handlers.add(registration);
      return registration;
    },
    mantle_removeHandler(registration: HandlerRegistration | null | undefined) {
      if (registration) handlers.delete(registration);
    },
    mantle_fireEvent(type: string, parameterMap: MantleEvent = {}) {
      for (const r of [...handlers]) {
        if (r.type !== type) continue;
        try {
          r.handler(parameterMap);
        } catch (e) {
          deps.warn(`[helix] a ${type} handler failed: ${String(e)}`);
        }
      }
    },

    addGlassPaneListener(listener: GlassPaneListener): string {
      for (const [id, existing] of glassPane.listeners) if (existing === listener) return id;
      const id = `helix-glasspane-${glassPane.nextId++}`;
      glassPane.listeners.set(id, listener);
      return id;
    },
    removeGlassPaneListenerById(id: string) {
      glassPane.listeners.delete(id);
    },
    /** Plugins (common-ui Glasspane.js) and the console's own dialogs report a modal opening or closing. */
    mantle_notifyGlasspaneListeners(isShown: boolean) {
      // CWBA-829: a plugin's dialog also dims and blocks the console's chrome while it is open.
      if (!isConsoleCall()) pluginModalChanged(Boolean(isShown));
      if (isShown) {
        glassPane.dialogs++;
        if (glassPane.shown) return;
        glassPane.shown = true;
        notifyGlassPane('glassPaneShown');
      } else {
        glassPane.dialogs = Math.max(0, glassPane.dialogs - 1);
        if (!glassPane.shown || glassPane.dialogs > 0) return;
        glassPane.shown = false;
        notifyGlassPane('glassPaneHidden');
      }
    },

    // XUL overlays added items to the GWT menu bar; data-access loads 'startup.dataaccess' on every
    // start. The Helix console builds its menus itself (Data sources area, New menu from the
    // plugin-manager overlays), so these are accepted and do nothing, without a warning.
    // CWBA-41: a loaded overlay's menu items that open a page join the command palette.
    mantle_loadOverlay(id: string) {
      if (typeof id === 'string' && id) loadOverlay(id);
    },
    mantle_removeOverlay(id: string) {
      if (typeof id === 'string') removeOverlay(id);
    },
    /** A content page's overlay: its commands show on that page's toolbar. */
    registerContentOverlay(id: string) {
      if (typeof id === 'string' && id) deps.addContentOverlay(id);
    },
    /** A plugin admin page: shown (activate) and asked before it is left (passivate). */
    mantle_registerSysAdminPanel(panel: SysAdminPanel) {
      registerAdminPanel(panel);
    },
    /** The registered admin panel's answer to passivate: true lets the console leave it. */
    mantle_activateWaitingSecurityPanel(ok: boolean) {
      answerAdminPanelLeave(ok);
    },

    executeCommand(commandName: string, parameterMap: Record<string, unknown> = {}) {
      const path = typeof parameterMap.solutionPath === 'string' ? normalizeRepoPath(parameterMap.solutionPath) : null;
      switch (commandName) {
        case 'RunInBackgroundCommand':
          if (path) deps.schedule(path, true);
          return;
        case 'NewScheduleCommand':
        case 'ScheduleCommand':
          if (path) deps.schedule(path, false);
          return;
        case 'RefreshRepositoryCommand':
          deps.refreshRepository();
          return;
        case 'ShowBrowserCommand':
          deps.goToArea('files');
          return;
        case 'ChangePasswordCommand':
          deps.changePassword();
          return;
        case 'SessionExpiredCommand':
          // common-ui's SessionExpiryCheckStartingPoint asks the console to watch for the session ending.
          // The Helix console does that itself: the first call that finds it gone signs in again (CWBA-364).
          return;
        default:
          warnOnce(`executeCommand("${commandName}")`);
      }
    },

    mantle_openRepositoryFile(pathToFile: string, mode = 'RUN') {
      const path = normalizeRepoPath(pathToFile);
      switch (String(mode).toUpperCase()) {
        case 'SCHEDULE_NEW':
        case 'SCHEDULE_EDIT':
          deps.schedule(path, false);
          return;
        case 'BACKGROUND':
          deps.schedule(path, true);
          return;
        case 'NEWWINDOW':
          window.open(`${window.location.pathname.replace(/\/[^/]*$/, '')}/view?path=${encodeURIComponent(path)}`, '_blank', 'noopener');
          return;
        default:
          deps.openFile(path);
      }
    },
    mantle_openTab(_name: string, title: string, url: string) {
      deps.openUrl(url, title || _name);
    },
    mantle_openNamedFrameTab(name: string, title: string, _frameName: string, url: string) {
      deps.openUrl(url, title || name);
    },
    openURL(name: string, _tooltip: string, url: string) {
      deps.openUrl(url, name);
    },
    urlCommand(url: string, title: string) {
      deps.openUrl(url, title);
    },
    closeTab(url?: string) {
      deps.closeContent(url);
    },
    mantle_setPerspective(perspectiveId: string) {
      const area = PERSPECTIVES[perspectiveId];
      if (area) deps.goToArea(area);
      else if (!deps.openPerspective(perspectiveId)) warnOnce(`mantle_setPerspective("${perspectiveId}")`);
    },
    mantle_getPerspectives() {
      return [...Object.keys(PERSPECTIVES), ...deps.pluginPerspectives()];
    },

    mantle_refreshRepository() {
      deps.refreshRepository();
    },
    mantle_addFavorite(pathToFile: string, title: string) {
      const path = normalizeRepoPath(pathToFile);
      deps.addFavorite(path, title || path.slice(path.lastIndexOf('/') + 1));
    },
    mantle_removeFavorite(pathToFile: string) {
      deps.removeFavorite(normalizeRepoPath(pathToFile));
    },
    mantle_isSupportedExtension(extension: string) {
      return deps.isSupportedExtension(String(extension).replace(/^\./, '').toLowerCase());
    },

    // Edit and Save on the content toolbar (CWBA-361), as the GWT toolbar's buttons: the page
    // turns them on, and the toolbar calls back editContentToggled / handle_puc_save.
    enableContentEdit(enable: boolean) {
      deps.contentState(enable ? { contentEdit: true } : { contentEdit: false, editSelected: false });
    },
    setContentEditSelected(selected: boolean) {
      deps.contentState({ editSelected: !!selected });
    },
    enableSave(enable: boolean) {
      deps.contentState({ save: !!enable });
    },
    enableSaveForFrame(_id: string, enable: boolean) {
      deps.contentState({ save: !!enable });
    },
    mantle_setIsRepoDirty(dirty: boolean) {
      if (dirty) deps.refreshRepository();
    },
    mantle_isBrowseRepoDirty() {
      return false;
    },

    showLoadingIndicator() {
      deps.setBusy(true);
    },
    hideLoadingIndicator() {
      deps.setBusy(false);
    },
    mantle_showMessage(title: string, message: string) {
      deps.showMessage(title, message);
    },
    mantle_showConfirmDlg(title: string, message: string, okTxt: string, cancelTxt: string, callback?: { onOk?: () => void; onCancel?: () => void }) {
      void deps.confirm(title, message, okTxt || t('common.ok'), cancelTxt || t('common.cancel')).then((ok) => (ok ? callback?.onOk?.() : callback?.onCancel?.()));
    },

    authenticate(callback?: { loginCallback?: () => void } | (() => void)) {
      void deps.isSignedIn().then((signedIn) => {
        if (!signedIn) {
          deps.signIn();
          return;
        }
        if (typeof callback === 'function') callback();
        else callback?.loginCallback?.();
      });
    },
    mantle_openChangePasswordDialog() {
      deps.changePassword();
    },

    /** Namespace the scheduler plugin's GWT code put on window: pho.runAdhocInBackground(…). */
    pho: {
      runAdhocInBackground(solutionPath: string, jobId: string, recalculateFinished: string) {
        deps.runAdhocInBackground(normalizeRepoPath(solutionPath), jobId, String(recalculateFinished ?? 'false'));
      },
    },

  };

  const stubs = Object.fromEntries(UNSUPPORTED.map((name) => [name, () => warnOnce(name)]));
  return { ...stubs, ...api };
}

export type MantleBridge = ReturnType<typeof createMantleBridge>;

/** Installs the bridge on `target` (the console window); returns a function that removes it. */
export function installMantleBridge(target: Window, deps: BridgeDeps): () => void {
  const bridge = createMantleBridge(deps);
  const record = target as unknown as Record<string, unknown>;
  const previous = new Map(Object.keys(bridge).map((k) => [k, record[k]]));
  Object.assign(record, bridge);
  return () => {
    for (const [key, value] of previous) {
      if (value === undefined) delete record[key];
      else record[key] = value;
    }
  };
}
