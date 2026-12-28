/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it } from 'vitest';
import { fireEvent, screen, waitFor } from '@testing-library/react';
import { createFixtureTraySource } from '../api/mock/tray-fixture';
import { ApiError } from '../api/http';
import { renderPage } from '../test/render-page';

describe('Where pipelines run (CWDI-327)', () => {
  it('shows the notice until an administrator chooses, then saves the choice', async () => {
    await renderPage(createFixtureTraySource({ mode: 'empty' }));
    expect(await screen.findByText('Not chosen yet')).toBeTruthy();
    expect(screen.getByText(/Since this upgrade, pipelines run only on workers/)).toBeTruthy();
    // CWDI-327: not set means only on workers
    const workersOnly = screen.getByRole('radio', { name: /Only on workers/ }) as HTMLInputElement;
    expect(workersOnly.checked).toBe(true);

    fireEvent.click(screen.getByRole('radio', { name: /Inside this server and on workers/ }));
    fireEvent.click(screen.getByRole('button', { name: 'Save' }));
    expect(await screen.findByText('Saved. It counts from now on.')).toBeTruthy();
    await waitFor(() => expect(screen.queryByText('Not chosen yet')).toBeNull());
    expect((screen.getByRole('radio', { name: /Inside this server and on workers/ }) as HTMLInputElement).checked).toBe(true);
    expect((screen.getByRole('button', { name: 'Save' }) as HTMLButtonElement).disabled).toBe(true);
  });

  it('says who may change it to somebody who may not', async () => {
    const source = createFixtureTraySource({ mode: 'empty' });
    source.getRunsInServer = async () => {
      throw new ApiError(403, '/pentaho/api/pipeline-runs/server-runs', 'Only an administrator can see or change this.');
    };
    await renderPage(source);
    expect(await screen.findByText(/Only an administrator with “Administer Security”/)).toBeTruthy();
    expect(screen.queryByRole('radio')).toBeNull();
  });
});
