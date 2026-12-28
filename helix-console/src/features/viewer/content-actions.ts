/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

/*
 * What the content toolbar (CWBA-361) does to the plugin page in its frame, as the GWT console's
 * commands did: PrintCommand (frame.print()), the Edit button (editContentToggled(selected)) and
 * SaveCommand (handle_puc_save(path, filename, overwrite, errorCallback, canceledCallback)).
 */

/** The functions a plugin page may define for the console to call. */
interface PluginWindow extends Window {
  editContentToggled?: (selected: boolean) => void;
  /** An editor page may say whether leaving it would lose changes (CWBA-372). */
  hasUnsavedChanges?: () => boolean;
  isDirty?: () => boolean;
  handle_puc_save?: (path: string, filename: string, overwrite: boolean, onError: (e?: unknown) => void, onCancel: () => void) => unknown;
  gCtrlr?: { repositoryBrowserController?: { getPossibleFileExtensions?: () => ArrayLike<string> } };
}

/** The window of the first frame inside `container`; null when there is none or it isn't same-origin. */
export function frameWindow(container: HTMLElement | null): PluginWindow | null {
  const frame = container?.querySelector('iframe');
  try {
    const win = frame?.contentWindow as PluginWindow | null | undefined;
    // Reading a property throws for a cross-origin frame.
    return win && win.document ? win : null;
  } catch {
    return null;
  }
}

export function printFrame(win: PluginWindow) {
  win.focus();
  win.print();
}

/**
 * Whether the editor in the frame has changes it would lose: what its hasUnsavedChanges() or isDirty()
 * says; null when it says nothing (or can't be asked), so the console asks to be safe.
 */
export function unsavedChanges(win: PluginWindow | null): boolean | null {
  try {
    const ask = win?.hasUnsavedChanges ?? win?.isDirty;
    return typeof ask === 'function' ? !!ask.call(win) : null;
  } catch {
    return null;
  }
}

/** Tells a page that edits in place to switch mode; false when it can't. */
export function toggleInPlaceEdit(win: PluginWindow | null, selected: boolean): boolean {
  if (typeof win?.editContentToggled !== 'function') return false;
  win.editContentToggled(selected);
  return true;
}

/** The extensions a page saves as ("xanalyzer"); none when it doesn't say. */
export function possibleExtensions(win: PluginWindow | null): string[] {
  try {
    const list = win?.gCtrlr?.repositoryBrowserController?.getPossibleFileExtensions?.();
    return list ? Array.from(list, (e) => String(e).replace(/^\.+/, '')) : [];
  } catch {
    return [];
  }
}

export type SaveOutcome = { saved: true; path: string } | { saved: false };

/** Control characters GWT refused in a file name. */
export const INVALID_NAME = /[\x00-\x1F\x7F]/;

/**
 * Saves the page's content as `name` (no extension) in `folder` through its handle_puc_save, which
 * answers in one of three ways, all handled: calls onError or onCancel; returns a Promise (resolved
 * with the path, rejected with null to cancel or an Error); or returns the path at once (legacy).
 * Resolves with the saved path, decoded as GWT did (the page double-encodes / and \).
 */
export function saveContent(win: PluginWindow, folder: string, name: string, overwrite: boolean): Promise<SaveOutcome> {
  return new Promise((resolve, reject) => {
    if (typeof win.handle_puc_save !== 'function') {
      reject(new Error('This page has no save function (handle_puc_save).'));
      return;
    }
    let settled = false;
    const fail = (e?: unknown) => {
      if (settled) return;
      settled = true;
      reject(e instanceof Error ? e : new Error(e == null ? 'The page could not save.' : String(e)));
    };
    const cancel = () => {
      if (settled) return;
      settled = true;
      resolve({ saved: false });
    };
    const done = (result: unknown) => {
      if (settled) return;
      settled = true;
      resolve({ saved: true, path: savedPath(result, folder, name) });
    };
    try {
      const result = win.handle_puc_save(folder, name, overwrite, fail, cancel);
      if (settled) return;
      if (result && typeof (result as PromiseLike<unknown>).then === 'function') {
        (result as PromiseLike<unknown>).then(done, (e) => (e == null ? cancel() : fail(e)));
      } else done(result);
    } catch (e) {
      fail(e);
    }
  });
}

function savedPath(result: unknown, folder: string, name: string): string {
  if (typeof result === 'string' && result.trim()) {
    try {
      return decodeURIComponent(result.replace(/%255C/g, '%5C').replace(/%252F/g, '%2F'));
    } catch {
      return result;
    }
  }
  return `${folder === '/' ? '' : folder}/${name}`;
}
