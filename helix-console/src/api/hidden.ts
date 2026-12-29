/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

/*
 * What the console hides for the signed-in user (CWBA-1131, design 5a): the server's `hidden` block, from what the
 * plugins' manifests declare and from plugins that are not installed. It lists only what is hidden, so an item of a
 * new plugin needs no change here. Hiding is for comfort: the server refuses the same things.
 */
import { z } from 'zod/mini';
import { useMemo } from 'react';
import { useQueryClient } from '@tanstack/react-query';
import { repoKeys, useSession } from './repo-context';
import { getJson } from './http';
import type { Session } from './bootstrap';

const entry = z.object({
  id: z.string(),
  reason: z.string(),
  plugin: z.nullish(z.string()),
  permission: z.nullish(z.string()),
  label: z.nullish(z.string()),
  name: z.nullish(z.string()),
});

const typeAccess = z.object({
  view: z.boolean(),
  run: z.boolean(),
  edit: z.boolean(),
  reason: z.string(),
  plugin: z.nullish(z.string()),
  label: z.nullish(z.string()),
  name: z.nullish(z.string()),
});

export const hiddenSchema = z.object({
  menus: z._default(z.array(entry), []),
  newItems: z._default(z.array(entry), []),
  adminTabs: z._default(z.array(entry), []),
  contentTypes: z._default(z.record(z.string(), typeAccess), {}),
});

export type Hidden = z.infer<typeof hiddenSchema>;
export type HiddenEntry = z.infer<typeof entry>;
export type TypeAccess = z.infer<typeof typeAccess>;

export const NOTHING_HIDDEN: Hidden = { menus: [], newItems: [], adminTabs: [], contentTypes: {} };

/** A file's type: what follows its last dot, lower case ("a.prpt", "prpt", "/public/a.prpt"). */
export function typeOf(nameOrExtension: string | undefined): string {
  const last = (nameOrExtension ?? '').split('/').pop() ?? '';
  return (last.includes('.') ? last.slice(last.lastIndexOf('.') + 1) : last).toLowerCase();
}

/**
 * The plugin a New item's address belongs to: /plugin/<id>/… or /content/<id>/… (with or without the context path);
 * null for an address of no plugin. An item of no plugin, or of a plugin that guards nothing, stays shown.
 */
export function pluginOfUrl(url: string | undefined): string | null {
  const m = /(?:^|\/)(?:plugin|content)\/([^/?#]+)/.exec(url ?? '');
  return m?.[1] ? decodeURIComponent(m[1]) : null;
}

/** The plugin or file type an api/repos/<plugin or type>/… address names (a content generator's New item); else null. */
export function reposTargetOfUrl(url: string | undefined): string | null {
  const m = /(?:^|\/)api\/repos\/([^/?#:]+)\/[^/?#]/.exec(url ?? '');
  return m?.[1] ? decodeURIComponent(m[1]) : null;
}

/** Helpers over a hidden block. */
export function hiddenHelpers(h: Hidden) {
  const ids = (list: HiddenEntry[]) => new Set(list.map((e) => e.id));
  const menus = ids(h.menus);
  const tabs = ids(h.adminTabs);
  const newItems = new Map(h.newItems.map((e) => [e.id, e]));
  return {
    hidden: h,
    menu: (id: string) => menus.has(id),
    adminTab: (id: string) => tabs.has(id),
    /** The hidden entry for a plugin New item's address, or null when it is shown. */
    newItem: (url: string | undefined): HiddenEntry | TypeAccess | null => {
      const plugin = pluginOfUrl(url);
      if (plugin) return newItems.get(plugin) ?? null;
      // api/repos/<x>/…: x is a plugin (its guards or its absence hide the item) or a file type (creating one needs
      // its edit permission)
      const target = reposTargetOfUrl(url);
      if (!target) return null;
      const type = h.contentTypes[target.toLowerCase()];
      return newItems.get(target) ?? (type && !type.edit ? type : null);
    },
    /** What the user may do with a file of this type; null when nothing of it is hidden. */
    type: (nameOrExtension: string | undefined): TypeAccess | null => h.contentTypes[typeOf(nameOrExtension)] ?? null,
    canView: (n: string | undefined) => h.contentTypes[typeOf(n)]?.view ?? true,
    canRun: (n: string | undefined) => h.contentTypes[typeOf(n)]?.run ?? true,
    canEdit: (n: string | undefined) => h.contentTypes[typeOf(n)]?.edit ?? true,
  };
}

/** The hidden items for the signed-in user. Until the bootstrap has loaded, nothing counts as hidden. */
export function useHidden() {
  const h = useSession().data?.hidden ?? NOTHING_HIDDEN;
  return useMemo(() => hiddenHelpers(h), [h]);
}

/**
 * Asks the server again what is hidden (GET /api/helix/hidden), after a role or plugin change, without reloading the
 * console. A failed ask keeps what the console had: the server still refuses what the user may not do.
 */
export function useRefreshHidden() {
  const client = useQueryClient();
  return async () => {
    try {
      const hidden = await getJson('/helix/hidden', hiddenSchema);
      client.setQueryData<Session>(repoKeys.session, (s) => (s ? { ...s, hidden } : s));
    } catch {
      /* keep the current block */
    }
  };
}
