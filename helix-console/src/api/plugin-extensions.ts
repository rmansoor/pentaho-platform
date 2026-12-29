/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useContext } from 'react';
import { useQuery } from '@tanstack/react-query';
import { contextUrl, loadBundle, PluginMenuContext, resolveLabel, type Overlay, type PluginMenuSource } from './plugin-menu';
import { getText } from './http';
import { currentLocale } from '../i18n';

/*
 * What installed plugins declare for the console's own screens (CWBA-590), so the console names no plugin: removing
 * the plugin removes its entries, with no console change. A plugin adds one overlay to its plugin.xml, read through
 * the same GET /api/plugin-manager/overlays as its menus and admin panels (CWBA-41):
 *
 *   <overlays>
 *     <overlay id="helix.console.<plugin id>">
 *       <admin-tab view="sso"/>
 *       <model-editor home="content/<plugin>/…#/" analysis="content/<plugin>/…#/analysis/{id}"
 *                     metadata="content/<plugin>/…#/metadata/{id}" access="plugin/<plugin>/api/…/access"
 *                     analysis-models="plugin/<plugin>/api/…?access=true" metadata-models="plugin/<plugin>/api/…?access=true"/>
 *     </overlay>
 *   </overlays>
 *
 * - <admin-tab view>: an Administration tab whose screen the console has (today only "sso", the single sign-on
 *   settings). Unknown views are left out.
 * - <model-editor>: where Data sources' "New model" and "Edit model" open. `access` answers {canDesign}; the two
 *   model lists answer {catalogs:[{name, canSave?}]} and {domains:[{id, canSave?}]}. `{id}` is replaced, encoded.
 * - <user-link label url access>: an entry in the account menu that opens `url` in a new tab (CWDI-515, e.g. Helix
 *   Data Services' "Connect with SQL tools"). `label` may be "${key}" from the overlay's resource bundle. It shows
 *   only when a GET of `access` answers 2xx for the signed-in user, so the plugin decides who sees it (its own
 *   permission check) and a server without the plugin shows nothing.
 * Every address is relative to /pentaho/ and same-origin only; an entry with one that isn't is left out.
 */

/** The overlay id prefix; the rest is the declaring plugin's id. */
export const EXTENSION_OVERLAY = 'helix.console.';

/** Administration screens the console has, which a plugin can switch on. */
const ADMIN_VIEWS = new Set(['sso']);

export interface AdminTabDeclaration {
  plugin: string;
  view: string;
}

export interface ModelEditorDeclaration {
  plugin: string;
  /** The editor's start page. */
  home: string;
  /** One analysis model's page, with `{id}`. */
  analysis?: string;
  /** One metadata domain's page, with `{id}`. */
  metadata?: string;
  /** GET -> {canDesign}. */
  access: string;
  /** GET -> {catalogs:[{name, canSave?}]}. */
  analysisModels?: string;
  /** GET -> {domains:[{id, canSave?}]}. */
  metadataModels?: string;
}

/** An account-menu link a plugin declares, before its label is resolved and its access asked. */
export interface UserLinkDeclaration {
  plugin: string;
  label: string;
  url: string;
  access: string;
}

/** An account-menu link the signed-in user may use, label resolved. */
export interface PluginUserLink {
  plugin: string;
  label: string;
  url: string;
}

export interface ConsoleExtensions {
  adminTabs: AdminTabDeclaration[];
  /** The first plugin's, when several declare one. */
  modelEditor?: ModelEditorDeclaration;
}

/**
 * How a plugin's entries show. Every entry is open today. This is the one place the license answer plugs in
 * (CWBA-576, CWBA-577): a locked plugin's entries then show a lock and open the license prompt instead.
 */
export type EntryState = 'open' | 'locked';

export function entryState(_plugin: string): EntryState {
  return 'open';
}

function parse(overlay: Overlay): Document | null {
  try {
    const doc = new DOMParser().parseFromString(overlay.source, 'text/xml');
    return doc.getElementsByTagName('parsererror').length ? null : doc;
  } catch {
    return null;
  }
}

/** What one overlay declares; nothing when it isn't a console-extension overlay. */
export function extensionsOf(overlay: Overlay): ConsoleExtensions {
  const none: ConsoleExtensions = { adminTabs: [] };
  if (!overlay.id.startsWith(EXTENSION_OVERLAY)) return none;
  const plugin = overlay.id.slice(EXTENSION_OVERLAY.length).trim();
  const doc = plugin ? parse(overlay) : null;
  if (!doc) return none;
  const adminTabs = [...doc.getElementsByTagName('admin-tab')]
    .map((e) => e.getAttribute('view')?.trim() ?? '')
    .filter((view) => ADMIN_VIEWS.has(view))
    .map((view) => ({ plugin, view }));
  const editor = doc.getElementsByTagName('model-editor')[0];
  const url = (name: string) => contextUrl(editor?.getAttribute(name) ?? undefined) ?? undefined;
  const home = url('home');
  const access = url('access');
  // an address given but not same-origin drops the whole entry
  const bad = ['analysis', 'metadata', 'analysis-models', 'metadata-models'].some((n) => editor?.getAttribute(n) && !url(n));
  const modelEditor =
    editor && home && access && !bad
      ? { plugin, home, access, analysis: url('analysis'), metadata: url('metadata'), analysisModels: url('analysis-models'), metadataModels: url('metadata-models') }
      : undefined;
  return { adminTabs, modelEditor };
}

