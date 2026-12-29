/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { afterEach, describe, expect, it, vi } from 'vitest';
import { act, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderApp } from '../../test/render-app';
import { resetContentState } from '../../compat/content-state';
import { parseEditors } from '../../api/repo';
import { saveContent } from './content-actions';

const DASHBOARD = '/public/Steel Wheels/Dashboards/Territory Sales.wcdf';
const DASHBOARD_ID = '%3Apublic%3ASteel%20Wheels%3ADashboards%3ATerritory%20Sales.wcdf';

type PageWindow = Window & Record<string, unknown>;
/** The console window as a plugin page sees it (window.parent). */
const consoleWindow = () => window as unknown as Record<string, (...args: unknown[]) => unknown>;
const frameOf = async (title: string) => (await screen.findByTitle(title)) as HTMLIFrameElement;
const pageOf = (frame: HTMLIFrameElement) => frame.contentWindow as unknown as PageWindow;

afterEach(() => resetContentState());

describe('Content toolbar', () => {
  it("switches a dashboard to its editor and back, in the same frame", async () => {
    const user = userEvent.setup();
    await renderApp(`/view?path=${DASHBOARD}`);
    const frame = await frameOf('Territory Sales');
    expect(frame).toHaveAttribute('src', `/pentaho/api/repos/${DASHBOARD_ID}/generatedContent`);

    const edit = await screen.findByRole('button', { name: 'Edit' });
    expect(edit).toHaveAttribute('aria-pressed', 'false');
    await user.click(edit);
    await waitFor(() => expect(screen.getByTitle('Territory Sales')).toHaveAttribute('src', `/pentaho/api/repos/${DASHBOARD_ID}/wcdf.edit`));
    expect(screen.getByRole('button', { name: 'Edit' })).toHaveAttribute('aria-pressed', 'true');

    // back to view reloads the frame: the editor doesn't say it's saved, so it asks first (CWBA-372)
    await user.click(screen.getByRole('button', { name: 'Edit' }));
    const ask = await screen.findByRole('dialog', { name: 'Leave the editor?' });
    await user.click(within(ask).getByRole('button', { name: 'Leave without saving' }));
    await waitFor(() => expect(screen.getByTitle('Territory Sales')).toHaveAttribute('src', `/pentaho/api/repos/${DASHBOARD_ID}/generatedContent`));
  });

  it('has no Edit or Save for content without an editor, but Refresh and Print', async () => {
    const user = userEvent.setup();
    await renderApp('/view?path=/public/Steel Wheels/Reports/Product Sales.prpti');
    const frame = await frameOf('Product Sales');
    const toolbar = screen.getByRole('toolbar', { name: 'Content' });
    expect(within(toolbar).getAllByRole('button').map((b) => b.textContent)).toEqual(['Refresh', 'Print']);

    const print = vi.fn();
    pageOf(frame).print = print;
    await user.click(within(toolbar).getByRole('button', { name: 'Print' }));
    expect(print).toHaveBeenCalled();

    await user.click(within(toolbar).getByRole('button', { name: 'Refresh' }));
    // Refresh mounts a new frame for the same address.
    await waitFor(() => expect(screen.getByTitle('Product Sales')).not.toBe(frame));
    expect(screen.getByTitle('Product Sales')).toHaveAttribute('src', frame.getAttribute('src'));
  });

  it("toggles a page's own edit mode when it asks for one", async () => {
    const user = userEvent.setup();
    await renderApp('/view?path=/public/Steel Wheels/Reports/Product Sales.prpti');
    const page = pageOf(await frameOf('Product Sales'));
    const toggled = vi.fn();
    page.editContentToggled = toggled;
    act(() => void consoleWindow().enableContentEdit!(true));

    await user.click(await screen.findByRole('button', { name: 'Edit' }));
    expect(toggled).toHaveBeenCalledWith(true);
    expect(screen.getByRole('button', { name: 'Edit' })).toHaveAttribute('aria-pressed', 'true');
  });

  it('saves the open file through the page, once the page offers to save', async () => {
    const user = userEvent.setup();
    await renderApp(`/view?path=${DASHBOARD}`);
    const page = pageOf(await frameOf('Territory Sales'));
    expect(screen.queryByRole('button', { name: 'Save' })).not.toBeInTheDocument();

    const save = vi.fn(() => '%2Fpublic%2FSteel Wheels%2FDashboards%2FTerritory Sales.wcdf');
    page.handle_puc_save = save;
    act(() => void consoleWindow().enableSave!(true));
    await user.click(await screen.findByRole('button', { name: 'Save' }));

    expect(save).toHaveBeenCalledWith('/public/Steel Wheels/Dashboards', 'Territory Sales', true, expect.any(Function), expect.any(Function));
    expect(await screen.findByText(`Saved ${DASHBOARD}`)).toBeInTheDocument();
  });

  it('saves as a new file in the folder chosen, asking before it replaces one', async () => {
    const user = userEvent.setup();
    await renderApp(`/view?path=${DASHBOARD}`);
    const page = pageOf(await frameOf('Territory Sales'));
    const save = vi.fn((folder: string, name: string) => Promise.resolve(encodeURIComponent(`${folder}/${name}.wcdf`)));
    page.handle_puc_save = save;
    page.gCtrlr = { repositoryBrowserController: { getPossibleFileExtensions: () => ['wcdf'] } };
    act(() => void consoleWindow().enableSave!(true));

    await user.click(await screen.findByRole('button', { name: 'Save as…' }));
    const dialog = await screen.findByRole('dialog', { name: 'Save as' });
    const name = within(dialog).getByLabelText('Name');
    expect(name).toHaveValue('Territory Sales');
    // An existing file: asks first, and saves nothing when told no.
    await user.clear(name);
    await user.type(name, 'Customer Map');
    await user.click(within(dialog).getByRole('button', { name: 'Save' }));
    const replace = await screen.findByRole('dialog', { name: 'Replace the file?' });
    await user.click(within(replace).getByRole('button', { name: 'Cancel' }));
    expect(save).not.toHaveBeenCalled();

    // A new name, in another folder picked from the tree.
    await user.clear(name);
    await user.type(name, 'Territory Sales copy');
    await user.click(within(dialog).getByText('Public'));
    await user.click(within(dialog).getByRole('button', { name: 'Save' }));
    await waitFor(() => expect(save).toHaveBeenCalledWith('/public', 'Territory Sales copy', true, expect.any(Function), expect.any(Function)));
    expect(await screen.findByText('Saved /public/Territory Sales copy.wcdf')).toBeInTheDocument();
    expect(screen.queryByRole('dialog', { name: 'Save as' })).not.toBeInTheDocument();

    // Save now writes to the new file.
    await user.click(screen.getByRole('button', { name: 'Save' }));
    await waitFor(() => expect(save).toHaveBeenLastCalledWith('/public', 'Territory Sales copy', true, expect.any(Function), expect.any(Function)));
  });

  it("reports the page's save error, and says nothing when the page cancels", async () => {
    const user = userEvent.setup();
    await renderApp(`/view?path=${DASHBOARD}`);
    const page = pageOf(await frameOf('Territory Sales'));
    page.handle_puc_save = (_p: string, _n: string, _o: boolean, onError: (e: unknown) => void) => onError(new Error('Disk full'));
    act(() => void consoleWindow().enableSave!(true));
    await user.click(await screen.findByRole('button', { name: 'Save' }));
    expect(await screen.findByText("Couldn't save: Disk full")).toBeInTheDocument();

    page.handle_puc_save = () => Promise.reject(null);
    await user.click(screen.getByRole('button', { name: 'Save' }));
    await waitFor(() => expect(screen.getByRole('button', { name: 'Save' })).toHaveAttribute('aria-disabled', 'false'));
    expect(screen.queryByText(/^Saved /)).not.toBeInTheDocument();
  });

  it('forgets Save when another page opens', async () => {
    const user = userEvent.setup();
    const { router } = await renderApp(`/view?path=${DASHBOARD}`);
    await frameOf('Territory Sales');
    act(() => void consoleWindow().enableSave!(true));
    await screen.findByRole('button', { name: 'Save' });
    await act(() => router.navigate({ to: '/view', search: { path: '/public/Steel Wheels/Dashboards/Customer Map.wcdf' } } as never));
    await frameOf('Customer Map');
    expect(screen.queryByRole('button', { name: 'Save' })).not.toBeInTheDocument();
    void user;
  });

  it('gives new content a toolbar too, where Save asks for a name first', async () => {
    const user = userEvent.setup();
    await renderApp(`/content?url=${encodeURIComponent('/pentaho/api/repos/wcdf/new')}&title=New%20dashboard`);
    const page = pageOf(await frameOf('New dashboard'));
    page.handle_puc_save = vi.fn((folder: string, name: string) => `${folder}/${name}.wcdf`);
    act(() => void consoleWindow().enableSave!(true));
    await user.click(await screen.findByRole('button', { name: 'Save' }));
    const dialog = await screen.findByRole('dialog', { name: 'Save as' });
    await user.type(within(dialog).getByLabelText('Name'), 'Margins');
    await user.click(within(dialog).getByRole('button', { name: 'Save' }));
    expect(await screen.findByText('Saved /home/admin/Margins.wcdf')).toBeInTheDocument();
    expect(screen.getByRole('heading', { level: 1, name: 'Margins' })).toBeInTheDocument();
  });
});

