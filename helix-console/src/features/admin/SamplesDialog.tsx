/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useState } from 'react';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { Button, Dialog, toast } from '@helix/ui';
import { pieceName, SAMPLE_PIECE_KINDS, type InstalledPlugin, type PluginActions, type SamplesState } from '../../api/plugin-manager';
import { QueryError } from '../files/QueryError';
import { formatDateTime } from '../files/format';
import { t } from '../../i18n';

/**
 * The business in a samples package's name: the packages are named "Samples: Retail", and the texts already say
 * "samples" ("Samples of Retail", not "Samples of Samples: Retail", CWBA-1469).
 */
export const businessName = (name: string) => name.replace(/^\s*samples\s*:\s*/i, '').trim() || name;

const when = (iso?: string | null) => (iso ? formatDateTime(new Date(iso)) ?? iso : '');

/** What the record's reasons for a kept piece say, plainly; anything else as the server said it. */
const WHY = { edited: 'edited', 'kept user version': 'userVersion', 'kept: scheduled': 'scheduled', 'kept: roles are read-only here': 'readOnlyRoles' } as const;
const whyText = (why: string) => (why in WHY ? t(`admin.plugins.samples.why.${WHY[why as keyof typeof WHY]}`) : why);

/** What the datasets wait for, as the importer records it. */
const DATASETS_WAIT = { 'data-access': 'dataAccess', 'an administrator': 'administrator', 'their connection': 'connection' } as const;

const kindLabel = (kind: string) => ((SAMPLE_PIECE_KINDS as readonly string[]).includes(kind) ? t(`admin.plugins.samples.kinds.${kind as (typeof SAMPLE_PIECE_KINDS)[number]}`) : kind);

/**
 * A samples package's state on the Plugins page (CWBA-1127): its groups imported or waiting for an engine, the pieces
 * kept and why, the missing ones, the last change; and Restore samples, which asks first and lists everything that
 * comes back, roles and connections first.
 */
export function SamplesDialog({
  plugin,
  actions,
  describeError,
  onClose,
}: {
  plugin: InstalledPlugin;
  actions: PluginActions;
  describeError: (e: unknown) => string;
  onClose: () => void;
}) {
  const queryClient = useQueryClient();
  const key = ['admin', 'plugin-samples', plugin.id];
  const state = useQuery({ queryKey: key, queryFn: () => actions.samplesState(plugin.id) });
  const [mode, setMode] = useState<'restore' | 'clear' | null>(null);
  const [busy, setBusy] = useState(false);

  async function change(run: () => Promise<SamplesState>, done: string) {
    setBusy(true);
    try {
      queryClient.setQueryData(key, await run());
      toast(done);
      setMode(null);
    } catch (e) {
      toast(describeError(e), { tone: 'danger' });
    } finally {
      setBusy(false);
    }
  }

  const s = state.data;
  const restorable = s?.missing.filter((m) => m.restorable) ?? [];
  const later = (s?.missing.length ?? 0) - restorable.length;
  const canRestore = !!s && !s.restore && !!s.lastStart && (restorable.length > 0 || s.stopped);
  const restore = () => void change(() => actions.restoreSamples(plugin.id), t('admin.plugins.samples.restoreStaged', { name: businessName(plugin.name) }));
  const clear = () => void change(() => actions.clearSamplesRecord(plugin.id), t('admin.plugins.samples.clear.done', { name: businessName(plugin.name) }));

  return (
    <Dialog
      open
      wide
      onClose={onClose}
      title={t(mode === 'clear' ? 'admin.plugins.samples.clear.title' : mode === 'restore' ? 'admin.plugins.samples.confirm.title' : 'admin.plugins.samples.title', { name: businessName(plugin.name) })}
      actions={
        mode ? (
          <>
            <Button size="sm" onClick={() => setMode(null)}>
              {t('admin.plugins.samples.confirm.back')}
            </Button>
            <Button size="sm" variant={mode === 'clear' ? 'danger' : 'primary'} aria-disabled={busy} onClick={() => !busy && (mode === 'clear' ? clear() : restore())}>
              {t(mode === 'clear' ? 'admin.plugins.samples.clear.confirm' : 'admin.plugins.samples.confirm.restore')}
            </Button>
          </>
        ) : (
          <>
            <Button size="sm" onClick={onClose}>
              {t('common.close')}
            </Button>
            {s?.canClear && s.recordState !== 'none' && (
              <Button size="sm" aria-disabled={busy} onClick={() => !busy && setMode('clear')}>
                {t('admin.plugins.samples.clearRecord')}
              </Button>
            )}
            {s && (
              <Button size="sm" variant="primary" aria-disabled={!canRestore || busy} onClick={() => canRestore && !busy && setMode('restore')}>
                {t('admin.plugins.samples.restore')}
              </Button>
            )}
          </>
        )
      }
    >
      {state.isPending ? (
        <p className="m-0 text-fg-muted">{t('admin.plugins.samples.loading')}</p>
      ) : state.isError ? (
        <QueryError error={state.error} onRetry={() => void state.refetch()} />
      ) : mode === 'restore' && s ? (
        <Confirm state={s} later={later} />
      ) : mode === 'clear' && s ? (
        <ConfirmClear state={s} />
      ) : (
        s && (
          <State
            state={s}
            busy={busy}
            onCancelRestore={() => void change(() => actions.cancelRestoreSamples(plugin.id), t('admin.plugins.samples.restoreCancelled', { name: businessName(plugin.name) }))}
          />
        )
      )}
    </Dialog>
  );
}

