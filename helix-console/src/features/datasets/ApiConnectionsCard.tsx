/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { lazy, Suspense, useEffect, useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Plus, X } from 'lucide-react';
import { Button, Card, toast } from '@helix/ui';
import { datasetKeys, describeError, useDatasetSource, type ApiConnectionChange, type ApiConnectionView } from '../../api/datasets';
import { QueryError } from '../files/QueryError';
import { t } from '../../i18n';

// CWBA-1055: only administrators who open it download it
const ApiConnectionMovePanel = lazy(() => import('./ApiConnectionMovePanel'));

const inputClass = 'h-9 rounded-control border border-border-strong bg-surface px-2 text-fg';

/** A header being edited: a saved one shows no value (left empty, it keeps the saved one). */
interface HeaderRow {
  name: string;
  value: string;
  saved: boolean;
}

interface Row {
  name: string;
  baseUrl: string;
  headers: HeaderRow[];
}

const rowsFrom = (list: ApiConnectionView[]): Row[] =>
  list.map((c) => ({ name: c.name, baseUrl: c.baseUrl, headers: (c.headers ?? []).map((name) => ({ name, value: '', saved: true })) }));

/**
 * Administration: named API connections for datasets read from REST endpoints (CWBA-77). Each has a base URL and the
 * headers that authenticate to it; a dataset gives only a path under it. Saved header values are never shown again.
 */
export function ApiConnectionsCard() {
  const api = useDatasetSource();
  const queryClient = useQueryClient();
  const state = useQuery({ queryKey: datasetKeys.apiConnections, queryFn: ({ signal }) => api.apiConnections(signal) });
  const [rows, setRows] = useState<Row[]>([]);
  const [moving, setMoving] = useState(false);

  useEffect(() => {
    if (state.data) setRows(rowsFrom(state.data));
  }, [state.data]);

  const save = useMutation({
    mutationFn: () =>
      api.setApiConnections(
        rows.map(
          (r): ApiConnectionChange => ({
            name: r.name.trim(),
            baseUrl: r.baseUrl.trim(),
            headers: Object.fromEntries(r.headers.filter((h) => h.name.trim()).map((h) => [h.name.trim(), h.value ? h.value : h.saved ? null : ''])),
          }),
        ),
      ),
    onSuccess: (next) => {
      queryClient.setQueryData(datasetKeys.apiConnections, next);
      toast(t('datasets.apiConnections.saved'));
    },
    onError: (e: Error) => toast(t('datasets.apiConnections.saveFailed', { message: describeError(e) }), { tone: 'danger' }),
  });

  const set = (i: number, patch: Partial<Row>) => setRows(rows.map((r, j) => (j === i ? { ...r, ...patch } : r)));
  const setHeader = (i: number, h: number, patch: Partial<HeaderRow>) =>
    set(i, { headers: rows[i]!.headers.map((x, k) => (k === h ? { ...x, ...patch } : x)) });

  return (
    <Card className="flex flex-col gap-4 p-6">
      <div>
        <h2 className="m-0 text-[17px] font-extrabold">{t('datasets.apiConnections.title')}</h2>
        <p className="m-0 mt-1 text-fg-muted">{t('datasets.apiConnections.intro')}</p>
      </div>
      {state.isPending ? (
        <p className="m-0 text-fg-muted">{t('datasets.apiConnections.loading')}</p>
      ) : state.isError ? (
        <QueryError error={state.error} onRetry={() => void state.refetch()} />
      ) : (
        <>
          {rows.length === 0 && <p className="m-0 text-[13.5px] text-fg-muted">{t('datasets.apiConnections.none')}</p>}
          <ul aria-label={t('datasets.apiConnections.title')} className="m-0 flex list-none flex-col gap-3 p-0">
            {rows.map((r, i) => {
              const n = i + 1;
              return (
                <li key={i} aria-label={t('datasets.apiConnections.connectionNamed', { n })} className="flex flex-col gap-2 rounded-card border border-border p-3">
                  <div className="flex flex-wrap items-center gap-2">
                    <input aria-label={t('datasets.apiConnections.nameNamed', { n })} value={r.name} placeholder="shop" onChange={(e) => set(i, { name: e.target.value })} className={`${inputClass} w-40`} />
                    <input
                      aria-label={t('datasets.apiConnections.baseUrlNamed', { n })}
                      value={r.baseUrl}
                      placeholder="https://api.example.com/v1"
                      onChange={(e) => set(i, { baseUrl: e.target.value })}
                      className={`${inputClass} min-w-[260px] flex-1 font-mono text-[12.5px]`}
                    />
                    <button
                      type="button"
                      aria-label={t('datasets.apiConnections.removeNamed', { n })}
                      title={t('datasets.apiConnections.removeNamed', { n })}
                      onClick={() => setRows(rows.filter((_, j) => j !== i))}
                      className="grid size-8 place-items-center rounded-control text-fg-muted hover:bg-divider hover:text-fg"
                    >
                      <X size={15} aria-hidden="true" />
                    </button>
                  </div>
                  {r.headers.map((h, k) => (
                    <div key={k} className="flex flex-wrap items-center gap-2 pl-4">
                      <input
                        aria-label={t('datasets.apiConnections.headerNamed', { n, h: k + 1 })}
                        value={h.name}
                        placeholder="Authorization"
                        onChange={(e) => setHeader(i, k, { name: e.target.value })}
                        className={`${inputClass} w-44 font-mono text-[12.5px]`}
                      />
                      <input
                        aria-label={t('datasets.apiConnections.valueNamed', { n, h: k + 1 })}
                        type="password"
                        autoComplete="off"
                        value={h.value}
                        placeholder={h.saved ? t('datasets.apiConnections.valueSaved') : ''}
                        onChange={(e) => setHeader(i, k, { value: e.target.value })}
                        className={`${inputClass} w-64`}
                      />
                      <button
                        type="button"
                        aria-label={t('datasets.apiConnections.removeHeader', { n, h: k + 1 })}
                        onClick={() => set(i, { headers: r.headers.filter((_, j) => j !== k) })}
                        className="grid size-7 place-items-center rounded-control text-fg-muted hover:bg-divider"
                      >
                        <X size={13} aria-hidden="true" />
                      </button>
                    </div>
                  ))}
                  <div className="pl-4">
                    <Button size="sm" variant="ghost" onClick={() => set(i, { headers: [...r.headers, { name: '', value: '', saved: false }] })}>
                      <Plus size={13} aria-hidden="true" />
                      {t('datasets.apiConnections.addHeader')}
                    </Button>
                  </div>
                </li>
              );
            })}
          </ul>
          <div className="flex gap-2">
            <Button size="sm" onClick={() => setRows([...rows, { name: '', baseUrl: '', headers: [] }])}>
              <Plus size={14} aria-hidden="true" />
              {t('datasets.apiConnections.add')}
            </Button>
            <Button size="sm" variant="primary" disabled={save.isPending} onClick={() => save.mutate()}>
              {save.isPending ? t('datasets.apiConnections.saving') : t('common.save')}
            </Button>
            {(state.data?.length ?? 0) > 0 && (
              <Button size="sm" variant="ghost" aria-expanded={moving} onClick={() => setMoving(!moving)}>
                {t('datasets.apiMove.open')}
              </Button>
            )}
          </div>
          {moving && (
            <Suspense fallback={<p className="m-0 text-fg-muted">{t('datasets.apiMove.loading')}</p>}>
              <ApiConnectionMovePanel />
            </Suspense>
          )}
        </>
      )}
    </Card>
  );
}
