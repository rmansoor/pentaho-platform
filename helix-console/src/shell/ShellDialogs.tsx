import { AboutDialog } from './AboutDialog';
import { useLayoutStore } from './layout-store';
import { lazySheet } from './lazy-sheet';
import { LanguageDialog } from './UserMenu';

/** The shortcut sheet is downloaded the first time `?` (or the palette) opens it. */
const LazyShortcutsSheet = lazySheet<{ target: true | null; onClose: () => void }>(() =>
  import('./ShortcutsSheet').then(({ ShortcutsSheet }) => ({ target, onClose }: { target: true | null; onClose: () => void }) => (
    <ShortcutsSheet open={target !== null} onClose={onClose} />
  )),
);

/** About, Language and the shortcut sheet, opened from the account menu, the palette or `?`. Rendered once. */
export function ShellDialogs() {
  const dialog = useLayoutStore((s) => s.shellDialog);
  const close = () => useLayoutStore.getState().setShellDialog(null);
  return (
    <>
      {dialog === 'about' && <AboutDialog open onClose={close} />}
      {dialog === 'language' && <LanguageDialog open onClose={close} />}
      <LazyShortcutsSheet target={dialog === 'shortcuts' ? true : null} onClose={close} />
    </>
  );
}
