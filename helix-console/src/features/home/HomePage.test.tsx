/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it } from 'vitest';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderApp } from '../../test/render-app';
import { createFixtureRepoSource } from '../../api/mock/repo-fixture';
import { parsePickList, recordRecent, serializePickList } from '../../api/pick-lists';
import { timeAgo } from './HomePage';

const now = Date.now();
const settings = {
  favorites: JSON.stringify([
    { fullPath: '/public/Steel Wheels/Reports/Buyer Report.prpt', title: 'Buyer Report', lastUse: 0 },
    { fullPath: '/public/Steel Wheels/Dashboards', title: 'Dashboards', lastUse: 0 },
  ]),
  recent: JSON.stringify([
    { fullPath: '/public/Steel Wheels/Reports/Inventory List.prpt', title: 'Inventory List', lastUse: now - 2 * 3_600_000 },
  ]),
};

describe('Home', () => {
  it('shows quick actions, favorites and recents', async () => {
    await renderApp('/home', createFixtureRepoSource({ settings }));

    const quick = screen.getByRole('navigation', { name: 'Quick actions' });
    for (const name of [/Browse files/, /Schedules/, /Connections and models/, /Trash/]) {
      expect(within(quick).getByRole('link', { name })).toBeInTheDocument();
    }
    const favorites = await screen.findByRole('list', { name: 'Favorites' });
    expect(within(favorites).getByText('Buyer Report')).toBeInTheDocument();
    expect(within(favorites).getByText('Report · Public / Steel Wheels / Reports')).toBeInTheDocument();
    expect(within(favorites).getByText('Folder · Public / Steel Wheels')).toBeInTheDocument();

    const recent = screen.getByRole('list', { name: 'Recent' });
    expect(within(recent).getByText(/2 hours ago/)).toBeInTheDocument();
  });

  it('says what to do when the lists are empty', async () => {
    await renderApp('/home');
    expect(await screen.findByText('Star a file or folder in Files to keep it here.')).toBeInTheDocument();
    expect(screen.getByText('Files you open appear here.')).toBeInTheDocument();
  });

  it('opens a favorite file in the viewer and a favorite folder in Files', async () => {
    const user = userEvent.setup();
    const { router } = await renderApp('/home', createFixtureRepoSource({ settings }));
    const favorites = await screen.findByRole('list', { name: 'Favorites' });

    await user.click(within(favorites).getByRole('button', { name: /^Buyer Report/ }));
    await waitFor(() => expect(router.state.location.pathname).toMatch(/\/view$/));
    expect(router.state.location.search).toEqual({ path: '/public/Steel Wheels/Reports/Buyer Report.prpt', title: 'Buyer Report' });

    await router.navigate({ to: '/home' });
    await user.click(within(await screen.findByRole('list', { name: 'Favorites' })).getByRole('button', { name: /^Dashboards/ }));
    expect(await screen.findByRole('grid', { name: 'Files in Dashboards' })).toBeInTheDocument();
  });

  it('unstars a favorite and saves the list in the GWT format', async () => {
    const user = userEvent.setup();
    const source = createFixtureRepoSource({ settings });
    await renderApp('/home', source);
    const favorites = await screen.findByRole('list', { name: 'Favorites' });

    await user.click(within(favorites).getByRole('button', { name: 'Remove Dashboards from favorites' }));
    expect(await screen.findByText('Removed "Dashboards" from favorites')).toBeInTheDocument();
    await waitFor(() => expect(within(favorites).queryByText('Dashboards')).not.toBeInTheDocument());
    expect(JSON.parse((await source.getUserSetting('favorites'))!)).toEqual([
      { fullPath: '/public/Steel Wheels/Reports/Buyer Report.prpt', title: 'Buyer Report', lastUse: 0 },
    ]);
  });
});