function State({ state: s, busy, onCancelRestore }: { state: SamplesState; busy: boolean; onCancelRestore: () => void }) {
  const waitKey = s.datasets?.waitingFor ? DATASETS_WAIT[s.datasets.waitingFor as keyof typeof DATASETS_WAIT] : undefined;
  return (
    <div className="flex flex-col gap-4 text-[13.5px]">
      <p className="m-0 text-fg-muted">
        {s.lastChange
          ? t('admin.plugins.samples.lastChange', {
              date: when(s.lastChange.at),
              imported: s.lastChange.imported,
              adopted: s.lastChange.adopted,
              kept: s.lastChange.kept,
              replaced: s.lastChange.replaced,
              removed: s.lastChange.removed,
            })
          : s.lastStart
            ? t('admin.plugins.samples.noChange', { date: when(s.lastStart) })
            : t('admin.plugins.samples.notYet')}
      </p>
      {s.recordState === 'unreadable' && (
        <p role="alert" className="m-0 rounded-control bg-warning-bg px-3 py-2 text-warning-fg">
          {t(s.canClear ? 'admin.plugins.samples.unreadableAdmin' : 'admin.plugins.samples.unreadable')}
        </p>
      )}
      {s.stopped && (
        <p role="alert" className="m-0 rounded-control bg-warning-bg px-3 py-2 text-warning-fg">
          {t('admin.plugins.samples.stopped', { count: s.failedStarts, why: s.lastFailure ?? '' })}
        </p>
      )}
      {s.restore && (
        <div className="flex items-center gap-3 rounded-control bg-accent-soft px-3 py-2">
          <p className="m-0 flex-1">{t('admin.plugins.samples.restorePending', { user: s.restore.by ?? '', date: when(s.restore.requestedAt) })}</p>
          <Button size="sm" aria-disabled={busy} onClick={() => !busy && onCancelRestore()}>
            {t('admin.plugins.samples.cancelRestore')}
          </Button>
        </div>
      )}
      <section>
        <h3 className="m-0 mb-1.5 text-[13px] font-semibold">{t('admin.plugins.samples.groups')}</h3>
        <ul className="m-0 flex list-none flex-col gap-1 p-0">
          {s.groups.map((g) => (
            <li key={g.id}>
              <span className="font-semibold">{g.id}</span>{' '}
              <span className="text-fg-muted">
                {g.state === 'waiting'
                  ? t('admin.plugins.samples.group.waiting', { types: g.waitingFor.join(', ') })
                  : t(g.state === 'imported' ? 'admin.plugins.samples.group.imported' : 'admin.plugins.samples.group.pending')}
              </span>
            </li>
          ))}
        </ul>
        {waitKey && <p className="m-0 mt-1.5 text-fg-muted">{t(`admin.plugins.samples.datasetsWait.${waitKey}`)}</p>}
      </section>
      <section>
        <h3 className="m-0 mb-1.5 text-[13px] font-semibold">{t('admin.plugins.samples.keptTitle', { count: s.kept.length })}</h3>
        {s.kept.length > 0 && (
          <ul className="m-0 flex list-none flex-col gap-1 p-0">
            {s.kept.map((k) => (
              <li key={k.piece}>
                <span className="text-fg-muted">{kindLabel(k.kind)}:</span> <span className="break-all">{pieceName(k.piece)}</span>{' '}
                <span className="text-fg-muted">({whyText(k.why)})</span>
              </li>
            ))}
          </ul>
        )}
      </section>
      <section>
        <h3 className="m-0 mb-1.5 text-[13px] font-semibold">{t('admin.plugins.samples.missingTitle', { count: s.missing.length })}</h3>
        {s.missing.length > 0 && (
          <ul className="m-0 flex list-none flex-col gap-1 p-0">
            {s.missing.map((m) => (
              <li key={m.piece}>
                <span className="text-fg-muted">{kindLabel(m.kind)}:</span> <span className="break-all">{pieceName(m.piece)}</span>
                {!m.restorable && (
                  <span className="text-fg-muted">
                    {' '}
                    ({m.kind === 'dataset' ? t('admin.plugins.samples.notNowDataAccess') : t('admin.plugins.samples.notNow', { types: m.notNow ?? '' })})
                  </span>
                )}
              </li>
            ))}
          </ul>
        )}
      </section>
    </div>
  );
}

