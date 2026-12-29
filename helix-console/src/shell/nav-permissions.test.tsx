/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it } from 'vitest';
import { screen, within } from '@testing-library/react';
import { renderApp } from '../test/render-app';
import { createFixtureRepoSource } from '../api/mock/repo-fixture';

function railLinks() {
  const rail = screen.getAllByRole('navigation', { name: 'Areas' })[0]!;
  return within(rail).getAllByRole('link').map((a) => a.textContent?.trim());
}

describe('Areas follow the bootstrap permissions (SHL-01)', () => {
  it('shows a Business Analyst Home and Files only', async () => {
    const analyst = createFixtureRepoSource({ administrator: false, permissions: { canSchedule: false, hasDataAccess: false } });
    await renderApp('/home', analyst);
    expect(await screen.findByRole('heading', { name: 'Home' })).toBeInTheDocument();
    expect(railLinks()).toEqual(['Home', 'Files']);
    // Home's quick ways in follow the same rule.
    const quick = within(screen.getByRole('navigation', { name: 'Quick actions' }));
    expect(quick.queryByRole('link', { name: /Schedules/ })).not.toBeInTheDocument();
    expect(quick.queryByRole('link', { name: /Connections and models/ })).not.toBeInTheDocument();
    expect(quick.getByRole('link', { name: /Browse files/ })).toBeInTheDocument();
  });

  it('shows an administrator every area', async () => {
    await renderApp('/home', createFixtureRepoSource({ administrator: true }));
    expect(await screen.findByRole('heading', { name: 'Home' })).toBeInTheDocument();
    expect(railLinks()).toEqual(expect.arrayContaining(['Home', 'Files', 'Schedules', 'Connections and models', 'Administration']));
  });
});
