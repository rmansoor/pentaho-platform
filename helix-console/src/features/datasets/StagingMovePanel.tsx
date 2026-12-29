/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useEffect, useId, useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Button, ConfirmDialog, toast } from '@helix/ui';
import { datasetKeys, describeError, useDatasetSource } from '../../api/datasets';
import type { StagingMove, StagingMoveItem, StagingMoveOutcome } from '../../api/datasets';
import { t } from '../../i18n';

const inputClass = 'h-10 rounded-control border border-border-strong bg-surface px-3 text-fg';

/** What one dataset's row says: why it can't move, how it went, or what to know before it moves. */
function note(item: StagingMoveItem): string {
  if (item.state === 'FAILED') return item.error ?? t('datasets.staging.move.failed');
  if (item.state === 'MOVED') return item.warning ?? t('datasets.staging.move.movedTo', { table: item.movedTo ?? '' });
  if (!item.canMove || item.state === 'SKIPPED') return item.reason ?? '';
  const notes = [];
  if (item.reason) notes.push(item.reason);
  if (item.reloadable === false) notes.push(t('datasets.staging.move.filesGone'));
  if (item.published) notes.push(t('datasets.staging.move.republished'));
  return notes.join(' ');
}

function stateLabel(item: StagingMoveItem, running: boolean): string {
  switch (item.state) {
    case 'MOVED':
      return t('datasets.staging.move.state.moved');
    case 'FAILED':
      return t('datasets.staging.move.state.failed');
    case 'SKIPPED':
      return t('datasets.staging.move.state.skipped');
    default:
      return item.canMove ? (running ? t('datasets.staging.move.state.waiting') : t('datasets.staging.move.state.ready')) : t('datasets.staging.move.state.skipped');
  }
}

