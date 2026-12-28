/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { createElement } from 'react';
import { BookOpen, Eye, EyeOff, Info, Keyboard, Languages, MessageSquareText, PanelLeft, type LucideIcon } from 'lucide-react';
import type { MenuItem } from '@helix/ui';
import { useSetViewSetting, useViewSettings } from '../api/view-settings';
import { useSession } from '../api/repo-context';
import { documentationLink } from './AboutDialog';
import { useLayoutStore } from './layout-store';
import { currentLanguage, LANGUAGES, t } from '../i18n';

/*
 * One command registry (CWBA-419): a command is defined once and shown by every place that offers it: the Files View
 * menu, the account menu and the command palette (Ctrl/Cmd+K). Each place picks the commands it shows; the label,
 * icon and what it does come from here, so they can't drift apart. File actions have their own list, useFileMenu in
 * features/files/file-actions.tsx, shared by the row, context, toolbar and viewer menus; New has useNewActions.
 */

export interface Command {
  id: string;
  /** Says what choosing it does ("Show hidden files", not "Hidden files"). */
  label: string;
  Icon: LucideIcon;
  /** Extra words the palette matches. */
  keywords?: string;
  run: () => void;
  /**
   * For an on/off setting: whether it is on, and its name ("Folder tree"). Menus show it as a checkbox item with that
   * name; the palette keeps `label`, which says what choosing it does.
   */
  toggle?: { checked: boolean; name: string };
}

/** A command as a menu item (menus draw 15 px icons); an on/off setting becomes a checkbox item (CWBA-170). */
export const toMenuItem = (c: Command): MenuItem => ({
  label: c.toggle?.name ?? c.label,
  icon: createElement(c.Icon, { size: 15, 'aria-hidden': true }),
  onSelect: c.run,
  ...(c.toggle && { type: 'checkbox' as const, checked: c.toggle.checked }),
});

/** View: the per-user choices the GWT console kept under View, saved on the server. Each label says what it does. */
export function useViewCommands(): Command[] {
  const { settings } = useViewSettings();
  const set = useSetViewSetting();
  return [
    {
      id: 'view:hidden',
      label: settings.showHiddenFiles ? t('files.view.hideHidden') : t('files.view.showHidden'),
      Icon: settings.showHiddenFiles ? EyeOff : Eye,
      toggle: { checked: settings.showHiddenFiles, name: t('files.view.hiddenFiles') },
      run: () => set.mutate({ name: 'showHiddenFiles', value: !settings.showHiddenFiles }),
    },
    {
      id: 'view:tooltips',
      label: settings.descriptionsForTooltips ? t('files.view.titleTooltips') : t('files.view.descriptionTooltips'),
      Icon: MessageSquareText,
      toggle: { checked: settings.descriptionsForTooltips, name: t('files.view.descriptionsAsTooltips') },
      run: () => set.mutate({ name: 'descriptionsForTooltips', value: !settings.descriptionsForTooltips }),
    },
    {
      id: 'view:tree',
      label: settings.showFolderTree ? t('files.view.hideTree') : t('files.view.showTree'),
      Icon: PanelLeft,
      keywords: 'folders',
      toggle: { checked: settings.showFolderTree, name: t('files.view.folderTree') },
      run: () => set.mutate({ name: 'showFolderTree', value: !settings.showFolderTree }),
    },
  ];
}

/** Help and the language: the classic Help menu, also in the account menu. Documentation only when the server has it. */
export function useHelpCommands(): Command[] {
  const session = useSession();
  const setShellDialog = useLayoutStore((s) => s.setShellDialog);
  const docs = documentationLink(session.data?.documentationUrl);
  return [
    {
      id: 'help:language',
      label: `${t('shell.account.language')}: ${LANGUAGES.find((l) => l.code === currentLanguage())?.name ?? ''}`,
      Icon: Languages,
      keywords: 'locale language english deutsch',
      run: () => setShellDialog('language'),
    },
    { id: 'help:shortcuts', label: t('shell.shortcuts.title'), Icon: Keyboard, keywords: 'keys keyboard', run: () => setShellDialog('shortcuts') },
    ...(docs ? [{ id: 'help:docs', label: t('shell.account.documentation'), Icon: BookOpen, keywords: 'help manual', run: () => void window.open(docs, '_blank', 'noopener') }] : []),
    { id: 'help:about', label: t('shell.account.about'), Icon: Info, keywords: 'version', run: () => setShellDialog('about') },
  ];
}

/** The commands with these ids, in this order (a missing one is left out). */
export function pick(commands: Command[], ids: string[]): Command[] {
  return ids.flatMap((id) => commands.filter((c) => c.id === id));
}
