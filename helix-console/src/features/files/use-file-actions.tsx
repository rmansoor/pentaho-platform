import { useEffect, useId, useState, type ReactNode } from 'react';
import { useQueryClient } from '@tanstack/react-query';
import { useNavigate } from '@tanstack/react-router';
import { create } from 'zustand';
import { createJSONStorage, persist } from 'zustand/middleware';
import { Button, Dialog, toast } from '@helix/ui';
import { repoKeys, useEditors, useOpeners, useRepoSource } from '../../api/repo-context';
import { extensionOfPath, OVERWRITE_MODE, openUrl, type OverwriteMode, type RepoItem } from '../../api/repo';
import { displayFolder } from './columns';
import type { Opening } from './move-visibility';
import { lazySheet } from '../../shell/lazy-sheet';

/** Downloaded the first time a move would open something up. */
const LazyMoveOpensDialog = lazySheet(() =>
  Promise.all([import('./MoveOpensDialog'), loadTexts('fileDialogs')]).then(([m]) => m.MoveOpensDialog),
);
import { loadTexts, t } from '../../i18n';

/*
 * File actions the classic console had and Files was missing (CWBA-24): cut, copy and paste with the clash
 * dialog, Edit, and Open in new window. One clipboard for the console, so items cut in one folder can be pasted
 * in another, as in the GWT console. Rename (F2) is in place: RenameField, the same as the menus' Rename. The
 * menus themselves are built from one list: useFileMenu (file-actions.tsx).
 */

export interface Clipboard {
  action: 'cut' | 'copy' | null;
  items: RepoItem[];
}

export const CLIPBOARD_STORAGE_KEY = 'helix.console.clipboard';

/** Kept for the browser tab's session, as the opened tabs are: a reload doesn't lose what was cut or copied. */
export const useClipboard = create<Clipboard>()(
  persist(() => ({ action: null, items: [] }) as Clipboard, { name: CLIPBOARD_STORAGE_KEY, storage: createJSONStorage(() => sessionStorage) }),
);

const parentOf = (path: string) => path.slice(0, path.lastIndexOf('/')) || '/';

/** FIL-03: what's being dragged from the file table to a tree folder (dataTransfer can't carry the items). */
export const DRAG_TYPE = 'application/x-helix-items';
export const useDragged = create<{ items: RepoItem[] }>(() => ({ items: [] }));

/** A file's name without its extension: what rename edits (the server keeps the extension). */
export function baseName(item: RepoItem): string {
  if (item.folder) return item.name;
  const dot = item.name.lastIndexOf('.');
  return dot > 0 ? item.name.slice(0, dot) : item.name;
}

