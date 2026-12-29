/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { createContext, createElement, useContext, type ReactNode } from 'react';
import { useQuery } from '@tanstack/react-query';
import { z } from 'zod/mini';
import { CONTEXT_ROOT, getJson, getText } from './http';
import { currentLocale, isPseudo, pseudo } from '../i18n';

/*
 * What plugins add to the New menu, read from what they already declare for PUC, so a plugin shows
 * up here when it is deployed with no change to the console:
 *   GET /api/plugin-manager/overlays -> {overlay: [{id, source (XUL), resourceBundleUri, priority}]}
 * - overlays "startup.*" with <menubar id="newmenu"><menuitem label command/>: PUC's File › New;
 * - overlays "launch" with <button label command/>: PUC Home's "Create New" buttons.
 * The URL is the last quoted argument of mantleXulHandler.openUrl('title','tooltip','url') or
 * Home.openFile(…), relative to /pentaho/; commands that run anything else are skipped. A
 * "${key}" label comes from the overlay's resource bundle (/pentaho/<uri>[_<locale>].properties);
 * items whose label can't be resolved are skipped. Deduplicated by URL; ordered by priority, then label.
 *
 * And the panels plugins add to Administration, the same way (CWBA-41 PLG-02):
 * - overlays "admin.perspective.overlay.*" with <treechildren id="adminCatTreeChildren"><treeitem
 *   command="mantleXulHandler.loadAdminContent('id','url')"><treerow><treecell label/>: PUC's admin tree.
 *   The URL is relative to /pentaho/ and same-origin only; the label resolves as above.
 *
 * And the caches plugins let an administrator clear (CWBA-362), the same way:
 * - overlays "startup.*" with <menubar id="refreshmenu"><menuitem label command/>: PUC's Tools › Refresh,
 *   e.g. CDA's "CDA Cache" -> plugin/cda/api/clearCache.
 */

export interface Overlay {
  id: string;
  source: string;
  resourceBundleUri?: string;
  priority?: number;
}

/** An entry a plugin adds to the New menu. */
export interface PluginNewItem {
  label: string;
  /** Same-origin, under the context root (e.g. /pentaho/api/repos/wcdf/new). */
  url: string;
  priority: number;
  /**
   * The permissions it needs (CWBA-777), from the item's `helix-requires` attribute: bootstrap permission names,
   * space-separated, e.g. helix-requires="canPublish". The console offers it only to users who have them all.
   */
  requires?: string[];
}

/** A cache a plugin lets an administrator clear: a GET of `url` clears it. */
export interface PluginRefreshItem {
  label: string;
  /** Same-origin, under the context root (e.g. /pentaho/plugin/cda/api/clearCache). */
  url: string;
}

/** A panel a plugin adds to Administration. */
export interface PluginAdminPanel {
  /** The plugin's panel id (the first argument of loadAdminContent). */
  id: string;
  label: string;
  /** Same-origin, under the context root (e.g. /pentaho/content/helix-tray/resources/web/index.html). */
  url: string;
  priority: number;
  /** The overlay that declares it: a plugin's "menus" guard names it (CWBA-1131). */
  overlay?: string;
}

export interface PluginMenuSource {
  overlays(signal?: AbortSignal): Promise<Overlay[]>;
  /** A resource bundle's text, or null when there is none at that path. */
  bundle(path: string, signal?: AbortSignal): Promise<string | null>;
}

const overlaysSchema = z.object({
  overlay: z.nullish(z.union([
      z.array(z.looseObject({ id: z.string(), source: z.nullish(z.string()), resourceBundleUri: z.nullish(z.string()), priority: z.nullish(z.number()) })),
      z.looseObject({ id: z.string(), source: z.nullish(z.string()), resourceBundleUri: z.nullish(z.string()), priority: z.nullish(z.number()) }),
    ])),
});

export const httpPluginMenuSource: PluginMenuSource = {
  async overlays(signal) {
    const body = await getJson('/plugin-manager/overlays', overlaysSchema, signal);
    const list = body.overlay == null ? [] : Array.isArray(body.overlay) ? body.overlay : [body.overlay];
    return list.map((o) => ({ id: o.id, source: o.source ?? '', resourceBundleUri: o.resourceBundleUri ?? undefined, priority: o.priority ?? undefined }));
  },
  async bundle(path, signal) {
    return getText(`${CONTEXT_ROOT}/${path}`, signal, 'text/plain').catch(() => null);
  },
};

