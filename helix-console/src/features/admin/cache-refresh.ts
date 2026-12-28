/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useState } from 'react';
import { toast } from '@helix/ui';
import { useAdminSource } from '../../api/admin';
import { usePluginRefreshItems } from '../../api/plugin-menu';
import { create } from 'zustand';
import { createJSONStorage, persist } from 'zustand/middleware';
import { useEngines, type EngineId } from '../../api/engines';
import { t } from '../../i18n';

/** A server cache an administrator can clear: what the classic console's Tools › Refresh menu listed. */
export interface Cache {
  id: string;
  label: string;
  /** What clearing it does, for the Settings card; plugin caches have none. */
  hint?: string;
  /** GET clears it: an /api path, or a plugin URL under the context root. */
  path: string;
}

/** The platform's own caches (SystemRefreshResource); each endpoint refuses anyone but an administrator. */
export const BUILT_IN_CACHES = ['systemSettings', 'metadata', 'globalActions', 'mondrianSchemaCache', 'reportingDataCache', 'authorizationDecisionCache'] as const;

/** When each cache was last refreshed from this browser (CWBA-39); kept across sessions. */
export const useLastRefreshed = create<{ at: Record<string, number> }>()(
  persist(() => ({ at: {} }), { name: 'helix.console.cacheRefreshed', storage: createJSONStorage(() => localStorage) }),
);
const stamp = (id: string) => useLastRefreshed.setState((s) => ({ at: { ...s.at, [id]: Date.now() } }));

/** CWBA-1032: caches only an engine has; hidden while that engine isn't installed. */
const ENGINE_CACHES: Partial<Record<(typeof BUILT_IN_CACHES)[number], EngineId>> = {
  reportingDataCache: 'reporting',
  mondrianSchemaCache: 'analysis',
};

function builtIn(installed: (id: EngineId) => boolean): Cache[] {
  return BUILT_IN_CACHES.filter((id) => {
    const engine = ENGINE_CACHES[id];
    return !engine || installed(engine);
  }).map((id) => ({
    id,
    label: t(`admin.refresh.caches.${id}.label`),
    hint: t(`admin.refresh.caches.${id}.hint`),
    path: `/system/refresh/${id}`,
  }));
}

/**
 * The caches, built-in then the plugins' (such as CDA's), and how to clear them with a toast for the outcome.
 * `enabled` false (not an administrator) asks the server nothing and lists none.
 */
export function useCacheRefresh(enabled = true) {
  const admin = useAdminSource();
  const plugins = usePluginRefreshItems(enabled).data ?? [];
  const engines = useEngines();
  const [pending, setPending] = useState<ReadonlySet<string>>(new Set());
  const caches: Cache[] = enabled ? [...builtIn((id) => engines.state(id).runtime), ...plugins.map((p) => ({ id: `plugin:${p.url}`, label: p.label, path: p.url }))] : [];

  const mark = (ids: string[], on: boolean) =>
    setPending((current) => {
      const next = new Set(current);
      for (const id of ids) if (on) next.add(id);
      else next.delete(id);
      return next;
    });

  /** Clears one cache; true when the server accepted it. */
  const clear = async (cache: Cache) => {
    try {
      await admin.refreshCache(cache.path);
      stamp(cache.id);
      return true;
    } catch (e) {
      toast(t('admin.refresh.failed', { name: cache.label, message: (e as Error).message }), { tone: 'danger' });
      return false;
    }
  };

  const refresh = async (cache: Cache) => {
    mark([cache.id], true);
    try {
      if (await clear(cache)) toast(t('admin.refresh.done', { name: cache.label }));
    } finally {
      mark([cache.id], false);
    }
  };

  /** Clears every cache, one at a time so a slow one doesn't pile load on the server; a failure doesn't stop the rest. */
  const refreshAll = async () => {
    const all = caches;
    mark(['all', ...all.map((c) => c.id)], true);
    try {
      let ok = 0;
      for (const cache of all) if (await clear(cache)) ok++;
      if (ok === all.length) toast(t('admin.refresh.allDone', { count: ok }));
    } finally {
      mark(['all', ...all.map((c) => c.id)], false);
    }
  };

  return { caches, pending, refresh, refreshAll };
}
