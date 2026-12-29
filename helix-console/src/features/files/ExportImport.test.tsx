/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { afterEach, describe, expect, it, vi } from 'vitest';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderApp } from '../../test/render-app';
import { createFixtureRepoSource } from '../../api/mock/repo-fixture';
import { downloadItemsUrl, downloadUrl, httpRepoSource, interpretImportResponse, MAX_DOWNLOAD_URL_LENGTH } from '../../api/repo';

const REPORTS = '/files?path=/public/Steel Wheels/Reports';

function row(title: string) {
  return within(screen.getByRole('grid', { name: 'Files in Reports' })).getByText(title).closest('[role="row"]') as HTMLElement;
}

/** Records the links the page "clicks" to download, instead of jsdom navigating. */
function captureDownloads() {
  const hrefs: string[] = [];
  vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(function (this: HTMLAnchorElement) {
    hrefs.push(this.getAttribute('href') ?? '');
  });
  return hrefs;
}

afterEach(() => vi.restoreAllMocks());

describe('Download (export)', () => {
  // CWBA-480: several selected items as one zip
  async function selectTwo(user: ReturnType<typeof userEvent.setup>) {
    await screen.findByRole('grid', { name: 'Files in Reports' });
    await user.click(row('Inventory List'));
    await user.keyboard('{Control>}');
    await user.click(row('Top Customers'));
    await user.keyboard('{/Control}');
    expect(screen.getByText('2 selected')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'More actions' }));
  }

  it('downloads several selected items as one zip, after the server agrees', async () => {
    const user = userEvent.setup();
    const hrefs = captureDownloads();
    await renderApp(REPORTS);
    await selectTwo(user);
    await user.click(await screen.findByRole('menuitem', { name: 'Download 2 items as .zip' }));

    await waitFor(() => expect(hrefs).toEqual([downloadItemsUrl('/public/Steel Wheels/Reports', ['Inventory List.prpt', 'Top Customers.prpt'])]));
    expect(hrefs[0]).toBe(
      '/pentaho/api/repo/files/%3Apublic%3ASteel%20Wheels%3AReports/download-items?name=Inventory%20List.prpt&name=Top%20Customers.prpt',
    );
    expect(await screen.findByText('Downloading "Reports.zip"')).toBeInTheDocument();
  });

  it('says how big the items are when they pass the limit, and downloads nothing', async () => {
    const user = userEvent.setup();
    const hrefs = captureDownloads();
    await renderApp(REPORTS, createFixtureRepoSource({ downloadLimit: { size: 3 * 1024 * 1024, limit: 2 * 1024 * 1024 } }));
    await selectTwo(user);
    await user.click(await screen.findByRole('menuitem', { name: 'Download 2 items as .zip' }));

    expect(await screen.findByText('These items hold 3 MB, over the 2 MB limit. Select fewer.')).toBeInTheDocument();
    expect(hrefs).toEqual([]);
  });

  it("says so when one of the items may not be downloaded, and downloads nothing", async () => {
    const user = userEvent.setup();
    const hrefs = captureDownloads();
    // the folder may be downloaded, one of the two items may not
    await renderApp(REPORTS, createFixtureRepoSource({ noDownload: ['/public/Steel Wheels/Reports/Top Customers.prpt'] }));
    await selectTwo(user);
    await user.click(await screen.findByRole('menuitem', { name: 'Download 2 items as .zip' }));

    expect(await screen.findByText("You don't have permission to download this")).toBeInTheDocument();
    expect(hrefs).toEqual([]);
  });

  it('says plainly when one of the items is gone or can no longer be opened, and downloads nothing (CWBA-1063)', async () => {
    const user = userEvent.setup();
    const hrefs = captureDownloads();
    await renderApp(REPORTS, createFixtureRepoSource({ goneOnDownload: ['/public/Steel Wheels/Reports/Top Customers.prpt'] }));
    await selectTwo(user);
    await user.click(await screen.findByRole('menuitem', { name: 'Download 2 items as .zip' }));

    expect(await screen.findByText("One of these items is gone, or you can't open it any more. Refresh the folder and try again.")).toBeInTheDocument();
    expect(screen.queryByText(/Couldn't start the download/)).not.toBeInTheDocument();
    expect(hrefs).toEqual([]);
  });

  it('offers the zip only while its address stays short enough', () => {
    const short = downloadItemsUrl('/home/admin', ['a.prpt', 'b.prpt']);
    expect(short.length).toBeLessThan(MAX_DOWNLOAD_URL_LENGTH);
    // 200 names of 40 characters: well over 6 KB once encoded
    const names = Array.from({ length: 200 }, (_, i) => `Quarterly sales report number ${String(i).padStart(4, '0')}.prpt`);
    expect(downloadItemsUrl('/home/admin', names).length).toBeGreaterThan(MAX_DOWNLOAD_URL_LENGTH);
  });

  it('downloads the selected file as itself', async () => {
    const user = userEvent.setup();
    const hrefs = captureDownloads();
    await renderApp(REPORTS);
    await screen.findByRole('grid', { name: 'Files in Reports' });

    await user.click(row('Inventory List'));
    await user.click(screen.getByRole('button', { name: 'More actions' }));
    // a file comes as itself; only a folder (or the export screen) makes a .zip with a manifest
    await user.click(await screen.findByRole('menuitem', { name: 'Download' }));

    expect(hrefs).toEqual([downloadUrl('/public/Steel Wheels/Reports/Inventory List.prpt', { zip: false })]);
    expect(hrefs[0]).toBe('/pentaho/api/repo/files/%3Apublic%3ASteel%20Wheels%3AReports%3AInventory%20List.prpt/download?withManifest=false');
    expect(await screen.findByText('Downloading "Inventory List.prpt"')).toBeInTheDocument();
  });

  it('downloads the folder being browsed when nothing is selected', async () => {
    const user = userEvent.setup();
    const hrefs = captureDownloads();
    await renderApp(REPORTS);
    await screen.findByRole('grid', { name: 'Files in Reports' });

    await user.click(screen.getByRole('button', { name: 'More actions' }));
    const item = await screen.findByRole('menuitem', { name: 'Download this folder as .zip' });
    await waitFor(() => expect(item).not.toHaveAttribute('aria-disabled'));
    await user.click(item);
    expect(hrefs).toEqual([downloadUrl('/public/Steel Wheels/Reports')]);
  });

  it('keeps Download off, with the reason, when the server says no', async () => {
    const user = userEvent.setup();
    const hrefs = captureDownloads();
    await renderApp(REPORTS, createFixtureRepoSource({ noDownload: ['/public/Steel Wheels'] }));
    await screen.findByRole('grid', { name: 'Files in Reports' });

    await user.click(screen.getByRole('button', { name: 'More actions' }));
    const item = await screen.findByRole('menuitem', { name: 'Download this folder as .zip' });
    await waitFor(() => expect(item).toHaveAttribute('title', "You don't have permission to download this"));
    expect(item).toHaveAttribute('aria-disabled', 'true');
    await user.click(item);
    expect(hrefs).toEqual([]);
  });
});