export function useFileActions() {
  const source = useRepoSource();
  const queryClient = useQueryClient();
  const navigate = useNavigate();
  const editors = useEditors();
  const openers = useOpeners();
  const clipboard = useClipboard();
  const [clash, setClash] = useState<{ dest: string; names: string[]; resolve: (mode: OverwriteMode | null) => void } | null>(null);
  const [busy, setBusy] = useState(false);
  const [opens, setOpens] = useState<{ opening: Opening; dest: string; copy: boolean; resolve: (move: boolean) => void } | null>(null);

  const refresh = () => queryClient.invalidateQueries({ queryKey: repoKeys.all });

  const canEdit = (item: RepoItem | undefined) => !!item && !item.folder && !!editors.data?.[extensionOfPath(item.path)];
  const canOpenInNewWindow = (item: RepoItem | undefined) => !!item && !item.folder && !!openers.data?.[extensionOfPath(item.path)];

  /** Edit: the viewer, switched to the type's editor (CDE's wcdf.edit, Studio's xboard.edit). */
  const edit = (item: RepoItem) => void navigate({ to: '/view', search: { path: item.path, title: item.title, edit: true } } as never);

  /** As the classic console's "Open in new window": the plugin's own page, in a browser tab of its own. */
  const openInNewWindow = (item: RepoItem) => {
    const perspective = openers.data?.[extensionOfPath(item.path)];
    if (perspective) window.open(openUrl(item.path, perspective), '_blank', 'noopener');
  };

  const cut = (items: RepoItem[]) => {
    if (!items.length) return;
    useClipboard.setState({ action: 'cut', items });
    toast(t('files.clipboard.cut', { count: items.length }));
  };
  const copy = (items: RepoItem[]) => {
    if (!items.length) return;
    useClipboard.setState({ action: 'copy', items });
    toast(t('files.clipboard.copied', { count: items.length }));
  };

  /** Pastes the clipboard into `dest`; asks what to do when names are taken there (Keep both, Replace, Skip). */
  const paste = (dest: string) => {
    const { action, items } = useClipboard.getState();
    if (!action) return Promise.resolve();
    return transfer(dest, action, items, true);
  };

  /** FIL-03: items dropped on a tree folder: moved, or copied with Ctrl/Alt. The clipboard is left as it is. */
  const drop = (dest: string, items: RepoItem[], copy: boolean) => transfer(dest, copy ? 'copy' : 'cut', items, false);

  /** Copies or moves `items` into `dest` (paste and drop), with the clash dialog. */
  const transfer = async (dest: string, action: 'cut' | 'copy', items: RepoItem[], fromClipboard: boolean) => {
    if (!items.length || busy) return;
    if (items.some((i) => i.folder && (dest === i.path || dest.startsWith(`${i.path}/`)))) {
      toast(t('files.clipboard.intoItself'), { tone: 'danger' });
      return;
    }
    const elsewhere = items.filter((i) => parentOf(i.path) !== dest);
    if (action === 'cut' && !elsewhere.length) {
      toast(t('files.clipboard.alreadyHere'));
      return;
    }
    setBusy(true);
    try {
      const listing = await source.listFolder(dest, undefined, { showHidden: true });
      const taken = new Set(listing.children.map((c) => c.name));
      // As GWT: only items from another folder clash; a copy into its own folder always keeps both.
      const clashing = elsewhere.filter((i) => taken.has(i.name));
      let mode: OverwriteMode = OVERWRITE_MODE.keepBoth;
      if (clashing.length) {
        const chosen = await new Promise<OverwriteMode | null>((resolve) => setClash({ dest, names: clashing.map((i) => i.title || i.name), resolve }));
        setClash(null);
        if (chosen === null) return;
        mode = chosen;
      }
      // Inheriting items take the target folder's permissions, moved or copied (checked on a real server): if more
      // people could read them there, ask first. Items with their own permissions keep them either way.
      const { moveOpens } = await import('./move-visibility');
      const opening = await moveOpens(source, elsewhere, dest);
      if (opening) {
        const go = await new Promise<boolean>((resolve) => setOpens({ opening, dest, copy: action === 'copy', resolve }));
        setOpens(null);
        if (!go) return;
      }
      const clashIds = new Set(clashing.map((i) => i.id));
      if (action === 'copy') {
        const here = items.filter((i) => parentOf(i.path) === dest);
        const there = items.filter((i) => parentOf(i.path) !== dest);
        if (there.length) await source.copyItems(dest, there.map((i) => i.id), mode);
        if (here.length) await source.copyItems(dest, here.map((i) => i.id), OVERWRITE_MODE.keepBoth);
        toast(t('files.clipboard.pasted', { count: items.length, folder: displayFolder(dest) }));
      } else {
        // The server's move can't handle a clash: clashing items are copied with the choice, then their original
        // goes to the Trash (so nothing is lost if that fails); the others simply move.
        const plain = elsewhere.filter((i) => !clashIds.has(i.id));
        if (plain.length) await source.moveItems(dest, plain.map((i) => i.id));
        const replaced = mode === OVERWRITE_MODE.skip ? [] : clashing;
        if (replaced.length) {
          await source.copyItems(dest, replaced.map((i) => i.id), mode);
          await source.moveToTrash(replaced.map((i) => i.id));
        }
        if (fromClipboard) useClipboard.setState({ action: null, items: [] });
        toast(t('files.clipboard.moved', { count: plain.length + replaced.length, folder: displayFolder(dest) }));
      }
    } catch (e) {
      toast(t('files.clipboard.failed', { message: (e as Error).message }), { tone: 'danger' });
    } finally {
      setBusy(false);
      void refresh();
    }
  };

  const dialogs: ReactNode = (
    <>
      <PasteClashDialog request={clash} />
      <LazyMoveOpensDialog target={opens} onAnswer={(move) => opens?.resolve(move)} />
    </>
  );

  return {
    clipboard,
    canPaste: !!clipboard.action && clipboard.items.length > 0,
    pasting: busy,
    cut,
    copy,
    paste,
    drop,
    canEdit,
    edit,
    canOpenInNewWindow,
    openInNewWindow,
    dialogs,
  };
}

/** The classic overwrite prompt: Keep both (rename, the default), Replace, or Skip the items already there. */
function PasteClashDialog({ request }: { request: { dest: string; names: string[]; resolve: (mode: OverwriteMode | null) => void } | null }) {
  const [mode, setMode] = useState<OverwriteMode>(OVERWRITE_MODE.keepBoth);
  const group = useId();
  useEffect(() => {
    if (request) setMode(OVERWRITE_MODE.keepBoth);
  }, [request]);
  if (!request) return null;
  const options: Array<{ value: OverwriteMode; label: string; hint: string }> = [
    { value: OVERWRITE_MODE.keepBoth, label: t('files.pasteClash.keepBoth'), hint: t('files.pasteClash.keepBothHint') },
    { value: OVERWRITE_MODE.replace, label: t('files.pasteClash.replace'), hint: t('files.pasteClash.replaceHint') },
    { value: OVERWRITE_MODE.skip, label: t('files.pasteClash.skip'), hint: t('files.pasteClash.skipHint') },
  ];
  return (
    <Dialog
      open
      onClose={() => request.resolve(null)}
      title={t('files.pasteClash.title', { count: request.names.length })}
      description={t('files.pasteClash.description', { names: request.names.slice(0, 3).join(', '), more: Math.max(0, request.names.length - 3), folder: displayFolder(request.dest) })}
      actions={
        <>
          <Button size="sm" onClick={() => request.resolve(null)}>
            {t('common.cancel')}
          </Button>
          <Button size="sm" variant="primary" onClick={() => request.resolve(mode)}>
            {t('files.pasteClash.paste')}
          </Button>
        </>
      }
    >
      <fieldset className="m-0 flex flex-col gap-2 border-0 p-0">
        <legend className="sr-only">{t('files.pasteClash.legend')}</legend>
        {options.map((o) => (
          <label key={o.value} className="flex cursor-pointer items-start gap-2.5 rounded-control border border-border px-3 py-2.5 has-checked:border-accent has-checked:bg-accent-soft">
            <input type="radio" name={group} checked={mode === o.value} onChange={() => setMode(o.value)} className="mt-1 accent-[var(--hx-accent)]" />
            <span>
              <span className="block font-semibold">{o.label}</span>
              <span className="block text-[13px] text-fg-muted">{o.hint}</span>
            </span>
          </label>
        ))}
      </fieldset>
    </Dialog>
  );
}
