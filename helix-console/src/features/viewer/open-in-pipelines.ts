/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useEngines } from '../../api/engines';
import { useNavigate } from '@tanstack/react-router';
import { usePluginNewItems } from '../../api/plugin-menu';
import { useSession } from '../../api/repo-context';
import { hasRequired } from '../../shell/has-required';

const PIPELINE = /\.(ktr|kjb)$/i;

/**
 * CWBA-1022: the address that opens a transformation or job in Studio Pipelines, or null when it isn't one, Studio
 * Pipelines isn't installed, or the user may not use its New item. Studio Pipelines opens the file given `?path=`.
 */
export function pipelinesUrl(items: { url: string; requires?: string[] }[], path: string, allowed: (requires: string[] | undefined) => boolean): string | null {
  if (!PIPELINE.test(path)) return null;
  const item = items.find((i) => /\/studio-pipelines\//.test(i.url) && allowed(i.requires));
  return item ? `${item.url.split(/[?#]/)[0]}?path=${encodeURIComponent(path)}` : null;
}

/** Opens `path` in Studio Pipelines inside the console, or null when that isn't possible (see pipelinesUrl). */
export function useOpenInPipelines(path: string | undefined): (() => void) | null {
  const navigate = useNavigate();
  const items = usePluginNewItems().data;
  const permissions = useSession().data?.permissions;
  // CWBA-1034: Studio Pipelines is the Pipelines designer: without it (or the engine) there's nothing to open in
  const designer = useEngines().state('pipelines').designer;
  const url = path ? pipelinesUrl(items ?? [], path, (req) => !!permissions && hasRequired(permissions, req)) : null;
  if (!url || !path || !designer) return null;
  const title = path.slice(path.lastIndexOf('/') + 1).replace(/\.[^.]+$/, '');
  return () => void navigate({ to: '/content', search: { url, title } } as never);
}