async function openUpload(user: ReturnType<typeof userEvent.setup>) {
  await user.click(screen.getByRole('button', { name: /^New/ }));
  await user.click(screen.getByRole('menuitem', { name: 'Upload files' }));
  return screen.findByRole('dialog', { name: 'Upload files' });
}

describe('Upload of an exported .zip (import)', () => {
  it('offers the archive options only for a .zip, and sends them', async () => {
    const user = userEvent.setup();
    const source = createFixtureRepoSource();
    await renderApp(REPORTS, source);
    await screen.findByRole('grid', { name: 'Files in Reports' });
    const dialog = await openUpload(user);

    await user.upload(within(dialog).getByLabelText(/Drop files here/), [new File(['PK'], 'Quarterly.prpt')]);
    expect(within(dialog).queryByRole('group', { name: /downloaded from Helix/ })).not.toBeInTheDocument();

    await user.upload(within(dialog).getByLabelText(/Drop files here/), [new File(['PK'], 'Reports.zip', { type: 'application/zip' })]);
    const group = within(dialog).getByRole('group', { name: 'When uploading a .zip downloaded from Helix' });
    await user.click(within(group).getByLabelText('Use the permissions saved in the .zip'));
    await user.click(within(dialog).getByRole('button', { name: 'Upload 2 files' }));

    await screen.findByText('Uploaded 2 files');
    expect(source.uploads).toEqual([
      { folder: '/public/Steel Wheels/Reports', names: ['Quarterly.prpt', 'Reports.zip'], overwrite: false, archivePermissions: true, archiveOwner: false, charset: 'UTF-8', logLevel: 'ERROR' },
    ]);
  });

  it('sends the character encoding and import log level chosen under More import options (CWBA-25)', async () => {
    const user = userEvent.setup();
    const source = createFixtureRepoSource();
    await renderApp(REPORTS, source);
    await screen.findByRole('grid', { name: 'Files in Reports' });
    const dialog = await openUpload(user);
    await user.upload(within(dialog).getByLabelText(/Drop files here/), [new File(['PK'], 'Ventes.zip', { type: 'application/zip' })]);
    await user.click(within(dialog).getByText('More import options'));
    await user.selectOptions(within(dialog).getByLabelText('Character encoding'), 'ISO-8859-1');
    await user.selectOptions(within(dialog).getByLabelText('Import log'), 'Each file imported');
    await user.click(within(dialog).getByRole('button', { name: 'Upload' }));
    await screen.findByText(/Uploaded/);
    expect(source.uploads[0]).toMatchObject({ charset: 'ISO-8859-1', logLevel: 'INFO' });
  });

  it('shows the server’s import log, sandboxed, when an import fails', async () => {
    const user = userEvent.setup();
    await renderApp(REPORTS);
    await screen.findByRole('grid', { name: 'Files in Reports' });
    const dialog = await openUpload(user);

    await user.upload(within(dialog).getByLabelText(/Drop files here/), [new File(['PK'], 'broken.zip', { type: 'application/zip' })]);
    await user.click(within(dialog).getByRole('button', { name: 'Upload' }));
    await user.click(await within(dialog).findByRole('button', { name: 'Show the server’s import log' }));

    const frame = within(dialog).getByTitle('Import log');
    expect(frame).toHaveAttribute('sandbox', '');
    expect(frame.getAttribute('srcdoc')).toContain('ZipException');
  });
});