// CWBA-1497 (BR-19): the brand's banner, links card and sections, from the bootstrap's brand.layout for this user
describe('Home layout from the brand', () => {
  const order = () =>
    [...document.querySelectorAll('main h2, main nav[aria-label="Quick actions"]')].map((e) => (e.tagName === 'NAV' ? 'Quick actions' : e.textContent?.trim()));

  it('is today’s home page without a brand layout: no banner, no links card, the usual order', async () => {
    await renderApp('/home', createFixtureRepoSource({ settings }));
    await screen.findByRole('list', { name: 'Favorites' });
    expect(screen.queryByRole('complementary', { name: 'Announcement' })).not.toBeInTheDocument();
    expect(order()).toEqual(['Create', 'Quick actions', 'Favorites', 'Recent', 'Latest scheduled output']);
  });

  it('shows the banner as plain text, with its link', async () => {
    const brandLayout = { homeBanner: { text: 'New: <b>Q4</b> is in.', linkText: 'Open', linkUrl: '/pentaho/helix/#/browse' } };
    await renderApp('/home', createFixtureRepoSource({ settings, about: { brandLayout } }));
    const banner = await screen.findByRole('complementary', { name: 'Announcement' });
    expect(banner).toHaveTextContent('New: <b>Q4</b> is in.');
    expect(banner.querySelector('b')).toBeNull();
    expect(within(banner).getByRole('link', { name: 'Open' })).toHaveAttribute('href', '/pentaho/helix/#/browse');
  });

  it('shows the listed sections in their order and hides the others', async () => {
    const brandLayout = { home: { sections: ['recent', 'favorites'] } };
    await renderApp('/home', createFixtureRepoSource({ settings, about: { brandLayout } }));
    await screen.findByRole('list', { name: 'Favorites' });
    expect(order()).toEqual(['Recent', 'Favorites']);
    expect(screen.queryByRole('navigation', { name: 'Quick actions' })).not.toBeInTheDocument();
  });

  it('never shows scheduled output to a user who can’t schedule, even when listed', async () => {
    const brandLayout = { home: { sections: ['output', 'recent'] } };
    await renderApp('/home', createFixtureRepoSource({ settings, permissions: { canSchedule: false }, about: { brandLayout } }));
    await screen.findByRole('list', { name: 'Recent' });
    expect(order()).toEqual(['Recent']);
  });

  it('shows the links card: this server’s links in place, other sites in a new tab', async () => {
    const brandLayout = {
      home: {
        sections: ['links', 'recent'],
        linksTitle: 'Useful links',
        links: [
          { id: 'help', label: 'Help desk', url: 'https://help.acme.example' },
          { id: 'q4', label: 'Q4 reports', url: '/pentaho/helix/#/browse?path=%2Fpublic%2FQ4' },
          { id: 'bad', label: 'Bad', url: 'javascript:alert(1)' },
        ],
      },
    };
    await renderApp('/home', createFixtureRepoSource({ settings, about: { brandLayout } }));
    const card = await screen.findByRole('list', { name: 'Useful links' });
    expect(order()).toEqual(['Useful links', 'Recent']);
    const help = within(card).getByRole('link', { name: /Help desk/ });
    expect(help).toHaveAttribute('href', 'https://help.acme.example');
    expect(help).toHaveAttribute('target', '_blank');
    expect(help).toHaveAttribute('rel', 'noopener noreferrer');
    const q4 = within(card).getByRole('link', { name: 'Q4 reports' });
    expect(q4).toHaveAttribute('href', '/pentaho/helix/#/browse?path=%2Fpublic%2FQ4');
    expect(q4).not.toHaveAttribute('target');
    expect(within(card).queryByText('Bad')).not.toBeInTheDocument();
  });

  it('says where to go when the layout leaves no section', async () => {
    await renderApp('/home', createFixtureRepoSource({ settings, about: { brandLayout: { home: { sections: [] } } } }));
    expect(await screen.findByText('Nothing here. Open Files in the menu to find your files.')).toBeInTheDocument();
    expect(order()).toEqual([]);
  });
});

describe('Favorites from Files', () => {
  it('adds the selected item from the More menu and the menu then offers removal', async () => {
    const user = userEvent.setup();
    const source = createFixtureRepoSource();
    await renderApp('/files?path=/public/Steel Wheels/Reports', source);
    const grid = await screen.findByRole('grid', { name: 'Files in Reports' });

    await user.click(within(grid).getByText('Top Customers').closest('[role="row"]')!);
    await user.click(screen.getByRole('button', { name: 'More actions' }));
    await user.click(screen.getByRole('menuitem', { name: 'Add to favorites' }));

    expect(await screen.findByText('Added "Top Customers" to favorites')).toBeInTheDocument();
    expect(parsePickList(await source.getUserSetting('favorites')).map((f) => f.title)).toEqual(['Top Customers']);
    await user.click(screen.getByRole('button', { name: 'More actions' }));
    expect(screen.getByRole('menuitem', { name: 'Remove from favorites' })).toBeInTheDocument();
  });
});

describe('pick lists', () => {
  it('skips unreadable entries and tolerates bad JSON', () => {
    expect(parsePickList('not json')).toEqual([]);
    expect(parsePickList(JSON.stringify([{ nope: 1 }, { fullPath: '/a/b.prpt' }]))).toEqual([
      { fullPath: '/a/b.prpt', title: 'b.prpt', lastUse: 0, kind: 'report' },
    ]);
  });

  it('keeps the 10 most recent, newest first, without duplicates', () => {
    let list = parsePickList(serializePickList([]));
    for (let i = 0; i < 12; i++) list = recordRecent(list, `/r/${i}.prpt`, i);
    list = recordRecent(list, '/r/5.prpt', 100);
    expect(list).toHaveLength(10);
    expect(list[0]?.fullPath).toBe('/r/5.prpt');
    expect(new Set(list.map((l) => l.fullPath)).size).toBe(10);
  });

  it('formats relative times', () => {
    const t = Date.parse('2026-11-25T12:00:00Z');
    expect(timeAgo(t - 30_000, t)).toBe('just now');
    expect(timeAgo(t - 5 * 60_000, t)).toMatch(/5 minutes ago/);
    expect(timeAgo(t - 86_400_000, t)).toMatch(/yesterday|1 day ago/);
  });
});
