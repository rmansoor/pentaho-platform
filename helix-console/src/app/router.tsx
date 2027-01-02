/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useCallback } from 'react';
import {
  createRootRoute,
  createRoute,
  createRouter,
  lazyRouteComponent,
  Outlet,
  redirect,
  type RouterHistory,
} from '@tanstack/react-router';
import { AppShell } from '../shell/AppShell';
import { SystemState } from '../shell/SystemState';
import { SafeLinks } from '../shell/AreaGuard';
import { MapPinOff } from 'lucide-react';
import { HomePage } from '../features/home/HomePage';
import { ContentPage, FilesPage } from './lazy-pages';
import { DEFAULT_FOLDER, normalizePath } from '../features/files/paths';
import { loadTexts, t, type TextArea } from '../i18n';
import { PluginAreaPage } from '../features/plugins/PluginAreaPage';
import { tabId, useTabsStore } from '../shell/tabs-store';

/** An area's page, with the texts that aren't in the first download. */
const withTexts = <T,>(page: Promise<T>, ...areas: TextArea[]) => Promise.all([page, loadTexts(...areas)]).then(([module]) => module);

// Home is in the first download; the other areas load the first time they are opened (and are fetched ahead when a
// link to them is hovered: defaultPreload 'intent'). Files and the content page are in lazy-pages.ts, and Files is
// also fetched once the browser is idle (CWBA-1520).
const SchedulesPage = lazyRouteComponent(() => withTexts(import('../features/schedules/SchedulesPage'), 'schedules'), 'SchedulesPage');
// Its connector connections (CWBA-717) use the datasets' texts.
const DataSourcesPage = lazyRouteComponent(() => withTexts(import('../features/datasources/DataSourcesPage'), 'datasets', 'datasources'), 'DataSourcesPage');
const DatasetsPage = lazyRouteComponent(() => withTexts(import('../features/datasets/DatasetsPage'), 'datasets', 'schedules'), 'DatasetsPage');
const DatasetEditorPage = lazyRouteComponent(() => withTexts(import('../features/datasets/DatasetEditorPage'), 'datasets', 'schedules'), 'DatasetEditorPage');
// Its Settings tab has the datasets' settings.
const AdminPage = lazyRouteComponent(() => withTexts(import('../features/admin/AdminPage'), 'admin', 'datasets', 'datasources'), 'AdminPage');
const TrashPage = lazyRouteComponent(() => withTexts(import('../features/files/TrashPage'), 'files'), 'TrashPage');
const ViewerPage = lazyRouteComponent(() => withTexts(import('../features/viewer/ViewerPage'), 'runs', 'files'), 'ViewerPage');

/** `values` from the address: parameter name -> its values (strings); anything else is ignored. */
export function reportValuesFrom(raw: unknown): Record<string, string[]> | undefined {
  let value = raw;
  if (typeof value === 'string') {
    try {
      value = JSON.parse(value);
    } catch {
      return undefined;
    }
  }
  if (!value || typeof value !== 'object' || Array.isArray(value)) return undefined;
  const out: Record<string, string[]> = {};
  for (const [k, v] of Object.entries(value as Record<string, unknown>)) {
    if (Array.isArray(v) && v.every((x) => typeof x === 'string')) out[k] = v as string[];
    else if (typeof v === 'string') out[k] = [v];
  }
  return Object.keys(out).length ? out : undefined;
}

const rootRoute = createRootRoute({
  component: () => (
    <AppShell>
      <Outlet />
    </AppShell>
  ),
  // SYS-S2: with links back to Home and Files.
  notFoundComponent: () => (
    <SystemState icon={MapPinOff} title={t('shell.notFound')} actions={<SafeLinks />}>
      {t('shell.notFoundHint')}
    </SystemState>
  ),
});

const indexRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/',
  beforeLoad: () => {
    throw redirect({ to: '/home' });
  },
});

const filesRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/files',
  validateSearch: (search: Record<string, unknown>): { path: string } => ({
    path: typeof search.path === 'string' && search.path.trim() ? normalizePath(search.path) : DEFAULT_FOLDER,
  }),
  component: function FilesRoute() {
    const { path } = filesRoute.useSearch();
    const navigate = filesRoute.useNavigate();
    return (
      <FilesPage
        path={path}
        onNavigate={(next) => void navigate({ search: { path: next } })}
        onOpenTrash={() => void navigate({ to: '/files/trash' })}
        onOpenFile={(file, title) => void navigate({ to: '/view', search: { path: file, title } })}
      />
    );
  },
});

const trashRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/files/trash',
  component: function TrashRoute() {
    const navigate = trashRoute.useNavigate();
    return <TrashPage onOpenFolder={(path) => void navigate({ to: '/files', search: { path } })} />;
  },
});

const homeRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/home',
  component: function HomeRoute() {
    const navigate = homeRoute.useNavigate();
    return (
      <HomePage
        onOpenFolder={(path) => void navigate({ to: '/files', search: { path } })}
        onOpenFile={(path, title) => void navigate({ to: '/view', search: { path, title } })}
      />
    );
  },
});

const schedulesRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/schedules',
  component: SchedulesPage,
});

/** Connections and models (CWBA-785, C2): `?tab=cloud|apis` opens those lists; the first tab is the default. */
const CONNECTION_TABS = ['cloud', 'apis'] as const;
type ConnectionTab = (typeof CONNECTION_TABS)[number];
const connectionsSearch = (search: Record<string, unknown>): { tab?: ConnectionTab } =>
  CONNECTION_TABS.includes(search.tab as ConnectionTab) ? { tab: search.tab as ConnectionTab } : {};

const dataSourcesRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/connections',
  validateSearch: connectionsSearch,
  component: function ConnectionsRoute() {
    const { tab } = dataSourcesRoute.useSearch();
    const navigate = dataSourcesRoute.useNavigate();
    const onTab = useCallback((next: ConnectionTab | undefined) => void navigate({ search: next ? { tab: next } : {}, replace: true }), [navigate]);
    return <DataSourcesPage tab={tab} onTab={onTab} />;
  },
});

/** The page's old address (Data sources), kept for bookmarks and links. */
const oldDataSourcesRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/datasources',
  validateSearch: connectionsSearch,
  beforeLoad: ({ search }) => {
    throw redirect({ to: '/connections', search, replace: true });
  },
});

const datasetsRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/datasets',
  component: function DatasetsRoute() {
    const navigate = datasetsRoute.useNavigate();
    return (
      <DatasetsPage
        onCreate={() => void navigate({ to: '/datasets/new' })}
        onEdit={(id) => void navigate({ to: '/datasets/$id', params: { id } })}
      />
    );
  },
});

const newDatasetRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/datasets/new',
  component: function NewDatasetRoute() {
    const navigate = newDatasetRoute.useNavigate();
    return <DatasetEditorPage onDone={() => void navigate({ to: '/datasets' })} />;
  },
});

const editDatasetRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/datasets/$id',
  component: function EditDatasetRoute() {
    const { id } = editDatasetRoute.useParams();
    const navigate = editDatasetRoute.useNavigate();
    return <DatasetEditorPage id={id} onDone={() => void navigate({ to: '/datasets' })} />;
  },
});

const adminRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/admin',
  // The open tab, and where its plugin panel is (CWDI-246): a link to a worker or run in Tray can be shared.
  validateSearch: (search: Record<string, unknown>): { tab?: string; at?: string } => ({
    ...(typeof search.tab === 'string' && search.tab ? { tab: search.tab } : {}),
    ...(typeof search.at === 'string' && search.at && search.at.length <= 500 ? { at: search.at } : {}),
  }),
  component: function AdminRoute() {
    const address = adminRoute.useSearch();
    const navigate = adminRoute.useNavigate();
    const onAddress = useCallback((next: { tab?: string; at?: string }) => void navigate({ search: next, replace: true }), [navigate]);
    return <AdminPage address={address} onAddress={onAddress} />;
  },
});

const viewRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/view',
  validateSearch: (search: Record<string, unknown>): { path: string; title?: string; edit?: boolean; values?: Record<string, string[]>; run?: string } => ({
    path: typeof search.path === 'string' ? normalizePath(search.path) : '/',
    ...(typeof search.title === 'string' && search.title ? { title: search.title } : {}),
    // Files' Edit (CWBA-24): open in the type's editor.
    ...(search.edit === true || search.edit === 'true' ? { edit: true } : {}),
    // A report's parameter values (RPT-11): a link reproduces the report as it was shown.
    ...(reportValuesFrom(search.values) ? { values: reportValuesFrom(search.values) } : {}),
    // The run of a transformation or job shown on the page (CWDI-326); an id of digits only arrives as a number.
    ...((typeof search.run === 'string' && search.run) || typeof search.run === 'number' ? { run: String(search.run) } : {}),
  }),
  component: function ViewRoute() {
    const { path, title, edit, values, run } = viewRoute.useSearch();
    const navigate = viewRoute.useNavigate();
    // Reload on the document's tab mounts the page again.
    const reloads = useTabsStore((s) => s.reloads[tabId({ kind: 'view', path })] ?? 0);
    return (
      <ViewerPage
        key={`${path}#${reloads}`}
        path={path}
        title={title}
        startEditing={edit}
        linkValues={values}
        onLinkValues={(next: Record<string, string[]>) =>
          void navigate({ search: (s: Record<string, unknown>) => ({ ...s, values: Object.keys(next).length ? next : undefined }), replace: true } as never)
        }
        runId={run}
        onRun={(id: string) => void navigate({ search: (s: Record<string, unknown>) => ({ ...s, run: id }), replace: true } as never)}
        onOpenFolder={(folder) => void navigate({ to: '/files', search: { path: folder } })}
        onOpenFile={(file, nextTitle) => void navigate({ to: '/view', search: { path: file, title: nextTitle } })}
      />
    );
  },
});

const contentRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/content',
  validateSearch: (search: Record<string, unknown>): { url: string; title?: string } => ({
    url: typeof search.url === 'string' ? search.url : '',
    ...(typeof search.title === 'string' && search.title ? { title: search.title } : {}),
  }),
  component: function ContentRoute() {
    const { url, title } = contentRoute.useSearch();
    const reloads = useTabsStore((s) => s.reloads[tabId({ kind: 'content', url })] ?? 0);
    return <ContentPage key={`${url}#${reloads}`} url={url} title={title ?? ''} />;
  },
});

// A plugin perspective as an area (CWBA-41).
const pluginAreaRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/p/$id',
  component: function PluginAreaRoute() {
    const { id } = pluginAreaRoute.useParams();
    return <PluginAreaPage key={id} id={id} />;
  },
});

// Servers without ConsolePageFilter can only open the console at /console/index.html: start at Home.
const indexHtmlRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: '/index.html',
  beforeLoad: () => {
    throw redirect({ to: '/home' });
  },
});

/**
 * Development only (CWBA-419): the @helix/ui catalogue. import.meta.env.DEV is false in a build, so neither the route
 * nor the page is in the production bundle.
 */
export const DEV_ONLY_PATHS = ['/dev/catalogue'];
const devRoutes = () =>
  import.meta.env.DEV
    ? [
        createRoute({
          getParentRoute: () => rootRoute,
          path: DEV_ONLY_PATHS[0]!,
          component: lazyRouteComponent(() => import('../dev/Catalogue'), 'Catalogue'),
        }),
      ]
    : [];

const routeTree = rootRoute.addChildren([
  indexRoute,
  indexHtmlRoute,
  homeRoute,
  filesRoute,
  trashRoute,
  schedulesRoute,
  datasetsRoute,
  newDatasetRoute,
  editDatasetRoute,
  dataSourcesRoute,
  oldDataSourcesRoute,
  adminRoute,
  viewRoute,
  contentRoute,
  pluginAreaRoute,
  ...devRoutes(),
]);

/** The console is served from /pentaho/console/ (vite `base`). */
export const BASEPATH = import.meta.env.BASE_URL.replace(/\/$/, '') || '/';

export function createAppRouter(history?: RouterHistory) {
  return createRouter({ routeTree, basepath: BASEPATH, history, defaultPreload: 'intent' });
}

export const router = createAppRouter();

declare module '@tanstack/react-router' {
  interface Register {
    router: typeof router;
  }
}
