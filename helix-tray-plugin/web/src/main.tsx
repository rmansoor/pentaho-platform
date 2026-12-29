/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { StrictMode } from 'react';
import { createRoot } from 'react-dom/client';
import '@fontsource-variable/plus-jakarta-sans';
import '@fontsource-variable/jetbrains-mono';
import './index.css';
import { App, AppProviders, createQueryClient } from './App';
import { httpTraySource } from './api/tray';
import { applyLanguage } from './i18n';
import { fetchServerLocale } from './i18n/server';

// `npm run dev:mock`: sample data, no server.
const mock = import.meta.env.DEV && import.meta.env.VITE_MOCK_API === 'true';
const traySource = mock ? (await import('./api/mock/tray-fixture')).createFixtureTraySource({ delayMs: 250 }) : httpTraySource;

// The user's Pentaho locale, as the console reads it; without a server (mock mode), the browser's.
await applyLanguage((mock ? null : await fetchServerLocale()) ?? navigator.language);

const container = document.getElementById('root');
if (!container) throw new Error('Missing #root element');

createRoot(container).render(
  <StrictMode>
    <AppProviders queryClient={createQueryClient()} traySource={traySource}>
      <App />
    </AppProviders>
  </StrictMode>,
);
