/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it } from 'vitest';
import { fireEvent, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderApp } from '../../test/render-app';
import { createFixtureRepoSource } from '../../api/mock/repo-fixture';
import { importRefusals, interpretImportResponse } from '../../api/repo';

const report = (name: string) => new File(['PK...'], name, { type: 'application/zip' });

async function openUpload(user: ReturnType<typeof userEvent.setup>) {
  await user.click(screen.getByRole('button', { name: /^New/ }));
  await user.click(screen.getByRole('menuitem', { name: 'Upload files' }));
  return screen.findByRole('dialog', { name: 'Upload files' });
}

describe('Upload', () => {
  it('uploads chosen files into the folder being browsed', async () => {
    const user = userEvent.setup();
    await renderApp('/files?path=/public/Steel Wheels/Reports', createFixtureRepoSource());
    await screen.findByRole('grid', { name: 'Files in Reports' });

    const dialog = await openUpload(user);
    expect(dialog).toHaveTextContent('To Public / Steel Wheels / Reports');
    expect(within(dialog).getByRole('button', { name: 'Upload' })).toHaveAttribute('aria-disabled', 'true');

    await user.upload(within(dialog).getByLabelText(/Drop files here/), [report('Quarterly.prpt'), report('Annual.prpt')]);
    expect(within(within(dialog).getByRole('list', { name: 'Files to upload' })).getAllByRole('listitem')).toHaveLength(2);
    await user.click(within(dialog).getByRole('button', { name: 'Remove Annual.prpt' }));
    await user.click(within(dialog).getByRole('button', { name: 'Upload' }));

    expect(await screen.findByText('Uploaded "Quarterly.prpt"')).toBeInTheDocument();
    await waitFor(() => expect(within(screen.getByRole('grid', { name: 'Files in Reports' })).getByText('Quarterly')).toBeInTheDocument());
  });

  it('explains when the server refuses the file type and keeps the dialog open', async () => {
    const user = userEvent.setup();
    // a server from before CWBA-1019 can't list its types, so the dialog sends the file and the server refuses it
    await renderApp('/files?path=/public/Steel Wheels/Reports', createFixtureRepoSource({ importExtensions: null }));
    await screen.findByRole('grid', { name: 'Files in Reports' });
    const dialog = await openUpload(user);

    await user.upload(within(dialog).getByLabelText(/Drop files here/), [new File(['hi'], 'notes.txt', { type: 'text/plain' })]);
    await user.click(within(dialog).getByRole('button', { name: 'Upload' }));
    expect(await screen.findByText("That type of file can't be stored in the repository.")).toBeInTheDocument();
    expect(screen.getByRole('dialog', { name: 'Upload files' })).toBeInTheDocument();
  });

  it('opens with dropped files when files are dragged onto Files', async () => {
    await renderApp('/files?path=/public/Steel Wheels/Reports');
    const grid = await screen.findByRole('grid', { name: 'Files in Reports' });
    const file = report('Dropped.prpt');
    fireEvent.drop(grid, { dataTransfer: { files: [file], types: ['Files'] } });

    const dialog = await screen.findByRole('dialog', { name: 'Upload files' });
    expect(await within(dialog).findByText('Dropped.prpt')).toBeInTheDocument();
  });
});

