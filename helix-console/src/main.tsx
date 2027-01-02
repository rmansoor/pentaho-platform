/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { StrictMode } from 'react';
import { prefetchWhenIdle } from './app/lazy-pages';
import { createRoot } from 'react-dom/client';
import { RouterProvider } from '@tanstack/react-router';
import '@fontsource-variable/plus-jakarta-sans';
import '@fontsource-variable/jetbrains-mono';
import './styles.css';
import { router } from './app/router';
import { AppProviders, createQueryClient } from './app/providers';
import { httpRepoSource } from './api/repo';
import { httpSchedulerSource } from './api/scheduler';
import { httpDataSourceSource } from './api/datasources';
import { httpAdminSource } from './api/admin';
import { httpDatasetSource } from './api/datasets';
import { httpPluginMenuSource } from './api/plugin-menu';
import { applyLanguage } from './i18n';
import { startLocale } from './i18n/languages';
import { fetchServerLocale } from './i18n/server';
import { applyStoredAppearance } from './shell/appearance';
import { httpBrandSource, loadBrand } from './api/brand';
import { applyBrand } from './shell/brand';

// This browser's last theme and density, before anything renders; the user's own comes from the server after.
applyStoredAppearance();

// `npm run dev:mock` swaps the server for sample data; never part of a production build.
const mock = import.meta.env.DEV && import.meta.env.VITE_MOCK_API === 'true';
// The scrolling budget (quality/scroll.gate.ts) asks for a 10,000-item folder this way; sample data only.
const largeFolderFiles = mock ? Number(localStorage.getItem('helix.sample.largeFolder') ?? 0) : 0;
const repoSource = mock
  ? (await import('./api/mock/repo-fixture')).createFixtureRepoSource({
      delayMs: 250,
      ...(largeFolderFiles > 0 ? { largeFolder: { name: 'Ten thousand', files: largeFolderFiles } } : {}),
    })
  : httpRepoSource;
const schedulerSource = mock ? (await import('./api/mock/scheduler-fixture')).createFixtureSchedulerSource() : httpSchedulerSource;
const dataSourceSource = mock ? (await import('./api/mock/datasource-fixture')).createFixtureDataSourceSource() : httpDataSourceSource;
const datasetSource = mock ? (await import('./api/mock/dataset-fixture')).createFixtureDatasetSource(undefined, { delayMs: 250 }) : httpDatasetSource;
// the mock app is a demo server with the three samples packages installed (CWBA-1123: Sample users… is offered)
const adminSource = mock
  ? await import('./api/mock/admin-fixture').then((m) => m.createFixtureAdminSource({ samplePackages: m.DEMO_SAMPLE_PACKAGES }))
  : httpAdminSource;
const pluginMenuSource = mock
  ? await import('./api/mock/plugin-menu-fixture').then((m) => m.createFixturePluginMenuSource([...m.SAMPLE_OVERLAYS, ...m.EXTENSION_OVERLAYS]))
  : httpPluginMenuSource;
// The brand (CWBA-1487), asked for while the language loads; sample data can show a sample pack
// (localStorage helix.sample.brand = "acme-analytics" or "lakeside-health").
const brandSource = mock
  ? (await import('./api/mock/brand-fixture')).createFixtureBrandSource(localStorage.getItem('helix.sample.brand'))
  : httpBrandSource;
const brandLoading = loadBrand(brandSource);
if (mock) (await import('./api/mock/brand-admin-fixture')).installFixtureBrandAdmin();

// The user's saved language, else this browser's (CWBA-1457: the server answers in that order; startLocale has the rest).
await applyLanguage(startLocale(mock ? null : await fetchServerLocale(), navigator.languages?.length ? navigator.languages : [navigator.language]));

const container = document.getElementById('root');
if (!container) throw new Error('Missing #root element');
// The brand's name and logos before the first render, so nothing shows Helix first.
applyBrand(await brandLoading, document, brandSource.css);

createRoot(container).render(
  <StrictMode>
    <AppProviders queryClient={createQueryClient()} repoSource={repoSource} schedulerSource={schedulerSource} dataSourceSource={dataSourceSource} adminSource={adminSource} datasetSource={datasetSource} pluginMenuSource={pluginMenuSource}>
      <RouterProvider router={router} />
    </AppProviders>
  </StrictMode>,
);

// The Files page is not in the first download (CWBA-1520): fetch it once Home has been drawn and the browser is idle.
prefetchWhenIdle();
