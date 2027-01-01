/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { t } from '../../i18n';

/**
 * CWBA-786: Administration as grouped pages, one job each, instead of a row of tabs. The address keeps `?tab=<page>`;
 * the ids of the old tabs still open the page that has their content.
 */
export type GroupId = 'people' | 'data' | 'server' | 'plugins';

/** A built-in page, or `plugin:<id>` for a panel a plugin declares (such as Tray). */
export type PageId =
  | 'users'
  | 'roles'
  | 'permissions'
  | 'sso'
  | 'tokens'
  | 'audit'
  | 'pdi'
  | 'connections'
  | 'storage'
  | 'ai-providers'
  | 'drivers'
  | 'mail'
  | 'license'
  | 'branding'
  | 'maintenance'
  | 'plugins'
  | 'catalog'
  | `plugin:${string}`;

export interface AdminPageEntry {
  id: PageId;
  group: GroupId;
  label: string;
  /** The cards on the page, by their headings, for Find a setting. */
  cards: string[];
}

export interface PluginPanelInfo {
  id: string;
  label: string;
  url: string;
}

/** What decides which pages there are: only what the caller can see is listed, also by the search. */
export interface PageContext {
  panels: PluginPanelInfo[];
  /** helix-sso is installed and its settings answer. */
  sso: boolean;
  /** The server has the connector driver store. */
  drivers: boolean;
  /** Users can be added here (a local user store). */
  usersEditable: boolean;
  /** CWBA-1123: and a samples package is installed, so Sample users… is offered. */
  sampleUsers?: boolean;
  /** CWBA-1034: the Pipelines engine is installed; without it there is no PDI status and no Transformations card. */
  pipelines?: boolean;
}

export const GROUPS: GroupId[] = ['people', 'data', 'server', 'plugins'];

const BUILT_IN: PageId[] = ['users', 'roles', 'permissions', 'sso', 'tokens', 'audit', 'pdi', 'connections', 'storage', 'ai-providers', 'drivers', 'mail', 'license', 'branding', 'maintenance', 'plugins', 'catalog'];

/**
 * The old tabs' ids (until CWBA-786): kept for at least one release so saved links and bookmarks still open the
 * right page. Settings held the connections, storage, assistant and maintenance cards; it opens Connections. The
 * Modeling assistant page became AI providers (CWBA-969).
 */
const OLD: Record<string, PageId> = { settings: 'connections', assistant: 'ai-providers' };

/** A plugin panel about data or pipelines (Tray, PDI) sits with Pipeline runs; any other with the plugins. */
export const isDataPanel = (p: PluginPanelInfo) => /tray|pipeline|kettle|pdi/i.test(`${p.id} ${p.url}`);

/** The pages, in side-list order, that this caller sees. */
export function adminPages(c: PageContext): AdminPageEntry[] {
  const panel = (p: PluginPanelInfo): AdminPageEntry => ({ id: `plugin:${p.id}`, group: isDataPanel(p) ? 'data' : 'plugins', label: p.label, cards: [] });
  const pages: AdminPageEntry[] = [
    { id: 'users', group: 'people', label: t('admin.tabs.users'), cards: [] },
    { id: 'roles', group: 'people', label: t('admin.tabs.roles'), cards: [] },
    { id: 'permissions', group: 'people', label: t('admin.tabs.permissions'), cards: [] },
    ...(c.sso
      ? [{ id: 'sso' as const, group: 'people' as const, label: t('admin.tabs.sso'), cards: [t('admin.sso.providers.title'), t('admin.sso.roles.title'), t('admin.sso.signIn.title')] }]
      : []),
    { id: 'tokens', group: 'people', label: t('admin.pages.tokens'), cards: [] },
    { id: 'audit', group: 'people', label: t('admin.pages.audit'), cards: [t('admin.audit.retentionTitle')] },
    ...(c.pipelines === false ? [] : [{ id: 'pdi' as const, group: 'data' as const, label: t('admin.tabs.pdi'), cards: [] }]),
    ...c.panels.filter(isDataPanel).map(panel),
    { id: 'connections', group: 'data', label: t('admin.pages.connections'), cards: [t('datasets.vfs.title'), t('datasets.apiConnections.title'), t('datasets.fileAccess.title')] },
    { id: 'storage', group: 'data', label: t('admin.pages.storage'), cards: [t('datasets.staging.title'), ...(c.pipelines === false ? [] : [t('datasets.ktrSettings.title')])] },
    { id: 'ai-providers', group: 'data', label: t('admin.pages.aiProviders'), cards: [t('admin.ai.title'), t('datasets.assistantSettings.title')] },
    ...(c.drivers ? [{ id: 'drivers' as const, group: 'data' as const, label: t('admin.pages.drivers'), cards: [] }] : []),
    { id: 'mail', group: 'server', label: t('admin.tabs.mail'), cards: [] },
    // CWBA-574: the license Helix read (read only)
    { id: 'license', group: 'server', label: t('admin.pages.license'), cards: [t('admin.license.title')] },
    // CWBA-1489: the product's name, logos, colours and sign-in page (white label)
    { id: 'branding', group: 'server', label: t('admin.pages.branding'), cards: [] },
    {
      id: 'maintenance',
      group: 'server',
      label: t('admin.pages.maintenance'),
      cards: [t('admin.refresh.title'), t('admin.settings.deleteTitle'), t('admin.settings.autoTitle'), ...(c.usersEditable && c.sampleUsers ? [t('admin.samples.title')] : [])],
    },
    { id: 'plugins', group: 'plugins', label: t('admin.pages.installed'), cards: [] },
    { id: 'catalog', group: 'plugins', label: t('admin.pages.catalog'), cards: [t('admin.plugins.portal.catalogTitle')] },
    ...c.panels.filter((p) => !isDataPanel(p)).map(panel),
  ];
  return pages;
}

/** The page an address asks for: a page id, an old tab's id, or a plugin panel (which may not be known yet). */
export function pageOf(tab: string | undefined): PageId {
  if (!tab) return 'users';
  if (OLD[tab]) return OLD[tab];
  if ((BUILT_IN as string[]).includes(tab) || tab.startsWith('plugin:')) return tab as PageId;
  return 'users';
}

export const groupLabel = (g: GroupId) =>
  g === 'people' ? t('admin.pages.groups.people') : g === 'data' ? t('admin.pages.groups.data') : g === 'server' ? t('admin.pages.groups.server') : t('admin.pages.groups.plugins');

export interface Match {
  page: AdminPageEntry;
  /** The card's heading; none for the page itself. */
  card?: string;
}

const fold = (s: string) => s.normalize('NFKD').replace(/\p{M}/gu, '').toLowerCase();

/**
 * Find a setting: the pages and cards whose names hold the query, in the current language. Only the pages given are
 * searched, so nothing the caller can't open is listed.
 */
export function findSettings(pages: AdminPageEntry[], query: string, limit = 8): Match[] {
  const q = fold(query.trim());
  if (!q) return [];
  const out: Match[] = [];
  for (const page of pages) {
    if (fold(page.label).includes(q) || fold(groupLabel(page.group)).includes(q)) out.push({ page });
    for (const card of page.cards) if (fold(card).includes(q)) out.push({ page, card });
  }
  // a name that starts with the query first, then in side-list order
  const starts = (m: Match) => (fold(m.card ?? m.page.label).startsWith(q) ? 0 : 1);
  return out.map((m, i) => ({ m, i })).sort((a, b) => starts(a.m) - starts(b.m) || a.i - b.i).slice(0, limit).map((x) => x.m);
}