/** The quoted arguments of the first call to `fn` in a XUL command; null when there is none. */
function callArgs(command: string | null, fn: string): string[] | null {
  // The arguments up to the call's closing parenthesis, which may appear inside a quoted argument.
  const call = new RegExp(`\\b(?:${fn})\\s*\\(((?:'(?:[^'\\\\]|\\\\.)*'|"(?:[^"\\\\]|\\\\.)*"|[^'")])*)\\)`).exec(command ?? '');
  if (!call) return null;
  return [...call[1]!.matchAll(/'((?:[^'\\]|\\.)*)'|"((?:[^"\\]|\\.)*)"/g)].map((m) => m[1] ?? m[2] ?? '');
}

/** A same-origin URL under the context root for a XUL command's relative URL; null for anything else. */
export function contextUrl(relative: string | undefined): string | null {
  const url = relative?.trim();
  if (!url || /^[a-z][a-z0-9+.-]*:/i.test(url) || url.startsWith('//')) return null;
  return url.startsWith('/') ? url : `${CONTEXT_ROOT}/${url}`;
}

/** The URL a XUL command opens: the last quoted argument of openUrl(…) or openFile(…); null for anything else. */
export function urlFromCommand(command: string | null): string | null {
  return contextUrl(callArgs(command, 'mantleXulHandler\\.openUrl|Home\\.openFile')?.at(-1));
}

/** A Java .properties file's entries (comments, continuations and \uXXXX escapes handled). */
export function parseProperties(text: string): Record<string, string> {
  const entries: Record<string, string> = {};
  const lines = text.replace(/\r\n?/g, '\n').split('\n');
  for (let i = 0; i < lines.length; i++) {
    let line = lines[i]!.replace(/^\s+/, '');
    if (!line || line.startsWith('#') || line.startsWith('!')) continue;
    while (/(^|[^\\])(\\\\)*\\$/.test(line) && i + 1 < lines.length) line = line.slice(0, -1) + lines[++i]!.replace(/^\s+/, '');
    const sep = /^((?:[^\\:=\s]|\\.)*)\s*[:=\s]\s*/.exec(line);
    const key = unescape(sep ? sep[1]! : line);
    entries[key] = sep ? unescape(line.slice(sep[0].length)) : '';
  }
  return entries;
}

function unescape(s: string): string {
  return s.replace(/\\(u[0-9a-fA-F]{4}|.)/g, (_, c: string) =>
    c.length === 5 ? String.fromCharCode(parseInt(c.slice(1), 16)) : ({ t: '\t', n: '\n', r: '\r', f: '\f' } as Record<string, string>)[c] ?? c,
  );
}

/** "${a.b}" -> the bundle's a.b; plain labels as they are; null when a key isn't in the bundle. */
export function resolveLabel(label: string | null, bundle: Record<string, string>): string | null {
  if (!label) return null;
  let missing = false;
  const resolved = label.replace(/\$\{([^}]+)\}/g, (_, key: string) => {
    const value = bundle[key];
    if (value === undefined) missing = true;
    return value ?? '';
  });
  return missing || !resolved.trim() ? null : resolved.trim();
}

/** The New-menu entries an overlay declares, before labels are resolved. */
export function entriesOf(overlay: Overlay): Array<{ label: string; url: string; requires?: string[] }> {
  if (overlay.id === 'launch') return itemsOf(overlay, 'button');
  return overlay.id.startsWith('startup.') ? itemsOf(overlay, 'newmenu') : [];
}

/** The Tools › Refresh entries an overlay declares, before labels are resolved. */
export function refreshEntriesOf(overlay: Overlay): Array<{ label: string; url: string }> {
  return overlay.id.startsWith('startup.') ? itemsOf(overlay, 'refreshmenu') : [];
}

/** The menu items of one <menubar id>, or every <button> for 'button', that open a same-origin URL. */
function itemsOf(overlay: Overlay, menubar: string): Array<{ label: string; url: string; requires?: string[] }> {
  let doc: Document;
  try {
    doc = new DOMParser().parseFromString(overlay.source, 'text/xml');
  } catch {
    return [];
  }
  if (doc.getElementsByTagName('parsererror').length) return [];
  const elements =
    menubar === 'button'
      ? [...doc.getElementsByTagName('button')]
      : [...doc.getElementsByTagName('menubar')].filter((m) => m.getAttribute('id') === menubar).flatMap((m) => [...m.getElementsByTagName('menuitem')]);
  return elements.flatMap((e) => {
    const url = urlFromCommand(e.getAttribute('command'));
    const label = e.getAttribute('label');
    const requires = (e.getAttribute('helix-requires') ?? '').split(/\s+/).filter(Boolean);
    return url && label ? [{ label, url, ...(requires.length ? { requires } : {}) }] : [];
  });
}

