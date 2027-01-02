/* SPDX-FileCopyrightText: 2027 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { beforeEach, describe, expect, it } from 'vitest';
import { LAYOUT_STORAGE_KEY, railIsCollapsed, useLayoutStore } from './layout-store';

/** CWBA-1499: the brand's "menu collapsed at first" is a default; the person's own choice wins and is kept. */
function fresh() {
  useLayoutStore.setState({ railCollapsed: false, railChosen: false, railDefault: false, narrow: false, narrowExpanded: false });
}

describe('the menu at first and after the person chooses (CWBA-1499)', () => {
  beforeEach(() => {
    localStorage.clear();
    fresh();
  });

  it('is open unless the brand says collapsed', () => {
    expect(railIsCollapsed(useLayoutStore.getState())).toBe(false);
    useLayoutStore.getState().setRailDefault(true);
    expect(railIsCollapsed(useLayoutStore.getState())).toBe(true);
  });

  it('a change of the brand default applies to someone who never chose', () => {
    useLayoutStore.getState().setRailDefault(true);
    useLayoutStore.getState().setRailDefault(false);
    expect(railIsCollapsed(useLayoutStore.getState())).toBe(false);
  });

  it('opening a collapsed-by-default menu is the person choosing, and it sticks when the brand changes', () => {
    const s = useLayoutStore.getState();
    s.setRailDefault(true);
    s.toggleRail();
    expect(railIsCollapsed(useLayoutStore.getState())).toBe(false);
    expect(useLayoutStore.getState().railChosen).toBe(true);
    useLayoutStore.getState().setRailDefault(true);
    expect(railIsCollapsed(useLayoutStore.getState())).toBe(false);
  });

  it('collapsing an open-by-default menu is kept too', () => {
    useLayoutStore.getState().toggleRail();
    useLayoutStore.getState().setRailDefault(false);
    expect(railIsCollapsed(useLayoutStore.getState())).toBe(true);
  });

  it('below 1200 px the menu is icons whatever was chosen, and the toggle opens it for the page only', () => {
    useLayoutStore.getState().setNarrow(true);
    expect(railIsCollapsed(useLayoutStore.getState())).toBe(true);
    useLayoutStore.getState().toggleRail();
    expect(railIsCollapsed(useLayoutStore.getState())).toBe(false);
    expect(useLayoutStore.getState().railChosen).toBe(false);
    expect(useLayoutStore.getState().railCollapsed).toBe(false);
  });

  it('keeps only the choice, in the browser', () => {
    useLayoutStore.getState().setRailDefault(true);
    expect(localStorage.getItem(LAYOUT_STORAGE_KEY)).not.toContain('railDefault');
    useLayoutStore.getState().toggleRail();
    const stored = JSON.parse(localStorage.getItem(LAYOUT_STORAGE_KEY)!);
    expect(stored.state).toEqual({ railCollapsed: false, railChosen: true });
    expect(stored.version).toBe(2);
  });

  it('reads what version 1 stored: a collapsed menu stays chosen, an open one follows the brand', async () => {
    const migrate = useLayoutStore.persist.getOptions().migrate!;
    expect(await migrate({ railCollapsed: true }, 1)).toEqual({ railCollapsed: true, railChosen: true });
    expect(await migrate({ railCollapsed: false }, 1)).toEqual({ railCollapsed: false, railChosen: false });
    expect(await migrate({}, 1)).toEqual({ railCollapsed: false, railChosen: false });
    expect(await migrate(null, 0)).toEqual({ railCollapsed: false, railChosen: false });
  });
});
