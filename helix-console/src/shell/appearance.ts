/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useEffect } from 'react';
import { create } from 'zustand';
import { useMutation, useQuery } from '@tanstack/react-query';
import { toast } from '@helix/ui';
import { useRepoSource, useSession } from '../api/repo-context';
import { t } from '../i18n';

export type Theme = 'system' | 'light' | 'dark';
export type Density = 'comfortable' | 'compact';
export interface Appearance {
  theme: Theme;
  density: Density;
}

export const DEFAULT_APPEARANCE: Appearance = { theme: 'system', density: 'comfortable' };
/** Per user on the server (ACC-04), as a JSON user setting. */
export const APPEARANCE_SETTING = 'helix.console.appearance';
/** This browser's copy, so the next page load starts in the right theme before the server answers. */
const LOCAL_KEY = 'helix.console.appearance';

export function parseAppearance(text: string | null | undefined): Appearance {
  try {
    const o = JSON.parse(text ?? '') as Partial<Appearance>;
    return {
      theme: o.theme === 'light' || o.theme === 'dark' ? o.theme : 'system',
      density: o.density === 'compact' ? 'compact' : 'comfortable',
    };
  } catch {
    return DEFAULT_APPEARANCE;
  }
}

/** Sets data-theme (absent for System: the CSS follows the browser) and data-density on <html>. */
export function applyAppearance(a: Appearance, root: HTMLElement = document.documentElement) {
  if (a.theme === 'system') delete root.dataset.theme;
  else root.dataset.theme = a.theme;
  if (a.density === 'compact') root.dataset.density = 'compact';
  else delete root.dataset.density;
}

/** Before the first render: this browser's last appearance, so there's no flash of the wrong theme. */
export function applyStoredAppearance() {
  try {
    applyAppearance(parseAppearance(localStorage.getItem(LOCAL_KEY)));
  } catch {
    // Storage blocked: the defaults stand.
  }
}

export const useAppearance = create<Appearance>(() => DEFAULT_APPEARANCE);

function remember(a: Appearance) {
  useAppearance.setState(a);
  applyAppearance(a);
  try {
    localStorage.setItem(LOCAL_KEY, JSON.stringify(a));
  } catch {
    // Not kept for the next load; the server still has it.
  }
}

/** Reads the signed-in user's appearance from the server once and applies it. Mounted once, in the shell. */
export function useLoadAppearance() {
  const source = useRepoSource();
  const user = useSession().data?.userName;
  const saved = useQuery({
    queryKey: ['user-settings', APPEARANCE_SETTING, user],
    queryFn: async ({ signal }) => parseAppearance(await source.getUserSetting(APPEARANCE_SETTING, signal)),
    enabled: !!user,
    staleTime: Infinity,
  });
  useEffect(() => {
    if (saved.data) remember(saved.data);
  }, [saved.data]);
}

/** Changes the theme or density at once and saves it for the user. */
export function useSetAppearance() {
  const source = useRepoSource();
  return useMutation({
    mutationFn: async (patch: Partial<Appearance>) => {
      const previous = useAppearance.getState();
      const next = { ...previous, ...patch };
      remember(next);
      try {
        await source.setUserSetting(APPEARANCE_SETTING, JSON.stringify(next));
      } catch (e) {
        remember(previous);
        throw e;
      }
    },
    onError: (e: Error) => toast(t('shell.appearance.notSaved', { message: e.message }), { tone: 'danger' }),
  });
}
