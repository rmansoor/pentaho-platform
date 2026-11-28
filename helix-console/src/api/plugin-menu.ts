import { createContext, createElement, useContext, type ReactNode } from 'react';
import { useQuery } from '@tanstack/react-query';
import { z } from 'zod';
import { CONTEXT_ROOT, getJson, getText } from './http';
import { currentLocale } from '../i18n';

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
}

export interface PluginMenuSource {
  overlays(signal?: AbortSignal): Promise<Overlay[]>;
  /** A resource bundle's text, or null when there is none at that path. */
  bundle(path: string, signal?: AbortSignal): Promise<string | null>;
}

const overlaysSchema = z.object({
  overlay: z
    .union([
      z.array(z.looseObject({ id: z.string(), source: z.string().nullish(), resourceBundleUri: z.string().nullish(), priority: z.number().nullish() })),
      z.looseObject({ id: z.string(), source: z.string().nullish(), resourceBundleUri: z.string().nullish(), priority: z.number().nullish() }),
    ])
    .nullish(),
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

/** The URL a XUL command opens: the last quoted argument of openUrl(…) or openFile(…); null for anything else. */
export function urlFromCommand(command: string | null): string | null {
  // The arguments up to the call's closing parenthesis, which may appear inside a quoted argument.
  const call = /\b(?:mantleXulHandler\.openUrl|Home\.openFile)\s*\(((?:'(?:[^'\\]|\\.)*'|"(?:[^"\\]|\\.)*"|[^'")])*)\)/.exec(command ?? '');
  if (!call) return null;
  const args = [...call[1]!.matchAll(/'((?:[^'\\]|\\.)*)'|"((?:[^"\\]|\\.)*)"/g)].map((m) => m[1] ?? m[2] ?? '');
  const last = args.at(-1)?.trim();
  if (!last || /^[a-z][a-z0-9+.-]*:/i.test(last) || last.startsWith('//')) return null;
  return last.startsWith('/') ? last : `${CONTEXT_ROOT}/${last}`;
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
export function entriesOf(overlay: Overlay): Array<{ label: string; url: string }> {
  const isMenu = overlay.id.startsWith('startup.');
  if (!isMenu && overlay.id !== 'launch') return [];
  let doc: Document;
  try {
    doc = new DOMParser().parseFromString(overlay.source, 'text/xml');
  } catch {
    return [];
  }
  if (doc.getElementsByTagName('parsererror').length) return [];
  const elements = isMenu
    ? [...doc.getElementsByTagName('menubar')].filter((m) => m.getAttribute('id') === 'newmenu').flatMap((m) => [...m.getElementsByTagName('menuitem')])
    : [...doc.getElementsByTagName('button')];
  return elements.flatMap((e) => {
    const url = urlFromCommand(e.getAttribute('command'));
    const label = e.getAttribute('label');
    return url && label ? [{ label, url }] : [];
  });
}

/**
 * Reads a bundle: the base file, overridden by the language's. Only when there is no language file
 * is the locale's tried (bundles like messages_zh_CN), so most lookups make no request that 404s.
 */
async function loadBundle(source: PluginMenuSource, uri: string, locale: string, signal?: AbortSignal): Promise<Record<string, string>> {
  const base = uri.replace(/^\/+/, '').replace(/\.properties$/, '');
  const tag = locale.replace('-', '_');
  const language = tag.split('_')[0]!;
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
        return label ? [{ label, url: e.url, priority: o.priority ?? 9999, menu: o.id.startsWith('startup.') }] : [];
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

/** A BCP 47 tag for sorting ("de_DE" -> "de-DE"); undefined, the default, when it isn't one. */
function collator(locale: string): string | undefined {
  const tag = locale.replace(/_/g, '-');
  try {
    return Intl.Collator.supportedLocalesOf(tag).length ? tag : undefined;
  } catch {
    return undefined;
  }
}

const Context = createContext<PluginMenuSource>(httpPluginMenuSource);

export function PluginMenuSourceProvider({ source, children }: { source: PluginMenuSource; children: ReactNode }) {
  return createElement(Context.Provider, { value: source }, children);
}

/** What plugins add to the New menu; none when the server can't say (the menu's own entries still work). */
export function usePluginNewItems() {
  const source = useContext(Context);
  const locale = currentLocale();
  return useQuery({
    queryKey: ['plugin-menu', 'new', locale],
    queryFn: ({ signal }) => pluginNewItems(source, locale, signal).catch(() => [] as PluginNewItem[]),
    staleTime: Infinity,
  });
}
