import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { ArrowDown, Database, FileText, RefreshCw } from 'lucide-react';
import { useId } from 'react';
import { Button, Dialog } from '@helix/ui';
import { datasetKeys, describeError, useDatasetSource, type DatasetLineage, type DatasetSummary, type LineageReport } from '../../api/datasets';
import { QueryError } from '../files/QueryError';
import { formatDateTime } from '../files/format';
import { t } from '../../i18n';

/**
 * A dataset's lineage (CWBA-80): what feeds it (its source, schedule, the wizard source it came from) and the reports
 * that use what it published, from the nightly scan of the repository; "Scan now" reads reports changed since.
 */
export function LineageSheet({ dataset, onClose }: { dataset: DatasetSummary | null; onClose: () => void }) {
  const id = dataset?.id ?? null;
  const api = useDatasetSource();
  const queryClient = useQueryClient();
  const headingId = useId();
  const lineage = useQuery({
    queryKey: datasetKeys.lineage(id ?? ''),
    queryFn: ({ signal }) => api.lineage(id!, false, signal),
    enabled: !!id,
    staleTime: 0,
  });
  const scan = useMutation({
    mutationFn: () => api.lineage(id!, true),
    onSuccess: (next) => queryClient.setQueryData(datasetKeys.lineage(id!), next),
  });

  return (
    <Dialog
      variant="sheet"
      open={dataset !== null}
      onClose={onClose}
      title={t('datasets.lineage.title', { name: dataset?.name ?? '' })}
      description={t('datasets.lineage.description')}
      actions={
        <Button size="sm" onClick={onClose}>
          {t('datasets.lineage.close')}
        </Button>
      }
    >
      {lineage.isPending ? (
        <p className="m-0 text-fg-muted">{t('datasets.lineage.loading')}</p>
      ) : lineage.isError ? (
        <QueryError error={lineage.error} onRetry={() => void lineage.refetch()} />
      ) : (
        <div className="flex flex-col gap-5">
          <Upstream lineage={lineage.data} />
          <div aria-hidden="true" className="flex justify-center text-fg-muted">
            <ArrowDown size={18} />
          </div>
          <section aria-labelledby={`${headingId}-down`} className="flex flex-col gap-2">
            <div className="flex flex-wrap items-center gap-3">
              <h3 id={`${headingId}-down`} className="m-0 flex-1 text-[14px] font-bold">
                {t('datasets.lineage.downstream')}
              </h3>
              <Button size="sm" variant="ghost" icon={<RefreshCw size={14} aria-hidden="true" />} disabled={scan.isPending} onClick={() => scan.mutate()}>
                {scan.isPending ? t('datasets.lineage.scanning') : t('datasets.lineage.scan')}
              </Button>
            </div>
            <p className="m-0 text-[12.5px] text-fg-muted">
              {lineage.data.scannedAt ? t('datasets.lineage.scannedAt', { at: formatDateTime(new Date(lineage.data.scannedAt)) }) : t('datasets.lineage.neverScanned')}
            </p>
            {!lineage.data.published ? (
              <p className="m-0 text-[13.5px] text-fg-muted">{t('datasets.lineage.unpublished')}</p>
            ) : lineage.data.downstream.length === 0 && lineage.data.hidden === 0 ? (
              <p className="m-0 text-[13.5px] text-fg-muted">{t('datasets.lineage.noReports')}</p>
            ) : (
              <>
                <ReportList reports={lineage.data.downstream} label={t('datasets.lineage.downstream')} />
                {lineage.data.hidden > 0 && <p className="m-0 text-[13px] text-fg-soft">{t('datasets.lineage.hidden', { count: lineage.data.hidden })}</p>}
              </>
            )}
            {scan.isError && (
              <p role="alert" className="m-0 text-danger-fg">
                {t('datasets.lineage.scanFailed', { message: describeError(scan.error) })}
              </p>
            )}
          </section>
        </div>
      )}
    </Dialog>
  );
}

function Upstream({ lineage: { upstream: u, published, domainId, catalogName } }: { lineage: DatasetLineage }) {
  const id = useId();
  const rows: Array<[string, string | undefined]> = [
    [t('datasets.lineage.source'), u.type ? t(`datasets.source.${u.type}`) : undefined],
    [t('datasets.lineage.connection'), u.connection],
    [t('datasets.lineage.tables'), u.tables?.join(', ')],
    [t('datasets.lineage.file'), u.file],
    [t('datasets.lineage.stagingTable'), u.stagingTable],
    [t('datasets.lineage.schedule'), u.schedule],
    [t('datasets.lineage.upgradedFrom'), u.upgradedFrom],
    [t('datasets.lineage.publishedAs'), published ? [domainId, catalogName].filter(Boolean).join(' · ') : undefined],
  ];
  return (
    <section aria-labelledby={`${id}-up`} className="flex flex-col gap-2">
      <h3 id={`${id}-up`} className="m-0 flex items-center gap-1.5 text-[14px] font-bold">
        <Database size={15} aria-hidden="true" />
        {t('datasets.lineage.upstream')}
      </h3>
      <dl className="m-0 grid grid-cols-[max-content_1fr] gap-x-6 gap-y-1 text-[13.5px]">
        {rows
          .filter(([, v]) => v)
          .map(([k, v]) => (
            <div key={k} className="contents">
              <dt className="text-fg-muted">{k}</dt>
              <dd className="m-0 break-words">{v}</dd>
            </div>
          ))}
      </dl>
      {u.sql && <pre className="m-0 max-h-32 overflow-auto rounded-card bg-divider/50 p-2 font-mono text-[12px]">{u.sql}</pre>}
    </section>
  );
}

const TYPES = ['prpt', 'prpti', 'xanalyzer', 'cda', 'xdash', 'xview', 'xtable', 'xboard'] as const;

/** Reports, each with its type and folder; a dashboard says which of its reports uses the dataset. */
export function ReportList({ reports, label, missing }: { reports: Array<Pick<LineageReport, 'path' | 'title' | 'type' | 'via'>>; label: string; missing?: (path: string) => string[] | undefined }) {
  return (
    <ul aria-label={label} className="m-0 flex list-none flex-col gap-1.5 p-0">
      {reports.map((r) => {
        const fields = missing?.(r.path);
        return (
          <li key={r.path} className="flex items-start gap-2 rounded-card border border-border px-2.5 py-2">
            <FileText size={15} aria-hidden="true" className="mt-0.5 shrink-0 text-fg-muted" />
            <span className="min-w-0 flex-1">
              <span className="font-semibold">{r.title}</span>{' '}
              <span className="rounded-full bg-divider px-1.5 py-0.5 text-[11px] font-semibold text-fg-soft">{TYPES.includes(r.type as (typeof TYPES)[number]) ? t(`datasets.lineage.types.${r.type as (typeof TYPES)[number]}`) : r.type}</span>
              <span className="block truncate text-[12px] text-fg-muted" title={r.path}>
                {r.path.slice(0, r.path.lastIndexOf('/')) || '/'}
              </span>
              {r.via && <span className="block text-[12px] text-fg-soft">{t('datasets.lineage.via', { title: r.via.slice(r.via.lastIndexOf('/') + 1) })}</span>}
              {fields && fields.length > 0 && <span className="block text-[12px] text-danger-fg">{t('datasets.lineage.missing', { fields: fields.join(', ') })}</span>}
            </span>
          </li>
        );
      })}
    </ul>
  );
}
