/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useEffect, useId, useRef, useState, type FormEvent } from 'react';
import { asConsole } from './plugin-modal';
import { useNavigate } from '@tanstack/react-router';
import { useQueryClient } from '@tanstack/react-query';
import { create } from 'zustand';
import { Button, Dialog, toast } from '@helix/ui';
import { repoKeys, useOpeners, useRepoSource } from '../api/repo-context';
import { kindOf } from '../api/repo';
import { parsePickList, serializePickList } from '../api/pick-lists';
import { signInUrl } from '../api/http';
import { LazyScheduleSheet as ScheduleSheet } from '../features/schedules/LazyScheduleSheet';
import type { ScheduleTarget } from '../features/schedules/ScheduleSheet';
import { LazyRunInBackgroundDialog as RunInBackgroundDialog } from '../features/schedules/LazyRunInBackgroundDialog';
import type { BackgroundTarget } from '../features/schedules/RunInBackgroundDialog';
import { installMantleBridge, type BridgeDeps, type MantleEvent } from './mantle-bridge';
import { scheduleRunningReport } from '../api/reporting';
import { useSession } from '../api/repo-context';
import { displayFolder } from '../features/files/columns';
import { useContentState } from './content-state';
import { usePluginAreas } from '../api/plugin-menu';
import type { FileChooserRequest } from '../features/files/FileChooserDialog';
import { lazyOn } from '../shell/lazy-sheet';

/** A plugin's file chooser, downloaded the first time one is asked for (CWBA-1058). */
const FileChooserDialog = lazyOn(
  () => import('../features/files/FileChooserDialog').then((m) => m.FileChooserDialog),
  (p: { request: FileChooserRequest | null }) => p.request !== null,
);
import type { RepoItem } from '../api/repo';
import { t } from '../i18n';

interface BridgeUi {
  busy: number;
  schedule: ScheduleTarget | null;
  background: BackgroundTarget | null;
  /** A plugin page's openFileDialog, waiting for the user's choice. */
  chooser: (FileChooserRequest & { resolve: (file: RepoItem | null) => void }) | null;
  adhoc: { solutionPath: string; jobId: string; recalculateFinished: string } | null;
  confirm: { title: string; message: string; ok: string; cancel: string; resolve: (ok: boolean) => void } | null;
}

export const useBridgeUi = create<BridgeUi>()(() => ({ busy: 0, schedule: null, background: null, chooser: null, adhoc: null, confirm: null }));

