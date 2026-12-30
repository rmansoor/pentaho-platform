/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useMemo, useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Link } from '@tanstack/react-router';
import { Boxes, Cable, Cloud, Database, Download, Ellipsis, FileCode2, Globe, Pencil, Plus, RefreshCw, Search, Settings, Trash2, type LucideIcon } from 'lucide-react';
import { Button, Card, cn, Dialog, IconButton, Menu, Tabs, toast, type MenuItem } from '@helix/ui';
import {
  dataSourceLabel,
  dataSourceKeys,
  dataSourceName,
  modelEditUrl,
  useDataSources,
  useEditableModels,
  useModelDesigner,
  useDataSourceSource,
  type DataSource,
  type DataSourceKind,
} from '../../api/datasources';
import { QueryError } from '../files/QueryError';
import { ConnectionSheet, type ConnectionTarget } from './ConnectionSheet';
import { useEngines } from '../../api/engines';
import { EngineMissing } from '../files/EngineMissing';
import { ConnectorConnectionsCard } from './ConnectorConnectionsCard';
import { ConnectionsUpgradeCard } from './ConnectionsUpgradeCard';
import { t } from '../../i18n';
import { entryState } from '../../api/plugin-extensions';
import { datasetKeys, useDatasetSource } from '../../api/datasets';
import { useSession } from '../../api/repo-context';
import { ReportAccess, ReportAccessHelp, useReportAccess } from './ReportAccess';

const ICON: Record<DataSourceKind, LucideIcon> = { jdbc: Cable, analysis: Boxes, metadata: FileCode2, dsw: Database };
const ORDER: DataSourceKind[] = ['jdbc', 'analysis', 'metadata', 'dsw'];

type ConnectionTab = 'sources' | 'cloud' | 'apis';

/**
 * Connections and models (CWBA-785, C2; "Data sources" before): database connections, analysis schemas and metadata
 * models, with export, edit (in Studio Models) and delete; then, read only, the cloud storage shared with the user and
 * the API connections datasets may read. Those are managed in Administration › Connections.
 */