/** The Administration panels an overlay declares, before labels are resolved. */
export function adminPanelsOf(overlay: Overlay): Array<{ id: string; label: string; url: string }> {
  if (!overlay.id.startsWith('admin.perspective.overlay.')) return [];
  let doc: Document;
  try {
    doc = new DOMParser().parseFromString(overlay.source, 'text/xml');
  } catch {
    return [];
  }
  if (doc.getElementsByTagName('parsererror').length) return [];
  return [...doc.getElementsByTagName('treechildren')]
    .filter((c) => c.getAttribute('id') === 'adminCatTreeChildren')
    .flatMap((c) => [...c.getElementsByTagName('treeitem')])
    .flatMap((item) => {
      const args = callArgs(item.getAttribute('command'), 'mantleXulHandler\\.loadAdminContent');
      const id = args?.[0]?.trim();
      const url = args && args.length >= 2 ? contextUrl(args.at(-1)) : null;
      const label = item.getElementsByTagName('treecell')[0]?.getAttribute('label') ?? item.getAttribute('label');
      return id && url && label ? [{ id, label, url }] : [];
    });
}

/**
 * Reads a bundle: the base file, overridden by the language's. Only when there is no language file
 * is the locale's tried (bundles like messages_zh_CN), so most lookups make no request that 404s.
 * For English the base file is enough: it holds the English texts, and many plugins have no _en file.
 */
export async function loadBundle(source: PluginMenuSource, uri: string, locale: string, signal?: AbortSignal): Promise<Record<string, string>> {
  const base = uri.replace(/^\/+/, '').replace(/\.properties$/, '');
  const tag = locale.replace('-', '_');
  const language = tag.split('_')[0]!;
  if (language === 'en') {
    const english = (await source.bundle(`${base}.properties`, signal)) ?? (await source.bundle(`${base}_en.properties`, signal));
    return english ? parseProperties(english) : {};
  }
  const [main, lang] = await Promise.all([source.bundle(`${base}.properties`, signal), language ? source.bundle(`${base}_${language}.properties`, signal) : null]);
  const regional = !lang && tag !== language ? await source.bundle(`${base}_${tag}.properties`, signal) : null;
  return Object.assign({}, ...[main, lang ?? regional].map((t) => (t ? parseProperties(t) : {})));
}

/** Every plugin's New-menu entries, labels resolved in `locale`, deduplicated by URL, by priority then label. */
export async function pluginNewItems(source: PluginMenuSource, locale: string, signal?: AbortSignal): Promise<PluginNewItem[]> {
  const overlays = await source.overlays(signal);
  const bundles = new Map<string, Promise<Record<string, string>>>();
  const bundleFor = (uri: string | undefined) => {
    if (!uri) return Promise.resolve({});
    if (!bundles.has(uri)) bundles.set(uri, loadBundle(source, uri, locale, signal));
    return bundles.get(uri)!;
  };
  const found = await Promise.all(
    overlays.map(async (o) => {
      const entries = entriesOf(o);
      if (!entries.length) return [];
      const needsBundle = entries.some((e) => e.label.includes('${'));
      const bundle = needsBundle ? await bundleFor(o.resourceBundleUri) : {};
      return entries.flatMap((e) => {
        const label = resolveLabel(e.label, bundle);
        // PUC's own File › New entries ("startup.*") win over Home's buttons for the same URL.
        return label
          ? [{ label, url: e.url, priority: o.priority ?? 9999, menu: o.id.startsWith('startup.'), ...(e.requires ? { requires: e.requires } : {}) }]
          : [];
      });
    }),
  );
  const byUrl = new Map<string, PluginNewItem & { menu: boolean }>();
  for (const item of found.flat()) {
    const seen = byUrl.get(item.url);
    if (!seen || (item.menu && !seen.menu) || (item.menu === seen.menu && item.priority < seen.priority)) byUrl.set(item.url, item);
  }
  return [...byUrl.values()]
    .map(({ menu: _menu, ...item }) => item)
    .sort((a, b) => a.priority - b.priority || a.label.localeCompare(b.label, collator(locale)));
}