/** Installs window.mantle_* for plugin content and renders the UI those calls need. */
export function BridgeHost() {
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const source = useRepoSource();
  const openers = useOpeners();
  const openersRef = useRef(openers.data);
  openersRef.current = openers.data;
  const { busy, schedule, background, chooser, confirm, adhoc } = useBridgeUi();

  // Plugin perspectives (CWBA-41), for mantle_setPerspective and mantle_getPerspectives.
  const areas = usePluginAreas(useSession().data?.perspectives).data ?? [];
  const areasRef = useRef(areas);
  areasRef.current = areas;
  useEffect(() => {
    const setFavorites = async (update: (list: ReturnType<typeof parsePickList>) => ReturnType<typeof parsePickList>) => {
      const next = update(parsePickList(await source.getUserSetting('favorites')));
      await source.setUserSetting('favorites', serializePickList(next));
      await queryClient.invalidateQueries({ queryKey: ['user-settings', 'favorites'] });
    };

    const deps: BridgeDeps = {
      openFile: (path, title) => void navigate({ to: '/view', search: { path, ...(title ? { title } : {}) } }),
      openFolder: (path) => void navigate({ to: '/files', search: { path } }),
      openUrl: (url, title) => void navigate({ to: '/content', search: { url, title } }),
      // RunInBackgroundCommand opens Run in background; the schedule commands the schedule sheet.
      schedule: (path, once) => useBridgeUi.setState(once ? { background: { file: path } } : { schedule: { kind: 'new', file: path } }),
      closeContent: () => {
        if (/\/(view|content)$/.test(window.location.pathname)) window.history.back();
      },
      goToArea: (area) => void navigate({ to: `/${area}` as '/home' }),
      refreshRepository: () => void queryClient.invalidateQueries({ queryKey: repoKeys.all }),
      addFavorite: (path, title) =>
        void setFavorites((list) => (list.some((f) => f.fullPath === path) ? list : [...list, { fullPath: path, title, lastUse: 0, kind: kindOf(path) }])),
      removeFavorite: (path) => void setFavorites((list) => list.filter((f) => f.fullPath !== path)),
      isSupportedExtension: (ext) => !!openersRef.current?.[ext],
      showMessage: (title, message) => toast(title ? `${title}: ${message}` : message),
      confirm: (title, message, ok, cancel) =>
        new Promise((resolve) => useBridgeUi.setState({ confirm: { title, message, ok, cancel, resolve } })),
      setBusy: (on) => useBridgeUi.setState((s) => ({ busy: Math.max(0, s.busy + (on ? 1 : -1)) })),
      isSignedIn: async () => {
        try {
          await source.getSession();
          return true;
        } catch {
          return false;
        }
      },
      signIn: () => window.location.assign(signInUrl()),
      changePassword: () => toast(t('shell.bridge.changePassword')),
      runAdhocInBackground: (solutionPath, jobId, recalculateFinished) => useBridgeUi.setState({ adhoc: { solutionPath, jobId, recalculateFinished } }),
      warn: (message) => console.warn(message),
      contentState: (patch) => useContentState.setState(patch),
      openPerspective: (id) => {
        if (!areasRef.current.some((a) => a.id === id)) return false;
        void navigate({ to: '/p/$id', params: { id } } as never);
        return true;
      },
      pluginPerspectives: () => areasRef.current.map((a) => a.id),
      chooseFile: (request) => new Promise((resolve) => useBridgeUi.setState({ chooser: { ...request, resolve } })),
      addContentOverlay: (id) => useContentState.setState((s) => (s.overlays.includes(id) ? s : { overlays: [...s.overlays, id] })),
    };
    const uninstall = installMantleBridge(window, deps);
    return () => {
      uninstall();
      // The dialogs plugins opened go with the console that showed them.
      useBridgeUi.setState({ schedule: null, background: null, chooser: null, adhoc: null, confirm: null });
    };
  }, [navigate, queryClient, source]);

  // GWT dialogs raised the glass pane; plugins listen for it (the report viewer re-shows itself
  // when it drops). Tell them when one of the bridge's own dialogs opens or closes.
  const modalOpen = confirm !== null || schedule !== null || background !== null || chooser !== null || adhoc !== null;
  const reportedOpen = useRef(false);
  useEffect(() => {
    if (modalOpen === reportedOpen.current) return;
    reportedOpen.current = modalOpen;
    // asConsole: the console's own dialogs don't count as plugin dialogs (CWBA-829).
    asConsole(() => (window as unknown as { mantle_notifyGlasspaneListeners?: (shown: boolean) => void }).mantle_notifyGlasspaneListeners?.(modalOpen));
  }, [modalOpen]);

  const answer = (ok: boolean) => {
    confirm?.resolve(ok);
    useBridgeUi.setState({ confirm: null });
  };

  return (
    <>
      {busy > 0 && (
        <div role="progressbar" aria-label={t('common.loading')} className="fixed inset-x-0 top-0 z-50 h-1 overflow-hidden bg-accent-soft">
          <div className="h-full w-1/3 animate-[helix-busy_1.2s_ease-in-out_infinite] bg-accent motion-reduce:animate-none" />
        </div>
      )}
      <Dialog
        open={confirm !== null}
        onClose={() => answer(false)}
        title={confirm?.title ?? ''}
        description={confirm?.message}
        actions={
          <>
            <Button size="sm" onClick={() => answer(false)}>
              {confirm?.cancel ?? t('common.cancel')}
            </Button>
            <Button size="sm" variant="primary" onClick={() => answer(true)}>
              {confirm?.ok ?? t('common.ok')}
            </Button>
          </>
        }
      />
      <ScheduleSheet target={schedule} onClose={() => useBridgeUi.setState({ schedule: null })} />
      <FileChooserDialog
        request={chooser}
        onDone={(file) => {
          chooser?.resolve(file);
          useBridgeUi.setState({ chooser: null });
        }}
      />
      <RunInBackgroundDialog target={background} onClose={() => useBridgeUi.setState({ background: null })} />
      <AdhocBackgroundDialog request={adhoc} onDone={() => useBridgeUi.setState({ adhoc: null })} />
    </>
  );
}

