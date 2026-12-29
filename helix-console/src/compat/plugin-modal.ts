/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { create } from 'zustand';

/**
 * How many modal dialogs the plugin page in the content frame has open (CWBA-829). Plugins report
 * them through mantle_notifyGlasspaneListeners(true/false): common-ui's Glasspane.js and the Studio
 * tools' dialogs (studio-common) do. While it is above zero the console dims its own chrome and makes
 * it inert, so the user can't reach the top bar, search, New, the menu or the tabs behind the dialog;
 * the frame itself stays live, so the dialog, and Escape in it, still work.
 */
export const usePluginModal = create<{ open: number }>()(() => ({ open: 0 }));

export const useConsoleBlocked = () => usePluginModal((s) => s.open > 0);

export function pluginModalChanged(open: boolean) {
  usePluginModal.setState((s) => ({ open: open ? s.open + 1 : Math.max(0, s.open - 1) }));
}

/**
 * The page that opened the dialogs went away (navigation, a new page in the frame, closing the tab),
 * or the session ended: forget its dialogs, so the console never stays blocked.
 */
export function resetPluginModal() {
  if (usePluginModal.getState().open !== 0) usePluginModal.setState({ open: 0 });
}

// The console's own dialogs (BridgeHost) report through the same function so plugins listening for
// the glass pane hear of them; those must not count as plugin dialogs. They are reported inside
// asConsole(), synchronously.
let consoleCall = false;

export function asConsole(report: () => void) {
  consoleCall = true;
  try {
    report();
  } finally {
    consoleCall = false;
  }
}

export const isConsoleCall = () => consoleCall;