describe('saveContent', () => {
  const win = (handle: unknown) => ({ handle_puc_save: handle }) as unknown as Window;
  it('decodes the path the page returns, as GWT did (/ and \\ double-encoded)', async () => {
    await expect(saveContent(win(() => '%252Fpublic%252Fa%2520b.wcdf'), '/public', 'a b', true)).resolves.toEqual({ saved: true, path: '/public/a%20b.wcdf' });
    await expect(saveContent(win(() => undefined), '/', 'x', true)).resolves.toEqual({ saved: true, path: '/x' });
  });
  it('fails when the page has no save function, or throws', async () => {
    await expect(saveContent({} as Window, '/public', 'x', true)).rejects.toThrow(/handle_puc_save/);
    await expect(saveContent(win(() => { throw new Error('boom'); }), '/public', 'x', true)).rejects.toThrow('boom');
  });
});

describe('parseEditors', () => {
  it("reads each type's EDIT perspective from the console settings", () => {
    const setting = [
      ['plugin-content-type-0', '.wcdf'],
      ['plugin-content-type-0-command-0', 'EDIT'],
      ['plugin-content-type-0-command-perspective-0', 'wcdf.edit'],
      ['plugin-content-type-0-command-1', 'RUN'],
      ['plugin-content-type-0-command-perspective-1', 'None'],
      ['plugin-content-type-1', '.prpt'],
      ['plugin-content-type-1-command-0', 'RUN'],
      ['plugin-content-type-1-command-perspective-0', 'viewer'],
    ].map(([name, value]) => ({ name, value }));
    expect(parseEditors({ setting })).toEqual({ wcdf: 'wcdf.edit' });
  });
});
