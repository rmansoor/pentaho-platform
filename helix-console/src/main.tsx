/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { StrictMode } from 'react';
import { createRoot } from 'react-dom/client';
import { RouterProvider } from '@tanstack/react-router';
import '@fontsource-variable/plus-jakarta-sans';
import '@fontsource-variable/jetbrains-mono';
import './styles.css';
import { router } from './app/router';
import { AppProviders, createQueryClient } from './app/providers';
import { httpRepoSource } from './api/repo';
import { setFeatureLoader } from './api/server-features';
import { httpSchedulerSource } from './api/scheduler';
import { httpDataSourceSource } from './api/datasources';
import { httpAdminSource } from './api/admin';
import { httpDatasetSource } from './api/datasets';
import { httpPluginMenuSource } from './api/plugin-menu';
import { applyLanguage } from './i18n';
import { fetchServerLocale } from './i18n/server';
import { applyStoredAppearance } from './shell/appearance';

// This browser's last theme and density, before anything renders; the user's own comes from the server after.
applyStoredAppearance();

// `npm run dev:mock` swaps the server for sample data; never part of a production build.
const mock = import.meta.env.DEV && import.meta.env.VITE_MOCK_API === 'true';
// The scrolling budget (quality/scroll.gate.ts) asks for a 10,000-item folder this way; sample data only.
const largeFolderFiles = mock ? Number(localStorage.getItem('helix.sample.largeFolder') ?? 0) : 0;
// CWBA-1379: a question about a server feature waits for the bootstrap (shared with the session query).
if (!mock) setFeatureLoader(() => httpRepoSource.getSession());
const repoSource = mock
  ? (await import('./api/mock/repo-fixture')).createFixtureRepoSource({
      delayMs: 250,
      ...(largeFolderFiles > 0 ? { largeFolder: { name: 'Ten thousand', files: largeFolderFiles } } : {}),
    })
  : httpRepoSource;
const schedulerSource = mock ? (await import('./api/mock/scheduler-fixture')).createFixtureSchedulerSource() : httpSchedulerSource;
const dataSourceSource = mock ? (await import('./api/mock/datasource-fixture')).createFixtureDataSourceSource() : httpDataSourceSource;
const datasetSource = mock ? (await import('./api/mock/dataset-fixture')).createFixtureDatasetSource(undefined, { delayMs: 250 }) : httpDatasetSource;
const adminSource = mock ? (await import('./api/mock/admin-fixture')).createFixtureAdminSource() : httpAdminSource;
const pluginMenuSource = mock
  ? await import('./api/mock/plugin-menu-fixture').then((m) => m.createFixturePluginMenuSource([...m.SAMPLE_OVERLAYS, ...m.EXTENSION_OVERLAYS]))
  : httpPluginMenuSource;

// The user's Pentaho locale picks the language; without a server (mock mode), the browser's.
await applyLanguage((mock ? null : await fetchServerLocale()) ?? navigator.language);

const container = document.getElementById('root');
if (!container) throw new Error('Missing #root element');

createRoot(container).render(
  <StrictMode>
    <AppProviders queryClient={createQueryClient()} repoSource={repoSource} schedulerSource={schedulerSource} dataSourceSource={dataSourceSource} adminSource={adminSource} datasetSource={datasetSource} pluginMenuSource={pluginMenuSource}>
      <RouterProvider router={router} />
    </AppProviders>
  </StrictMode>,
);
