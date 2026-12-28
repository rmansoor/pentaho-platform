/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { create } from 'zustand';

/**
 * What the open plugin page told the console through the GWT bridge, for the content toolbar
 * (CWBA-361): enableContentEdit, setContentEditSelected and enableSave/enableSaveForFrame. Only one
 * document's frame is mounted at a time, so this is that frame's state; ContentFrame resets it when
 * a page loads or goes away, as GWT reset its toolbar on a tab switch.
 */
export interface ContentState {
  /** The page edits in place: Edit calls its editContentToggled(selected). */
  contentEdit: boolean;
  /** Whether that in-place edit mode is on. */
  editSelected: boolean;
  /** The page can save: Save and Save as call its handle_puc_save. */
  save: boolean;
  /** Overlays the page registered (registerContentOverlay): their commands show on its toolbar. */
  overlays: string[];
}

export const NO_CONTENT_STATE: ContentState = { contentEdit: false, editSelected: false, save: false, overlays: [] };

export const useContentState = create<ContentState>()(() => ({ ...NO_CONTENT_STATE }));

export function resetContentState() {
  useContentState.setState({ ...NO_CONTENT_STATE });
}