export function DataSourcesPage({ tab, onTab }: { tab?: 'cloud' | 'apis'; onTab?: (tab: 'cloud' | 'apis' | undefined) => void } = {}) {
  const current: ConnectionTab = tab ?? 'sources';
  const sources = useDataSources();
  // The model editor an installed plugin declares (Studio Models, CWBA-314, CWBA-590), when the user may design models.
  const editor = useModelDesigner().data ?? undefined;
  const designer = !!editor && entryState(editor.plugin) === 'open';
  // Which of them this user may change there (CWBA-360): Edit shows only on those.
  const editable = useEditableModels(designer ? editor : undefined).data;
  const api = useDataSourceSource();
  const queryClient = useQueryClient();
  // CWBA-1281: administrators allow connections in reports here (Studio Reporting's approved data sources)
  const reportAccess = useReportAccess();
  const [query, setQuery] = useState('');
  const [kind, setKind] = useState<'' | DataSourceKind>('');
  const [deleting, setDeleting] = useState<DataSource | null>(null);
  const [editing, setEditing] = useState<ConnectionTarget | null>(null);
  /** A row's less used actions, with text (CWBA-785, C1). */
  const rowMenu = (source: DataSource): MenuItem[] => [
    ...(source.downloadUrl
      ? [{ label: t('datasources.export'), icon: <Download size={15} aria-hidden="true" />, onSelect: () => download(source.downloadUrl!) }]
      : []),
    {
      label: t('common.delete'),
      icon: <Trash2 size={15} aria-hidden="true" />,
      tone: 'danger' as const,
      onSelect: () => setDeleting(source),
      separatorBefore: !!source.downloadUrl,
    },
  ];

  const remove = useMutation({
    mutationFn: (source: DataSource) => api.remove(source),
    onSuccess: (_, source) => {
      toast(t('datasources.deleted', { kind: source.kind, name: dataSourceName(source) }));
      setDeleting(null);
    },
    onSettled: () => queryClient.invalidateQueries({ queryKey: dataSourceKeys.all }),
    onError: (e: Error) => toast(t('datasources.deleteFailed', { message: e.message }), { tone: 'danger' }),
  });

  // CWBA-1036: without the Analysis engine its models are kept but not listed one by one: one line says how many
  const engines = useEngines();
  const analysis = engines.state('analysis').runtime;
  const kept = analysis ? 0 : (sources.data ?? []).filter((s) => s.kind === 'analysis').length;
  const kinds = analysis ? ORDER : ORDER.filter((k) => k !== 'analysis');
  const visible = useMemo(() => {
    const q = query.trim().toLowerCase();
    return (sources.data ?? [])
      .filter((s) => analysis || s.kind !== 'analysis')
      .filter((s) => (!kind || s.kind === kind) && (!q || dataSourceName(s).toLowerCase().includes(q) || (s.detail ?? '').toLowerCase().includes(q)))
      .sort((a, b) => ORDER.indexOf(a.kind) - ORDER.indexOf(b.kind) || dataSourceName(a).localeCompare(dataSourceName(b)));
  }, [sources.data, query, kind, analysis]);

  const counts = useMemo(() => {
    const c: Partial<Record<DataSourceKind, number>> = {};
    for (const s of sources.data ?? []) c[s.kind] = (c[s.kind] ?? 0) + 1;
    return c;
  }, [sources.data]);

  return (
    <div className="flex flex-col gap-5 pt-1">
      <header className="flex flex-wrap items-end gap-3">
        <h1 className="m-0 min-w-0 flex-1 text-[28px] font-extrabold tracking-[-0.02em]">{t('datasources.title')}</h1>
        {current === 'sources' && designer && (
          // a console tab, so the rail and Home stay (CWBA-387)
          <Link
            to="/content"
            search={{ url: editor!.home, title: t('datasources.modelsTab') }}
            title={t('datasources.newModelHint')}
            className="inline-flex h-8 items-center gap-1.5 rounded-control border border-border bg-surface px-3 text-[13px] font-semibold text-fg no-underline hover:bg-accent-soft"
          >
            <Boxes size={15} aria-hidden="true" />
            {t('datasources.newModel')}
          </Link>
        )}
        {current === 'sources' && (
          <Button variant="primary" size="sm" icon={<Plus size={15} aria-hidden="true" />} onClick={() => setEditing({ kind: 'new' })}>
            {t('datasources.newConnection')}
          </Button>
        )}
      </header>

      <Tabs
        label={t('datasources.tabs.label')}
        tabs={[
          { id: 'sources', label: t('datasources.tabs.sources') },
          { id: 'cloud', label: t('datasources.tabs.cloud') },
          { id: 'apis', label: t('datasources.tabs.apis') },
        ]}
        value={current}
        onChange={(next) => onTab?.(next === 'sources' ? undefined : next)}
      >
        {(shown) =>
          shown === 'cloud' ? (
            <SharedCloudList />
          ) : shown === 'apis' ? (
            <ApiNamesList />
          ) : (
      <div className="flex flex-col gap-5">
      <Card className="overflow-hidden">
        <div className="flex flex-wrap items-center gap-2 border-b border-divider px-[18px] py-3.5">
          <label className="flex h-9 min-w-[200px] flex-1 items-center gap-2 rounded-control border border-border bg-surface px-3 sm:max-w-[320px]">
            <Search size={15} className="text-fg-muted" aria-hidden="true" />
            <span className="sr-only">{t('datasources.search')}</span>
            <input
              type="search"
              data-shortcut="filter"
              value={query}
              onChange={(e) => setQuery(e.target.value)}
              placeholder={t('datasources.searchPlaceholder')}
              className="min-w-0 flex-1 bg-transparent text-fg outline-none placeholder:text-fg-muted"
            />
          </label>
          <div role="group" aria-label={t('datasources.filter')} className="flex flex-wrap gap-1">
            {(['', ...kinds] as const).map((k) => (
              <button
                key={k || 'all'}
                type="button"
                aria-pressed={kind === k}
                onClick={() => setKind(k)}
                className={cn(
                  'h-8 rounded-full px-3 text-[12.5px] font-semibold',
                  kind === k ? 'bg-accent text-accent-ink' : 'bg-divider text-fg-soft hover:bg-accent-soft',
                )}
              >
                {k ? (counts[k] ? t('datasources.kindCount', { kind: dataSourceLabel(k), count: counts[k] }) : dataSourceLabel(k)) : t('datasources.all')}
              </button>
            ))}
          </div>
          <div className="flex-1" />
          <IconButton size="sm" variant="ghost" aria-label={t('common.refresh')} title={t('common.refresh')} onClick={() => void sources.refetch()}>
            <RefreshCw size={16} aria-hidden="true" className={sources.isFetching ? 'animate-spin motion-reduce:animate-none' : undefined} />
          </IconButton>
        </div>

        {kept > 0 && (
          <div className="border-b border-divider px-[18px] py-2.5">
            <EngineMissing compact engine="analysis" isAdministrator={engines.isAdministrator} message={t('datasources.analysisKept', { count: kept })} />
          </div>
        )}
        {sources.isPending ? (
          <p className="m-0 px-[18px] py-10 text-fg-muted">{t('datasources.loading')}</p>
        ) : sources.isError ? (
          <QueryError error={sources.error} onRetry={() => void sources.refetch()} />
        ) : visible.length === 0 ? (
          <p className="m-0 px-[18px] py-12 text-center text-fg-muted">
            {sources.data.length ? t('datasources.noMatch') : t('datasources.none')}
          </p>
        ) : (
          <ul aria-label={t('datasources.listLabel')} className="m-0 list-none p-0">
            {visible.map((source) => {
              const Icon = ICON[source.kind];
              return (
                <li key={`${source.kind}:${source.id}`} className="flex items-center gap-3 border-t border-divider px-[18px] py-2.5 first:border-t-0">
                  <span aria-hidden="true" className="grid size-[30px] shrink-0 place-items-center rounded-[9px] bg-accent-soft text-accent">
                    <Icon size={16} />
                  </span>
                  <span className="flex min-w-0 flex-1 flex-col">
                    <span className="truncate font-semibold">{dataSourceName(source)}</span>
                    <span className="truncate text-[12.5px] text-fg-muted">
                      {dataSourceLabel(source.kind)}
                      {source.detail ? ` · ${source.detail}` : ''}
                    </span>
                  </span>
                  {/* CWBA-785 C1: Edit as a labelled button; Export and Delete in a menu with text */}
                  {(() => {
                    const name = dataSourceName(source);
                    const href = source.kind === 'jdbc' ? undefined : modelEditUrl(source, editable, designer ? editor : undefined);
                    return (
                      <>
                        {source.kind === 'jdbc' && <ReportAccess access={reportAccess} name={source.id} />}
                        {source.kind === 'jdbc' && (
                          <Button size="sm" icon={<Pencil size={15} aria-hidden="true" />} aria-label={t('datasources.editNamed', { name })} onClick={() => setEditing({ kind: 'edit', name: source.id })}>
                            {t('common.edit')}
                          </Button>
                        )}
                        {href && (
                          // a link, so it opens in a console tab (CWBA-387) and can be opened in a new window
                          <Link
                            to="/content"
                            search={{ url: href, title: name }}
                            aria-label={t('datasources.editModelNamed', { name })}
                            title={t('datasources.editModel')}
                            className="inline-flex h-8 items-center gap-1.5 rounded-control border border-border bg-surface px-3 text-[13px] font-semibold text-fg no-underline hover:bg-accent-soft"
                          >
                            <Pencil size={15} aria-hidden="true" />
                            {t('common.edit')}
                          </Link>
                        )}
                        <Menu
                          items={rowMenu(source)}
                          trigger={(props) => (
                            <IconButton size="sm" variant="ghost" aria-label={t('datasources.moreFor', { name })} title={t('datasources.moreFor', { name })} {...props}>
                              <Ellipsis size={16} aria-hidden="true" />
                            </IconButton>
                          )}
                        />
                      </>
                    );
                  })()}
                </li>
              );
            })}
          </ul>
        )}
        <ReportAccessHelp access={reportAccess} />
      </Card>

      <ConnectorConnectionsCard />
      <ConnectionsUpgradeCard />
      </div>
          )
        }
      </Tabs>

      <ConnectionSheet target={editing} onClose={() => setEditing(null)} />
      <Dialog
        open={deleting !== null}
        onClose={() => !remove.isPending && setDeleting(null)}
        title={t('datasources.deleteTitle', { name: deleting ? dataSourceName(deleting) : '' })}
        description={
          deleting?.kind === 'jdbc'
            ? t('datasources.deleteConnection')
            : t('datasources.deleteModel')
        }
        actions={
          <>
            <Button size="sm" onClick={() => setDeleting(null)}>
              {t('common.cancel')}
            </Button>
            <Button size="sm" variant="danger" onClick={() => deleting && remove.mutate(deleting)}>
              {t('common.delete')}
            </Button>
          </>
        }
      />
    </div>
  );
}

