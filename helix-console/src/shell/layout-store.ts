/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { create } from 'zustand';
import { createJSONStorage, persist } from 'zustand/middleware';

/**
 * Shell layout state. Only `railCollapsed` is persisted (per browser), so a user who collapses
 * the rail to get the full width keeps it that way across reloads. The mobile drawer always
 * starts closed.
 */
export interface LayoutState {
  railCollapsed: boolean;
  /**
   * Below 1200 px the rail starts as icons, whatever was chosen on a wide window (CWBA-785, H7); the toggle opens it
   * for this page only. Neither is kept.
   */
  narrow: boolean;
  narrowExpanded: boolean;
  setNarrow: (narrow: boolean) => void;
  drawerOpen: boolean;
  paletteOpen: boolean;
  /** A New menu action started anywhere (the top bar, Home's Create cards); the top bar shows its dialog. */
  newAction: NewAction | null;
  setNewAction: (action: NewAction | null) => void;
  /** A shell dialog the palette, a shortcut or the account menu opened (one copy, though the rail renders twice). */
  shellDialog: ShellDialog | null;
  setShellDialog: (dialog: ShellDialog | null) => void;
  toggleRail: () => void;
  setRailCollapsed: (collapsed: boolean) => void;
  setDrawerOpen: (open: boolean) => void;
  setPaletteOpen: (open: boolean) => void;
}

export type NewAction = 'folder' | 'upload' | 'connection';
export type ShellDialog = 'about' | 'language' | 'shortcuts' | 'appearance';

export const LAYOUT_STORAGE_KEY = 'helix.console.layout';

export const useLayoutStore = create<LayoutState>()(
  persist(
    (set) => ({
      railCollapsed: false,
      narrow: false,
      narrowExpanded: false,
      setNarrow: (narrow) => set({ narrow, narrowExpanded: false }),
      drawerOpen: false,
      paletteOpen: false,
      newAction: null,
      setNewAction: (newAction) => set({ newAction }),
      shellDialog: null,
      setShellDialog: (shellDialog) => set({ shellDialog }),
      toggleRail: () => set((s) => (s.narrow ? { narrowExpanded: !s.narrowExpanded } : { railCollapsed: !s.railCollapsed })),
      setRailCollapsed: (railCollapsed) => set({ railCollapsed }),
      setDrawerOpen: (drawerOpen) => set({ drawerOpen }),
      setPaletteOpen: (paletteOpen) => set({ paletteOpen }),
    }),
    {
      name: LAYOUT_STORAGE_KEY,
      version: 1,
      storage: createJSONStorage(() => localStorage),
      partialize: (s) => ({ railCollapsed: s.railCollapsed }),
    },
  ),
);

/** Whether the rail shows as icons only: as chosen on a wide window, and by default below 1200 px. */
export const railIsCollapsed = (s: LayoutState): boolean => (s.narrow ? !s.narrowExpanded : s.railCollapsed);

/** The width below which the rail starts collapsed (CWBA-785, H7). */
export const NARROW_QUERY = '(max-width: 1199.98px)';
