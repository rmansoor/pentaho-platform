/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useEffect, useId, useState } from 'react';
import { keepPreviousData, useQuery } from '@tanstack/react-query';
import { Checkbox, cn } from '@helix/ui';
import { datasetKeys, describeError, useDatasetSource, type Definition, type PreviewColumn, type PreviewRequest } from '../../api/datasets';
import { columnLabel, type ColumnRow, type ModelForm } from './dataset-form';
import { t } from '../../i18n';

/** How long the draft must stay unchanged before it is previewed again. */
export const PREVIEW_DEBOUNCE_MS = 400;
/** Rows asked for: enough to see the shape, few enough to come back at once. */
const PREVIEW_LIMIT = 50;
/** Columns listed when previewing rows (no model yet), as the server picks by default. */
const ROW_FIELDS = 8;

function useDebounced<T>(value: T, ms: number): T {
  const [settled, setSettled] = useState(value);
  useEffect(() => {
    const timer = setTimeout(() => setSettled(value), ms);
    return () => clearTimeout(timer);
  }, [value, ms]);
  return settled;
}

/**
 * What reports will see (CWBA-67), beside the step being edited: the server generates the model publishing would from
 * the unsaved draft and queries it as reports do. On the columns step, the kept columns' rows (named and typed as
 * reports will show them); on the model step, the measures totalled by a level of a dimension, re-queried as the model
 * changes.
 */
