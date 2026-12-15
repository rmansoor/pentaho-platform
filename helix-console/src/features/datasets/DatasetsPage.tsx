import { useMemo, useState } from 'react';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import {
  AlertTriangle,
  Archive,
  BadgeCheck,
  Code2,
  Database,
  Download,
  FileSpreadsheet,
  FileUp,
  GitFork,
  History,
  Pencil,
  ScanSearch,
  Upload,
  Plus,
  RefreshCw,
  Search,
  Share2,
  ShieldCheck,
  Table2,
  Trash2,
  type LucideIcon,
} from 'lucide-react';
import { Button, Card, Dialog, IconButton, cn, toast } from '@helix/ui';
import { DatasetError, datasetKeys, describeError, useDatasets, useDatasetSource, useWizardSources, type DatasetSummary, type SourceType, type WizardSource } from '../../api/datasets';
import { RefreshSheet } from './RefreshSheet';
import { VersionsSheet } from './VersionsSheet';
import { LineageSheet, ReportList } from './LineageSheet';
import { ImportSheet } from './ImportSheet';
import { ShareDialog } from './ShareDialog';
import { TrustDialog } from './TrustDialog';
import { WizardUpgradeSheet } from './WizardUpgradeSheet';
import { QueryError } from '../files/QueryError';
import { formatDateTime } from '../files/format';
import { t } from '../../i18n';

const ICON: Record<SourceType, LucideIcon> = { FILE: FileSpreadsheet, SQL: Code2, TABLES: Table2 };

const selectClass = 'h-9 rounded-control border border-border bg-surface px-2.5 text-[13.5px] text-fg';

/**
 * Datasets: what each one reads, who owns it, when it changed and whether it is published; filter,
 * create, edit, share, export and delete. The Data Source Wizard's sources still on the server are listed too, to review and
 * upgrade to datasets (CWBA-64).
 */
