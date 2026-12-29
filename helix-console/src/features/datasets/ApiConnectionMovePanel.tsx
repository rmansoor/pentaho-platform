/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useEffect, useId, useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Button, ConfirmDialog, toast } from '@helix/ui';
import { datasetKeys, describeError, useDatasetSource } from '../../api/datasets';
import type { ApiConnectionMove, ApiMoveConnection, ApiMoveDataset } from '../../api/datasets';
import { QueryError } from '../files/QueryError';
import { t } from '../../i18n';

const cell = 'px-3 py-2';
const head = `${cell} font-semibold`;

function signIn(c: ApiMoveConnection): string {
  if (!c.canMove) return c.reason ?? '';
  return t(`datasets.apiMove.signIn.${c.signIn ?? 'NONE'}`);
}

function result(d: ApiMoveDataset): string {
  if (d.moved !== 'NO') return t(`datasets.apiMove.moved.${d.moved}`);
  return t(`datasets.apiMove.result.${d.result}`);
}

function ConnectionsTable({ move }: { move: ApiConnectionMove }) {
  return (
    <div className="overflow-x-auto rounded-control border border-border">
      <table className="w-full border-collapse text-[13px]">
        <caption className="sr-only">{t('datasets.apiMove.connectionsCaption')}</caption>
        <thead className="bg-surface-muted text-left text-fg-soft">
          <tr>
            <th className={head}>{t('datasets.apiMove.col.connection')}</th>
            <th className={head}>{t('datasets.apiMove.col.signIn')}</th>
            <th className={head}>{t('datasets.apiMove.col.moveTo')}</th>
            <th className={head}>{t('datasets.apiMove.col.readers')}</th>
          </tr>
        </thead>
        <tbody>
          {move.connections.map((c) => (
            <tr key={c.name} className="border-t border-border align-top">
              <td className={`${cell} font-semibold`}>{c.name}</td>
              <td className={`${cell} ${c.canMove ? '' : 'text-fg-muted'}`}>{signIn(c)}</td>
              <td className={cell}>{c.canMove ? c.moveTo : '—'}</td>
              <td className={`${cell} text-fg-muted`}>
                {c.canMove
                  ? t('datasets.apiMove.readers', {
                      before: c.readersBefore ?? '',
                      after: c.readersAfter.length ? c.readersAfter.join(', ') : t('datasets.apiMove.ownersOfMoved'),
                    })
                  : '—'}
              </td>
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}

function DatasetsTable({ move }: { move: ApiConnectionMove }) {
  return (
    <div className="overflow-x-auto rounded-control border border-border">
      <table className="w-full border-collapse text-[13px]">
        <caption className="sr-only">{t('datasets.apiMove.datasetsCaption')}</caption>
        <thead className="bg-surface-muted text-left text-fg-soft">
          <tr>
            <th className={head}>{t('datasets.apiMove.col.dataset')}</th>
            <th className={head}>{t('datasets.apiMove.col.owner')}</th>
            <th className={head}>{t('datasets.apiMove.col.reads')}</th>
            <th className={head}>{t('datasets.apiMove.col.result')}</th>
            <th className={head}>{t('datasets.apiMove.col.note')}</th>
          </tr>
        </thead>
        <tbody>
          {move.datasets.map((d) => (
            <tr key={d.id} className="border-t border-border align-top">
              <td className={`${cell} font-semibold`}>{d.name ?? d.id}</td>
              <td className={`${cell} text-fg-muted`}>{d.owner}</td>
              <td className={`${cell} text-fg-muted`}>
                {d.connection} {d.path}
                {d.query.length ? ` (${d.query.join(', ')})` : ''}
              </td>
              <td className={cell}>{result(d)}</td>
              <td className={`${cell} text-fg-muted`}>{d.detail}</td>
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}

type Asking = 'check' | 'move' | 'finish' | null;

/**
 * Administration (CWBA-1055): move datasets that read through API connections to the REST connector. A plan first (no
 * outside calls), then a check that reads each dataset both ways and changes nothing, then the move; undo or finish.
 */
export default function ApiConnectionMovePanel() {
  const api = useDatasetSource();
  const queryClient = useQueryClient();
  const id = useId();
  const [asking, setAsking] = useState<Asking>(null);
  // CWBA-1066: what Finish would remove, fetched fresh when the dialog opens, never taken from an earlier plan
  const [finishRemoves, setFinishRemoves] = useState<string[] | null>(null);
  const plan = useQuery({ queryKey: datasetKeys.apiConnectionMovePlan, queryFn: ({ signal }) => api.planApiConnectionMove(signal) });
  const current = useQuery({
    queryKey: datasetKeys.apiConnectionMove,
    queryFn: ({ signal }) => api.apiConnectionMove(signal),
    refetchInterval: (query) => (query.state.data && query.state.data.state !== 'DONE' ? 2_000 : false),
  });
  const running = current.data !== undefined && current.data.state !== 'DONE';

  // once a check or move ends, what is left to move, undo or finish has changed
  const finishedAt = current.data?.state === 'DONE' ? (current.data.finished ?? current.dataUpdatedAt) : undefined;
  useEffect(() => {
    if (finishedAt) void queryClient.invalidateQueries({ queryKey: datasetKeys.apiConnectionMovePlan, exact: true });
  }, [finishedAt, queryClient]);

  const start = useMutation({
    mutationFn: (dryRun: boolean) => api.startApiConnectionMove(dryRun),
    onSuccess: (move) => {
      setAsking(null);
      queryClient.setQueryData(datasetKeys.apiConnectionMove, move);
    },
    onError: (e: Error) => toast(t('datasets.apiMove.startFailed', { message: describeError(e) }), { tone: 'danger' }),
  });
  const after = (kind: 'undone' | 'finished') => (count: number) => {
    setAsking(null);
    setFinishRemoves(null);
    toast(t(`datasets.apiMove.${kind}`, { count }));
    queryClient.setQueryData(datasetKeys.apiConnectionMove, undefined);
    void queryClient.invalidateQueries({ queryKey: datasetKeys.apiConnectionMovePlan, exact: true });
    void queryClient.invalidateQueries({ queryKey: datasetKeys.apiConnections, exact: true });
    void queryClient.invalidateQueries({ queryKey: datasetKeys.all });
  };
  const undo = useMutation({
    mutationFn: () => api.undoApiConnectionMove(),
    onSuccess: after('undone'),
    onError: (e: Error) => toast(t('datasets.apiMove.undoFailed', { message: describeError(e) }), { tone: 'danger' }),
  });
  const askFinish = useMutation({
    mutationFn: () =>
      queryClient.fetchQuery({
        queryKey: datasetKeys.apiConnectionMovePlan,
        queryFn: ({ signal }) => api.planApiConnectionMove(signal),
        staleTime: 0,
      }),
    onSuccess: (fresh) => {
      if (fresh.pending === 0) return; // undone or finished meanwhile: the fresh plan hides the button
      setFinishRemoves(fresh.finishRemoves);
      setAsking('finish');
    },
    onError: (e: Error) => toast(t('datasets.apiMove.finishFailed', { message: describeError(e) }), { tone: 'danger' }),
  });
  const finish = useMutation({
    mutationFn: () => api.finishApiConnectionMove(),
    onSuccess: after('finished'),
    onError: (e: Error) => toast(t('datasets.apiMove.finishFailed', { message: describeError(e) }), { tone: 'danger' }),
  });

  if (plan.isError) return <QueryError error={plan.error} onRetry={() => void plan.refetch()} />;
  if (!plan.data) return <p className="m-0 text-fg-muted">{t('datasets.apiMove.loading')}</p>;

  const p = plan.data;
  const last = current.data;
  const same = last?.state === 'DONE' ? last.datasets.filter((d) => d.result === 'SAME' && d.moved === 'NO').length : 0;
  const busy = running || start.isPending || undo.isPending || finish.isPending || askFinish.isPending;
  const shown = last ?? p;
  const checked = last?.state === 'DONE' && last.datasets.some((d) => d.result !== 'NOT_CHECKED' && d.result !== 'CANT_MAP');

  const dialog = {
    check: {
      title: t('datasets.apiMove.ask.checkTitle'),
      body: t('datasets.apiMove.ask.checkBody', { calls: p.calls }),
      confirm: t('datasets.apiMove.check'),
      tone: 'primary' as const,
    },
    move: {
      title: t('datasets.apiMove.ask.moveTitle'),
      body: t('datasets.apiMove.ask.moveBody', { calls: p.calls }),
      confirm: t('datasets.apiMove.move'),
      tone: 'primary' as const,
    },
    finish: {
      title: t('datasets.apiMove.ask.finishTitle'),
      body: finishRemoves?.length
        ? t('datasets.apiMove.ask.finishRemoves', { count: finishRemoves.length, names: finishRemoves.join(', ') })
        : t('datasets.apiMove.ask.finishRemovesNone'),
      confirm: t('datasets.apiMove.finish'),
      tone: 'danger' as const,
    },
  };
  const ask = asking ? dialog[asking] : undefined;

  return (
    <section aria-labelledby={`${id}-title`} className="flex flex-col gap-3 border-t border-border pt-4">
      <div>
        <h3 id={`${id}-title`} className="m-0 text-[15px] font-bold">
          {t('datasets.apiMove.title')}
        </h3>
        <p className="m-0 mt-1 text-fg-muted">{t('datasets.apiMove.intro')}</p>
      </div>

      {!p.restInstalled && <p className="m-0 font-semibold">{t('datasets.apiMove.noRest')}</p>}

      <div className="flex flex-wrap items-center gap-3">
        <p className="m-0 flex-1">{t('datasets.apiMove.calls', { calls: p.calls })}</p>
        <Button size="sm" aria-disabled={busy || p.calls === 0} onClick={() => !busy && p.calls > 0 && setAsking('check')}>
          {running && current.data?.state === 'CHECKING' ? t('datasets.apiMove.checking') : t('datasets.apiMove.check')}
        </Button>
        {checked && (
          <Button size="sm" variant="primary" aria-disabled={busy || same === 0} onClick={() => !busy && same > 0 && setAsking('move')}>
            {running && current.data?.state === 'MOVING' ? t('datasets.apiMove.moving') : t('datasets.apiMove.moveCount', { count: same })}
          </Button>
        )}
      </div>

      {running && (
        <p role="status" className="m-0 font-semibold">
          {current.data!.state === 'CHECKING' ? t('datasets.apiMove.runningCheck') : t('datasets.apiMove.runningMove')}
        </p>
      )}
      {last?.state === 'DONE' && (
        <p role="status" className="m-0">
          {t('datasets.apiMove.done', {
            same: last.datasets.filter((d) => d.result === 'SAME').length,
            differs: last.datasets.filter((d) => d.result === 'DIFFERS' || d.result === 'FAILS').length,
            moved: last.moved,
          })}
          {last.stoppedEarly ? ` ${t('datasets.apiMove.stoppedEarly')}` : ''}
        </p>
      )}

      {shown.connections.length > 0 && <ConnectionsTable move={shown} />}
      {shown.datasets.length === 0 ? <p className="m-0 text-fg-muted">{t('datasets.apiMove.nothing')}</p> : <DatasetsTable move={shown} />}

      {p.pending > 0 && !running && (
        <div className="flex flex-wrap items-center gap-3 rounded-control bg-surface-muted p-3">
          <p className="m-0 flex-1">{t('datasets.apiMove.kept', { count: p.pending })}</p>
          <Button size="sm" aria-disabled={busy} onClick={() => !busy && undo.mutate()}>
            {undo.isPending ? t('datasets.apiMove.undoing') : t('datasets.apiMove.undo')}
          </Button>
          <Button size="sm" aria-disabled={busy} onClick={() => !busy && askFinish.mutate()}>
            {t('datasets.apiMove.finish')}
          </Button>
        </div>
      )}

      <ConfirmDialog
        open={ask !== undefined}
        title={ask?.title ?? ''}
        description={ask?.body ?? ''}
        confirmLabel={ask?.confirm ?? ''}
        cancelLabel={t('common.cancel')}
        tone={ask?.tone ?? 'primary'}
        busy={start.isPending || finish.isPending}
        onConfirm={() => (asking === 'finish' ? finish.mutate() : start.mutate(asking === 'check'))}
        onClose={() => {
          setAsking(null);
          setFinishRemoves(null);
        }}
      />
    </section>
  );
}
