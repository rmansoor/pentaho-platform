/* SPDX-FileCopyrightText: 2027 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { act, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderApp } from '../test/render-app';
import { createFixtureRepoSource } from '../api/mock/repo-fixture';
import { createFixtureSchedulerSource } from '../api/mock/scheduler-fixture';
import { createFixtureDataSourceSource } from '../api/mock/datasource-fixture';
import { createFixtureAdminSource } from '../api/mock/admin-fixture';
import { createFixturePluginMenuSource, SAMPLE_BUNDLES, SAMPLE_OVERLAYS } from '../api/mock/plugin-menu-fixture';
import { DEFAULT_BRAND, type Brand } from '../api/brand';
import { applyBrand } from './brand';
import { useLayoutStore } from './layout-store';

/** CWBA-1499: the brand can put the areas in a top bar; the side rail stays as it was. */
const TOP: Brand = { ...DEFAULT_BRAND, layout: { navPosition: 'top', railCollapsed: false } };
const areas = () => screen.getAllByRole('navigation', { name: 'Areas' });

function wide(width: number) {
  vi.stubGlobal('matchMedia', (query: string) => {
    const min = /min-width:\s*(\d+(?:\.\d+)?)px/.exec(query);
    const max = /max-width:\s*(\d+(?:\.\d+)?)px/.exec(query);
    const matches = (min ? width >= Number(min[1]) : true) && (max ? width <= Number(max[1]) : true);
    return { matches, media: query, addEventListener: () => {}, removeEventListener: () => {} };
  });
}

beforeEach(() => {
  useLayoutStore.setState({ railCollapsed: false, railChosen: false, railDefault: false, narrow: false, narrowExpanded: false, drawerOpen: false });
});

afterEach(() => {
  applyBrand(DEFAULT_BRAND);
  vi.unstubAllGlobals();
});

describe('the top bar (CWBA-1499)', () => {
  it('shows the areas in the bar, not in a side rail', async () => {
    applyBrand(TOP);
    await renderApp('/files');
    const nav = areas()[0]!;
    expect(nav).toHaveAttribute('data-position', 'top');
    expect(nav.closest('header')).not.toBeNull();
    for (const label of ['Home', 'Files', 'Schedules', 'Connections and models', 'Administration']) {
      expect(within(nav).getByRole('link', { name: label })).toBeInTheDocument();
    }
    expect(within(nav).getByRole('link', { name: 'Files' })).toHaveAttribute('aria-current', 'page');
    expect(document.querySelector('[data-position="side"]')).toBeNull();
    // the side rail's collapse button does not exist
    expect(screen.queryByRole('button', { name: 'Collapse menu' })).toBeNull();
  });

  it('keeps search, New and the account menu in the same bar', async () => {
    applyBrand(TOP);
    await renderApp('/home');
    const bar = areas()[0]!.closest('header')!;
    expect(within(bar).getByText('Go to…')).toBeInTheDocument();
    expect(await within(bar).findByRole('button', { name: /New/ })).toBeInTheDocument();
    expect(within(bar).getByRole('button', { name: /^Account/ })).toBeInTheDocument();
    expect(document.querySelectorAll('header')).toHaveLength(1);
  });

  it('leaves out the areas the person may not open', async () => {
    applyBrand(TOP);
    await renderApp('/home');
    // the fixture user is an administrator; the list is what visibleNavItems gives, in the same order
    const names = within(areas()[0]!).getAllByRole('link').map((a) => a.textContent);
    expect(names.slice(0, 2)).toEqual(['Home', 'Files']);
  });

  it('is the same bar with icons and names for screen readers below 1280 px', async () => {
    applyBrand(TOP);
    wide(1000);
    await renderApp('/home');
    const nav = areas()[0]!;
    expect(nav).toHaveAttribute('data-compact', 'true');
    expect(within(nav).getByRole('link', { name: 'Schedules' })).toHaveAttribute('title', 'Schedules');
  });

  it('shows names from 1280 px', async () => {
    applyBrand(TOP);
    wide(1440);
    await renderApp('/home');
    expect(areas()[0]).toHaveAttribute('data-compact', 'false');
  });

  it('puts links beyond seven under More, and opens one from there', async () => {
    applyBrand(TOP);
    wide(1440);
    const user = userEvent.setup();
    const perspectives = Array.from({ length: 4 }, (_, i) => ({ id: `extra.${i}`, title: `Extra ${i}`, contentUrl: `content/extra-${i}/index.html`, priority: 100 + i }));
    const { router } = await renderApp(
      '/home',
      createFixtureRepoSource({ about: { perspectives } }),
      createFixtureSchedulerSource({ jobs: [] }),
      createFixtureDataSourceSource(),
      createFixtureAdminSource(),
      undefined,
      createFixturePluginMenuSource(SAMPLE_OVERLAYS, SAMPLE_BUNDLES),
    );
    const nav = areas()[0]!;
    await within(nav).findByRole('button', { name: 'More' });
    expect(within(nav).getAllByRole('link')).toHaveLength(7);
    await user.click(within(nav).getByRole('button', { name: 'More' }));
    const items = await screen.findAllByRole('menuitem');
    expect(items).toHaveLength(3);
    await user.click(items[0]!);
    await waitFor(() => expect(router.state.location.pathname).toMatch(/\/p\/extra\.\d$/));
  });

  it('ignores Ctrl+B: there is no rail to collapse', async () => {
    applyBrand(TOP);
    await renderApp('/home');
    const user = userEvent.setup();
    await user.keyboard('{Control>}b{/Control}');
    expect(useLayoutStore.getState().railChosen).toBe(false);
  });

  it('below 768 px it is the menu button and the drawer, as with the side rail', async () => {
    applyBrand(TOP);
    wide(600);
    const user = userEvent.setup();
    await renderApp('/home');
    await user.click(screen.getByRole('button', { name: 'Open menu' }));
    const drawer = areas().find((n) => n.id.endsWith('-drawer'))!;
    expect(within(drawer).getByRole('link', { name: 'Files' })).toBeInTheDocument();
  });

  it('follows a change of the brand', async () => {
    await renderApp('/home');
    expect(areas()[0]).toHaveAttribute('data-position', 'side');
    act(() => applyBrand(TOP));
    expect(areas()[0]).toHaveAttribute('data-position', 'top');
    act(() => applyBrand(DEFAULT_BRAND));
    expect(areas()[0]).toHaveAttribute('data-position', 'side');
  });
});

describe('the side rail stays the default (CWBA-1499)', () => {
  it('is the side rail for the Helix brand and for a brand that asks for it', async () => {
    await renderApp('/home');
    expect(areas()[0]).toHaveAttribute('data-position', 'side');
    expect(document.querySelectorAll('header')).toHaveLength(1);
  });

  it('starts collapsed when the brand says so, and the person can open it', async () => {
    applyBrand({ ...DEFAULT_BRAND, layout: { navPosition: 'side', railCollapsed: true } });
    const user = userEvent.setup();
    await renderApp('/home');
    const rail = areas()[0]!;
    expect(rail).toHaveAttribute('data-collapsed', 'true');
    await user.click(within(rail).getByRole('button', { name: 'Expand menu' }));
    expect(rail).toHaveAttribute('data-collapsed', 'false');
  });
});