export function DatasetsPage({ onCreate, onEdit }: { onCreate: () => void; onEdit: (id: string) => void }) {
  const datasets = useDatasets();
  const api = useDatasetSource();
  const queryClient = useQueryClient();
  const wizard = useWizardSources();
  const [query, setQuery] = useState('');
  const [type, setType] = useState<SourceType | ''>('');
  const [owner, setOwner] = useState('');
  const [status, setStatus] = useState<'' | 'published' | 'draft' | 'certified' | 'warning'>('');
  const [deleting, setDeleting] = useState<DatasetSummary | null>(null);
  const [sharing, setSharing] = useState<DatasetSummary | null>(null);
  const [refreshing, setRefreshing] = useState<DatasetSummary | null>(null);
  const [versioning, setVersioning] = useState<DatasetSummary | null>(null);
  const [tracing, setTracing] = useState<DatasetSummary | null>(null);
  /** The reports the server said use the dataset being deleted (CWBA-80): deleting again confirms. */
  const [inUse, setInUse] = useState<Array<{ path: string; message: string }> | null>(null);
  const [importing, setImporting] = useState(false);
  const [trusting, setTrusting] = useState<DatasetSummary | null>(null);
  const [reviewing, setReviewing] = useState<WizardSource | null>(null);
  // Certified first, then by name, as the server lists them; searching and filtering keep that order.
  const all = datasets.data?.datasets;
  const canCertify = datasets.data?.canCertify ?? false;

  const exportDefinition = async (d: DatasetSummary) => {
    try {
      // As files to review and promote: dataset.json, its versions, the generated XMI and Mondrian (CWBA-81).
      const file = `${d.id}-dataset.zip`;
      const url = URL.createObjectURL(await api.exportPackage(d.id));
      const a = document.createElement('a');
      a.href = url;
      a.download = file;
      a.click();
      URL.revokeObjectURL(url);
      toast(t('datasets.exported', { name: d.name, file }));
    } catch (e) {
      toast(describeError(e), { tone: 'danger' });
    }
  };

  const remove = useMutation({
    mutationFn: (d: DatasetSummary) => api.remove(d.id, d.version, inUse !== null),
    onSuccess: (_, d) => {
      toast(t('datasets.deleted', { name: d.name }));
      setDeleting(null);
      setInUse(null);
    },
    onError: (e: Error) => {
      if (e instanceof DatasetError && e.code === 'in-use') setInUse(e.problems);
      else toast(t('datasets.deleteFailed', { message: describeError(e) }), { tone: 'danger' });
    },
    onSettled: () => queryClient.invalidateQueries({ queryKey: datasetKeys.all }),
  });

  const owners = useMemo(() => [...new Set((all ?? []).map((d) => d.owner).filter((o): o is string => !!o))].sort(), [all]);
  const visible = useMemo(() => {
    const q = query.trim().toLowerCase();
    return (all ?? []).filter(
      (d) =>
        (!q || [d.name, d.description, d.owner].some((v) => (v ?? '').toLowerCase().includes(q))) &&
        (!type || d.sourceType === type) &&
        (!owner || d.owner === owner) &&
        (!status ||
          (status === 'certified' ? !!d.certification : status === 'warning' ? !!d.warning : (status === 'published') === !!d.published)),
    );
  }, [all, query, type, owner, status]);
  // The wizard's sources a dataset hasn't published over (the server lists only those; an older one lists them all).
  const legacy = useMemo(() => {
    const ours = new Set((all ?? []).map((d) => d.published?.domainId).filter(Boolean));
    const q = query.trim().toLowerCase();
    return (wizard.data ?? []).filter(
      (w) => !ours.has(w.domainId) && (!q || [w.name, w.domainId].some((v) => (v ?? '').toLowerCase().includes(q))),
    );
  }, [wizard.data, all, query]);
  const filtering = !!(type || owner || status);

  return (
    <div className="flex flex-col gap-5 pt-1">
      <header className="flex flex-wrap items-end gap-3">
        <div className="flex min-w-0 flex-1 flex-col gap-1">
          <h1 className="m-0 text-[28px] font-extrabold tracking-[-0.02em]">{t('datasets.title')}</h1>
          <p className="m-0 text-fg-muted">{t('datasets.intro')}</p>
        </div>
        <Button size="sm" icon={<Upload size={15} aria-hidden="true" />} onClick={() => setImporting(true)}>
          {t('datasets.import.action')}
        </Button>
        <Button variant="primary" size="sm" icon={<Plus size={15} aria-hidden="true" />} onClick={onCreate}>
          {t('datasets.newDataset')}
        </Button>
      </header>

      <Card className="overflow-hidden">
        <div className="flex flex-wrap items-center gap-2 border-b border-divider px-[18px] py-3.5">
          <label className="flex h-9 min-w-[200px] flex-1 items-center gap-2 rounded-control border border-border bg-surface px-3 sm:max-w-[360px]">
            <Search size={15} className="text-fg-muted" aria-hidden="true" />
            <span className="sr-only">{t('datasets.search')}</span>
            <input
              type="search"
              data-shortcut="filter"
              value={query}
              onChange={(e) => setQuery(e.target.value)}
              placeholder={t('datasets.searchPlaceholder')}
              className="min-w-0 flex-1 bg-transparent text-fg outline-none placeholder:text-fg-muted"
            />
          </label>
          <div role="group" aria-label={t('datasets.filters.label')} className="flex flex-wrap items-center gap-2">
            <select aria-label={t('datasets.filters.type')} value={type} onChange={(e) => setType(e.target.value as SourceType | '')} className={selectClass}>
              <option value="">{t('datasets.filters.anyType')}</option>
              {(['FILE', 'SQL', 'TABLES'] as const).map((s) => (
                <option key={s} value={s}>
                  {t(`datasets.source.${s}`)}
                </option>
              ))}
            </select>
            <select aria-label={t('datasets.filters.owner')} value={owner} onChange={(e) => setOwner(e.target.value)} className={selectClass}>
              <option value="">{t('datasets.filters.anyOwner')}</option>
              {owners.map((o) => (
                <option key={o} value={o}>
                  {o}
                </option>
              ))}
            </select>
            <select aria-label={t('datasets.filters.status')} value={status} onChange={(e) => setStatus(e.target.value as typeof status)} className={selectClass}>
              <option value="">{t('datasets.filters.anyStatus')}</option>
              <option value="published">{t('datasets.status.published')}</option>
              <option value="draft">{t('datasets.status.draft')}</option>
              <option value="certified">{t('datasets.status.certified')}</option>
              <option value="warning">{t('datasets.status.warning')}</option>
            </select>
          </div>
          <div className="flex-1" />
          <IconButton size="sm" variant="ghost" aria-label={t('common.refresh')} title={t('common.refresh')} onClick={() => void datasets.refetch()}>
            <RefreshCw size={16} aria-hidden="true" className={datasets.isFetching ? 'animate-spin motion-reduce:animate-none' : undefined} />
          </IconButton>
        </div>

        {datasets.isPending ? (
          <p className="m-0 px-[18px] py-10 text-fg-muted">{t('datasets.loading')}</p>
        ) : datasets.isError ? (
          <QueryError error={datasets.error} onRetry={() => void datasets.refetch()} />
        ) : visible.length === 0 ? (
          <p className="m-0 px-[18px] py-12 text-center text-fg-muted">{datasets.data.datasets.length || filtering ? t('datasets.noMatch') : t('datasets.none')}</p>
        ) : (
          <ul aria-label={t('datasets.title')} className="m-0 list-none p-0">
            {visible.map((d) => {
              const Icon = d.sourceType ? ICON[d.sourceType] : Table2;
              const details = [
                d.sourceType ? t(`datasets.source.${d.sourceType}`) : t('datasets.source.none'),
                d.owner ? t('datasets.ownedBy', { owner: d.owner }) : null,
                t('datasets.updated', { date: formatDateTime(new Date(d.updated)) ?? '' }),
              ].filter(Boolean);
              return (
                <li key={d.id} className="flex items-center gap-3 border-t border-divider px-[18px] py-2.5 first:border-t-0">
                  <span aria-hidden="true" className="grid size-[30px] shrink-0 place-items-center rounded-[9px] bg-accent-soft text-accent">
                    <Icon size={16} />
                  </span>
                  <button type="button" onClick={() => onEdit(d.id)} className="flex min-w-0 flex-1 flex-col text-left">
                    <span className="flex min-w-0 items-center gap-2">
                      <span className="truncate font-semibold hover:underline">{d.name}</span>
                      <span
                        title={d.published ? t('datasets.publishedAs', { name: d.published.catalogName }) : undefined}
                        className={cn(
                          'shrink-0 rounded-full px-2 py-px text-[11.5px] font-semibold',
                          d.published ? 'bg-success-bg text-success-fg' : 'bg-divider text-fg-muted',
                        )}
                      >
                        {d.published ? t('datasets.status.published') : t('datasets.status.draft')}
                      </span>
                      {(d.published?.domainDetached || d.published?.catalogDetached) && (
                        <span
                          title={t('datasets.independentTitle', {
                            what: t(
                              `datasets.independentWhat.${d.published.domainDetached && d.published.catalogDetached ? 'both' : d.published.domainDetached ? 'domain' : 'catalog'}`,
                            ),
                          })}
                          className="shrink-0 rounded-full bg-divider px-2 py-px text-[11.5px] font-semibold text-fg-muted"
                        >
                          {t('datasets.independent')}
                        </span>
                      )}
                      {d.certification && (
                        <span
                          title={[
                            t('datasets.certifiedBy', { by: d.certification.by ?? '?', date: (d.certification.at && formatDateTime(new Date(d.certification.at))) || '' }),
                            d.certification.note,
                          ]
                            .filter(Boolean)
                            .join(' — ')}
                          className="inline-flex shrink-0 items-center gap-1 rounded-full bg-accent-soft px-2 py-px text-[11.5px] font-semibold text-accent"
                        >
                          <BadgeCheck size={13} aria-hidden="true" />
                          {t('datasets.certified')}
                        </span>
                      )}
                      {d.upgraded && (
                        <span
                          title={t('datasets.wizard.badgeTitle', {
                            kind: t(`datasets.wizard.kind.${d.upgraded.from}`),
                            domainId: d.upgraded.domainId,
                            date: (d.upgraded.at && formatDateTime(new Date(d.upgraded.at))) || '',
                          })}
                          className="inline-flex shrink-0 items-center gap-1 rounded-full bg-divider px-2 py-px text-[11.5px] font-semibold text-fg-soft"
                        >
                          <History size={13} aria-hidden="true" />
                          {t('datasets.wizard.badge')}
                        </span>
                      )}
                      {d.warning && (
                        <span className="inline-flex shrink-0 items-center gap-1 rounded-full bg-warning-bg px-2 py-px text-[11.5px] font-semibold text-warning-fg">
                          <AlertTriangle size={13} aria-hidden="true" />
                          {t('datasets.refreshFailed')}
                        </span>
                      )}
                    </span>
                    {d.description && <span className="truncate text-[13px] text-fg-soft">{d.description}</span>}
                    <span className="truncate text-[12.5px] text-fg-muted">{details.join(' · ')}</span>
                    {d.warning && (
                      <span role="status" className="truncate text-[12.5px] text-warning-fg">
                        {t('datasets.refreshFailedLine', {
                          trigger: d.warning.trigger ?? 'USER',
                          date: (d.warning.at && formatDateTime(new Date(d.warning.at))) || '',
                          message: d.warning.message || t('datasets.refreshFailedNoReason'),
                        })}
                      </span>
                    )}
                  </button>
                  <IconButton size="sm" variant="ghost" aria-label={t('datasets.editNamed', { name: d.name })} title={t('common.edit')} onClick={() => onEdit(d.id)}>
                    <Pencil size={16} aria-hidden="true" />
                  </IconButton>
                  <IconButton
                    size="sm"
                    variant="ghost"
                    aria-label={t('datasets.versions.action', { name: d.name })}
                    title={t('datasets.versions.action', { name: d.name })}
                    onClick={() => setVersioning(d)}
                  >
                    <History size={16} aria-hidden="true" />
                  </IconButton>
                  <IconButton
                    size="sm"
                    variant="ghost"
                    aria-label={t('datasets.lineage.action', { name: d.name })}
                    title={t('datasets.lineage.action', { name: d.name })}
                    onClick={() => setTracing(d)}
                  >
                    <GitFork size={16} aria-hidden="true" />
                  </IconButton>
                  {d.sourceType === 'FILE' && (
                    <IconButton
                      size="sm"
                      variant="ghost"
                      aria-label={t('datasets.refresh.action', { name: d.name })}
                      title={t('datasets.refresh.action', { name: d.name })}
                      onClick={() => setRefreshing(d)}
                    >
                      <FileUp size={16} aria-hidden="true" />
                    </IconButton>
                  )}
                  <IconButton
                    size="sm"
                    variant="ghost"
                    aria-label={t('datasets.trust.action', { name: d.name })}
                    title={t('datasets.trust.action', { name: d.name })}
                    onClick={() => setTrusting(d)}
                  >
                    <ShieldCheck size={16} aria-hidden="true" />
                  </IconButton>
                  <IconButton size="sm" variant="ghost" aria-label={t('datasets.shareNamed', { name: d.name })} title={t('datasets.shareNamed', { name: d.name })} onClick={() => setSharing(d)}>
                    <Share2 size={16} aria-hidden="true" />
                  </IconButton>
                  <IconButton size="sm" variant="ghost" aria-label={t('datasets.exportNamed', { name: d.name })} title={t('datasets.exportNamed', { name: d.name })} onClick={() => void exportDefinition(d)}>
                    <Download size={16} aria-hidden="true" />
                  </IconButton>
                  {d.upgraded && (
                    <a
                      href={api.wizardOriginalUrl(d.id)}
                      download
                      aria-label={t('datasets.wizard.downloadOriginal', { name: d.name })}
                      title={t('datasets.wizard.downloadOriginal', { name: d.name })}
                      className="grid size-8 shrink-0 place-items-center rounded-control text-fg-soft hover:bg-divider"
                    >
                      <Archive size={16} aria-hidden="true" />
                    </a>
                  )}
                  <IconButton
                    size="sm"
                    variant="ghost"
                    aria-label={t('datasets.deleteNamed', { name: d.name })}
                    title={t('common.delete')}
                    onClick={() => setDeleting(d)}
                    className="text-danger-fg"
                  >
                    <Trash2 size={16} aria-hidden="true" />
                  </IconButton>
                </li>
              );
            })}
          </ul>
        )}
      </Card>

      {legacy.length > 0 && !type && !owner && status !== 'published' && (
        <Card className="overflow-hidden">
          <div className="border-b border-divider px-[18px] py-3">
            <h2 className="m-0 text-[15px] font-bold">{t('datasets.wizard.title')}</h2>
            <p className="m-0 text-[12.5px] text-fg-muted">{t('datasets.wizard.intro')}</p>
          </div>
          <ul aria-label={t('datasets.wizard.title')} className="m-0 list-none p-0">
            {legacy.map((w) => {
              const name = w.name ?? w.domainId.replace(/\.xmi$/, '');
              const chip =
                w.status === 'READY'
                  ? { text: t('datasets.wizard.ready'), cls: 'bg-accent-soft text-accent' }
                  : w.status === 'UPGRADED'
                    ? { text: t('datasets.wizard.upgradedChip'), cls: 'bg-success-bg text-success-fg' }
                    : w.status === 'UNREADABLE'
                      ? { text: t('datasets.wizard.unreadable'), cls: 'bg-danger-bg text-danger-fg' }
                      : { text: t('datasets.wizard.notUpgraded'), cls: 'bg-warning-bg text-warning-fg' };
              return (
                <li key={w.domainId} className="flex items-center gap-3 border-t border-divider px-[18px] py-2.5 first:border-t-0">
                  <span aria-hidden="true" className="grid size-[30px] shrink-0 place-items-center rounded-[9px] bg-divider text-fg-muted">
                    <Database size={16} />
                  </span>
                  <span className="flex min-w-0 flex-1 flex-col">
                    <span className="flex min-w-0 items-center gap-2">
                      <span className="truncate font-semibold">{name}</span>
                      <span className={cn('shrink-0 rounded-full px-2 py-px text-[11.5px] font-semibold', chip.cls)}>{chip.text}</span>
                    </span>
                    <span className="truncate text-[12.5px] text-fg-muted">{[w.kind && t(`datasets.wizard.kind.${w.kind}`), w.domainId].filter(Boolean).join(' · ')}</span>
                    {w.reason && <span className="truncate text-[12.5px] text-danger-fg">{w.reason}</span>}
                  </span>
                  {w.status === 'UPGRADED' && w.datasetId ? (
                    <Button size="sm" aria-label={t('datasets.wizard.openDatasetNamed', { name })} onClick={() => onEdit(w.datasetId!)}>
                      {t('datasets.wizard.openDataset')}
                    </Button>
                  ) : (
                    w.status !== 'LISTED' && (
                      <Button size="sm" icon={<ScanSearch size={15} aria-hidden="true" />} aria-label={t('datasets.wizard.review', { name })} onClick={() => setReviewing(w)}>
                        {t('datasets.wizard.reviewShort')}
                      </Button>
                    )
                  )}
                </li>
              );
            })}
          </ul>
        </Card>
      )}
      <ShareDialog dataset={sharing} onClose={() => setSharing(null)} />
      <RefreshSheet dataset={refreshing} onClose={() => setRefreshing(null)} />
      <VersionsSheet dataset={versioning} onClose={() => setVersioning(null)} />
      <LineageSheet dataset={tracing} onClose={() => setTracing(null)} />
      <ImportSheet open={importing} onClose={() => setImporting(false)} />
      <TrustDialog dataset={trusting} canCertify={canCertify} onClose={() => setTrusting(null)} />
      <WizardUpgradeSheet
        source={reviewing}
        onClose={() => setReviewing(null)}
        onUpgraded={(id) => {
          setReviewing(null);
          onEdit(id);
        }}
      />
      <Dialog
        open={deleting !== null}
        onClose={() => {
          if (remove.isPending) return;
          setDeleting(null);
          setInUse(null);
        }}
        title={t('datasets.deleteTitle', { name: deleting?.name ?? '' })}
        description={inUse ? t('datasets.lineage.inUse', { count: inUse.filter((p) => p.path).length + hiddenCount(inUse) }) : t('datasets.deleteDescription')}
        actions={
          <>
            <Button
              size="sm"
              onClick={() => {
                setDeleting(null);
                setInUse(null);
              }}
            >
              {t('common.cancel')}
            </Button>
            <Button size="sm" variant="danger" disabled={remove.isPending} onClick={() => deleting && remove.mutate(deleting)}>
              {inUse ? t('datasets.lineage.deleteAnyway') : t('common.delete')}
            </Button>
          </>
        }
      >
        {inUse && (
          <div className="flex flex-col gap-2">
            <ReportList
              label={t('datasets.lineage.usedBy')}
              reports={inUse
                .filter((p) => p.path)
                .map((p) => ({ path: p.path, title: p.path.slice(p.path.lastIndexOf('/') + 1).replace(/\.[^.]+$/, ''), type: p.path.slice(p.path.lastIndexOf('.') + 1) }))}
            />
            {inUse
              .filter((p) => !p.path)
              .map((p, i) => (
                <p key={i} className="m-0 text-[13px] text-fg-soft">
                  {p.message}
                </p>
              ))}
          </div>
        )}
      </Dialog>
    </div>
  );
}

/** "2 reports you can't open use this dataset" -> 2. */
function hiddenCount(problems: Array<{ path: string; message: string }>) {
  const hidden = problems.find((p) => !p.path);
  return hidden ? Number.parseInt(hidden.message, 10) || 0 : 0;
}
