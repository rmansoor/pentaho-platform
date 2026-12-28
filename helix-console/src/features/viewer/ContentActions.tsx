/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useRef, useState, type RefObject } from 'react';
import { useQueryClient } from '@tanstack/react-query';
import { Pencil, Printer, Puzzle, RefreshCw, Save, SaveAll } from 'lucide-react';
import { useNavigate } from '@tanstack/react-router';
import { usePluginCommands } from '../../api/plugin-menu';
import { Button, toast } from '@helix/ui';
import { repoKeys, useRepoSource } from '../../api/repo-context';
import { useBridgeUi } from '../../compat/BridgeHost';
import { useContentState } from '../../compat/content-state';
import { frameWindow, possibleExtensions, printFrame, saveContent, toggleInPlaceEdit, unsavedChanges } from './content-actions';
import type { SaveAsTarget } from './SaveAsDialog';
import { lazyDialog } from '../../shell/lazy-sheet';

/** Downloaded the first time it opens (CWBA-1058). */
const SaveAsDialog = lazyDialog(() => import('./SaveAsDialog').then((m) => m.SaveAsDialog));
import { t } from '../../i18n';

export interface ContentActionsProps {
  /** The element that holds the content's frame. */
  frameHost: RefObject<HTMLElement | null>;
  onRefresh: () => void;
  /** Edit by opening the type's editor (its EDIT perspective); absent when the type has none. */
  editor?: { editing: boolean; toggle: () => void };
  /** Whether the user may change this file: without write access there is no Edit (CWBA-372). */
  canEdit?: boolean;
  /** Where Save writes without asking: the open file; null for content not saved yet. */
  saveTarget: SaveAsTarget | null;
  /** After a save: where it went. */
  onSaved?: (target: SaveAsTarget, path: string) => void;
  /** Print the frame; off where the content has its own Print (the console's report viewer). */
  print?: boolean;
}

/** GWT kept Edit off this long after a click while the page switched mode. */
const EDIT_SETTLE_MS = 1800;

/**
 * The content toolbar's actions (CWBA-361), as the GWT console's: Refresh, Edit (the type's editor,
 * or the page's own edit mode when it asks for one), Save and Save as when the page offers to save,
 * and Print.
 */
