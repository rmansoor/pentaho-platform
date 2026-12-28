/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it } from 'vitest';
import { fireEvent, screen, waitFor } from '@testing-library/react';
import { createFixtureTraySource } from '../api/mock/tray-fixture';
import { renderPage } from '../test/render-page';

describe('Before you switch', () => {
  it('is there before Tray is set up, and lists what the scan found', async () => {
    await renderPage(createFixtureTraySource({ mode: 'empty' }));
    fireEvent.click(await screen.findByRole('button', { name: 'Scan the repository' }));
    expect(await screen.findByText(/3 files read rows from a transformation/)).toBeTruthy();
    expect(screen.getByText(/3 more files of these kinds you may not read/)).toBeTruthy();
    expect(screen.getByText('/public/Sales/Orders by region.prpt')).toBeTruthy();
    expect(screen.getByText(/name set while it runs/)).toBeTruthy();
    expect(screen.getByText(/not found/)).toBeTruthy();
    expect(screen.getByText(/through this CDA file/)).toBeTruthy();
    expect(screen.getByText('1 file couldn’t be read')).toBeTruthy();
    expect(screen.getByText('1 file is too large to check; look at it yourself')).toBeTruthy();
    await waitFor(() => expect(screen.getByRole('button', { name: 'Scan again' })).toBeTruthy());
  });
});
