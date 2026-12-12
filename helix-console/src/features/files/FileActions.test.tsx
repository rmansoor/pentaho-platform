import { afterEach, describe, expect, it, vi } from 'vitest';
import { fireEvent, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderApp } from '../../test/render-app';
import { createFixtureRepoSource } from '../../api/mock/repo-fixture';
import { OVERWRITE_MODE } from '../../api/repo';
import { useClipboard } from './use-file-actions';

const DASH = '/public/Steel Wheels/Dashboards';
const DI = '/public/Steel Wheels/Data Integration';
const grid = (folder: string) => screen.getByRole('grid', { name: `Files in ${folder}` });
const row = (folder: string, title: string) => within(grid(folder)).getByText(title).closest('[role="row"]') as HTMLElement;

async function openFolder(path: string, folder: string, source = createFixtureRepoSource()) {
  const user = userEvent.setup();
  const app = await renderApp(`/files?path=${path}`, source);
  await screen.findByRole('grid', { name: `Files in ${folder}` });
  return { user, source, ...app };
}

afterEach(() => {
  useClipboard.setState({ action: null, items: [] });
  sessionStorage.clear();
  vi.restoreAllMocks();
});

describe('Rename (FIL-12)', () => {
  it('renames with F2, keeping the extension', async () => {
    const { user } = await openFolder(DASH, 'Dashboards');
    const r = row('Dashboards', 'Territory Sales');
    await user.click(r);
    fireEvent.keyDown(r, { key: 'F2' });
    const dialog = await screen.findByRole('dialog', { name: 'Rename "Territory Sales"' });
    const box = within(dialog).getByLabelText('New name');
    expect(box).toHaveValue('Territory Sales');
    expect(within(dialog).getByText(/keeps its type/)).toBeInTheDocument();
    await user.clear(box);
    await user.type(box, 'Regional Sales');
    await user.click(within(dialog).getByRole('button', { name: 'Rename' }));
    expect(await screen.findByText('Renamed to "Regional Sales"')).toBeInTheDocument();
    await waitFor(() => expect(within(grid('Dashboards')).getByText('Regional Sales')).toBeInTheDocument());
  });

  it('says so when the name is taken, and keeps the dialog open', async () => {
    const { user } = await openFolder(DASH, 'Dashboards');
    await user.click(row('Dashboards', 'Territory Sales'));
    fireEvent.keyDown(row('Dashboards', 'Territory Sales'), { key: 'F2' });
    const dialog = await screen.findByRole('dialog', { name: 'Rename "Territory Sales"' });
    await user.clear(within(dialog).getByLabelText('New name'));
    await user.type(within(dialog).getByLabelText('New name'), 'Customer Map');
    await user.click(within(dialog).getByRole('button', { name: 'Rename' }));
    expect(await within(dialog).findByRole('alert')).toHaveTextContent('already exists');
  });
});