describe('interpretImportResponse', () => {
  it('reads the 200-for-everything import responses', () => {
    expect(interpretImportResponse('<html><title>Repository Import Log</title>...</html>')).toEqual({ ok: true });
    expect(interpretImportResponse('INVALID_MIME_TYPE').ok).toBe(false);
    expect(interpretImportResponse('<html>java.lang.NullPointerException ...</html>').problem).toMatch(/could not import/);
  });

  /** A row of the server's HTML import log (RepositoryImportHTMLLayout), with the refusal mark of CWBA-1416 or not. */
  const row = (file: string, message: string, refusal: boolean, exception = 'org.pentaho.platform.plugin.services.importer.PlatformImportException') =>
    `<tr>\n<td title="importFile">${file}</td>\n<td title="Level"><font color="#993300"><strong>ERROR</strong></font></td>\n`
    + `<td title="Message"${refusal ? ' class="import-refusal"' : ''}>${message}</td>\n</tr>\n`
    + '<tr><td bgcolor="#EEEEEE" style="font-size : smaller;" colspan="6" title="Mapped Diagnostic Context">MDC: {sessionId=abc}</td></tr>\n'
    + `<tr><td bgcolor="#993300" style="color:White; font-size : xx-small;" colspan="6">${exception}: ${message}\n<br>&nbsp;&nbsp;&nbsp;&nbsp;at x.y(Z.java:1)\n</td></tr>\n`;
  const log = (...rows: string[]) => `<!DOCTYPE HTML><html>\n<head><title>Repository Import Log</title></head><body><table>\n${rows.join('')}</table></body></html>`;
  const MONGO = 'Could not import: this file uses the MongoDB steps MongoDbInput, which Helix no longer includes. Read MongoDB data through the MongoDB connector instead.';

  it('CWBA-1416: shows the server’s own reason for a refused file, not “it may be damaged”', () => {
    const text = log(row('/public/lc-M-991/lc-M-991 mongodb.ktr', MONGO, true));
    expect(interpretImportResponse(text)).toEqual({ ok: false, problem: MONGO, log: text });
  });

  it('CWBA-1416: an internal error keeps the generic message', () => {
    const text = log(row('/public/a/broken.ktr', 'Could not import: General Error : java.lang.NullPointerException', false));
    expect(interpretImportResponse(text).problem).toBe('The server could not import the file. It may be damaged or not a valid file of its type.');
  });

  it('CWBA-1416: several refused files of a zip are named, each with its reason, once', () => {
    const rss = 'Could not import: this file uses RssInput, which Helix no longer includes (the RSS and HL7 steps were removed). Remove those steps from the file and import it again.';
    const text = log(
      row('/public/z/a.ktr', MONGO, true),
      row('/public/z/a.ktr', MONGO, true),
      row('/public/z/broken.prpt', 'Could not import: General Error : boom', false),
      row('/public/z/b &amp; c.ktr', rss, true),
    );
    expect(interpretImportResponse(text).problem).toBe(`a.ktr: ${MONGO} b & c.ktr: ${rss}`);
    // the same reason for every file reads once
    expect(interpretImportResponse(log(row('/public/z/a.ktr', MONGO, true), row('/public/z/d.ktr', MONGO, true))).problem).toBe(MONGO);
  });

  it('CWBA-1416: from a server without the mark, a refusal over missing plugins still shows its reason', () => {
    const caused = 'org.pentaho.platform.plugin.services.importer.PlatformImportException: x\n<br>&nbsp;&nbsp;&nbsp;&nbsp;at a.b(C.java:1)'
      + '\n<br>&nbsp;&nbsp;&nbsp;&nbsp;Caused by: org.pentaho.di.core.exception.KettleMissingPluginsException: missing';
    const text = log(row('/public/lc/lc mongodb.ktr', MONGO, false, caused));
    expect(interpretImportResponse(text).problem).toBe(MONGO);
    // other unmarked errors, even a PlatformImportException, keep the generic message
    const general = log(row('/public/a/b.ktr', 'Could not import: General Error : boom', false,
      'org.pentaho.platform.plugin.services.importer.PlatformImportException: x\n<br>Caused by: java.lang.IllegalStateException: boom'));
    expect(interpretImportResponse(general).problem).toMatch(/It may be damaged/);
  });

  /** A row as the server writes it since CWBA-1435: no context or stack trace rows, only the message. */
  const plainRow = (file: string, message: string, refusal: boolean, level = 'ERROR') =>
    `<tr>\n<td title="importFile">${file}</td>\n<td title="Level"><font color="#993300"><strong>${level}</strong></font></td>\n`
    + `<td title="Message"${refusal ? ' class="import-refusal"' : ''}>${message}</td>\n</tr>\n`;

  it('CWBA-1445: a refusal in a log without stack traces (CWBA-1435) is still a failure, with its reason', () => {
    const text = log(plainRow('/public/lc-M-991/lc-M-991 mongodb.ktr', MONGO, true));
    expect(text).not.toMatch(/Exception/);
    expect(interpretImportResponse(text)).toEqual({ ok: false, problem: MONGO, log: text });
  });

  it('CWBA-1445: an unmarked ERROR row without a stack trace is a failure with the generic message', () => {
    const text = log(plainRow('/public/a/broken.ktr', 'Could not import: General Error', false));
    expect(interpretImportResponse(text)).toMatchObject({ ok: false, problem: expect.stringMatching(/It may be damaged/) });
    expect(interpretImportResponse(log(plainRow('/public/a/b.ktr', 'x', false, 'FATAL'))).ok).toBe(false);
  });

  it('CWBA-1445: INFO and WARN rows alone are still a successful import', () => {
    expect(interpretImportResponse(log(plainRow('/public/a/ok.ktr', 'Imported', false, 'INFO'), plainRow('/public/a/ok.ktr', 'Note', false, 'WARN'))))
      .toEqual({ ok: true });
  });

  it('CWBA-1416: the reason is read as text, never as markup', () => {
    const text = log(row('/public/x.ktr', 'Could not import: &lt;b&gt;x&lt;/b&gt; &amp; &quot;y&quot;<br />next line', true));
    expect(importRefusals(text)).toEqual([{ file: 'x.ktr', reason: 'Could not import: <b>x</b> & "y" next line' }]);
  });
});
