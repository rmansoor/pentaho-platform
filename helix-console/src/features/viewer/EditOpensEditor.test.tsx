/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { beforeEach, describe, expect, it, vi } from 'vitest';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderApp } from '../../test/render-app';
import { createFixtureRepoSource } from '../../api/mock/repo-fixture';
import { openUrl } from '../../api/repo';
import { pipelineRuns } from '../../api/pipeline-runs';

/*
 * CWBA-372: Edit opens the editor each new content type registers (plugin.xml EDIT, read by
 * parseEditors): Studio Analysis (.xview, xview.edit), Studio Report (.xtable, xtable.edit), Studio
 * Dashboard (.xboard, xboard.edit) and Pipelines (.ktr/.kjb, ktr.edit/kjb.edit).
 */

const REPORTS = '/public/Steel Wheels/Reports';
const DI = '/public/Steel Wheels/Data Integration';
const CDE = '/public/Steel Wheels/Dashboards/Territory Sales.wcdf';
const TYPES = [
  { file: `${REPORTS}/Margins.xview`, title: 'Margins', editor: 'xview.edit', view: 'xview.view' },
  { file: `${REPORTS}/Orders table.xtable`, title: 'Orders table', editor: 'xtable.edit', view: 'xtable.view' },
  { file: `${REPORTS}/Sales board.xboard`, title: 'Sales board', editor: 'xboard.edit', view: 'xboard.view' },
  { file: `${DI}/Load orders.ktr`, title: 'Load orders', editor: 'ktr.edit', view: 'viewer' },
  { file: `${DI}/Nightly refresh.kjb`, title: 'Nightly refresh', editor: 'kjb.edit', view: 'viewer' },
] as const;

const src = (file: string, perspective: string) => openUrl(file, perspective);

async function withStudioContent(options: Parameters<typeof createFixtureRepoSource>[0] = {}) {
  const source = createFixtureRepoSource(options);
  const files = ['Margins.xview', 'Orders table.xtable', 'Sales board.xboard'].map((n) => new File(['x'], n));
  await source.upload(REPORTS, files, { overwrite: false, archivePermissions: false, archiveOwner: false });
  return source;
}

const frame = (title: string) => document.querySelector<HTMLIFrameElement>(`iframe[title="${title}"]`);

describe('Edit opens the editor (CWBA-372)', () => {
  // Transformations and jobs run in the server here, so the viewer shows the plugin's page (CWDI-326).
  beforeEach(() => {
    vi.spyOn(pipelineRuns, 'status').mockResolvedValue({ enabled: false, ready: false });
  });

  it.each(TYPES)('from the row menu: $title opens in $editor', async ({ file, title, editor }) => {
    const user = userEvent.setup();
    const folder = file.slice(0, file.lastIndexOf('/'));
    await renderApp(`/files?path=${folder}`, await withStudioContent());
    await screen.findByRole('grid', { name: /^Files in/ });
    await user.click(screen.getByRole('button', { name: `Actions for ${title}` }));
    const menu = await screen.findByRole('menu');
    await user.click(await within(menu).findByRole('menuitem', { name: 'Edit' }));
    await waitFor(() => expect(frame(title)).toHaveAttribute('src', src(file, editor)));
    // the tool's own View/Edit takes it from here: the console adds no second Edit or Save (CWBA-780)
    expect(screen.queryByRole('toolbar', { name: 'Content' })).not.toBeInTheDocument();
  });

  // Pipelines open in the server's viewer, so the console's Edit is the way into the designer.
  it.each(TYPES.filter((type) => type.view === 'viewer'))("from the viewer's Edit: $title switches to $editor in the same frame", async ({ file, title, editor, view }) => {
    const user = userEvent.setup();
    await renderApp(`/view?path=${file}`, await withStudioContent());
    await waitFor(() => expect(frame(title)).toHaveAttribute('src', src(file, view)));
    await user.click(await screen.findByRole('button', { name: 'Edit' }));
    await waitFor(() => expect(frame(title)).toHaveAttribute('src', src(file, editor)));
  });

  it('offers no Edit to someone who may only read, and opens a link to edit as a view', async () => {
    const user = userEvent.setup();
    const readOnly = () => withStudioContent({ readOnlyFolders: [REPORTS] });
    await renderApp(`/files?path=${REPORTS}`, await readOnly());
    await screen.findByRole('grid', { name: /^Files in/ });
    await user.click(screen.getByRole('button', { name: 'Actions for Margins' }));
    const menu = await screen.findByRole('menu');
    await waitFor(() => expect(within(menu).queryByText('Checking your permissions…')).not.toBeInTheDocument());
    expect(within(menu).queryByRole('menuitem', { name: 'Edit' })).not.toBeInTheDocument();

    const viewer = await renderApp(`/view?path=${REPORTS}/Margins.xview&edit=true`, await readOnly());
    await waitFor(() => expect(frame('Margins')).toHaveAttribute('src', src(`${REPORTS}/Margins.xview`, 'xview.view')));
    expect(screen.queryByRole('button', { name: 'Edit' })).not.toBeInTheDocument();
    void viewer;
  });

  // Studio tools have their own View/Edit (CWBA-780); the console's Edit, and its question, stay for other editors.
  it('asks before leaving the editor; Keep editing stays in it', async () => {
    const user = userEvent.setup();
    const file = CDE;
    await renderApp(`/view?path=${file}&edit=true`);
    await waitFor(() => expect(frame('Territory Sales')).toHaveAttribute('src', src(file, 'wcdf.edit')));
    await user.click(await screen.findByRole('button', { name: 'Edit' }));
    const ask = await screen.findByRole('dialog', { name: 'Leave the editor?' });
    await user.click(within(ask).getByRole('button', { name: 'Keep editing' }));
    expect(frame('Territory Sales')).toHaveAttribute('src', src(file, 'wcdf.edit'));
    expect(screen.getByRole('button', { name: 'Edit' })).toHaveAttribute('aria-pressed', 'true');
  });

  it("doesn't ask when the editor says nothing is unsaved", async () => {
    const user = userEvent.setup();
    const file = CDE;
    await renderApp(`/view?path=${file}&edit=true`);
    await waitFor(() => expect(frame('Territory Sales')).toHaveAttribute('src', src(file, 'wcdf.edit')));
    (frame('Territory Sales')!.contentWindow as Window & { hasUnsavedChanges?: () => boolean }).hasUnsavedChanges = () => false;
    await user.click(await screen.findByRole('button', { name: 'Edit' }));
    await waitFor(() => expect(frame('Territory Sales')).toHaveAttribute('src', src(file, 'generatedContent')));
    expect(screen.queryByRole('dialog', { name: 'Leave the editor?' })).not.toBeInTheDocument();
  });
});