describe('Cut, copy and paste (FIL-14, FIL-20)', () => {
  it('copies into another folder with the keyboard', async () => {
    const { user, source, router } = await openFolder(DASH, 'Dashboards');
    const r = row('Dashboards', 'Customer Map');
    await user.click(r);
    fireEvent.keyDown(r, { key: 'c', ctrlKey: true });
    expect(await screen.findByText('1 item copied')).toBeInTheDocument();

    await router.navigate({ to: '/files', search: { path: DI } } as never);
    await screen.findByRole('grid', { name: 'Files in Data Integration' });
    fireEvent.keyDown(row('Data Integration', 'Load orders'), { key: 'v', ctrlKey: true });
    expect(await screen.findByText(/1 item pasted into/)).toBeInTheDocument();
    expect(source.copies).toEqual([{ folder: DI, ids: [`id:${DASH}/Customer Map.wcdf`], mode: OVERWRITE_MODE.keepBoth }]);
    await waitFor(() => expect(within(grid('Data Integration')).getByText('Customer Map')).toBeInTheDocument());
  });

  it('asks what to do when names are taken: Replace', async () => {
    const { user, source, router } = await openFolder(DASH, 'Dashboards');
    await user.click(row('Dashboards', 'Customer Map'));
    fireEvent.keyDown(row('Dashboards', 'Customer Map'), { key: 'c', ctrlKey: true });
    await router.navigate({ to: '/files', search: { path: DI } } as never);
    await screen.findByRole('grid', { name: 'Files in Data Integration' });
    fireEvent.keyDown(row('Data Integration', 'Load orders'), { key: 'v', ctrlKey: true });
    await screen.findByText(/1 item pasted into/);

    // Again: now it's there.
    fireEvent.keyDown(row('Data Integration', 'Load orders'), { key: 'v', ctrlKey: true });
    const dialog = await screen.findByRole('dialog', { name: 'An item with that name is already there' });
    expect(within(dialog).getByRole('radio', { name: /Keep both/ })).toBeChecked();
    await user.click(within(dialog).getByRole('radio', { name: /Replace/ }));
    await user.click(within(dialog).getByRole('button', { name: 'Paste' }));
    await waitFor(() => expect(source.copies.at(-1)).toMatchObject({ folder: DI, mode: OVERWRITE_MODE.replace }));
  });

  it('moves with cut and paste, and empties the clipboard', async () => {
    const { user, source, router } = await openFolder(DASH, 'Dashboards');
    await user.click(row('Dashboards', 'Customer Map'));
    fireEvent.keyDown(row('Dashboards', 'Customer Map'), { key: 'x', ctrlKey: true });
    // Pasting into the same folder does nothing.
    fireEvent.keyDown(row('Dashboards', 'Customer Map'), { key: 'v', ctrlKey: true });
    expect(await screen.findByText('Those items are already in this folder.')).toBeInTheDocument();

    await router.navigate({ to: '/files', search: { path: DI } } as never);
    await screen.findByRole('grid', { name: 'Files in Data Integration' });
    fireEvent.keyDown(row('Data Integration', 'Load orders'), { key: 'v', ctrlKey: true });
    expect(await screen.findByText(/1 item moved to/)).toBeInTheDocument();
    expect(source.moves).toEqual([{ folder: DI, ids: [`id:${DASH}/Customer Map.wcdf`] }]);
    expect(useClipboard.getState().items).toEqual([]);
  });

  it('cut onto a taken name: Skip leaves it, Keep both copies it and trashes the original', async () => {
    const { user, source, router } = await openFolder(DASH, 'Dashboards');
    // Put a "Customer Map" in Data Integration first.
    await user.click(row('Dashboards', 'Customer Map'));
    fireEvent.keyDown(row('Dashboards', 'Customer Map'), { key: 'c', ctrlKey: true });
    await router.navigate({ to: '/files', search: { path: DI } } as never);
    await screen.findByRole('grid', { name: 'Files in Data Integration' });
    fireEvent.keyDown(row('Data Integration', 'Load orders'), { key: 'v', ctrlKey: true });
    await screen.findByText(/1 item pasted into/);

    await router.navigate({ to: '/files', search: { path: DASH } } as never);
    await screen.findByRole('grid', { name: 'Files in Dashboards' });
    await user.click(row('Dashboards', 'Customer Map'));
    fireEvent.keyDown(row('Dashboards', 'Customer Map'), { key: 'x', ctrlKey: true });
    await router.navigate({ to: '/files', search: { path: DI } } as never);
    await screen.findByRole('grid', { name: 'Files in Data Integration' });
    fireEvent.keyDown(row('Data Integration', 'Load orders'), { key: 'v', ctrlKey: true });
    let dialog = await screen.findByRole('dialog', { name: 'An item with that name is already there' });
    await user.click(within(dialog).getByRole('radio', { name: /Skip/ }));
    await user.click(within(dialog).getByRole('button', { name: 'Paste' }));
    expect(await screen.findByText(/0 items moved to/)).toBeInTheDocument();
    expect(source.moves).toEqual([]);

    useClipboard.setState({ action: 'cut', items: [{ id: `id:${DASH}/Customer Map.wcdf`, path: `${DASH}/Customer Map.wcdf`, name: 'Customer Map.wcdf', title: 'Customer Map', folder: false, hidden: false, kind: 'dashboard', created: null, modified: null }] });
    fireEvent.keyDown(row('Data Integration', 'Load orders'), { key: 'v', ctrlKey: true });
    dialog = await screen.findByRole('dialog', { name: 'An item with that name is already there' });
    await user.click(within(dialog).getByRole('button', { name: 'Paste' }));
    expect(await screen.findByText(/1 item moved to/)).toBeInTheDocument();
    expect(source.copies.at(-1)).toMatchObject({ folder: DI, mode: OVERWRITE_MODE.keepBoth });
    // The original went to the Trash, where it can be restored.
    expect((await source.listTrash()).map((t) => t.name)).toContain('Customer Map.wcdf');
  });

  it('keeps the clipboard through a reload of the console', () => {
    useClipboard.setState({ action: 'copy', items: [] });
    expect(JSON.parse(sessionStorage.getItem('helix.console.clipboard') ?? '{}').state).toMatchObject({ action: 'copy' });
  });

  it("won't paste a folder into itself", async () => {
    const { user } = await openFolder('/public/Steel Wheels', 'Steel Wheels');
    const r = row('Steel Wheels', 'Dashboards');
    await user.click(r);
    fireEvent.keyDown(r, { key: 'c', ctrlKey: true });
    await user.dblClick(r);
    await screen.findByRole('grid', { name: 'Files in Dashboards' });
    fireEvent.keyDown(row('Dashboards', 'Customer Map'), { key: 'v', ctrlKey: true });
    expect(await screen.findByText(/can't be pasted into itself/)).toBeInTheDocument();
  });
});

describe('Context menu (FIL-24), Edit (FIL-19) and Open in new window (FIL-17)', () => {
  it('opens on right-click in the classic order, and on Shift+F10', async () => {
    await openFolder(DASH, 'Dashboards');
    fireEvent.contextMenu(row('Dashboards', 'Territory Sales'), { clientX: 200, clientY: 200 });
    const menu = await screen.findByRole('menu', { name: 'Actions' });
    expect(within(menu).getAllByRole('menuitem').map((i) => i.textContent)).toEqual([
      'Open',
      'Open in new window',
      'Edit',
      'Cut',
      'Copy',
      'Paste',
      'Rename',
      'Move to trash',
      'Download Territory Sales as .zip',
      'Share',
      'Add to favorites',
      'Properties',
    ]);
    expect(row('Dashboards', 'Territory Sales')).toHaveAttribute('aria-selected', 'true');
    fireEvent.keyDown(menu, { key: 'Escape' });
    await waitFor(() => expect(screen.queryByRole('menu', { name: 'Actions' })).not.toBeInTheDocument());

    fireEvent.keyDown(row('Dashboards', 'Customer Map'), { key: 'F10', shiftKey: true });
    expect(await screen.findByRole('menu', { name: 'Actions' })).toBeInTheDocument();
  });

  it("opens a dashboard in its editor with Edit, and a plugin's page in a new window", async () => {
    const user = userEvent.setup();
    const open = vi.spyOn(window, 'open').mockReturnValue(null);
    const { router } = await openFolder(DASH, 'Dashboards', createFixtureRepoSource());
    fireEvent.contextMenu(row('Dashboards', 'Territory Sales'), { clientX: 10, clientY: 10 });
    await user.click(await screen.findByRole('menuitem', { name: 'Open in new window' }));
    expect(open).toHaveBeenCalledWith(expect.stringMatching(/Territory%20Sales\.wcdf\/generatedContent$/), '_blank', 'noopener');

    fireEvent.contextMenu(row('Dashboards', 'Territory Sales'), { clientX: 10, clientY: 10 });
    await user.click(await screen.findByRole('menuitem', { name: 'Edit' }));
    await waitFor(() => expect(router.state.location.search).toMatchObject({ path: `${DASH}/Territory Sales.wcdf`, edit: true }));
    await waitFor(() => expect(document.querySelector('iframe[title="Territory Sales"]')).toHaveAttribute('src', expect.stringMatching(/wcdf\.edit$/)));
  });
});
