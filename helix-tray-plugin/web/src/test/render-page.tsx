/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { act, render } from '@testing-library/react';
import { App, AppProviders, createQueryClient } from '../App';
import type { TraySource } from '../api/tray';

/** Renders the Tray page backed by `traySource`. */
export async function renderPage(traySource: TraySource) {
  const queryClient = createQueryClient();
  queryClient.setDefaultOptions({ queries: { retry: false, staleTime: Infinity } });
  await act(async () => {
    render(
      <AppProviders queryClient={queryClient} traySource={traySource}>
        <App />
      </AppProviders>,
    );
  });
}
