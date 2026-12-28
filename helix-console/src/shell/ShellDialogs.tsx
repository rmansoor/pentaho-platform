/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { AboutDialog } from './AboutDialog';
import { useLayoutStore } from './layout-store';
import { lazySheet } from './lazy-sheet';
import { LanguageDialog } from './UserMenu';

/** Downloaded the first time Appearance opens. */
const LazyAppearanceDialog = lazySheet<{ target: true | null; onClose: () => void }>(() =>
  import('./AppearanceDialog').then(({ AppearanceDialog }) => ({ target, onClose }: { target: true | null; onClose: () => void }) => (
    <AppearanceDialog open={target !== null} onClose={onClose} />
  )),
);

/** The shortcut sheet is downloaded the first time `?` (or the palette) opens it. */
const LazyShortcutsSheet = lazySheet<{ target: true | null; onClose: () => void }>(() =>
  import('./ShortcutsSheet').then(({ ShortcutsSheet }) => ({ target, onClose }: { target: true | null; onClose: () => void }) => (
    <ShortcutsSheet open={target !== null} onClose={onClose} />
  )),
);

/** About, Language, Appearance and the shortcut sheet, opened from the account menu, the palette or `?`. Rendered once. */
export function ShellDialogs() {
  const dialog = useLayoutStore((s) => s.shellDialog);
  const close = () => useLayoutStore.getState().setShellDialog(null);
  return (
    <>
      {dialog === 'about' && <AboutDialog open onClose={close} />}
      {dialog === 'language' && <LanguageDialog open onClose={close} />}
      <LazyShortcutsSheet target={dialog === 'shortcuts' ? true : null} onClose={close} />
      <LazyAppearanceDialog target={dialog === 'appearance' ? true : null} onClose={close} />
    </>
  );
}
