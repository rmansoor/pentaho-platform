import { useEffect, useRef, useState } from 'react';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { CalendarPlus, Download, Ellipsis, ExternalLink, Hourglass, LayoutPanelLeft, Share2, Star } from 'lucide-react';
import { Button, IconButton, Menu } from '@helix/ui';
import { repoKeys, useEditors, useFolder, useOpeners, useRepoSource, useSchedulableExtensions, useSession } from '../../api/repo-context';
import { useFileAccess, useFileMenu } from '../files/file-actions';
import { useFileMutations } from '../files/use-file-mutations';
import { useTrashActions } from '../files/use-trash-actions';
import { MoveDialog } from '../files/MoveDialog';
import { RenameField } from '../files/RenameField';
import { LazyScheduleSheet as ScheduleSheet } from '../schedules/LazyScheduleSheet';
import { LazyRunInBackgroundDialog as RunInBackgroundDialog } from '../schedules/LazyRunInBackgroundDialog';
import { extensionOfPath, kindOf, openUrl, toPathId, type RepoItem } from '../../api/repo';
import { parsePickList, pickListKey, recordRecent, serializePickList, usePickList, useToggleFavorite, type PickItem } from '../../api/pick-lists';
import { API_ROOT } from '../../api/http';
import { displayFolder } from '../files/columns';
import { PropertiesSheet } from '../files/PropertiesSheet';
import { ContentFrame } from './ContentFrame';
import { ContentActions } from './ContentActions';
import type { SaveAsTarget } from './SaveAsDialog';
import { ReportViewer } from './ReportViewer';
import { RunPanel } from './RunPanel';
import { pipelineRuns } from '../../api/pipeline-runs';
import { t } from '../../i18n';

export interface ViewerPageProps {
  path: string;
  /** Display title from where the file was opened; falls back to the file name. */
  title?: string;
  /** Open in the type's editor (Edit in Files). */
  startEditing?: boolean;
  /** A shared link's report parameter values (RPT-11). */
  linkValues?: Record<string, string[]>;
  /** The values now on screen, to keep in the address. */
  onLinkValues?: (values: Record<string, string[]>) => void;
  /** The run of a transformation or job that this page shows (CWDI-326), kept in the address. */
  runId?: string;
  onRun?: (id: string) => void;
  /** After a rename or move: the file at its new path. */
  onOpenFile?: (path: string, title: string) => void;
  onOpenFolder: (path: string) => void;
}

/** Reports open in the console's viewer unless the person chose the plugin's (remembered per browser). */
const CLASSIC_KEY = 'helix.reportViewer.classic';
const readClassic = () => {
  try {
    return localStorage.getItem(CLASSIC_KEY) === 'true';
  } catch {
    return false;
  }
};
const writeClassic = (on: boolean) => {
  try {
    if (on) localStorage.setItem(CLASSIC_KEY, 'true');
    else localStorage.removeItem(CLASSIC_KEY);
  } catch {
    // Storage blocked: the choice lasts for this page only.
  }
};

/** Where Save writes the open file: its folder and its name without the extension, as GWT passed them. */
const targetOf = (path: string): SaveAsTarget => {
  const name = path.slice(path.lastIndexOf('/') + 1);
  const dot = name.lastIndexOf('.');
  return { folder: path.slice(0, path.lastIndexOf('/')) || '/', name: dot > 0 ? name.slice(0, dot) : name };
};

const titleOf = (path: string) => {
  const name = path.slice(path.lastIndexOf('/') + 1);
  const dot = name.lastIndexOf('.');
  return dot > 0 ? name.slice(0, dot) : name;
};

/**
 * Opens a repository file with the plugin that renders it, in one frame inside the shell (the
 * plan's "one frame deep"). The URL is the one the GWT console uses: /api/repos/{id}/{perspective}.
 */