export function ReportPreview({
  datasetId,
  definition,
  rows,
  model,
  blocked,
  note,
  onError,
  asRole: offerAsRole = false,
}: {
  datasetId: string;
  /** The editor's unsaved definition. */
  definition: Definition;
  rows: ColumnRow[];
  /** On the model step: what can be grouped by and totalled. */
  model?: ModelForm;
  /** Why there is nothing to preview yet (an incomplete model, a file not loaded); shown instead. */
  blocked?: string;
  /** Said under the title while previewing, such as "from the file's first 1,000 rows" (CWBA-828). */
  note?: string;
  /** Told what the server refused (null once a preview works), so the editor can mark the field (CWBA-74). */
  onError?: (error: unknown) => void;
  /** Offer "Preview as role" (the dataset has row rules; the server allows it to administrators). */
  asRole?: boolean;
}) {
  const api = useDatasetSource();
  const formId = useId();
  const levels = (model?.dimensions ?? []).flatMap((d) => d.levels.filter(Boolean).map((level) => ({ dimension: d.name, level })));
  // What the author picked: a level to group by ('' for the overall total) and the measures they untick.
  const [by, setBy] = useState<string | undefined>(undefined);
  const [off, setOff] = useState<string[]>([]);
  const [role, setRole] = useState('');
  const groupBy = by === undefined || (by !== '' && !levels.some((l) => l.level === by)) ? (levels[0]?.level ?? '') : by;
  const measures = (model?.measures ?? []).map((m) => m.name.trim()).filter(Boolean);
  const request: PreviewRequest = model
    ? { definition, fields: groupBy ? [groupBy] : [], measures: measures.filter((m) => !off.includes(m)), limit: PREVIEW_LIMIT }
    : { definition, fields: rows.filter((r) => r.keep && !r.hidden).slice(0, ROW_FIELDS).map((r) => r.name), measures: [], limit: PREVIEW_LIMIT };
  if (offerAsRole && role.trim()) request.asRole = role.trim();
  const nothingChosen = (request.fields?.length ?? 0) + (request.measures?.length ?? 0) === 0;
  const key = useDebounced(JSON.stringify(request), PREVIEW_DEBOUNCE_MS);
  const preview = useQuery({
    queryKey: datasetKeys.preview(datasetId, key),
    // React Query aborts the signal when the key changes, so a superseded preview stops waiting.
    queryFn: ({ signal }) => api.previewModel(datasetId, JSON.parse(key) as PreviewRequest, signal),
    enabled: !blocked && !nothingChosen,
    placeholderData: keepPreviousData,
    retry: false,
    staleTime: 30_000,
  });
  const settling = key !== JSON.stringify(request);
  const failed = preview.isError ? preview.error : null;
  useEffect(() => {
    if (!preview.isFetching) onError?.(failed);
  }, [failed, preview.isFetching, onError]);
  const data = preview.data;
  const byLabel = new Map(rows.map((r) => [r.name, columnLabel(r)]));

  return (
    <section aria-labelledby={`${formId}-title`} className="flex flex-col gap-3 rounded-card border border-border p-3.5">
      <div className="flex flex-wrap items-baseline justify-between gap-2">
        <div className="flex flex-col gap-0.5">
          <h2 id={`${formId}-title`} className="m-0 text-[14px] font-bold">
            {t('datasets.editor.reportPreview.title')}
          </h2>
          <p className="m-0 text-[12.5px] text-fg-muted">{t(model ? 'datasets.editor.reportPreview.modelHint' : 'datasets.editor.reportPreview.rowsHint')}</p>
          {note && !blocked && <p className="m-0 text-[12.5px] text-fg-muted">{note}</p>}
        </div>
        <p aria-live="polite" className="m-0 text-[12.5px] text-fg-muted">
          {blocked || nothingChosen
            ? ''
            : settling || preview.isFetching
              ? t('datasets.editor.reportPreview.updating')
              : data && !preview.isError
                ? t('datasets.editor.reportPreview.updated', { ms: data.millis })
                : ''}
        </p>
      </div>

      {model && (
        <div className="flex flex-wrap items-end gap-x-6 gap-y-3">
          {offerAsRole && (
            <label className="flex flex-col gap-1 text-[13px] font-semibold" title={t('datasets.editor.security.asRoleHint')}>
              {t('datasets.editor.security.asRole')}
              <input
                value={role}
                onChange={(e) => setRole(e.target.value)}
                placeholder={t('datasets.editor.security.asRoleHint')}
                className="h-9 w-56 rounded-control border border-border-strong bg-surface px-2 font-normal text-fg"
              />
            </label>
          )}
          <label className="flex flex-col gap-1 text-[13px] font-semibold">
            {t('datasets.editor.reportPreview.groupBy')}
            <select value={groupBy} onChange={(e) => setBy(e.target.value)} className="h-9 rounded-control border border-border-strong bg-surface px-2 font-normal text-fg">
              <option value="">{t('datasets.editor.reportPreview.overall')}</option>
              {(model.dimensions ?? []).map((d, i) => (
                <optgroup key={`${d.name}-${i}`} label={d.name || t('datasets.editor.reportPreview.unnamed')}>
                  {d.levels.filter(Boolean).map((level) => (
                    <option key={level} value={level}>
                      {byLabel.get(level) ?? level}
                    </option>
                  ))}
                </optgroup>
              ))}
            </select>
          </label>
          {measures.length > 0 && (
            <fieldset className="m-0 flex flex-wrap items-center gap-x-4 gap-y-1 border-0 p-0">
              <legend className="mb-1 p-0 text-[13px] font-semibold">{t('datasets.editor.reportPreview.measures')}</legend>
              {measures.map((m) => (
                <Checkbox
                  key={m}
                  label={m}
                  checked={!off.includes(m)}
                  onChange={(on) => setOff((current) => (on ? current.filter((x) => x !== m) : [...current, m]))}
                />
              ))}
            </fieldset>
          )}
        </div>
      )}

      {blocked ? (
        <p className="m-0 text-fg-muted">{blocked}</p>
      ) : nothingChosen ? (
        <p className="m-0 text-fg-muted">{t('datasets.editor.reportPreview.chooseSomething')}</p>
      ) : preview.isError && !settling ? (
        <p role="alert" className="m-0 rounded-control bg-danger-bg px-3 py-2 text-danger-fg">
          {describeError(preview.error)}
        </p>
      ) : !data ? (
        <p className="m-0 text-fg-muted">{t('datasets.editor.reportPreview.loading')}</p>
      ) : data.rows.length === 0 ? (
        <p className="m-0 text-fg-muted">{t('datasets.editor.reportPreview.empty')}</p>
      ) : (
        <div className={cn('max-h-[360px] overflow-auto rounded-card border border-border', (settling || preview.isFetching) && 'opacity-60')}>
          <table className="w-full border-collapse text-left text-[12.5px]">
            <thead className="sticky top-0 bg-surface">
              <tr>
                {data.columns.map((c) => (
                  <th key={`${c.role}.${c.name}`} scope="col" className={cn('border-b border-divider px-3 py-2 whitespace-nowrap', numeric(c) && 'text-right')}>
                    {c.label}
                    {c.aggregation && <span className="ml-1 font-normal text-fg-muted">({t(`datasets.editor.model.aggregations.${c.aggregation}`)})</span>}
                  </th>
                ))}
              </tr>
            </thead>
            <tbody>
              {data.rows.map((row, i) => (
                <tr key={i} className="border-t border-divider">
                  {row.map((v, j) => (
                    <td key={j} className={cn('px-3 py-1.5 whitespace-nowrap', typeof v === 'number' && 'text-right tabular-nums', v === null && 'text-fg-muted')}>
                      {formatValue(v, data.columns[j])}
                    </td>
                  ))}
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
      {data && !blocked && !nothingChosen && data.truncated && <p className="m-0 text-[12.5px] text-fg-muted">{t('datasets.editor.reportPreview.more', { count: data.rows.length })}</p>}
    </section>
  );
}

const numeric = (c: PreviewColumn) => c.role === 'MEASURE' || c.type === 'INTEGER' || c.type === 'DECIMAL';

/**
 * A value as reports show it: a number with its format's decimals and grouping ("#,##0.00"), a measure without one
 * with up to two decimals; anything else as it is (a year field stays 2004, not 2,004).
 */
export function formatValue(v: string | number | boolean | null, column?: PreviewColumn): string {
  if (v === null) return '—';
  if (typeof v !== 'number') return String(v);
  const format = column?.format;
  if (format && /^[#0,.]+$/.test(format)) {
    const decimals = format.split('.')[1]?.length ?? 0;
    return v.toLocaleString(undefined, { minimumFractionDigits: decimals, maximumFractionDigits: decimals, useGrouping: format.includes(',') });
  }
  return column?.role === 'MEASURE' ? v.toLocaleString(undefined, { maximumFractionDigits: 2 }) : String(v);
}