/** Every plugin's Administration panels, labels resolved in `locale`, one per id, by priority then label. */
export async function pluginAdminPanels(source: PluginMenuSource, locale: string, signal?: AbortSignal): Promise<PluginAdminPanel[]> {
  const overlays = await source.overlays(signal);
  const found = await Promise.all(
    overlays.map(async (o) => {
      const panels = adminPanelsOf(o);
      if (!panels.length) return [];
      const bundle = panels.some((p) => p.label.includes('${')) && o.resourceBundleUri ? await loadBundle(source, o.resourceBundleUri, locale, signal) : {};
      return panels.flatMap((p) => {
        const label = resolveLabel(p.label, bundle);
        return label ? [{ ...p, label, priority: o.priority ?? 9999, overlay: o.id }] : [];
      });
    }),
  );
  const byId = new Map<string, PluginAdminPanel>();
  for (const panel of found.flat()) if (!byId.has(panel.id) || panel.priority < byId.get(panel.id)!.priority) byId.set(panel.id, panel);
  return [...byId.values()].sort((a, b) => a.priority - b.priority || a.label.localeCompare(b.label, collator(locale)));
}

/** Every plugin's Tools › Refresh caches, labels resolved in `locale`, one per URL, by label. */
export async function pluginRefreshItems(source: PluginMenuSource, locale: string, signal?: AbortSignal): Promise<PluginRefreshItem[]> {
  const overlays = await source.overlays(signal);
  const found = await Promise.all(
    overlays.map(async (o) => {
      const entries = refreshEntriesOf(o);
      if (!entries.length) return [];
      const bundle = entries.some((e) => e.label.includes('${')) && o.resourceBundleUri ? await loadBundle(source, o.resourceBundleUri, locale, signal) : {};
      return entries.flatMap((e) => {
        const label = resolveLabel(e.label, bundle);
        return label ? [{ label, url: e.url }] : [];
      });
    }),
  );
  const byUrl = new Map<string, PluginRefreshItem>();
  for (const item of found.flat()) if (!byUrl.has(item.url)) byUrl.set(item.url, item);
  return [...byUrl.values()].sort((a, b) => a.label.localeCompare(b.label, collator(locale)));
}

/** A plugin's menu item or toolbar button that opens a page: a command for the palette (PLG-03). */
export interface PluginCommand {
  /** The overlay it comes from. */
  overlay: string;
  label: string;
  /** Same-origin, under the context root. */
  url: string;
}

/** Menus handled elsewhere: File › New (the New menu) and Tools › Refresh (Refresh caches). */
const OWN_MENUS = new Set(['newmenu', 'refreshmenu']);

/**
 * The menu items and toolbar buttons an overlay declares that open a page (mantleXulHandler.openUrl).
 * Items that run script (js-command, pho.*, executeMantleFunc) are left out: they need the classic
 * console's own objects.
 */
export function commandsOf(overlay: Overlay): Array<{ label: string; url: string }> {
  let doc: Document;
  try {
    doc = new DOMParser().parseFromString(overlay.source, 'text/xml');
  } catch {
    return [];
  }
  if (doc.getElementsByTagName('parsererror').length) return [];
  const items = [...doc.getElementsByTagName('menubar')]
    .filter((m) => !OWN_MENUS.has(m.getAttribute('id') ?? ''))
    .flatMap((m) => [...m.children].filter((c) => c.tagName === 'menuitem'));
  const buttons = [...doc.getElementsByTagName('toolbarbutton')];
  return [...items, ...buttons].flatMap((e) => {
    const url = urlFromCommand(e.getAttribute('command'));
    const label = e.getAttribute('label') || e.getAttribute('tooltiptext');
    return url && label ? [{ label, url }] : [];
  });
}

/**
 * The commands of the overlays in effect: every "startup.*" overlay (the classic console applied those
 * at start), and those a page loaded with mantle_loadOverlay or registerContentOverlay. Labels
 * resolved in `locale`; one per URL.
 */
export async function pluginCommands(source: PluginMenuSource, locale: string, loaded: readonly string[], signal?: AbortSignal): Promise<PluginCommand[]> {
  const overlays = await source.overlays(signal);
  const found = await Promise.all(
    overlays
      .filter((o) => o.id.startsWith('startup.') || loaded.includes(o.id))
      .map(async (o) => {
        const entries = commandsOf(o);
        if (!entries.length) return [];
        const bundle = entries.some((e) => e.label.includes('${')) && o.resourceBundleUri ? await loadBundle(source, o.resourceBundleUri, locale, signal) : {};
        return entries.flatMap((e) => {
          const label = resolveLabel(e.label, bundle);
          return label ? [{ overlay: o.id, label, url: e.url }] : [];
        });
      }),
  );
  const byUrl = new Map<string, PluginCommand>();
  for (const c of found.flat()) if (!byUrl.has(c.url)) byUrl.set(c.url, c);
  return [...byUrl.values()].sort((a, b) => a.label.localeCompare(b.label, collator(locale)));
}

