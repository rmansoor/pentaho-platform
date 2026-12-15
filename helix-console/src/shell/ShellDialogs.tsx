import { AboutDialog } from './AboutDialog';
import { useLayoutStore } from './layout-store';
import { ShortcutsSheet } from './ShortcutsSheet';
import { LanguageDialog } from './UserMenu';

/** About, Language and the shortcut sheet, opened from the account menu, the palette or `?`. Rendered once. */
export function ShellDialogs() {
  const dialog = useLayoutStore((s) => s.shellDialog);
  const close = () => useLayoutStore.getState().setShellDialog(null);
  return (
    <>
      {dialog === 'about' && <AboutDialog open onClose={close} />}
      {dialog === 'language' && <LanguageDialog open onClose={close} />}
      {dialog === 'shortcuts' && <ShortcutsSheet open onClose={close} />}
    </>
  );
}
