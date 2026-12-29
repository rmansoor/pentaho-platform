/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useRepoSource } from './repo-context';

/*
 * Per-user view settings, stored on the server under the GWT console's keys so a user's choices
 * carry over: /api/user-settings/{key} with "true" or "false". MANTLE_SHOW_LOCALIZED_FILENAMES is
 * left out: the GWT console never applied it (SolutionTree compared the setting's name, not its
 * value), and Helix always shows titles.
 */
export const VIEW_SETTING_KEYS = {
  showHiddenFiles: 'MANTLE_SHOW_HIDDEN_FILES',
  descriptionsForTooltips: 'MANTLE_SHOW_DESCRIPTIONS_FOR_TOOLTIPS',
  showFolderTree: 'MANTLE_SHOW_NAVIGATOR',
} as const;

export type ViewSetting = keyof typeof VIEW_SETTING_KEYS;
export type ViewSettings = Record<ViewSetting, boolean>;

/** What a user who never changed anything sees: the GWT console's defaults. */
export const DEFAULT_VIEW_SETTINGS: ViewSettings = { showHiddenFiles: false, descriptionsForTooltips: false, showFolderTree: true };

export const viewSettingsKey = ['user-settings', 'view'] as const;

const read = (value: string | null, fallback: boolean) => (value === 'true' ? true : value === 'false' ? false : fallback);

export function useViewSettings() {
  const source = useRepoSource();
  const query = useQuery({
    queryKey: viewSettingsKey,
    queryFn: async ({ signal }) => {
      const entries = await Promise.all(
        (Object.keys(VIEW_SETTING_KEYS) as ViewSetting[]).map(async (name) => {
          const value = await source.getUserSetting(VIEW_SETTING_KEYS[name], signal).catch(() => null);
          return [name, read(value, DEFAULT_VIEW_SETTINGS[name])] as const;
        }),
      );
      return Object.fromEntries(entries) as ViewSettings;
    },
    staleTime: Infinity,
  });
  return { ...query, settings: query.data ?? DEFAULT_VIEW_SETTINGS };
}

/** Changes one setting at once on screen and saves it; puts it back if the save fails. */
export function useSetViewSetting() {
  const source = useRepoSource();
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: ({ name, value }: { name: ViewSetting; value: boolean }) => source.setUserSetting(VIEW_SETTING_KEYS[name], String(value)),
    onMutate: async ({ name, value }) => {
      await queryClient.cancelQueries({ queryKey: viewSettingsKey });
      const previous = queryClient.getQueryData<ViewSettings>(viewSettingsKey);
      queryClient.setQueryData<ViewSettings>(viewSettingsKey, { ...(previous ?? DEFAULT_VIEW_SETTINGS), [name]: value });
      return { previous };
    },
    onError: (_error, _vars, context) => queryClient.setQueryData(viewSettingsKey, context?.previous),
  });
}