const fire = (event: MantleEvent) =>
  (window as unknown as { mantle_fireEvent?: (t: string, e: MantleEvent) => void }).mantle_fireEvent?.('GenericEvent', event);

/**
 * The report viewer asked to move a running report to the background. Same contract as the GWT
 * AdhocRunInBackgroundCommand: GenericEvents locationPromptAttached, then locationPromptOk (output
 * folder) and locationPromptFinish (job uuid), or locationPromptCanceled.
 */
function AdhocBackgroundDialog({ request, onDone }: { request: BridgeUi['adhoc']; onDone: () => void }) {
  const source = useRepoSource();
  const session = useSession();
  const formId = useId();
  const [name, setName] = useState('');
  const [folder, setFolder] = useState('');
  const [busy, setBusy] = useState(false);

  useEffect(() => {
    if (!request) return;
    const file = request.solutionPath.slice(request.solutionPath.lastIndexOf('/') + 1);
    setName(file.replace(/\.[^.]+$/, ''));
    setFolder(session.data ? `/home/${session.data.userName}` : '/public');
    fire({ eventSubType: 'locationPromptAttached' });
  }, [request, session.data]);

  const cancel = () => {
    if (busy) return;
    fire({ eventSubType: 'locationPromptCanceled' });
    onDone();
  };

  const submit = async (e: FormEvent) => {
    e.preventDefault();
    if (!request || !name.trim() || !folder.startsWith('/') || busy) return;
    setBusy(true);
    try {
      const folderId = (await source.listFolder(folder)).folder.id;
      fire({ eventSubType: 'locationPromptOk', stringParam: folder });
      const uuid = await scheduleRunningReport(request.jobId, folderId, name.trim(), request.recalculateFinished);
      fire({ eventSubType: 'locationPromptFinish', stringParam: uuid });
      toast(t('shell.bridge.running', { name: name.trim(), folder: displayFolder(folder) }));
      onDone();
    } catch (error) {
      toast(t('shell.bridge.runFailed', { message: (error as Error).message }), { tone: 'danger' });
    } finally {
      setBusy(false);
    }
  };

  return (
    <Dialog
      open={request !== null}
      onClose={cancel}
      dismissible={!busy}
      title={t('shell.bridge.runInBackground')}
      description={t('shell.bridge.runInBackgroundHint')}
      actions={
        <>
          <Button size="sm" onClick={cancel} aria-disabled={busy}>
            {t('common.cancel')}
          </Button>
          <Button size="sm" variant="primary" type="submit" form={formId} aria-disabled={busy || !name.trim()}>
            {busy ? t('shell.bridge.moving') : t('shell.bridge.runInBackground')}
          </Button>
        </>
      }
    >
      <form id={formId} onSubmit={submit} className="flex flex-col gap-3">
        <label className="flex flex-col gap-1.5">
          <span className="text-[13px] font-semibold text-fg-soft">{t('shell.bridge.saveAs')}</span>
          <input value={name} onChange={(e) => setName(e.target.value)} className="h-10 rounded-control border border-border-strong bg-surface px-3 text-fg" />
        </label>
        <label className="flex flex-col gap-1.5">
          <span className="text-[13px] font-semibold text-fg-soft">{t('shell.bridge.inFolder')}</span>
          <input value={folder} onChange={(e) => setFolder(e.target.value)} className="h-10 rounded-control border border-border-strong bg-surface px-3 font-mono text-[13px] text-fg" />
        </label>
      </form>
    </Dialog>
  );
}
