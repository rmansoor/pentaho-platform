/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useEffect, useId, useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { RotateCcw } from 'lucide-react';
import { Button, Dialog, cn, toast } from '@helix/ui';
import {
  datasetKeys,
  describeError,
  useDataset,
  useDatasetSource,
  useDatasetVersions,
  type DatasetChange,
  type DatasetSummary,
  type DatasetVersion,
} from '../../api/datasets';
import { QueryError } from '../files/QueryError';
import { formatDateTime } from '../files/format';
import { t } from '../../i18n';

/** "now": the dataset as it is now, perhaps changed since it was last published. */
type Target = number | 'now';

/**
 * A dataset's published versions (CWBA-76): who published each, when and why; what changed between two of them (or
 * since one); and restoring one, which publishes it again as the next version.
 */
export function VersionsSheet({ dataset, onClose }: { dataset: DatasetSummary | null; onClose: () => void }) {
  const id = dataset?.id ?? null;
  const api = useDatasetSource();
  const queryClient = useQueryClient();
  const versions = useDatasetVersions(id);
  const stored = useDataset(id ?? undefined);
  const formId = useId();
  const [from, setFrom] = useState<number | null>(null);
  const [to, setTo] = useState<Target>('now');
  const [restoring, setRestoring] = useState<number | null>(null);
  const [note, setNote] = useState('');

  const list = versions.data ?? [];
  useEffect(() => {
    // Start by comparing the latest version with the dataset now: what isn't published yet.
    setFrom(null);
    setTo('now');
    setRestoring(null);
    setNote('');
  }, [id]);
  const compareFrom = from ?? list[0]?.number ?? null;

  const diff = useQuery({
    queryKey: datasetKeys.diff(id ?? '', compareFrom ?? 0, to === 'now' ? undefined : to),
    queryFn: ({ signal }) => api.diffVersions(id!, compareFrom!, to === 'now' ? undefined : to, signal),
    enabled: !!id && compareFrom !== null,
    staleTime: 0,
    retry: false,
  });

  const restore = useMutation({
    mutationFn: (number: number) => api.restoreVersion(id!, number, stored.data!.version, note),
    onSuccess: (_, number) => {
      toast(t('datasets.versions.restored', { number, name: dataset?.name ?? '' }));
      setRestoring(null);
      setNote('');
      void queryClient.invalidateQueries({ queryKey: datasetKeys.all });
      void queryClient.invalidateQueries({ queryKey: datasetKeys.versions(id!) });
      void queryClient.invalidateQueries({ queryKey: datasetKeys.one(id!) });
      void queryClient.invalidateQueries({ queryKey: ['datasets', 'diff', id!] });
    },
    onError: (e) => toast(t('datasets.versions.restoreFailed', { message: describeError(e) }), { tone: 'danger' }),
  });

  return (
    <Dialog
      variant="sheet"
      open={dataset !== null}
      dismissible={!restore.isPending}
      onClose={() => !restore.isPending && onClose()}
      title={t('datasets.versions.title', { name: dataset?.name ?? '' })}
      description={t('datasets.versions.description')}
      actions={
        <Button size="sm" disabled={restore.isPending} onClick={onClose}>
          {t('datasets.versions.close')}
        </Button>
      }
    >
      {versions.isPending ? (
        <p className="m-0 text-fg-muted">{t('datasets.versions.loading')}</p>
      ) : versions.isError ? (
        <QueryError error={versions.error} onRetry={() => void versions.refetch()} />
      ) : list.length === 0 ? (
        <p className="m-0 text-fg-muted">{t('datasets.versions.none')}</p>
      ) : (
        <div className="flex flex-col gap-5">
          <section aria-labelledby={`${formId}-list`} className="flex flex-col gap-2">
            <h3 id={`${formId}-list`} className="m-0 text-[14px] font-bold">
              {t('datasets.versions.published')}
            </h3>
            <ol aria-labelledby={`${formId}-list`} className="m-0 flex list-none flex-col p-0">
              {list.map((v, i) => (
                <VersionItem
                  key={v.number}
                  version={v}
                  latest={i === 0}
                  restoring={restoring === v.number}
                  busy={restore.isPending || !stored.data}
                  note={note}
                  onNote={setNote}
                  onRestore={() => setRestoring(v.number)}
                  onCancel={() => setRestoring(null)}
                  onConfirm={() => restore.mutate(v.number)}
                />
              ))}
            </ol>
          </section>

          <section aria-labelledby={`${formId}-compare`} className="flex flex-col gap-2">
            <h3 id={`${formId}-compare`} className="m-0 text-[14px] font-bold">
              {t('datasets.versions.compare')}
            </h3>
            <div className="flex flex-wrap items-end gap-3">
              <label className="flex flex-col gap-1 text-[13px] font-semibold">
                {t('datasets.versions.from')}
                <select
                  value={compareFrom ?? ''}
                  onChange={(e) => setFrom(Number(e.target.value))}
                  className="h-9 rounded-control border border-border-strong bg-surface px-2 font-normal text-fg"
                >
                  {list.map((v) => (
                    <option key={v.number} value={v.number}>
                      {t('datasets.versions.numbered', { number: v.number })}
                    </option>
                  ))}
                </select>
              </label>
              <label className="flex flex-col gap-1 text-[13px] font-semibold">
                {t('datasets.versions.to')}
                <select
                  value={String(to)}
                  onChange={(e) => setTo(e.target.value === 'now' ? 'now' : Number(e.target.value))}
                  className="h-9 rounded-control border border-border-strong bg-surface px-2 font-normal text-fg"
                >
                  <option value="now">{t('datasets.versions.now')}</option>
                  {list.map((v) => (
                    <option key={v.number} value={v.number}>
                      {t('datasets.versions.numbered', { number: v.number })}
                    </option>
                  ))}
                </select>
              </label>
            </div>
            {diff.isPending ? (
              <p className="m-0 text-fg-muted">{t('datasets.versions.comparing')}</p>
            ) : diff.isError ? (
              <p role="alert" className="m-0 text-danger-fg">
                {describeError(diff.error)}
              </p>
            ) : diff.data.length === 0 ? (
              <p className="m-0 text-fg-muted">{t('datasets.versions.same')}</p>
            ) : (
              <ul aria-label={t('datasets.versions.changes')} className="m-0 flex list-none flex-col gap-1 p-0">
                {diff.data.map((c, i) => (
                  <ChangeItem key={i} change={c} />
                ))}
              </ul>
            )}
          </section>
        </div>
      )}
    </Dialog>
  );
}

