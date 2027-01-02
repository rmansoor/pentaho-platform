/* SPDX-FileCopyrightText: 2027 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { afterEach, beforeAll, beforeEach, describe, expect, it } from 'vitest';
import { render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { Toaster } from '@helix/ui';
import BrandingPage from './BrandingPage';
import { getPath, packPath, setPath } from './brand-form';
import { httpBrandAdminSource, setBrandAdminSource } from '../../../api/brand-admin';
import { createFixtureBrandAdminSource, type FixtureBrandAdmin } from '../../../api/mock/brand-admin-fixture';
import { createFixtureAdminSource } from '../../../api/mock/admin-fixture';
import { createFixtureRepoSource } from '../../../api/mock/repo-fixture';
import { adminPageLink, renderApp } from '../../../test/render-app';
import { loadTexts } from '../../../i18n';

let api: FixtureBrandAdmin;

function renderPage() {
  const client = new QueryClient({
    defaultOptions: { queries: { retry: false } },
  });
  render(
    <QueryClientProvider client={client}>
      <BrandingPage />
      <Toaster />
    </QueryClientProvider>,
  );
}

const card = async (name: string) => (await screen.findByRole('heading', { name, level: 2 })).closest('div')!;
const preview = () => screen.getByTestId('brand-preview');

beforeAll(async () => {
  await loadTexts('admin', 'branding');
});

beforeEach(() => {
  api = createFixtureBrandAdminSource();
  setBrandAdminSource(api);
});

afterEach(() => setBrandAdminSource(httpBrandAdminSource));

describe('the brand form (CWBA-1489)', () => {
  it('sets and removes values by path, dropping empty groups and keeping what it does not edit', () => {
    const brand = {
      schema: 1 as const,
      localized: { de: { claim: 'Willkommen' } },
      signin: { claim: 'Hi' },
    };
    expect(getPath(brand, 'signin.claim')).toBe('Hi');
    expect(setPath(brand, 'signin.claim', '')).toEqual({
      schema: 1,
      localized: { de: { claim: 'Willkommen' } },
    });
    expect(setPath(brand, 'colors.light.accent', '#0b6e4f')).toMatchObject({
      colors: { light: { accent: '#0b6e4f' } },
      signin: { claim: 'Hi' },
    });
    expect(packPath('wordmarkLight', { type: 'image/png', name: 'x.png' })).toBe('logos/wordmark-light.png');
    expect(packPath('panel', { type: 'image/jpeg', name: 'p.jpeg' })).toBe('signin/panel.jpg');
  });
});

describe('Administration › Branding (CWBA-1489)', () => {
  it('shows the published brand, and previews a change before it is saved', async () => {
    const user = userEvent.setup();
    renderPage();
    const name = await screen.findByRole('textbox', { name: 'Product name' });
    expect(name).toHaveValue('Acme Analytics');
    expect(screen.getByText(/^Published: revision 3, by admin,/)).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Publish' })).toBeDisabled();

    await user.clear(screen.getByRole('textbox', { name: 'Short name' }));
    await user.type(screen.getByRole('textbox', { name: 'Short name' }), 'Northwind');
    expect(within(preview()).getByText('Northwind')).toBeInTheDocument();
    expect(screen.getByText('Unsaved changes')).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: 'Save draft' }));
    await waitFor(() => expect(api.state.draft?.shortName).toBe('Northwind'));
    expect(await screen.findByText('Draft saved.')).toBeInTheDocument();
    expect(api.state.draft?.localized).toBeUndefined();
    expect(api.state.draft?.schema).toBe(1);
  });

  it('sets where the navigation is, and shows it in the preview (CWBA-1499)', async () => {
    const user = userEvent.setup();
    renderPage();
    const select = await screen.findByRole('combobox', { name: 'Navigation' });
    expect(select).toHaveValue('');
    expect(within(select).getByRole('option', { name: 'Side rail (default)' })).toBeInTheDocument();
    expect(preview().querySelector('[data-nav="side"]')).not.toBeNull();

    await user.selectOptions(select, 'top');
    expect(preview().querySelector('[data-nav="top"]')).not.toBeNull();
    expect(preview().querySelector('[data-nav="side"]')).toBeNull();
    await user.click(screen.getByRole('button', { name: 'Save draft' }));
    await waitFor(() => expect((api.state.draft?.layout as Record<string, unknown> | undefined)?.navPosition).toBe('top'));

    // back to the default removes the field, so the pack stays as small as it was
    await user.selectOptions(select, '');
    await user.click(screen.getByRole('button', { name: 'Save draft' }));
    await waitFor(() => expect((api.state.draft?.layout as Record<string, unknown> | undefined)?.navPosition).toBeUndefined());
  });

  it('keeps the menu-collapsed choice next to it', async () => {
    const user = userEvent.setup();
    renderPage();
    const box = await screen.findByRole('checkbox', { name: 'Menu collapsed at first' });
    await user.click(box);
    await user.click(screen.getByRole('button', { name: 'Save draft' }));
    await waitFor(() => expect((api.state.draft?.layout as Record<string, unknown> | undefined)?.railCollapsed).toBe(true));
  });

  it('checks the contrast of the saved draft, offers the nearest passing colour, and blocks Publish until it passes', async () => {
    const user = userEvent.setup();
    renderPage();
    const colours = within(await card('Colours'));
    const light = within(await colours.findByRole('group', { name: 'Light theme' }));
    const text = light.getByRole('textbox', { name: 'Text' });
    await user.type(text, '#cccccc');
    expect(colours.getByText('Save the draft to check the contrast of your changes.')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Save draft' }));

    const lightPairs = within(await colours.findByRole('list', { name: 'Light theme' }));
    const row = (await lightPairs.findByText('Text on the page')).closest('li')!;
    expect(within(row).getByText('Too low')).toBeInTheDocument();
    expect(screen.getByRole('alert')).toHaveTextContent('problems block publishing');
    expect(screen.getByRole('button', { name: 'Publish' })).toBeDisabled();

    await user.click(within(row).getByRole('button', { name: 'Use #1a1d3a' }));
    expect(text).toHaveValue('#1a1d3a');
    await user.click(screen.getByRole('button', { name: 'Publish' }));
    expect(await screen.findByText(/Published as revision 4/)).toBeInTheDocument();
    expect(api.state.calls).toEqual(['saveDraft', 'saveDraft', 'publish']);
  });

  it('says how to write a colour', async () => {
    const user = userEvent.setup();
    renderPage();
    const dark = within(
      await within(await card('Colours')).findByRole('group', {
        name: 'Dark theme',
      }),
    );
    await user.type(dark.getByRole('textbox', { name: 'Accent' }), 'green');
    expect(dark.getByText('A colour is written #rrggbb, for example #0b6e4f.')).toBeInTheDocument();
  });

  it('uploads a logo into the draft and shows it in the preview', async () => {
    const user = userEvent.setup();
    renderPage();
    const logos = within(await card('Logos'));
    const slot = await logos.findByRole('button', {
      name: 'Upload an image: Mark (square, at least 128 × 128)',
    });
    const input = slot.closest('li')!.querySelector('input[type="file"]') as HTMLInputElement;
    await user.upload(
      input,
      new File([new Uint8Array([137, 80, 78, 71])], 'acme.png', {
        type: 'image/png',
      }),
    );
    await waitFor(() => expect(api.state.calls).toEqual(['putFile logos/mark.png', 'saveDraft']));
    expect(api.state.draft?.logos).toEqual({ mark: 'logos/mark.png' });
    expect(
      await logos.findByRole('button', {
        name: 'Remove the image: Mark (square, at least 128 × 128)',
      }),
    ).toBeInTheDocument();
    expect(preview().querySelector(`img[src="${api.state.files['logos/mark.png']}"]`)).not.toBeNull();
  });

  it('refuses an image the server refuses, naming the file', async () => {
    const user = userEvent.setup();
    renderPage();
    const slot = await within(await card('Logos')).findByRole('button', {
      name: /Upload an image: E-mail logo/,
    });
    const input = slot.closest('li')!.querySelector('input[type="file"]') as HTMLInputElement;
    await user.upload(input, new File([new Uint8Array(600 * 1024)], 'huge.png', { type: 'image/png' }));
    expect(await screen.findByText("Couldn't use huge.png: The image is larger than 512 KB.")).toBeInTheDocument();
  });

  it('switches the preview between the console, sign-in, e-mail and PDF, light and dark', async () => {
    const user = userEvent.setup();
    renderPage();
    await screen.findByRole('textbox', { name: 'Product name' });
    expect(preview()).toHaveAttribute('aria-hidden', 'true');
    expect(preview().style.getPropertyValue('--hx-rail-bg')).toBe('#0d2b24');
    await user.click(screen.getByRole('radio', { name: 'Dark' }));
    expect(preview().style.getPropertyValue('--hx-rail-bg')).toBe('#07140f');
    await user.click(screen.getByRole('radio', { name: 'Sign-in' }));
    expect(within(preview()).getByText('Welcome to Acme Analytics')).toBeInTheDocument();
    expect(within(preview()).getByText('Authorised users only.')).toBeInTheDocument();
    await user.click(screen.getByRole('radio', { name: 'E-mail' }));
    expect(within(preview()).getByText('From: Acme Analytics')).toBeInTheDocument();
    await user.click(screen.getByRole('radio', { name: 'PDF header' }));
    expect(within(preview()).getByText('Created with Acme Analytics')).toBeInTheDocument();
  });

  it('reverts to an earlier revision', async () => {
    const user = userEvent.setup();
    renderPage();
    await user.click(await screen.findByRole('button', { name: 'Revert…' }));
    const dialog = await screen.findByRole('dialog', {
      name: 'Revert to an earlier revision',
    });
    expect(within(dialog).queryByText(/Revision 3/)).toBeNull();
    await user.click(within(dialog).getByRole('radio', { name: /Revision 1 · Default brand/ }));
    await user.click(within(dialog).getByRole('button', { name: 'Publish it again' }));
    expect(await screen.findByText('Published again as revision 4.')).toBeInTheDocument();
    expect(api.state.calls).toEqual(['revert 1']);
  });

  it('resets to the default brand after asking', async () => {
    const user = userEvent.setup();
    renderPage();
    await user.click(await screen.findByRole('button', { name: 'Reset to default…' }));
    const dialog = await screen.findByRole('dialog', {
      name: 'Reset to the default brand?',
    });
    await user.click(within(dialog).getByRole('button', { name: 'Reset' }));
    expect(await screen.findByText('The default brand is published.')).toBeInTheDocument();
    expect(api.state.published).toEqual({ schema: 1 });
  });

  it('tells when someone else published meanwhile', async () => {
    const user = userEvent.setup();
    renderPage();
    await user.click(await screen.findByRole('button', { name: 'Reset to default…' }));
    api.state.revision = 9;
    await user.click(
      within(await screen.findByRole('dialog')).getByRole('button', {
        name: 'Reset',
      }),
    );
    expect(await screen.findByText(/Someone else published meanwhile/)).toBeInTheDocument();
  });

  it('imports a pack into the draft after showing what changes, and refuses what is not a pack', async () => {
    const user = userEvent.setup();
    renderPage();
    await user.click(await screen.findByRole('button', { name: 'Import…' }));
    const dialog = within(await screen.findByRole('dialog', { name: 'Import a brand pack' }));
    const input = dialog.getByLabelText('Brand pack (.zip)');

    await user.upload(input, new File(['hello'], 'notes.zip', { type: 'application/zip' }));
    expect(await dialog.findByText('This is not a brand pack (.zip).')).toBeInTheDocument();
    expect(dialog.getByRole('button', { name: 'Import into the draft' })).toBeDisabled();

    await user.upload(input, new File(['PK\u0003\u0004'], 'lakeside.zip', { type: 'application/zip' }));
    const row = (await dialog.findByText('name')).closest('tr')!;
    expect(within(row).getByText('Acme Analytics')).toBeInTheDocument();
    expect(within(row).getByText('Lakeside Health Insights')).toBeInTheDocument();
    expect(api.state.draft).toBeNull();
    await user.click(dialog.getByRole('button', { name: 'Import into the draft' }));
    expect(await screen.findByText('Imported into the draft. Check the preview, then publish.')).toBeInTheDocument();
    expect(api.state.draft?.name).toBe('Lakeside Health Insights');
    expect(await screen.findByRole('textbox', { name: 'Product name' })).toHaveValue('Lakeside Health Insights');
  });

  it('links the exports of the published brand and the draft', async () => {
    const user = userEvent.setup();
    renderPage();
    const packs = within(await card('Export and import'));
    expect(await packs.findByRole('link', { name: 'Export published' })).toHaveAttribute('href', '/pentaho/api/helix/brand/export?which=published');
    expect(packs.queryByRole('link', { name: 'Export draft' })).toBeNull();
    await user.type(screen.getByRole('textbox', { name: 'Tagline' }), 'Fast');
    await user.click(screen.getByRole('button', { name: 'Save draft' }));
    expect(await packs.findByRole('link', { name: 'Export draft' })).toHaveAttribute('href', '/pentaho/api/helix/brand/export?which=draft');
  });

  it('discards the draft after asking', async () => {
    const user = userEvent.setup();
    renderPage();
    await user.type(await screen.findByRole('textbox', { name: 'Tagline' }), 'Fast');
    await user.click(screen.getByRole('button', { name: 'Save draft' }));
    await screen.findByText(/Draft saved by admin/);
    await user.click(screen.getByRole('button', { name: 'Discard draft' }));
    await user.click(within(await screen.findByRole('dialog', { name: 'Discard the draft?' })).getByRole('button', { name: 'Discard' }));
    expect(await screen.findByText('Draft discarded.')).toBeInTheDocument();
    expect(api.state.draft).toBeNull();
    expect(screen.getByRole('textbox', { name: 'Tagline' })).toHaveValue('');
  });
});

describe('Branding in Administration (CWBA-1489)', () => {
  it('is a Server page, and needs Manage Branding', async () => {
    const repo = createFixtureRepoSource();
    const base = await repo.getSession();
    const locked = {
      ...repo,
      getSession: async () => ({
        ...base,
        permissions: { ...base.permissions, canManageBranding: false },
      }),
    };
    await renderApp('/admin?tab=branding', locked, undefined, undefined, createFixtureAdminSource());
    const link = await adminPageLink(/Branding/);
    expect(link).toBeInTheDocument();
    expect(await screen.findByText(/This page needs the .* permission/)).toBeInTheDocument();
    expect(api.state.calls).toEqual([]);
  });

  it('opens with the permission', async () => {
    await renderApp('/admin?tab=branding');
    expect(await screen.findByRole('textbox', { name: 'Product name' }, { timeout: 5000 })).toHaveValue('Acme Analytics');
  });
});

// CWBA-1497 (BR-19): the home page's sections and links card for everyone (per role: the role rules, later)
describe('Branding › Layout: the home page (CWBA-1497)', () => {
  const sectionList = () => screen.getByRole('list', { name: 'Home page sections' });
  const sectionNames = () => within(sectionList()).getAllByRole('checkbox').map((c) => c.getAttribute('aria-label') ?? (c.closest('label')?.textContent ?? '').trim());

  it('lists the usual sections, and saves the ticked ones in their order', async () => {
    const user = userEvent.setup();
    renderPage();
    await screen.findByRole('textbox', { name: 'Product name' });
    expect(sectionNames()).toEqual(['Create', 'Quick actions', 'Favorites', 'Recent', 'Latest scheduled output', 'Links card']);
    for (const box of within(sectionList()).getAllByRole('checkbox')) expect(box).toBeChecked();

    await user.click(within(sectionList()).getByRole('checkbox', { name: 'Quick actions' }));
    await user.click(screen.getByRole('button', { name: 'Move Links card up' }));
    await user.click(screen.getByRole('button', { name: 'Move Recent up' }));
    await user.click(screen.getByRole('button', { name: 'Save draft' }));
    await waitFor(() => expect(getPath(api.state.draft!, 'layout.homeSections')).toEqual(['create', 'recent', 'favorites', 'links', 'output']));
  });

  it('goes back to the usual sections', async () => {
    const user = userEvent.setup();
    api = createFixtureBrandAdminSource(setPath(createFixtureBrandAdminSource().state.published, 'layout.homeSections', ['recent']) as never);
    setBrandAdminSource(api);
    renderPage();
    await screen.findByRole('textbox', { name: 'Product name' });
    expect(sectionNames().slice(0, 1)).toEqual(['Recent']);
    expect(within(sectionList()).getByRole('checkbox', { name: 'Create' })).not.toBeChecked();
    await user.click(screen.getByRole('button', { name: 'Use the usual sections' }));
    await user.click(screen.getByRole('button', { name: 'Save draft' }));
    await waitFor(() => expect(api.state.draft).not.toBeNull());
    expect(getPath(api.state.draft!, 'layout.homeSections')).toBeUndefined();
  });

  it('edits the links card: title, up to 8 links, and removing one', async () => {
    const user = userEvent.setup();
    renderPage();
    await screen.findByRole('textbox', { name: 'Product name' });
    await user.type(screen.getByRole('textbox', { name: 'Links card title' }), 'Useful links');
    await user.click(screen.getByRole('button', { name: 'Add link' }));
    await user.type(screen.getByRole('textbox', { name: 'Link 1 text' }), 'Help desk');
    await user.type(screen.getByRole('textbox', { name: 'Link 1 address' }), 'https://help.acme.example');
    await user.click(screen.getByRole('button', { name: 'Add link' }));
    await user.type(screen.getByRole('textbox', { name: 'Link 2 text' }), 'Old');
    await user.click(screen.getByRole('button', { name: 'Remove link 2' }));
    for (let i = 0; i < 7; i++) await user.click(screen.getByRole('button', { name: 'Add link' }));
    expect(screen.getByRole('button', { name: 'Add link' })).toBeDisabled();
    for (let i = 8; i >= 2; i--) await user.click(screen.getByRole('button', { name: `Remove link ${i}` }));

    await user.click(screen.getByRole('button', { name: 'Save draft' }));
    await waitFor(() => expect(getPath(api.state.draft!, 'layout.homeLinks')).toEqual([{ id: 'link1', label: 'Help desk', url: 'https://help.acme.example' }]));
    expect(getPath(api.state.draft!, 'layout.homeLinksTitle')).toBe('Useful links');
  });
});