/** The account-menu links one overlay declares; addresses off the server, or missing ones, drop the link. */
export function userLinksOf(overlay: Overlay): UserLinkDeclaration[] {
  if (!overlay.id.startsWith(EXTENSION_OVERLAY)) return [];
  const plugin = overlay.id.slice(EXTENSION_OVERLAY.length).trim();
  const doc = plugin ? parse(overlay) : null;
  if (!doc) return [];
  return [...doc.getElementsByTagName('user-link')].flatMap((e) => {
    const label = e.getAttribute('label')?.trim();
    const url = contextUrl(e.getAttribute('url') ?? undefined);
    const access = contextUrl(e.getAttribute('access') ?? undefined);
    return label && url && access ? [{ plugin, label, url, access }] : [];
  });
}

/** Whether the signed-in user may use an address: a GET answers 2xx. */
export type AccessProbe = (url: string, signal?: AbortSignal) => Promise<boolean>;

export const httpAccessProbe: AccessProbe = (url, signal) =>
  getText(url, signal).then(
    () => true,
    () => false,
  );

/**
 * The account-menu links the signed-in user may use, labels resolved in `locale`, one per URL. A link whose label
 * can't be resolved, or whose access check fails, is left out.
 */
export async function pluginUserLinks(source: PluginMenuSource, locale: string, probe: AccessProbe = httpAccessProbe, signal?: AbortSignal): Promise<PluginUserLink[]> {
  const overlays = await source.overlays(signal);
  const found = await Promise.all(
    overlays.map(async (o) => {
      const links = userLinksOf(o);
      if (!links.length) return [];
      const bundle = links.some((l) => l.label.includes('${')) && o.resourceBundleUri ? await loadBundle(source, o.resourceBundleUri, locale, signal) : {};
      const shown = await Promise.all(
        links.map(async (l) => {
          const label = resolveLabel(l.label, bundle);
          return label && (await probe(l.access, signal)) ? [{ plugin: l.plugin, label, url: l.url }] : [];
        }),
      );
      return shown.flat();
    }),
  );
  const byUrl = new Map<string, PluginUserLink>();
  for (const l of found.flat()) if (!byUrl.has(l.url)) byUrl.set(l.url, l);
  return [...byUrl.values()];
}

/** The account-menu links for the signed-in user; none while loading or when the server can't say. */
export function usePluginUserLinks() {
  const source = useContext(PluginMenuContext);
  const locale = currentLocale();
  return useQuery({
    queryKey: ['plugin-menu', 'user-links', locale],
    queryFn: ({ signal }) => pluginUserLinks(source, locale, httpAccessProbe, signal).catch(() => [] as PluginUserLink[]),
    staleTime: 5 * 60_000,
  });
}

/** Every installed plugin's declarations: one admin tab per view, the first model editor. */
export async function consoleExtensions(source: PluginMenuSource, signal?: AbortSignal): Promise<ConsoleExtensions> {
  const out: ConsoleExtensions = { adminTabs: [] };
  for (const o of await source.overlays(signal)) {
    const x = extensionsOf(o);
    for (const tab of x.adminTabs) if (!out.adminTabs.some((t) => t.view === tab.view)) out.adminTabs.push(tab);
    out.modelEditor ??= x.modelEditor;
  }
  return out;
}

/** A model page with its id filled in. */
export function modelPage(template: string, id: string): string {
  return template.replace('{id}', encodeURIComponent(id));
}

/** What installed plugins declare for the console; none while loading or when the server can't say. */
/**
 * Whether the helix-sso plugin is installed: it declares the Single sign-on admin tab (CWBA-590). False until the
 * declarations are loaded, so its endpoints are never asked on a server without it (CWBA-844).
 */
export function useSsoInstalled(): boolean {
  const extensions = useConsoleExtensions();
  return !!extensions.data?.adminTabs.some((x) => x.view === 'sso');
}

export function useConsoleExtensions() {
  const source = useContext(PluginMenuContext);
  return useQuery({
    queryKey: ['plugin-menu', 'extensions'],
    queryFn: ({ signal }) => consoleExtensions(source, signal).catch(() => ({ adminTabs: [] }) as ConsoleExtensions),
    staleTime: Infinity,
  });
}