function VersionItem({
  version: v,
  latest,
  restoring,
  busy,
  note,
  onNote,
  onRestore,
  onCancel,
  onConfirm,
}: {
  version: DatasetVersion;
  latest: boolean;
  restoring: boolean;
  busy: boolean;
  note: string;
  onNote: (note: string) => void;
  onRestore: () => void;
  onCancel: () => void;
  onConfirm: () => void;
}) {
  return (
    <li aria-label={t('datasets.versions.numbered', { number: v.number })} className="flex flex-col gap-2 border-t border-divider py-2.5 first:border-t-0 first:pt-0">
      <div className="flex flex-wrap items-baseline gap-x-3 gap-y-1">
        <span className="font-semibold">{t('datasets.versions.numbered', { number: v.number })}</span>
        {latest && <span className="rounded-full bg-accent-soft px-2 py-0.5 text-[12px] font-semibold text-accent">{t('datasets.versions.latest')}</span>}
        <span className="text-[13px] text-fg-soft">{t('datasets.versions.by', { author: v.author, at: formatDateTime(new Date(v.at)) })}</span>
        {!latest && !restoring && (
          <Button size="sm" variant="ghost" className="ml-auto" icon={<RotateCcw size={14} aria-hidden="true" />} disabled={busy} onClick={onRestore}>
            {t('datasets.versions.restore')}
          </Button>
        )}
      </div>
      {(v.note || v.restoredFrom) && (
        <p className="m-0 text-[13px] text-fg-soft">
          {v.note}
          {v.restoredFrom && !v.note?.startsWith('Restored version') ? ` ${t('datasets.versions.restoredFrom', { number: v.restoredFrom })}` : ''}
        </p>
      )}
      {restoring && (
        <div role="group" aria-label={t('datasets.versions.restoreNamed', { number: v.number })} className="flex flex-col gap-2 rounded-card bg-warning-soft/40 p-3">
          <p className="m-0 text-[13px]">{t('datasets.versions.restoreExplain', { number: v.number })}</p>
          <input
            aria-label={t('datasets.versions.note')}
            value={note}
            placeholder={t('datasets.versions.notePlaceholder')}
            onChange={(e) => onNote(e.target.value)}
            className="h-9 rounded-control border border-border-strong bg-surface px-2 text-fg"
          />
          <div className="flex gap-2">
            <Button size="sm" variant="primary" disabled={busy} onClick={onConfirm}>
              {t('datasets.versions.restoreConfirm', { number: v.number })}
            </Button>
            <Button size="sm" disabled={busy} onClick={onCancel}>
              {t('datasets.versions.cancel')}
            </Button>
          </div>
        </div>
      )}
    </li>
  );
}

/** A change as one line: "Measure Amount changed: aggregation", "Column NOTE added". */
function ChangeItem({ change: c }: { change: DatasetChange }) {
  const what = t(`datasets.versions.sections.${c.section}`);
  const text =
    c.kind === 'CHANGED'
      ? c.fields?.length
        ? t('datasets.versions.changedFields', { what, name: c.name ?? '', fields: c.fields.join(', ') })
        : t('datasets.versions.changedWhole', { what, name: c.name ?? '' })
      : t(c.kind === 'ADDED' ? 'datasets.versions.added' : 'datasets.versions.removed', { what, name: c.name ?? '' });
  return (
    <li className="flex items-baseline gap-2 text-[13.5px]">
      <span
        aria-hidden="true"
        className={cn(
          'w-4 shrink-0 text-center font-mono font-bold',
          c.kind === 'ADDED' ? 'text-success-fg' : c.kind === 'REMOVED' ? 'text-danger-fg' : 'text-warning-fg',
        )}
      >
        {c.kind === 'ADDED' ? '+' : c.kind === 'REMOVED' ? '−' : '~'}
      </span>
      <span>{text.replace(/\s+/g, ' ').trim()}</span>
    </li>
  );
}
