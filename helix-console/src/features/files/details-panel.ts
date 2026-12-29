/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { create } from 'zustand';
import { createJSONStorage, persist } from 'zustand/middleware';

/** FIL-10: whether Files shows the details panel; this browser's choice. */
export const useDetailsPanel = create<{ open: boolean; toggle: () => void }>()(
  persist((set) => ({ open: false, toggle: () => set((s) => ({ open: !s.open })) }), {
    name: 'helix.console.detailsPanel',
    storage: createJSONStorage(() => localStorage),
  }),
);