describe('import and export requests', () => {
  it('maps the archive options onto the import form fields', async () => {
    let sent: FormData | undefined;
    vi.spyOn(globalThis, 'fetch').mockImplementation(async (input, init) => {
      if (String(input).includes('/csrf/token')) return new Response(null, { status: 204 });
      sent = init?.body as FormData;
      return new Response('<html><title>Repository Import Log</title></html>', { status: 200 });
    });
    const file = new File(['PK'], 'Ventes été.zip');

    expect(await httpRepoSource.upload('/public', [file], { overwrite: true, archivePermissions: true, archiveOwner: true })).toEqual({ ok: true });
    expect(sent?.get('retainOwnership')).toBe('false');
    expect(sent?.get('applyAclPermissions')).toBe('true');
    expect(sent?.get('overwriteAclPermissions')).toBe('true');
    expect(sent?.get('overwriteFile')).toBe('true');
    expect(sent?.get('fileNameOverride')).toBe(encodeURIComponent('Ventes été.zip'));
    // Defaults as the server's: UTF-8 and errors only.
    expect(sent?.get('charSet')).toBe('UTF-8');
    expect(sent?.get('logLevel')).toBe('ERROR');

    await httpRepoSource.upload('/public', [file], { overwrite: false, archivePermissions: false, archiveOwner: false, charset: 'windows-1252', logLevel: 'DEBUG' });
    expect(sent?.get('retainOwnership')).toBe('true');
    expect(sent?.get('charSet')).toBe('windows-1252');
    expect(sent?.get('logLevel')).toBe('DEBUG');
    expect(sent?.get('applyAclPermissions')).toBe('false');
  });

  it('reads canDownload as plain text', async () => {
    const urls: string[] = [];
    vi.spyOn(globalThis, 'fetch').mockImplementation(async (input) => {
      urls.push(String(input));
      return new Response(urls.length === 1 ? 'true' : 'false', { status: 200 });
    });
    expect(await httpRepoSource.canDownload('/home/suzy')).toBe(true);
    expect(await httpRepoSource.canDownload('/public')).toBe(false);
    expect(urls[0]).toContain('/repo/files/canDownload?dirPath=%2Fhome%2Fsuzy');
  });

  it('keeps the HTML log with a failed import, but not with a refused type', () => {
    const log = '<html><body>org.pentaho.platform.api.repository2.unified.UnifiedRepositoryAccessDeniedException</body></html>';
    expect(interpretImportResponse(log)).toMatchObject({ ok: false, problem: "You don't have permission to upload here.", log });
    expect(interpretImportResponse('INVALID_MIME_TYPE').log).toBeUndefined();
  });
});