/** Restore samples asks first: everything that comes back, by kind, roles and connections first. */
function Confirm({ state: s, later }: { state: SamplesState; later: number }) {
  const back = s.missing.filter((m) => m.restorable);
  return (
    <div className="flex flex-col gap-3 text-[13.5px]">
      <p className="m-0">{back.length > 0 ? t('admin.plugins.samples.confirm.intro') : t('admin.plugins.samples.confirm.nothingMissing')}</p>
      {SAMPLE_PIECE_KINDS.map((kind) => {
        const items = back.filter((m) => m.kind === kind);
        if (!items.length) return null;
        return (
          <section key={kind}>
            <h3 className="m-0 mb-1 text-[13px] font-semibold">{t(`admin.plugins.samples.kindsPlural.${kind}`, { count: items.length })}</h3>
            <ul className="m-0 flex list-none flex-col gap-0.5 p-0">
              {items.map((m) => (
                <li key={m.piece} className="break-all">
                  {pieceName(m.piece)}
                </li>
              ))}
            </ul>
          </section>
        );
      })}
      {back.length > 0 && <p className="m-0 text-fg-muted">{t('admin.plugins.samples.confirm.edited')}</p>}
      {back.some((m) => m.kind === 'file') && <p className="m-0 text-fg-muted">{t('admin.plugins.samples.confirm.secondCopy')}</p>}
      {back.some((m) => m.kind === 'role') && <p className="m-0 text-fg-muted">{t('admin.plugins.samples.confirm.roles')}</p>}
      {s.stopped && <p className="m-0 text-fg-muted">{t('admin.plugins.samples.confirm.stopped')}</p>}
      {later > 0 && <p className="m-0 text-fg-muted">{t('admin.plugins.samples.confirm.later', { count: later })}</p>}
      <p className="m-0 text-fg-muted">{t('admin.plugins.samples.confirm.when')}</p>
    </div>
  );
}

/** Clear record asks first (CWBA-1193): what the next start does, and what of the record can't be kept. */
function ConfirmClear({ state: s }: { state: SamplesState }) {
  return (
    <div className="flex flex-col gap-3 text-[13.5px]">
      <p className="m-0">{t('admin.plugins.samples.clear.intro')}</p>
      <ul className="m-0 flex list-disc flex-col gap-1 pl-5">
        <li>{t('admin.plugins.samples.clear.deleted')}</li>
        <li>{t('admin.plugins.samples.clear.changed')}</li>
        <li>{t(s.recordState === 'unreadable' ? 'admin.plugins.samples.clear.lost' : 'admin.plugins.samples.clear.kept')}</li>
      </ul>
      <p className="m-0 text-fg-muted">{t('admin.plugins.samples.clear.when')}</p>
    </div>
  );
}