function MoveTable({ move }: { move: StagingMove }) {
  const running = move.state === 'RUNNING';
  return (
    <div className="overflow-x-auto rounded-control border border-border">
      <table className="w-full border-collapse text-[13px]">
        <thead className="bg-surface-muted text-left text-fg-soft">
          <tr>
            <th className="px-3 py-2 font-semibold">{t('datasets.staging.move.col.dataset')}</th>
            <th className="px-3 py-2 font-semibold">{t('datasets.staging.move.col.from')}</th>
            <th className="px-3 py-2 text-right font-semibold">{t('datasets.staging.move.col.rows')}</th>
            <th className="px-3 py-2 font-semibold">{t('datasets.staging.move.col.state')}</th>
            <th className="px-3 py-2 font-semibold">{t('datasets.staging.move.col.note')}</th>
          </tr>
        </thead>
        <tbody>
          {move.datasets.map((item) => (
            <tr key={item.id} className="border-t border-border align-top">
              <td className="px-3 py-2 font-semibold">{item.name ?? item.id}</td>
              <td className="px-3 py-2 text-fg-muted">{item.connection}</td>
              <td className="px-3 py-2 text-right tabular-nums">{item.rows === undefined ? '—' : item.rows.toLocaleString()}</td>
              <td className="px-3 py-2">{stateLabel(item, running)}</td>
              <td className="px-3 py-2 text-fg-muted">{note(item)}</td>
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}

function outcomesToast(kind: 'undo' | 'finish', outcomes: StagingMoveOutcome[]) {
  const done = outcomes.filter((o) => o.state === 'MOVED').length;
  const left = outcomes.length - done;
  toast(t(kind === 'undo' ? 'datasets.staging.move.undone' : 'datasets.staging.move.finished', { done, left }), undefined);
}

/**
 * Administration (CWBA-413): move the data of datasets loaded from files into another database, such as Datasets.
 * A dry run first; then the move runs on the server, a dataset at a time, and can be undone or finished.
 */
export function StagingMovePanel({ connections, moved }: { connections: string[]; moved: number }) {
  const api = useDatasetSource();
  const queryClient = useQueryClient();
  const targetId = useId();
  const [target, setTarget] = useState('');
  const [plan, setPlan] = useState<StagingMove | undefined>();
  const [asking, setAsking] = useState<'move' | 'finish' | null>(null);
  const current = useQuery({
    queryKey: datasetKeys.stagingMove,
    queryFn: ({ signal }) => api.stagingMove(signal),
    refetchInterval: (query) => (query.state.data?.state === 'RUNNING' ? 2_000 : false),
  });
  const running = current.data?.state === 'RUNNING';

  useEffect(() => {
    if (!target && connections.length) setTarget(connections.includes('Datasets') ? 'Datasets' : (connections[0] ?? ''));
  }, [connections, target]);

  // once a move ends, where files load and how many datasets wait for undo or finish have changed
  const finishedAt = current.data?.state === 'DONE' ? (current.data.finished ?? current.dataUpdatedAt) : undefined;
  useEffect(() => {
    if (finishedAt) void queryClient.invalidateQueries({ queryKey: datasetKeys.staging, exact: true });
  }, [finishedAt, queryClient]);

  const check = useMutation({
    mutationFn: () => api.planStagingMove(target),
    onSuccess: setPlan,
    onError: (e: Error) => toast(t('datasets.staging.move.checkFailed', { message: describeError(e) }), { tone: 'danger' }),
  });
  const start = useMutation({
    mutationFn: () => api.startStagingMove(target),
    onSuccess: (move) => {
      setPlan(undefined);
      setAsking(null);
      queryClient.setQueryData(datasetKeys.stagingMove, move);
    },
    onError: (e: Error) => toast(t('datasets.staging.move.startFailed', { message: describeError(e) }), { tone: 'danger' }),
  });
  const after = (kind: 'undo' | 'finish') => (outcomes: StagingMoveOutcome[]) => {
    setAsking(null);
    outcomesToast(kind, outcomes);
    queryClient.setQueryData(datasetKeys.stagingMove, undefined);
    void queryClient.invalidateQueries({ queryKey: datasetKeys.staging, exact: true });
    void queryClient.invalidateQueries({ queryKey: datasetKeys.all });
  };
  const undo = useMutation({
    mutationFn: () => api.undoStagingMove(),
    onSuccess: after('undo'),
    onError: (e: Error) => toast(t('datasets.staging.move.undoFailed', { message: describeError(e) }), { tone: 'danger' }),
  });
  const finish = useMutation({
    mutationFn: () => api.finishStagingMove(),
    onSuccess: after('finish'),
    onError: (e: Error) => toast(t('datasets.staging.move.finishFailed', { message: describeError(e) }), { tone: 'danger' }),
  });

  const shown = plan ?? current.data;
  const movable = plan ? plan.datasets.filter((i) => i.canMove).length : 0;
  const busy = running || start.isPending || undo.isPending || finish.isPending;

  return (
    <section aria-labelledby={`${targetId}-title`} className="flex flex-col gap-3 border-t border-border pt-4">
      <div>
        <h3 id={`${targetId}-title`} className="m-0 text-[15px] font-bold">
          {t('datasets.staging.move.title')}
        </h3>
        <p className="m-0 mt-1 text-fg-muted">{t('datasets.staging.move.intro')}</p>
      </div>
      <div className="flex flex-wrap items-end gap-3">
        <label htmlFor={targetId} className="flex flex-col gap-1.5">
          <span className="text-[13px] font-semibold text-fg-soft">{t('datasets.staging.move.target')}</span>
          <select id={targetId} value={target} onChange={(e) => (setTarget(e.target.value), setPlan(undefined))} className={`${inputClass} min-w-[240px]`}>
            {connections.map((name) => (
              <option key={name} value={name}>
                {name}
              </option>
            ))}
          </select>
        </label>
        <Button size="sm" aria-disabled={!target || busy || check.isPending} onClick={() => target && !busy && !check.isPending && check.mutate()}>
          {check.isPending ? t('datasets.staging.move.checking') : t('datasets.staging.move.check')}
        </Button>
        {plan && (
          <Button size="sm" variant="primary" aria-disabled={!movable || busy} onClick={() => movable && !busy && setAsking('move')}>
            {t('datasets.staging.move.start', { count: movable })}
          </Button>
        )}
      </div>

      {running && (
        <p role="status" className="m-0 font-semibold">
          {t('datasets.staging.move.progress', { done: current.data!.moved + current.data!.failed, total: current.data!.moved + current.data!.failed + current.data!.left, to: current.data!.to })}
        </p>
      )}
      {!plan && current.data?.state === 'DONE' && (
        <p role="status" className="m-0">
          {t('datasets.staging.move.done', { moved: current.data.moved, failed: current.data.failed, left: current.data.left, to: current.data.to })}
        </p>
      )}
      {shown && shown.datasets.length === 0 && <p className="m-0 text-fg-muted">{t('datasets.staging.move.nothing')}</p>}
      {shown && shown.datasets.length > 0 && <MoveTable move={shown} />}
      {shown && shown.wizardModels.length > 0 && (
        <p className="m-0 text-[12.5px] text-fg-muted">{t('datasets.staging.move.wizard', { count: shown.wizardModels.length, names: shown.wizardModels.join(', ') })}</p>
      )}

      {moved > 0 && !running && (
        <div className="flex flex-wrap items-center gap-3 rounded-control bg-surface-muted p-3">
          <p className="m-0 flex-1">{t('datasets.staging.move.kept', { count: moved })}</p>
          <Button size="sm" aria-disabled={busy} onClick={() => !busy && undo.mutate()}>
            {undo.isPending ? t('datasets.staging.move.undoing') : t('datasets.staging.move.undo')}
          </Button>
          <Button size="sm" aria-disabled={busy} onClick={() => !busy && setAsking('finish')}>
            {t('datasets.staging.move.finish')}
          </Button>
        </div>
      )}

      <ConfirmDialog
        open={asking !== null}
        title={asking === 'finish' ? t('datasets.staging.move.ask.finishTitle') : t('datasets.staging.move.ask.moveTitle', { count: movable, to: target })}
        description={asking === 'finish' ? t('datasets.staging.move.ask.finishBody', { count: moved }) : t('datasets.staging.move.ask.moveBody')}
        confirmLabel={asking === 'finish' ? t('datasets.staging.move.finish') : t('datasets.staging.move.ask.move')}
        cancelLabel={t('common.cancel')}
        tone={asking === 'finish' ? 'danger' : 'primary'}
        busy={start.isPending || finish.isPending}
        onConfirm={() => (asking === 'finish' ? finish.mutate() : start.mutate())}
        onClose={() => setAsking(null)}
      />
    </section>
  );
}