/** A BCP 47 tag for sorting ("de_DE" -> "de-DE"); undefined, the default, when it isn't one. */
function collator(locale: string): string | undefined {
  const tag = locale.replace(/_/g, '-');
  try {
    return Intl.Collator.supportedLocalesOf(tag).length ? tag : undefined;
  } catch {
    return undefined;
  }
}

export const PluginMenuContext = createContext<PluginMenuSource>(httpPluginMenuSource);
const Context = PluginMenuContext;

export function PluginMenuSourceProvider({ source, children }: { source: PluginMenuSource; children: ReactNode }) {
  return createElement(Context.Provider, { value: source }, children);
}

/** What plugins add to the New menu; none when the server can't say (the menu's own entries still work). */
export function usePluginNewItems() {
  const source = useContext(Context);
  const locale = currentLocale();
  return useQuery({
    queryKey: ['plugin-menu', 'new', locale, isPseudo()],
    queryFn: ({ signal }) =>
      pluginNewItems(source, locale, signal)
        // the pseudo-locale (CWBA-54) covers the plugins' labels too, so a clipped one shows in a layout check
        .then((items) => (isPseudo() ? items.map((i) => ({ ...i, label: pseudo(i.label) })) : items))
        .catch(() => [] as PluginNewItem[]),
    staleTime: Infinity,
  });
}

/** The panels plugins add to Administration; none when the server can't say (the built-in tabs still work). */
export function usePluginAdminPanels() {
  const source = useContext(Context);
  const locale = currentLocale();
  return useQuery({
    queryKey: ['plugin-menu', 'admin', locale],
    queryFn: ({ signal }) => pluginAdminPanels(source, locale, signal).catch(() => [] as PluginAdminPanel[]),
    staleTime: Infinity,
  });
}

/** The caches plugins let an administrator clear; none when the server can't say (the built-in ones still work). */
export function usePluginRefreshItems(enabled = true) {
  const source = useContext(Context);
  const locale = currentLocale();
  return useQuery({
    queryKey: ['plugin-menu', 'refresh', locale],
    queryFn: ({ signal }) => pluginRefreshItems(source, locale, signal).catch(() => [] as PluginRefreshItem[]),
    staleTime: Infinity,
    enabled,
  });
}

/** The commands of the overlays in effect (`loaded`: overlays pages asked for); none when the server can't say. */
export function usePluginCommands(loaded: readonly string[], enabled = true) {
  const source = useContext(Context);
  const locale = currentLocale();
  return useQuery({
    queryKey: ['plugin-menu', 'commands', locale, [...loaded].sort()],
    queryFn: ({ signal }) => pluginCommands(source, locale, loaded, signal).catch(() => [] as PluginCommand[]),
    staleTime: Infinity,
    enabled,
  });
}

/** A plugin perspective as an area of the console: its label resolved, its page same-origin. */
export interface PluginArea {
  id: string;
  label: string;
  url: string;
}

/** The perspectives' labels ("${key}" from their bundles) and pages; one per id, those outside the server left out. */
export async function pluginAreas(
  source: PluginMenuSource,
  perspectives: ReadonlyArray<{ id: string; title: string; contentUrl: string; resourceBundleUri?: string }>,
  locale: string,
  signal?: AbortSignal,
): Promise<PluginArea[]> {
  const out = await Promise.all(
    perspectives.map(async (p) => {
      const url = contextUrl(p.contentUrl);
      if (!url) return null;
      const bundle = p.title.includes('${') && p.resourceBundleUri ? await loadBundle(source, p.resourceBundleUri, locale, signal) : {};
      return { id: p.id, label: resolveLabel(p.title, bundle) ?? p.id, url };
    }),
  );
  const seen = new Set<string>();
  return out.filter((a): a is PluginArea => !!a && !seen.has(a.id) && !!seen.add(a.id));
}

/** The plugin perspectives that are areas of the console, labels resolved; none while the session loads. */
export function usePluginAreas(perspectives: ReadonlyArray<{ id: string; title: string; contentUrl: string; resourceBundleUri?: string }> | undefined) {
  const source = useContext(Context);
  const locale = currentLocale();
  return useQuery({
    queryKey: ['plugin-menu', 'areas', locale, perspectives?.map((p) => `${p.id}|${p.contentUrl}|${p.title}`) ?? []],
    queryFn: ({ signal }) => pluginAreas(source, perspectives ?? [], locale, signal).catch(() => [] as PluginArea[]),
    staleTime: Infinity,
    enabled: !!perspectives?.length,
  });
}