/** Administrators manage these in Administration › Connections; everyone else only sees them. */
function ManageLink() {
  const session = useSession();
  if (session.data?.isAdministrator !== true) return null;
  return (
    <Link
      to="/admin"
      search={{ tab: 'connections' }}
      className="inline-flex h-8 items-center gap-1.5 self-start rounded-control border border-border bg-surface px-3 text-[13px] font-semibold text-fg no-underline hover:bg-accent-soft"
    >
      <Settings size={15} aria-hidden="true" />
      {t('datasources.shared.manage')}
    </Link>
  );
}

function SharedRows({ label, rows, icon: Icon }: { label: string; rows: { key: string; name: string; detail: string }[]; icon: LucideIcon }) {
  return (
    <ul aria-label={label} className="m-0 list-none p-0">
      {rows.map((r) => (
        <li key={r.key} className="flex items-center gap-3 border-t border-divider px-[18px] py-2.5 first:border-t-0">
          <span aria-hidden="true" className="grid size-[30px] shrink-0 place-items-center rounded-[9px] bg-accent-soft text-accent">
            <Icon size={16} />
          </span>
          <span className="flex min-w-0 flex-1 flex-col">
            <span className="truncate font-semibold">{r.name}</span>
            <span className="truncate text-[12.5px] text-fg-muted">{r.detail}</span>
          </span>
        </li>
      ))}
    </ul>
  );
}

