/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { create } from 'zustand';

/*
 * What plugin pages tell the console about themselves (CWBA-41): overlays they load
 * (mantle_loadOverlay: their menu items join the palette) and admin panels they register
 * (mantle_registerSysAdminPanel: told when they are shown and asked before they are left).
 */

export const useLoadedOverlays = create<{ loaded: string[] }>(() => ({ loaded: [] }));

export function loadOverlay(id: string) {
  useLoadedOverlays.setState((s) => (s.loaded.includes(id) ? s : { loaded: [...s.loaded, id] }));
}

export function removeOverlay(id: string) {
  useLoadedOverlays.setState((s) => ({ loaded: s.loaded.filter((o) => o !== id) }));
}

/** What a plugin's admin page passes to mantle_registerSysAdminPanel. */
export interface SysAdminPanel {
  id: string;
  /** The panel is shown. */
  activate?: () => void;
  /** The panel is about to be left: it calls `done(true)` to allow that, `done(false)` to stay (unsaved changes). */
  passivate?: (done: (ok: boolean) => void) => void;
}

const panels = new Map<string, SysAdminPanel>();
const listeners = new Set<(id: string) => void>();
let waiting: ((ok: boolean) => void) | null = null;

export function registerAdminPanel(panel: SysAdminPanel) {
  if (!panel || typeof panel.id !== 'string') return;
  panels.set(panel.id, panel);
  for (const l of [...listeners]) l(panel.id);
}

/** Calls `listener` with the id of every panel that registers from now on. */
export function onAdminPanelRegistered(listener: (id: string) => void): () => void {
  listeners.add(listener);
  return () => void listeners.delete(listener);
}

/** Tells a registered panel it is shown. */
export function activateAdminPanel(id: string) {
  try {
    panels.get(id)?.activate?.();
  } catch {
    // A panel that fails here must not break Administration.
  }
}

/** Asks a registered panel whether it may be left; true at once when it has nothing to say. */
export function askToLeaveAdminPanel(id: string): Promise<boolean> {
  const panel = panels.get(id);
  if (typeof panel?.passivate !== 'function') return Promise.resolve(true);
  return new Promise((resolve) => {
    waiting = resolve;
    try {
      panel.passivate!((ok) => answerAdminPanelLeave(ok));
    } catch {
      answerAdminPanelLeave(true);
    }
  });
}

/** mantle_activateWaitingSecurityPanel: the panel's answer to passivate. */
export function answerAdminPanelLeave(ok: boolean) {
  const resolve = waiting;
  waiting = null;
  resolve?.(ok !== false);
}

/** For tests. */
export function resetPluginState() {
  useLoadedOverlays.setState({ loaded: [] });
  panels.clear();
  listeners.clear();
  waiting = null;
}