export function ViewerPage({ path, title: givenTitle, startEditing = false, linkValues, onLinkValues, runId, onRun, onOpenFolder, onOpenFile }: ViewerPageProps) {
  const openers = useOpeners();
  const source = useRepoSource();
  const queryClient = useQueryClient();
  const favorites = usePickList('favorites');
  const toggleFavorite = useToggleFavorite();
  const [sharing, setSharing] = useState(false);
  const [scheduling, setScheduling] = useState(false);
  const [backgroundOpen, setBackgroundOpen] = useState(false);
  // The console report viewer's current parameter values (RPT-10).
  const [reportValues, setReportValues] = useState<Record<string, string[]> | undefined>(undefined);
  const schedulable = useSchedulableExtensions();
  const session = useSession();
  const maySchedule = session.data?.permissions.canSchedule !== false;
  // Run in background (CWBA-31) needs the right to run schedules.
  const mayRunInBackground = session.data?.permissions.canExecuteSchedules !== false;
  const recorded = useRef<string | null>(null);
  const [classic, setClassic] = useState(readClassic);
  const editors = useEditors();
  const frameHost = useRef<HTMLDivElement>(null);
  const [reloads, setReloads] = useState(0);
  const [editing, setEditing] = useState(startEditing);
  const [saveTarget, setSaveTarget] = useState<SaveAsTarget>(() => targetOf(path));
  // Another file in this page (a tab switch keeps the page): back to viewing it.
  useEffect(() => {
    setEditing(startEditing);
    setSaveTarget(targetOf(path));
  }, [path, startEditing]);

  const folder = path.slice(0, path.lastIndexOf('/')) || '/';
  const title = givenTitle || titleOf(path);
  const item: RepoItem = { id: path, path, name: path.slice(path.lastIndexOf('/') + 1), title, folder: false, hidden: false, kind: kindOf(path), created: null, modified: null };
  const ext = extensionOfPath(path);
  const perspective = openers.data?.[ext];
  const editPerspective = editors.data?.[ext];
  // Edit is for those who may change the file (CWBA-372): the button, and a page opened to edit, wait
  // for the answer, so the editor never shows for a moment to someone who may only read.
  const access = useFileAccess(item, true);
  const mayEdit = access.data?.write === true;
  const inEditor = editing && mayEdit;
  // Edit shows the type's editor (CDE's wcdf.edit, Studio's xboard.edit, xview, xtable, ktr/kjb) in the same frame.
  const url = perspective || editPerspective ? openUrl(path, inEditor && editPerspective ? editPerspective : (perspective ?? editPerspective!)) : undefined;
  const isFavorite = !!favorites.data?.some((f) => f.fullPath === path);
  // Pentaho reports get the console's own viewer; everything else the plugin's page.
  const isReport = ext === 'prpt' && !!url;
  const builtIn = isReport && !classic;
  // Transformations and jobs: where they run on workers, the console's own panel. The plugin's page runs the file by being
  // opened, so it isn't shown before the server has said that files run in the server here.
  const isPipeline = (ext === 'ktr' || ext === 'kjb') && !!perspective && !inEditor;
  const runs = useQuery({ queryKey: ['pipeline-runs', 'status'], queryFn: ({ signal }) => pipelineRuns.status(signal), enabled: isPipeline, staleTime: 0 });
  const runPanel = isPipeline && (runs.data?.enabled === true || !!runId);

  // More actions (CWBA-370): the file's actions that have no button here, as in the file browser.
  // Move, Duplicate and Send to trash need the repository's id: the item itself, loaded.
  const repoItem = useQuery({
    queryKey: [...repoKeys.all, 'item', path],
    queryFn: ({ signal }) => source.getItem(path, signal),
  });
  const [menuOpen, setMenuOpen] = useState(false);
  const [renaming, setRenaming] = useState(false);
  const [moving, setMoving] = useState<RepoItem[] | null>(null);
  const [info, setInfo] = useState(false);
  const mutations = useFileMutations();
  const { moveToTrash } = useTrashActions();
  const siblings = useFolder(folder, renaming);
  const base = folder === '/' ? '' : folder;
  const dotExt = ext ? `.${ext}` : '';
  const moreActions = useFileMenu(
    repoItem.data ? [repoItem.data] : [],
    {
      move: setMoving,
      duplicate: (file) => mutations.duplicate.mutate(file),
      rename: () => setRenaming(true),
      info: () => setInfo(true),
      trash: (files) => moveToTrash.mutate(files, { onSuccess: () => onOpenFolder(folder) }),
    },
    // the star button is Favorite here
    { active: menuOpen, exclude: ['favorite'] },
  );

  // Opening a file records it in Recent, shared with the GWT console.
  useEffect(() => {
    if (!url || recorded.current === path) return;
    recorded.current = path;
    // Acceptance (HOM-02): the file is at the top of Recents at once, before the save comes back.
    const shown = queryClient.getQueryData<PickItem[]>(pickListKey('recent'));
    if (shown) queryClient.setQueryData(pickListKey('recent'), recordRecent(shown, path, title));
    void (async () => {
      try {
        const next = recordRecent(parsePickList(await source.getUserSetting('recent')), path, title);
        await source.setUserSetting('recent', serializePickList(next));
        await queryClient.invalidateQueries({ queryKey: ['user-settings', 'recent'] });
      } catch {
        // Recents are a convenience; a failure here must not get in the way of the report.
      }
    })();
  }, [url, path, title, source, queryClient]);

  return (
    <div className="-mx-4 -mb-6 flex h-[calc(100dvh-var(--hx-topbar-h)-var(--hx-tabs-h,0px))] flex-col md:-mx-8">
      <header className="flex flex-wrap items-center gap-3 px-4 pb-3 md:px-8">
        <div className="min-w-0 flex-1">
          <nav aria-label={t('files.breadcrumb')} className="text-[13px] text-fg-muted">
            <a
              href={`?path=${encodeURIComponent(folder)}`}
              onClick={(e) => {
                e.preventDefault();
                onOpenFolder(folder);
              }}
              className="text-fg-muted no-underline hover:text-accent hover:underline"
            >
              {displayFolder(folder)}
            </a>
          </nav>
          {renaming && repoItem.data ? (
            <div className="max-w-[560px] text-[16px]">
              <RenameField
                item={repoItem.data}
                siblings={siblings.data?.children ?? []}
                onCancel={() => setRenaming(false)}
                onRename={(name) => {
                  setRenaming(false);
                  mutations.rename.mutate(
                    { item: repoItem.data!, name },
                    { onSuccess: () => onOpenFile?.(`${base}/${name}${dotExt}`, name) },
                  );
                }}
              />
            </div>
          ) : (
            <h1 className="m-0 truncate text-[22px] font-extrabold tracking-[-0.02em]">{title}</h1>
          )}
        </div>
        {url && !runPanel && (
          <div role="toolbar" aria-label={t('files.viewer.toolbar')} className="flex flex-wrap items-center gap-2">
            <ContentActions
              frameHost={frameHost}
              onRefresh={() => setReloads((n) => n + 1)}
              editor={editPerspective && !builtIn ? { editing: inEditor, toggle: () => setEditing(!inEditor) } : undefined}
              canEdit={mayEdit}
              saveTarget={saveTarget}
              onSaved={(target) => setSaveTarget(target)}
              print={!builtIn}
            />
          </div>
        )}
        <IconButton
          size="sm"
          variant="ghost"
          aria-label={isFavorite ? t('files.removeFavorite') : t('files.addFavorite')}
          aria-pressed={isFavorite}
          title={isFavorite ? t('files.removeFavorite') : t('files.addFavorite')}
          onClick={() => toggleFavorite.mutate({ path, title, kind: item.kind })}
        >
          <Star size={16} aria-hidden="true" className={isFavorite ? 'fill-highlight text-highlight' : undefined} />
        </IconButton>
        <Button size="sm" icon={<Share2 size={15} aria-hidden="true" />} onClick={() => setSharing(true)}>
          {t('files.share')}
        </Button>
        {schedulable.data?.includes(ext) && maySchedule && (
          <Button size="sm" icon={<CalendarPlus size={15} aria-hidden="true" />} onClick={() => setScheduling(true)}>
            {t('files.schedule')}
          </Button>
        )}
        {schedulable.data?.includes(ext) && mayRunInBackground && (
          <Button size="sm" variant="ghost" icon={<Hourglass size={15} aria-hidden="true" />} onClick={() => setBackgroundOpen(true)}>
            {t('files.runInBackground')}
          </Button>
        )}
        {isReport && (
          <Button
            size="sm"
            variant="ghost"
            icon={<LayoutPanelLeft size={15} aria-hidden="true" />}
            title={classic ? t('files.viewer.builtInHint') : t('files.viewer.classicHint')}
            onClick={() => {
              writeClassic(!classic);
              setClassic(!classic);
            }}
          >
            {classic ? t('files.viewer.builtIn') : t('files.viewer.classic')}
          </Button>
        )}
        {url && (
          <a
            href={url}
            target="_blank"
            rel="noopener"
            className="inline-flex h-9 items-center gap-2 rounded-control border border-border-strong bg-surface px-3.5 text-[13px] font-semibold text-fg no-underline hover:bg-accent-soft"
          >
            <ExternalLink size={15} aria-hidden="true" />
            {t('files.viewer.newWindow')}
          </a>
        )}
        {moreActions.length > 0 && (
          <Menu
            items={moreActions}
            onOpenChange={setMenuOpen}
            trigger={(props) => (
              <IconButton size="sm" aria-label={t('files.moreActions')} title={t('files.moreActions')} {...props}>
                <Ellipsis size={16} aria-hidden="true" />
              </IconButton>
            )}
          />
        )}
      </header>

      <div ref={frameHost} className="min-h-0 flex-1 border-t border-divider bg-surface">
        {openers.isPending || (isPipeline && runs.isPending) ? (
          <p className="m-0 p-8 text-fg-muted">{t('common.loading')}</p>
        ) : builtIn ? (
          <ReportViewer
            key={`${path}#${reloads}`}
            file={path}
            title={title}
            initialValues={linkValues}
            onValuesChange={(values) => {
              setReportValues(values);
              // Keep the address in step, so it can be shared (RPT-11); unchanged values don't touch history.
              if (JSON.stringify(values) !== JSON.stringify(linkValues ?? {})) onLinkValues?.(values);
            }}
          />
        ) : isPipeline && runs.isError ? (
          <div className="flex flex-col items-center gap-3 px-6 py-16 text-center">
            <p role="alert" className="m-0 font-bold">
              {t('runs.statusFailed')}
            </p>
            <Button onClick={() => void runs.refetch()}>{t('runs.tryAgain')}</Button>
          </div>
        ) : runPanel ? (
          <RunPanel key={runId} path={path} status={runs.data!} values={linkValues} runId={runId} onRun={(id) => onRun?.(id)} />
        ) : url ? (
          <ContentFrame
            key={`${url}#${reloads}`}
            src={url}
            title={title}
          />
        ) : (
          <div className="flex flex-col items-center gap-3 px-6 py-16 text-center">
            <p className="m-0 font-bold">{ext ? t('files.viewer.noViewer', { ext }) : t('files.viewer.noViewerUnknown')}</p>
            <p className="m-0 max-w-[50ch] text-fg-muted">
              {t('files.viewer.noViewerHint')}
            </p>
            <a
              href={`${API_ROOT}/repo/files/${toPathId(path)}/download`}
              className="inline-flex h-9 items-center gap-2 rounded-control bg-accent px-3.5 text-[13px] font-bold text-accent-ink no-underline hover:bg-accent-hover"
            >
              <Download size={15} aria-hidden="true" />
              {t('files.viewer.download')}
            </a>
          </div>
        )}
      </div>

      <PropertiesSheet item={sharing ? item : null} initialTab="sharing" onClose={() => setSharing(false)} />
      <PropertiesSheet item={info ? (repoItem.data ?? item) : null} initialTab="general" onClose={() => setInfo(false)} />
      <MoveDialog
        items={moving}
        busy={mutations.move.isPending}
        onClose={() => setMoving(null)}
        onMove={(target) =>
          moving &&
          mutations.move.mutate(
            { items: moving, folder: target },
            {
              onSuccess: () => onOpenFile?.(`${target === '/' ? '' : target}/${moving[0]!.name}`, title),
              onSettled: () => setMoving(null),
            },
          )
        }
      />
      <ScheduleSheet target={scheduling ? { kind: 'new', file: path, title, parameters: builtIn ? reportValues : undefined } : null} onClose={() => setScheduling(false)} />
      <RunInBackgroundDialog target={backgroundOpen ? { file: path, title, parameters: builtIn ? reportValues : undefined } : null} onClose={() => setBackgroundOpen(false)} />
    </div>
  );
}
