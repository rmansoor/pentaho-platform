/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import type { ReactNode } from 'react';
import { Toaster } from '@helix/ui';
import { TraySourceProvider, httpTraySource, type TraySource } from './api/tray';
import { TrayPage } from './tray/TrayPage';

export function createQueryClient() {
  return new QueryClient({ defaultOptions: { queries: { retry: 1, refetchOnWindowFocus: false } } });
}

export function AppProviders({ queryClient, traySource = httpTraySource, children }: { queryClient: QueryClient; traySource?: TraySource; children: ReactNode }) {
  return (
    <QueryClientProvider client={queryClient}>
      <TraySourceProvider source={traySource}>{children}</TraySourceProvider>
    </QueryClientProvider>
  );
}

/** The whole page. Inside the console's Administration frame it has no heading of its own (the tab names it). */
export function App() {
  return (
    <main className="p-1 pb-4">
      <TrayPage />
      <Toaster />
    </main>
  );
}