export function ContentActions({ frameHost, onRefresh, editor, canEdit = true, saveTarget, onSaved, print = true }: ContentActionsProps) {
  const { contentEdit, editSelected, save, overlays } = useContentState();
  // Commands from overlays the page registered (registerContentOverlay, CWBA-41 PLG-03).
  const overlayCommands = (usePluginCommands(overlays, overlays.length > 0).data ?? []).filter((c) => overlays.includes(c.overlay));
  const navigate = useNavigate();
  const source = useRepoSource();
  const queryClient = useQueryClient();
  const [saveAsOpen, setSaveAsOpen] = useState(false);
  const [saving, setSaving] = useState(false);
  const [editSettling, setEditSettling] = useState(false);
  const settleTimer = useRef<ReturnType<typeof setTimeout>>(undefined);

  const toggleEdit = async () => {
    if (editSettling) return;
    if (contentEdit) {
      const next = !editSelected;
      if (!toggleInPlaceEdit(frameWindow(frameHost.current), next)) return;
      useContentState.setState({ editSelected: next });
      setEditSettling(true);
      clearTimeout(settleTimer.current);
      settleTimer.current = setTimeout(() => setEditSettling(false), EDIT_SETTLE_MS);
    } else if (editor) {
      // Back to view reloads the frame: the editor's unsaved changes would go, so ask first (CWBA-372).
      if (editor.editing && unsavedChanges(frameWindow(frameHost.current)) !== false && !(await confirmLeaveEditor())) return;
      editor.toggle();
    }
  };

  const confirmLeaveEditor = () =>
    new Promise<boolean>((resolve) =>
      useBridgeUi.setState({
        confirm: { title: t('files.viewer.leaveEditor.title'), message: t('files.viewer.leaveEditor.message'), ok: t('files.viewer.leaveEditor.ok'), cancel: t('files.viewer.leaveEditor.stay'), resolve },
      }),
    );

  const confirmOverwrite = (fileName: string) =>
    new Promise<boolean>((resolve) =>
      useBridgeUi.setState({
        confirm: { title: t('files.viewer.overwrite.title'), message: t('files.viewer.overwrite.message', { name: fileName }), ok: t('files.viewer.overwrite.ok'), cancel: t('common.cancel'), resolve },
      }),
    );

  const exists = async (path: string) => {
    try {
      await source.getItem(path);
      return true;
    } catch {
      return false;
    }
  };

  const saveTo = async (target: SaveAsTarget, askFirst: boolean) => {
    const win = frameWindow(frameHost.current);
    if (!win) {
      toast(t('files.viewer.saveFailed', { message: t('files.viewer.noFrame') }), { tone: 'danger' });
      return;
    }
    setSaving(true);
    try {
      if (askFirst) {
        // Ask before overwriting, when the page says which extension it saves as (as GWT did).
        const extensions = possibleExtensions(win);
        const fileName = extensions.length === 1 ? `${target.name}.${extensions[0]}` : null;
        const folder = target.folder === '/' ? '' : target.folder;
        if (fileName && (await exists(`${folder}/${fileName}`)) && !(await confirmOverwrite(fileName))) return;
      }
      const outcome = await saveContent(win, target.folder, target.name, true);
      if (!outcome.saved) return;
      setSaveAsOpen(false);
      toast(t('files.viewer.saved', { path: outcome.path }));
      void queryClient.invalidateQueries({ queryKey: repoKeys.all });
      onSaved?.(target, outcome.path);
    } catch (e) {
      toast(t('files.viewer.saveFailed', { message: (e as Error).message }), { tone: 'danger' });
    } finally {
      setSaving(false);
    }
  };

  const editing = contentEdit ? editSelected : !!editor?.editing;
  return (
    <>
      <Button size="sm" variant="ghost" icon={<RefreshCw size={15} aria-hidden="true" />} onClick={onRefresh}>
        {t('files.viewer.refresh')}
      </Button>
      {canEdit && (contentEdit || editor) && (
        <Button
          size="sm"
          variant={editing ? 'primary' : undefined}
          icon={<Pencil size={15} aria-hidden="true" />}
          aria-pressed={editing}
          aria-disabled={editSettling}
          title={editing ? t('files.viewer.viewHint') : t('files.viewer.editHint')}
          onClick={() => void toggleEdit()}
        >
          {t('files.viewer.edit')}
        </Button>
      )}
      {save && (
        <>
          <Button
            size="sm"
            icon={<Save size={15} aria-hidden="true" />}
            aria-disabled={saving}
            onClick={() => !saving && (saveTarget ? void saveTo(saveTarget, false) : setSaveAsOpen(true))}
          >
            {saving && !saveAsOpen ? t('files.viewer.saving') : t('files.viewer.save')}
          </Button>
          <Button size="sm" variant="ghost" icon={<SaveAll size={15} aria-hidden="true" />} aria-disabled={saving} onClick={() => !saving && setSaveAsOpen(true)}>
            {t('files.viewer.saveAsButton')}
          </Button>
        </>
      )}
      {overlayCommands.map((c) => (
        <Button key={c.url} size="sm" variant="ghost" icon={<Puzzle size={15} aria-hidden="true" />} onClick={() => void navigate({ to: '/content', search: { url: c.url, title: c.label } } as never)}>
          {c.label}
        </Button>
      ))}
      {print && (
        <Button
          size="sm"
          variant="ghost"
          icon={<Printer size={15} aria-hidden="true" />}
          onClick={() => {
            const win = frameWindow(frameHost.current);
            if (win) printFrame(win);
            else toast(t('files.viewer.noFrame'), { tone: 'danger' });
          }}
        >
          {t('files.viewer.print')}
        </Button>
      )}
      <SaveAsDialog open={saveAsOpen} initial={saveTarget} busy={saving} onClose={() => setSaveAsOpen(false)} onSave={(target) => void saveTo(target, true)} />
    </>
  );
}
