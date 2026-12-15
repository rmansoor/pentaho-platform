import { AboutDialog } from './AboutDialog';
import { useLayoutStore } from './layout-store';
import { ShortcutsSheet } from './ShortcutsSheet';
import { LanguageDialog } from './UserMenu';
import { lazySheet } from './lazy-sheet';

/** Downloaded the first time Appearance opens. */
const LazyAppearanceDialog = lazySheet<{ target: true | null; onClose: () => void }>(() =>
  import('./AppearanceDialog').then(({ AppearanceDialog }) => ({ target, onClose }: { target: true | null; onClose: () => void }) => (
    <AppearanceDialog open={target !== null} onClose={onClose} />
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
      {dialog === 'shortcuts' && <ShortcutsSheet open onClose={close} />}
      <LazyAppearanceDialog target={dialog === 'appearance' ? true : null} onClose={close} />
    </>
  );
}
