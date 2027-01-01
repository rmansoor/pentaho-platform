/* SPDX-FileCopyrightText: 2027 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { afterEach, beforeEach, describe, expect, it } from 'vitest';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderApp } from '../test/render-app';
import { createFixtureRepoSource } from '../api/mock/repo-fixture';
import { DEFAULT_BRAND, type Brand } from '../api/brand';
import { SAMPLE_BRANDS } from '../api/mock/brand-fixture';
import { applyBrand, BRAND_CSS_ID, isLight, pageTitle, railWordmark } from './brand';
import { useLayoutStore } from './layout-store';
import { t } from '../i18n';

const ACME = SAMPLE_BRANDS['acme-analytics']!.brand;
const LAKESIDE = SAMPLE_BRANDS['lakeside-health']!.brand;
const rail = () => screen.getAllByRole('navigation', { name: 'Areas' })[0]!;

function resetHead() {
  document.head.innerHTML =
    '<link rel="icon" type="image/svg+xml" href="/pentaho/console/favicon.svg"><title>Helix</title>' +
    `<link rel="stylesheet" id="${BRAND_CSS_ID}" href="/pentaho/api/helix/brand.css">`;
}

beforeEach(() => {
  resetHead();
  useLayoutStore.setState({ railCollapsed: false, narrow: false, narrowExpanded: false, drawerOpen: false });
});

afterEach(() => {
  applyBrand(DEFAULT_BRAND);
  resetHead();
});

describe('applying the brand (CWBA-1487)', () => {
  it('names the product in every message and the title, and sets the favicon', () => {
    applyBrand({ ...ACME, logos: { ...ACME.logos, favicon: '/f.png', appleTouch: '/t.png' } });
    expect(t('shell.about.title')).toBe('About Acme Analytics');
    expect(document.title).toBe('Acme Analytics');
    const icon = document.head.querySelector<HTMLLinkElement>('link[rel="icon"]')!;
    expect(icon.getAttribute('href')).toBe('/f.png');
    expect(icon.type).toBe('image/png');
    expect(document.head.querySelector('link[rel="apple-touch-icon"]')).toHaveAttribute('href', '/t.png');
    // brand.css stays linked as index.html has it: its colours were in place before the first paint
    expect(document.getElementById(BRAND_CSS_ID)).toHaveAttribute('href', '/pentaho/api/helix/brand.css');
  });

  it('keeps the Helix favicon for a brand without one, and Helix when there is no brand', () => {
    applyBrand(DEFAULT_BRAND);
    expect(document.head.querySelector('link[rel="icon"]')).toHaveAttribute('href', '/pentaho/console/favicon.svg');
    expect(document.head.querySelector('link[rel="apple-touch-icon"]')).toBeNull();
    expect(t('shell.about.title')).toBe('About Helix');
  });

  it("puts sample data's brand.css in place of the server's", () => {
    applyBrand(ACME, document, ':root{--hx-accent:#0b6e4f}');
    const sheet = document.getElementById(BRAND_CSS_ID)!;
    expect(sheet.tagName).toBe('STYLE');
    expect(sheet.textContent).toContain('#0b6e4f');
    expect(document.head.lastElementChild).toBe(sheet);
  });

  it('titles the page "{page} · {name}"', () => {
    expect(pageTitle('Files', ACME)).toBe('Files · Acme Analytics');
    expect(pageTitle(null, ACME)).toBe('Acme Analytics');
  });

  it('puts the word mark made for the rail background on the rail', () => {
    expect(isLight('#ffffff')).toBe(true);
    expect(isLight('#0d2b24')).toBe(false);
    expect(isLight(null)).toBe(false);
    expect(railWordmark(ACME, false)).toBe(ACME.logos.wordmarkDark);
    const lightRail: Brand = { ...ACME, rail: { light: '#f4f4f4', dark: '#07140f' } };
    expect(railWordmark(lightRail, false)).toBe(ACME.logos.wordmarkLight);
    expect(railWordmark(lightRail, true)).toBe(ACME.logos.wordmarkDark);
    expect(railWordmark(DEFAULT_BRAND, false)).toBeNull();
  });
});

describe('the console under a brand (CWBA-1487)', () => {
  it('shows Helix on the rail without a brand', async () => {
    await renderApp('/home');
    const top = within(rail());
    expect(top.getByText('Helix')).toBeInTheDocument();
    expect(top.queryByRole('img')).toBeNull();
  });

  it("shows the brand's word mark on the rail, and its mark when the rail is collapsed", async () => {
    applyBrand(ACME);
    const user = userEvent.setup();
    await renderApp('/home');
    expect(within(rail()).getByRole('img', { name: 'Acme Analytics' })).toHaveAttribute('src', ACME.logos.wordmarkDark);
    expect(within(rail()).queryByText('Helix')).toBeNull();

    await user.click(within(rail()).getByRole('button', { name: 'Collapse menu' }));
    expect(within(rail()).queryByRole('img', { name: 'Acme Analytics' })).toBeNull();
    expect(rail().querySelector(`img[src="${ACME.logos.mark}"]`)).not.toBeNull();
    // the name stays for screen readers
    expect(within(rail()).getByText('Acme')).toHaveClass('sr-only');
  });

  it('shows the mark and short name of a brand without a word mark', async () => {
    applyBrand(LAKESIDE);
    await renderApp('/home');
    expect(rail().querySelector(`img[src="${LAKESIDE.logos.mark}"]`)).not.toBeNull();
    expect(within(rail()).getByText('Lakeside')).toBeInTheDocument();
  });

  it('titles the browser tab with the area and the brand', async () => {
    applyBrand(ACME);
    await renderApp('/files');
    await waitFor(() => expect(document.title).toBe('Files · Acme Analytics'));
  });

  it('shows the brand in About, then the fixed "Built on Helix" and the licence', async () => {
    applyBrand(ACME);
    const user = userEvent.setup();
    await renderApp('/home', createFixtureRepoSource({ about: { productVersion: '11.1.0.0' } }));
    await user.click(await within(rail()).findByRole('button', { name: 'Account: admin' }));
    await user.click(await screen.findByRole('menuitem', { name: 'About Acme Analytics' }));
    const dialog = await screen.findByRole('dialog', { name: 'About Acme Analytics' });
    expect(within(dialog).getByText('Built on Helix')).toBeInTheDocument();
    expect(within(dialog).getByText(/Pentaho Developer Edition, licensed under the Business Source License 1\.1/)).toBeInTheDocument();
  });

  it('has no "Built on" line in About without a brand', async () => {
    const user = userEvent.setup();
    await renderApp('/home');
    await user.click(await within(rail()).findByRole('button', { name: 'Account: admin' }));
    await user.click(await screen.findByRole('menuitem', { name: 'About Helix' }));
    const dialog = await screen.findByRole('dialog', { name: 'About Helix' });
    expect(within(dialog).queryByText('Built on Helix')).toBeNull();
  });
});