/** The cloud storage shared with the user (names, types and what each allows; never an address or a secret). */
function SharedCloudList() {
  const api = useDatasetSource();
  const shared = useQuery({ queryKey: datasetKeys.sharedCloudConnections, queryFn: ({ signal }) => api.sharedCloudConnections(signal) });
  return (
    <div className="flex flex-col gap-3">
      <p className="m-0 text-fg-soft">{t('datasources.shared.cloudIntro')}</p>
      <ManageLink />
      <Card className="overflow-hidden">
        {shared.isPending ? (
          <p className="m-0 px-[18px] py-10 text-fg-muted">{t('datasources.shared.loading')}</p>
        ) : shared.isError ? (
          <QueryError error={shared.error} onRetry={() => void shared.refetch()} />
        ) : shared.data.length === 0 ? (
          <p className="m-0 px-[18px] py-12 text-center text-fg-muted">{t('datasources.shared.noCloud')}</p>
        ) : (
          <SharedRows
            label={t('datasources.tabs.cloud')}
            icon={Cloud}
            rows={shared.data.map((c) => ({
              key: c.id,
              name: c.name,
              detail: [c.type.toUpperCase(), ...c.access.map((a) => t(`datasources.shared.access.${a}`))].join(' · '),
            }))}
          />
        )}
      </Card>
    </div>
  );
}

/** The API connections datasets may read, by name only. */
function ApiNamesList() {
  const api = useDatasetSource();
  const names = useQuery({ queryKey: datasetKeys.apiConnectionNames, queryFn: ({ signal }) => api.apiConnectionNames(signal) });
  return (
    <div className="flex flex-col gap-3">
      <p className="m-0 text-fg-soft">{t('datasources.shared.apisIntro')}</p>
      <ManageLink />
      <Card className="overflow-hidden">
        {names.isPending ? (
          <p className="m-0 px-[18px] py-10 text-fg-muted">{t('datasources.shared.loading')}</p>
        ) : names.isError ? (
          <QueryError error={names.error} onRetry={() => void names.refetch()} />
        ) : names.data.length === 0 ? (
          <p className="m-0 px-[18px] py-12 text-center text-fg-muted">{t('datasources.shared.noApis')}</p>
        ) : (
          <SharedRows
            label={t('datasources.tabs.apis')}
            icon={Globe}
            rows={names.data.map((n) => ({ key: n, name: n, detail: t('datasources.shared.access.READ') }))}
          />
        )}
      </Card>
    </div>
  );
}

/** Starts a download of an export, as the dataset rows do. */
function download(href: string) {
  const a = document.createElement('a');
  a.href = href;
  a.download = '';
  document.body.append(a);
  a.click();
  a.remove();
}
