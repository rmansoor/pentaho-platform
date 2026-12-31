/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { lazy, Suspense, useId, useRef, useState, type FormEvent } from 'react';
import { ArchiveRestore, Copy, Ellipsis, Power, RefreshCw, Trash2, Undo2, Upload } from 'lucide-react';
import { useQueryClient } from '@tanstack/react-query';
import { Button, Card, Checkbox, Dialog, IconButton, Menu, cn, toast, type MenuItem } from '@helix/ui';
import { adminKeys, useAdminSource, useInstalledPlugins } from '../../api/admin';
import { ApiError } from '../../api/http';
import {
  PluginForbiddenError,
  PluginRefusedError,
  MirrorProblemError, PortalRefusedError,
  type FailedPluginChange,
  type InstalledPlugin,
  type PendingPluginChange,
  type PluginPreview,
  type RefusedPackage,
  type PluginStatus,
  type StageResult,
  type WantedReport,
} from '../../api/plugin-manager';
import { QueryError } from '../files/QueryError';
import { formatDateTime } from '../files/format';
import { ScriptTokens } from './ScriptTokens';
import { LegacyDashboardsCheck } from './LegacyDashboardsCheck';
import { WithdrawnWarnings } from './PortalPlugins';
import { EnginesCard } from './EnginesCard';
import { stagedText } from './plugin-change-text';
import { SamplesDialog } from './SamplesDialog';
import { t } from '../../i18n';

/** Customer-supplied connector drivers (CWBA-623), loaded with the tab, not the first screen. */
const ConnectorDriversCard = lazy(() => import('./ConnectorDriversCard'));

const STATUS_TONE: Record<PluginStatus, string> = {
  running: 'bg-success-bg text-success-fg',
  failed: 'bg-danger-bg text-danger-fg',
  disabled: 'bg-divider text-fg-soft',
  'restart-needed': 'bg-accent-soft text-accent',
};

/** A change that may need the local administrator check first; it gets the ticket when it does. */
/** A change and what to say once it is made; done may depend on what the server answered (CWBA-840). */
type Change<R = unknown> = { run: (ticket?: string) => Promise<R>; done: string | ((result: R) => string) };

/** The portal's refusal in the user's language; for a 403 the portal's own reason follows it (CWBA-1434). */
const portalRefusalText = (e: PortalRefusedError) => {
  const hint = t(`admin.plugins.portal.refused.${e.code}` as never, { status: e.portalStatus });
  return e.portalText ? t('admin.plugins.portal.refusedWithReason' as never, { hint, text: e.portalText }) : hint;
};

export const errorText = (e: unknown) =>
  e instanceof MirrorProblemError
    ? t(`admin.plugins.portal.mirrorProblem.${e.code}` as never, { mirror: e.mirror })
    : e instanceof PortalRefusedError
    ? portalRefusalText(e)
    : e instanceof PluginRefusedError
    ? e.message
    : e instanceof PluginForbiddenError && e.why === 'token'
      ? t('admin.plugins.tokenRefused')
      : e instanceof PluginForbiddenError && e.why === 'server'
        ? t('admin.plugins.refusedBecause', { why: e.serverMessage ?? '' })
        : e instanceof ApiError && e.status === 403
          ? t('admin.plugins.forbidden')
          : (e as Error).message;

/** Refusal reasons whose "what to do" the page can say (CWBA-1190; the admin guide's table of reasons). */
const HINTED = new Set([
  'NOT_A_PACKAGE',
  'BAD_MANIFEST',
  'BAD_CHECKSUM',
  'UNSAFE_PATH',
  'TOO_LARGE',
  'WRONG_ID',
  'HELIX_VERSION',
  'KETTLE_LINE',
  'JAVA_VERSION',
  'LIBRARY',
  'MISSING_PLUGIN',
  'UNSIGNED',
  'SIGNATURE',
]);

/** What a refusal shows until it is closed: each reason, and what to do about it when the page knows. */
export interface RefusalLine {
  message: string;
  hint?: string;
}

export function refusalLines(e: unknown): RefusalLine[] {
  if (e instanceof PluginRefusedError) {
    return e.refusals.map((r) => (HINTED.has(r.reason) ? { message: r.message, hint: t(`admin.plugins.hint.${r.reason}` as never) } : { message: r.message }));
  }
  return [{ message: errorText(e) }];
}

/** Refusals and refused requests stay on screen until closed; other failures (no answer, a server error) are toasts. */
const staysOpen = (e: unknown) => e instanceof PluginRefusedError || (e instanceof ApiError && e.status === 403);

const CHANGE_KINDS = ['install', 'upgrade', 'rollback', 'remove', 'disable', 'enable'] as const;
const changeKind = (a?: string | null): (typeof CHANGE_KINDS)[number] | 'unknown' =>
  (CHANGE_KINDS as readonly string[]).includes(a ?? '') ? (a as (typeof CHANGE_KINDS)[number]) : 'unknown';

/**
 * Administration > Plugins: what is installed (CWBA-556) and the Plugin Manager's actions (CWBA-563). Every change
 * waits for the next start of the server; the banner lists them, and each can be cancelled until then.
 */
export function PluginsTab({ onOpenCatalog }: { onOpenCatalog?: () => void } = {}) {
  const plugins = useInstalledPlugins();
  const source = useAdminSource();
  const queryClient = useQueryClient();
  const fileInput = useRef<HTMLInputElement>(null);
  const [preview, setPreview] = useState<{ file: File; preview: PluginPreview } | null>(null);
  const [removing, setRemoving] = useState<InstalledPlugin | null>(null);
  const [rollingBack, setRollingBack] = useState<InstalledPlugin | null>(null);
  const [samplesOf, setSamplesOf] = useState<InstalledPlugin | null>(null);
  const [signIn, setSignIn] = useState<Change | null>(null);
  const [refused, setRefused] = useState<{ file?: string; lines: RefusalLine[] } | null>(null);
  const [busy, setBusy] = useState(false);
  const [showParts, setShowParts] = useState(false);
  const actions = source.pluginActions;

  const refresh = () => void queryClient.invalidateQueries({ queryKey: adminKeys.installedPlugins });

  /** Runs a change; when the sign-in rule asks for it, the local administrator check comes first. */
  async function apply(change: Change, ticket?: string): Promise<boolean> {
    setBusy(true);
    try {
      const result = await change.run(ticket);
      toast(typeof change.done === 'function' ? change.done(result) : change.done);
      setPreview(null);
      setRemoving(null);
      setRollingBack(null);
      return true;
    } catch (e) {
      if (!ticket && e instanceof PluginRefusedError && e.needsSignInCheck) setSignIn(change);
      else if (staysOpen(e)) setRefused({ lines: refusalLines(e) });
      else toast(errorText(e), { tone: 'danger' });
      return false;
    } finally {
      setBusy(false);
      refresh();
    }
  }

  async function choose(file: File | undefined) {
    if (fileInput.current) fileInput.current.value = '';
    if (!file) return;
    setBusy(true);
    try {
      setPreview({ file, preview: await actions.check(file) });
    } catch (e) {
      // CWBA-1190: the reason stays until it is closed; a toast went away before it could be read
      if (staysOpen(e)) setRefused({ file: file.name, lines: refusalLines(e) });
      else toast(t('admin.plugins.refused', { file: file.name, why: errorText(e) }), { tone: 'danger' });
      // CWBA-1223: the server keeps refused packages; show the new one in the list
      if (e instanceof PluginRefusedError) refresh();
    } finally {
      setBusy(false);
    }
  }

  if (plugins.isPending) return <p className="m-0 text-fg-muted">{t('admin.plugins.loading')}</p>;
  if (plugins.isError) {
    if (plugins.error instanceof ApiError && plugins.error.status === 403) {
      return <p role="alert" className="m-0 text-fg-muted">{t('admin.plugins.forbidden')}</p>;
    }
    return <QueryError error={plugins.error} onRetry={() => void plugins.refetch()} />;
  }

  const { restartNeeded, plugins: list } = plugins.data;
  const pending = plugins.data.pending ?? [];
  const nameOf = (id: string) => list.find((p) => p.id === id)?.name ?? id;
  // platform parts (data-access, reporting, cda, …) aren't plugins; they show only when asked for (CWBA-761)
  const parts = list.filter((p) => p.part).length;
  const shown = showParts ? list : list.filter((p) => !p.part);
  return (
    <div className="flex flex-col gap-4">
      <div className="flex items-center gap-2">
        <p className="m-0 text-fg-muted">{t('admin.plugins.intro')}</p>
        <div className="flex-1" />
        <input
          ref={fileInput}
          type="file"
          accept=".hpk"
          className="sr-only"
          tabIndex={-1}
          aria-label={t('admin.plugins.file')}
          onChange={(e) => void choose(e.target.files?.[0])}
        />
        <Button size="sm" variant="primary" aria-disabled={busy} onClick={() => !busy && fileInput.current?.click()}>
          <Upload size={15} aria-hidden="true" />
          {t('admin.plugins.installFromFile')}
        </Button>
        <IconButton size="sm" variant="ghost" aria-label={t('common.refresh')} title={t('common.refresh')} onClick={() => void plugins.refetch()}>
          <RefreshCw size={16} aria-hidden="true" className={plugins.isFetching ? 'animate-spin motion-reduce:animate-none' : undefined} />
        </IconButton>
      </div>
      {plugins.data.wanted && <WantedProblems report={plugins.data.wanted} />}
      {(plugins.data.failedChanges ?? []).length > 0 && (
        <FailedChanges
          failed={plugins.data.failedChanges ?? []}
          nameOf={nameOf}
          busy={busy}
          onDismiss={(f) => void apply({ run: () => actions.dismissFailed(f.id), done: t('admin.plugins.failed.dismissed', { name: nameOf(f.id) }) })}
        />
      )}
      {(restartNeeded || pending.length > 0) && (
        <Waiting
          pending={pending}
          nameOf={nameOf}
          busy={busy}
          onCancel={(c) => void apply({ run: () => actions.cancel(c.id), done: t('admin.plugins.cancelled', { name: nameOf(c.id) }) })}
        />
      )}
      {(plugins.data.refusals ?? []).length > 0 && (
        <RecentRefusals
          refusals={plugins.data.refusals ?? []}
          busy={busy}
          onClear={() => void apply({ run: () => actions.clearRefusals(), done: t('admin.plugins.refusals.cleared') })}
        />
      )}
      <EnginesCard onOpenCatalog={onOpenCatalog} />
      <WithdrawnWarnings actions={actions} nameOf={nameOf} onOpenCatalog={onOpenCatalog} />
      <LegacyDashboardsCheck actions={actions} />
      <Card className="overflow-hidden">
        {shown.length === 0 ? (
          <p className="m-0 px-[18px] py-10 text-center font-semibold">{t('admin.plugins.none')}</p>
        ) : (
          <div className="overflow-x-auto">
            <table className="w-full min-w-[760px] border-collapse text-left">
              <caption className="sr-only">{t('admin.plugins.caption')}</caption>
              <thead>
                <tr className="text-[12.5px] font-semibold text-fg-muted">
                  <th scope="col" className="px-[18px] py-2.5 font-semibold">{t('admin.plugins.columns.name')}</th>
                  <th scope="col" className="px-3 py-2.5 font-semibold">{t('admin.plugins.columns.version')}</th>
                  <th scope="col" className="px-3 py-2.5 font-semibold">{t('admin.plugins.columns.from')}</th>
                  <th scope="col" className="px-3 py-2.5 font-semibold">{t('admin.plugins.columns.status')}</th>
                  <th scope="col" className="px-[18px] py-2.5">
                    <span className="sr-only">{t('admin.plugins.columns.actions')}</span>
                  </th>
                </tr>
              </thead>
              <tbody>
                {shown.map((p) => (
                  <PluginRow
                    key={p.id}
                    plugin={p}
                    neededByName={p.neededBy ? nameOf(p.neededBy) : undefined}
                    waiting={pending.some((c) => c.id === p.id)}
                    busy={busy}
                    onToggle={(enabled) =>
                      void apply({
                        run: (ticket) => actions.setEnabled(p.id, enabled, ticket),
                        done: t(enabled ? 'admin.plugins.turnedOn' : 'admin.plugins.turnedOff', { name: p.name }),
                      })
                    }
                    onRollBack={() => setRollingBack(p)}
                    onRemove={() => setRemoving(p)}
                    onSamples={() => setSamplesOf(p)}
                  />
                ))}
              </tbody>
            </table>
          </div>
        )}
      </Card>
      {parts > 0 && (
        <Checkbox checked={showParts} onChange={setShowParts} label={t('admin.plugins.showParts', { count: parts })} />
      )}
      {preview && (
        <PreviewDialog
          preview={preview.preview}
          busy={busy}
          onClose={() => setPreview(null)}
          onConfirm={() => {
            const { file, preview: p } = preview;
            void apply({
              run: (ticket) => actions.stage(file, p.action, ticket),
              done: (r) => stagedText(p, r as StageResult),
            } as Change);
          }}
        />
      )}
      {samplesOf && <SamplesDialog plugin={samplesOf} actions={actions} describeError={errorText} onClose={() => setSamplesOf(null)} />}
      {rollingBack && (
        <RollBackDialog
          plugin={rollingBack}
          busy={busy}
          onClose={() => setRollingBack(null)}
          onConfirm={() => {
            const p = rollingBack;
            void apply({
              run: (ticket) => actions.rollback(p.id, ticket),
              done: p.previousVersion
                ? t('admin.plugins.rollBackDialog.staged', { name: p.name, version: p.previousVersion })
                : t('admin.plugins.rolledBack', { name: p.name }),
            });
          }}
        />
      )}
      {removing && (
        <RemoveDialog
          plugin={removing}
          busy={busy}
          onClose={() => setRemoving(null)}
          onConfirm={(removeData) => {
            const p = removing;
            void apply({
              run: (ticket) => actions.remove(p.id, removeData, ticket),
              done: t(removeData ? 'admin.plugins.removeWithDataStaged' : 'admin.plugins.removeStaged', { name: p.name }),
            });
          }}
        />
      )}
      {refused && <RefusedDialog file={refused.file} lines={refused.lines} onClose={() => setRefused(null)} />}
      {signIn && (
        <SignInCheckDialog
          onClose={() => setSignIn(null)}
          check={(user, password) => actions.signInCheck(user, password)}
          onPassed={(ticket) => {
            setSignIn(null);
            void apply(signIn, ticket);
          }}
        />
      )}
    </div>
  );
}

/** What the last start couldn't match in plugins.yaml (CWBA-566); nothing when all was in place. */
function WantedProblems({ report }: { report: WantedReport }) {
  const problems = (report.steps ?? []).filter((s) => s.kind === 'problem');
  if (!report.error && problems.length === 0) return null;
  return (
    <section role="alert" aria-label={t('admin.plugins.wanted.title')} className="rounded-control bg-warning-bg px-3.5 py-2.5 text-warning-fg">
      <p className="m-0 font-semibold">{t('admin.plugins.wanted.title')}</p>
      <p className="m-0 mt-0.5 break-all font-mono text-[12.5px]">{report.file}</p>
      <ul className="m-0 mt-1.5 list-disc pl-5 text-[13.5px]">
        {report.error && <li>{report.error}</li>}
        {problems.map((p) => (
          <li key={p.id}>
            <span className="font-semibold">{p.id}</span>: {p.message}
          </li>
        ))}
      </ul>
      <p className="m-0 mt-1.5 text-[13px]">{t('admin.plugins.wanted.next')}</p>
    </section>
  );
}

/** Staged changes the last start couldn't apply (CWBA-839): undone, so without this the plugin just isn't there. */
function FailedChanges({
  failed,
  nameOf,
  busy,
  onDismiss,
}: {
  failed: FailedPluginChange[];
  nameOf: (id: string) => string;
  busy: boolean;
  onDismiss: (f: FailedPluginChange) => void;
}) {
  return (
    <section role="alert" aria-label={t('admin.plugins.failed.title')} className="rounded-control bg-warning-bg px-3.5 py-2.5 text-warning-fg">
      <p className="m-0 font-semibold">{t('admin.plugins.failed.title')}</p>
      <ul className="m-0 mt-1.5 flex list-none flex-col gap-1.5 p-0">
        {failed.map((f) => (
          <li key={`${f.id}-${f.part ?? ''}`} className="flex items-start gap-2 text-[13.5px]">
            <span className="min-w-0 flex-1">
              <span className="font-semibold">
                {t(`admin.plugins.change.${changeKind(f.action)}`, { name: nameOf(f.id), version: f.version ?? '' })}
              </span>
              {f.message && <span className="block break-words font-mono text-[12.5px]">{f.message}</span>}
            </span>
            <Button
              size="sm"
              variant="ghost"
              aria-disabled={busy}
              aria-label={t('admin.plugins.failed.dismissNamed', { name: nameOf(f.id) })}
              onClick={() => !busy && onDismiss(f)}
            >
              {t('admin.plugins.failed.dismiss')}
            </Button>
          </li>
        ))}
      </ul>
      <p className="m-0 mt-1.5 text-[13px]">{t('admin.plugins.failed.next')}</p>
    </section>
  );
}

const REFUSAL_WHAT = ['check', 'install', 'upgrade', 'portal-install'] as const;
const refusalWhat = (w?: string | null) =>
  (REFUSAL_WHAT as readonly string[]).includes(w ?? '') ? (w as (typeof REFUSAL_WHAT)[number]) : 'install';

/** Packages the Plugin Manager refused (CWBA-1223), newest first, until an administrator clears the list. */
function RecentRefusals({ refusals, busy, onClear }: { refusals: RefusedPackage[]; busy: boolean; onClear: () => void }) {
  return (
    <Card className="px-3.5 py-2.5">
      <section aria-labelledby="plugin-refusals-title">
        <div className="flex items-center gap-2">
          <h2 id="plugin-refusals-title" className="m-0 flex-1 text-[14px] font-semibold">
            {t('admin.plugins.refusals.title')}
          </h2>
          <Button size="sm" variant="ghost" aria-disabled={busy} onClick={() => !busy && onClear()}>
            {t('admin.plugins.refusals.clear')}
          </Button>
        </div>
        <ul className="m-0 mt-1.5 flex list-none flex-col gap-2 p-0">
          {refusals.map((r, i) => (
            <li key={`${r.at ?? ''}-${i}`} className="text-[13.5px]">
              <span className="font-semibold">{[r.id ?? r.file ?? '', r.version ?? ''].filter(Boolean).join(' ')}</span>
              <span className="text-fg-muted">
                {' · '}
                {t(`admin.plugins.refusals.what.${refusalWhat(r.what)}`)}
                {r.user ? ` · ${r.user}` : ''}
                {r.at ? ` · ${formatDateTime(new Date(r.at)) ?? r.at}` : ''}
              </span>
              {r.message && <span className="block break-words font-mono text-[12.5px]">{r.message}</span>}
            </li>
          ))}
        </ul>
        <p className="m-0 mt-1.5 text-[13px] text-fg-muted">{t('admin.plugins.refusals.note')}</p>
      </section>
    </Card>
  );
}

function Waiting({
  pending,
  nameOf,
  busy,
  onCancel,
}: {
  pending: PendingPluginChange[];
  nameOf: (id: string) => string;
  busy: boolean;
  onCancel: (c: PendingPluginChange) => void;
}) {
  return (
    <section role="status" aria-label={t('admin.plugins.waitingTitle')} className="rounded-control bg-accent-soft px-3.5 py-2.5 text-accent">
      <p className="m-0 font-semibold">{t('admin.plugins.restartNeeded')}</p>
      {pending.length > 0 && (
        <ul className="m-0 mt-1.5 flex list-none flex-col gap-1 p-0">
          {pending.map((c) => (
            <li key={`${c.id}-${c.action}`} className="flex items-center gap-2 text-[13.5px]">
              <span>
                {t(`admin.plugins.change.${changeKind(c.action)}`, { name: nameOf(c.id), version: c.version ?? '' })}
                {c.stagedBy && <span className="text-fg-muted"> · {t('admin.plugins.changeBy', { user: c.stagedBy })}</span>}
              </span>
              <Button
                size="sm"
                variant="ghost"
                aria-disabled={busy}
                aria-label={t('admin.plugins.cancelChange', { name: nameOf(c.id) })}
                onClick={() => !busy && onCancel(c)}
              >
                {t('common.cancel')}
              </Button>
            </li>
          ))}
        </ul>
      )}
    </section>
  );
}

/** Where it came from; an older server sends only builtIn. */
function originOf(p: InstalledPlugin): 'package' | 'helix' | 'added' {
  return p.origin ?? (p.builtIn ? 'helix' : 'package');
}

/** The package a plugin was installed from: the file name of a file: or https: source, else the source itself. */
export function sourceName(source: string): string {
  const name = source.replace(/[?#].*$/, '').split(/[/\\]/).filter(Boolean).pop()?.replace(/^[a-z][a-z0-9+.-]*:/i, '');
  if (!name) return source;
  try {
    return decodeURIComponent(name);
  } catch {
    return name;
  }
}

function PluginRow({
  plugin: p,
  neededByName,
  waiting,
  busy,
  onToggle,
  onRollBack,
  onRemove,
  onSamples,
}: {
  plugin: InstalledPlugin;
  neededByName?: string;
  waiting: boolean;
  busy: boolean;
  onToggle: (enabled: boolean) => void;
  onRollBack: () => void;
  onRemove: () => void;
  onSamples: () => void;
}) {
  const off = p.status === 'disabled';
  return (
    <tr className="border-t border-divider align-top">
      <th scope="row" className="px-[18px] py-2.5 font-normal">
        <span className="font-semibold">{p.name}</span>
        {p.name !== p.id && <span className="ml-2 text-[12.5px] text-fg-muted">{p.id}</span>}
        {p.vendor && <span className="block text-[12.5px] text-fg-muted">{p.vendor}</span>}
        {p.part && (
          <span className="block text-[12.5px] text-fg-muted">
            {neededByName ? t('admin.plugins.partNeededBy', { name: neededByName }) : t('admin.plugins.part')}
          </span>
        )}
      </th>
      <td className="px-3 py-2.5 tabular-nums">{p.version ?? t('admin.plugins.noVersion')}</td>
      <td className="px-3 py-2.5">
        {t(`admin.plugins.origin.${originOf(p)}`)}
        {p.source && <span className="block text-[12.5px] text-fg-muted break-all">{sourceName(p.source)}</span>}
        {p.kind === 'pdi' && <span className="block text-[12.5px] text-fg-muted">{t('admin.plugins.pdiOnly')}</span>}
        {p.installedBy && p.installedAt && (
          <span className="block text-[12.5px] text-fg-muted">
            {t('admin.plugins.installedBy', { user: p.installedBy, date: p.installedAt.slice(0, 10).replace(/-/g, '\u2011') /* a date doesn't break at its hyphens (CWBA-785) */ })}
          </span>
        )}
        {p.sha256 && (
          <span className="block font-mono text-[12px] text-fg-muted" title={p.sha256}>
            {t('admin.plugins.checksum', { sum: p.sha256.slice(0, 12) })}
          </span>
        )}
      </td>
      <td className="px-3 py-2.5">
        <span className={cn('inline-flex h-6 items-center rounded-full px-2.5 text-[12px] font-bold', STATUS_TONE[p.status])}>
          {t(`admin.plugins.status.${p.status}`)}
        </span>
        <FailureReason plugin={p} />
      </td>
      <td className="px-[18px] py-2.5">
        {!p.builtIn && !waiting && (
          // CWBA-785 AD1: one menu with text instead of a row of mixed buttons
          <div className="flex justify-end">
            <Menu
              items={[
                // CWBA-1127: a samples package's state and Restore samples; the server knows only enabled ones
                ...(p.samples && !off ? [{ label: t('admin.plugins.samplesItem'), icon: <ArchiveRestore size={15} aria-hidden="true" />, onSelect: onSamples }] : []),
                // turning off works on a plugin folder in system/; a pdi-only plugin has none (CWBA-589)
                ...(p.kind !== 'pdi' ? [{ label: t(off ? 'admin.plugins.turnOn' : 'admin.plugins.turnOff'), icon: <Power size={15} aria-hidden="true" />, disabled: busy, onSelect: () => onToggle(off) }] : []),
                ...(p.canRollBack ? [{ label: t('admin.plugins.rollBack'), icon: <Undo2 size={15} aria-hidden="true" />, disabled: busy, onSelect: onRollBack }] : []),
                { label: t('admin.plugins.remove'), icon: <Trash2 size={15} aria-hidden="true" />, tone: 'danger', disabled: busy, onSelect: onRemove, separatorBefore: p.kind !== 'pdi' || !!p.canRollBack },
              ] satisfies MenuItem[]}
              trigger={(props) => (
                <IconButton size="sm" variant="ghost" aria-label={t('admin.plugins.moreFor', { name: p.name })} title={t('admin.plugins.moreFor', { name: p.name })} {...props}>
                  <Ellipsis size={16} aria-hidden="true" />
                </IconButton>
              )}
            />
          </div>
        )}
      </td>
    </tr>
  );
}

const REASON_TEXT = { 'class-missing': 'other', 'plugin-xml': 'pluginXml', 'not-registered': 'notRegistered', other: 'other', unknown: 'unknown' } as const;

/** Why a plugin failed, said plainly; the platform's own message is kept under Details for support (CWBA-843). */
function FailureReason({ plugin: p }: { plugin: InstalledPlugin }) {
  if (!p.reasonCode) {
    // an older server: only its message
    return p.reason ? <span className="mt-1 block max-w-[48ch] text-[12.5px] text-danger-fg">{p.reason}</span> : null;
  }
  const plain =
    p.reasonCode === 'class-missing' && p.reasonSubject
      ? t('admin.plugins.failedReason.classMissing', { name: p.reasonSubject })
      : t(`admin.plugins.failedReason.${REASON_TEXT[p.reasonCode]}`);
  const details = p.reason && p.reasonCode !== 'unknown' ? p.reason : null;
  return (
    <div className="mt-1 max-w-[48ch] text-[12.5px]">
      <span className="block text-danger-fg">{plain}</span>
      {details && (
        <details className="mt-0.5">
          <summary className="cursor-pointer text-fg-soft">{t('admin.plugins.failedReason.details')}</summary>
          <span className="mt-0.5 block font-mono text-[12px] break-words text-fg-muted">{details}</span>
        </details>
      )}
    </div>
  );
}

function PreviewDialog({ preview: p, busy, onClose, onConfirm }: { preview: PluginPreview; busy: boolean; onClose: () => void; onConfirm: () => void }) {
  const upgrade = p.action === 'upgrade';
  return (
    <Dialog
      open
      onClose={onClose}
      title={t(upgrade ? 'admin.plugins.preview.upgradeTitle' : 'admin.plugins.preview.installTitle', { name: p.name })}
      description={t('admin.plugins.preview.intro')}
      actions={
        <>
          <Button size="sm" onClick={onClose}>
            {t('common.cancel')}
          </Button>
          <Button size="sm" variant="primary" aria-disabled={busy} onClick={() => !busy && onConfirm()}>
            {t(upgrade ? 'admin.plugins.preview.upgrade' : p.appliesNow ? 'admin.plugins.preview.installNow' : 'admin.plugins.preview.install')}
          </Button>
        </>
      }
    >
      <dl className="m-0 grid grid-cols-[max-content_1fr] gap-x-4 gap-y-1.5 text-[13.5px]">
        <dt className="text-fg-muted">{t('admin.plugins.preview.version')}</dt>
        <dd className="m-0 tabular-nums">{upgrade ? t('admin.plugins.preview.fromTo', { from: p.from ?? '—', to: p.version }) : p.version}</dd>
        <dt className="text-fg-muted">{t('admin.plugins.preview.requires')}</dt>
        <dd className="m-0">{p.requires.length ? p.requires.join(', ') : t('admin.plugins.preview.nothing')}</dd>
        <dt className="text-fg-muted">{t('admin.plugins.preview.signature')}</dt>
        <dd className="m-0">{p.signedBy ? t('admin.plugins.preview.signedBy', { key: p.signedBy }) : t('admin.plugins.preview.unsigned')}</dd>
        {p.data.length > 0 && (
          <>
            <dt className="text-fg-muted">{t('admin.plugins.preview.data')}</dt>
            <dd className="m-0 font-mono text-[12.5px]">{p.data.join(', ')}</dd>
          </>
        )}
      </dl>
      {p.warnings.map((w) => (
        <p key={w} className="m-0 mt-2 text-[13px] text-warning-fg">
          {w}
        </p>
      ))}
      {p.signIn && <p className="m-0 mt-2 text-[13px]">{t('admin.plugins.preview.signIn')}</p>}
      <p className="m-0 mt-3 text-[13px] text-fg-muted">{t(!upgrade && p.appliesNow ? 'admin.plugins.preview.appliesNow' : 'admin.plugins.preview.whenApplied')}</p>
    </Dialog>
  );
}

/** Why a package or a change was refused (CWBA-1190): it stays until it is closed, with what to do. */
export function RefusedDialog({ file, lines, onClose }: { file?: string; lines: RefusalLine[]; onClose: () => void }) {
  const title = file ? t('admin.plugins.refusedTitle', { file }) : t('admin.plugins.refusedChangeTitle');
  // CWBA-1223: the reason can be copied, for a ticket or for whoever made the package
  const copy = async () => {
    const text = [title, ...lines.flatMap((l) => (l.hint ? [l.message, l.hint] : [l.message]))].join('\n');
    try {
      await navigator.clipboard.writeText(text);
      toast(t('admin.plugins.refusals.copied'));
    } catch {
      toast(t('admin.plugins.refusals.copyFailed'), { tone: 'danger' });
    }
  };
  return (
    <Dialog
      open
      onClose={onClose}
      title={title}
      actions={
        <>
          <Button size="sm" onClick={() => void copy()}>
            <Copy size={15} aria-hidden="true" />
            {t('admin.plugins.refusals.copy')}
          </Button>
          <Button size="sm" variant="primary" onClick={onClose}>
            {t('common.close')}
          </Button>
        </>
      }
    >
      <ul role="alert" className="m-0 flex list-none flex-col gap-3 p-0 text-[13.5px]">
        {lines.map((l, i) => (
          <li key={i}>
            <p className="m-0">{l.message}</p>
            {l.hint && <p className="m-0 mt-1 text-fg-muted">{l.hint}</p>}
          </li>
        ))}
      </ul>
    </Dialog>
  );
}

function RemoveDialog({ plugin: p, busy, onClose, onConfirm }: { plugin: InstalledPlugin; busy: boolean; onClose: () => void; onConfirm: (removeData: boolean) => void }) {
  const [removeData, setRemoveData] = useState(false);
  const [typed, setTyped] = useState('');
  const inputId = useId();
  const data = p.data ?? [];
  const blocked = removeData && typed !== p.id;
  return (
    <Dialog
      open
      onClose={onClose}
      title={t('admin.plugins.removeDialog.title', { name: p.name })}
      description={t('admin.plugins.removeDialog.intro')}
      actions={
        <>
          <Button size="sm" onClick={onClose}>
            {t('common.cancel')}
          </Button>
          <Button size="sm" variant="danger" aria-disabled={busy || blocked} onClick={() => !busy && !blocked && onConfirm(removeData)}>
            {t(removeData ? 'admin.plugins.removeDialog.removeWithData' : 'admin.plugins.removeDialog.remove')}
          </Button>
        </>
      }
    >
      <div className="flex flex-col gap-3 text-[13.5px]">
        {data.length > 0 ? (
          <div>
            <p className="m-0">{t('admin.plugins.removeDialog.dataKept')}</p>
            <ul aria-label={t('admin.plugins.removeDialog.dataFolders')} className="m-0 mt-1 list-disc pl-5 font-mono text-[12.5px]">
              {data.map((d) => (
                <li key={d}>{d}</li>
              ))}
            </ul>
          </div>
        ) : (
          <p className="m-0 text-fg-muted">{t('admin.plugins.removeDialog.noData')}</p>
        )}
        {data.length > 0 && <Checkbox checked={removeData} onChange={setRemoveData} label={t('admin.plugins.removeDialog.alsoData')} />}
        {removeData && (
          <div className="flex flex-col gap-1.5">
            <label htmlFor={inputId} className="font-semibold">
              {t('admin.plugins.removeDialog.typeId', { id: p.id })}
            </label>
            <input
              id={inputId}
              value={typed}
              autoComplete="off"
              spellCheck={false}
              onChange={(e) => setTyped(e.target.value)}
              className="h-10 rounded-control border border-border-strong bg-surface px-3 font-mono text-fg"
            />
          </div>
        )}
        <p className="m-0 text-fg-muted">{t('admin.plugins.removeDialog.rollBack')}</p>
      </div>
    </Dialog>
  );
}

/** Roll back asks first and says which version comes back (CWBA-841); the kept copy may be one that failed. */
function RollBackDialog({ plugin: p, busy, onClose, onConfirm }: { plugin: InstalledPlugin; busy: boolean; onClose: () => void; onConfirm: () => void }) {
  const to = p.previousVersion;
  return (
    <Dialog
      open
      onClose={onClose}
      title={t('admin.plugins.rollBackDialog.title', { name: p.name })}
      description={
        to && p.version
          ? t('admin.plugins.rollBackDialog.fromTo', { name: p.name, from: p.version, to })
          : t('admin.plugins.rollBackDialog.toPrevious', { name: p.name })
      }
      actions={
        <>
          <Button size="sm" onClick={onClose}>
            {t('common.cancel')}
          </Button>
          <Button size="sm" variant={p.previousFailed ? 'danger' : 'primary'} aria-disabled={busy} onClick={() => !busy && onConfirm()}>
            {t('admin.plugins.rollBackDialog.confirm')}
          </Button>
        </>
      }
    >
      <div className="flex flex-col gap-3 text-[13.5px]">
        {p.previousFailed && to && (
          <p role="alert" className="m-0 rounded-control bg-warning-bg px-3 py-2 text-warning-fg">
            {t('admin.plugins.rollBackDialog.failedBefore', { version: to })}
          </p>
        )}
        <p className="m-0 text-fg-muted">{t('admin.plugins.rollBackDialog.when')}</p>
      </div>
    </Dialog>
  );
}

export function SignInCheckDialog({
  onClose,
  check,
  onPassed,
}: {
  onClose: () => void;
  check: (user: string, password: string) => Promise<string>;
  onPassed: (ticket: string) => void;
}) {
  const [user, setUser] = useState('');
  const [password, setPassword] = useState('');
  const [failure, setFailure] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const formId = useId();
  const userId = useId();
  const passwordId = useId();

  async function submit(e: FormEvent) {
    e.preventDefault();
    if (busy || !user || !password) return;
    setBusy(true);
    setFailure(null);
    try {
      const ticket = await check(user, password);
      setBusy(false);
      onPassed(ticket);
    } catch (error) {
      setBusy(false);
      setPassword('');
      setFailure(error instanceof ApiError && error.status === 429 ? t('admin.plugins.signIn.tooMany') : errorText(error));
    }
  }

  return (
    <Dialog
      open
      onClose={onClose}
      title={t('admin.plugins.signIn.title')}
      description={t('admin.plugins.signIn.intro')}
      actions={
        <>
          <Button size="sm" onClick={onClose}>
            {t('common.cancel')}
          </Button>
          <Button size="sm" variant="primary" type="submit" form={formId} aria-disabled={busy || !user || !password}>
            {t('admin.plugins.signIn.check')}
          </Button>
        </>
      }
    >
      <form id={formId} onSubmit={submit} className="flex flex-col gap-3">
        <div className="flex flex-col gap-1.5">
          <label htmlFor={userId} className="text-[13px] font-semibold text-fg-soft">
            {t('admin.plugins.signIn.user')}
          </label>
          <input id={userId} value={user} autoComplete="username" onChange={(e) => setUser(e.target.value)} className="h-10 rounded-control border border-border-strong bg-surface px-3 text-fg" />
        </div>
        <div className="flex flex-col gap-1.5">
          <label htmlFor={passwordId} className="text-[13px] font-semibold text-fg-soft">
            {t('admin.plugins.signIn.password')}
          </label>
          <input
            id={passwordId}
            type="password"
            value={password}
            autoComplete="current-password"
            onChange={(e) => setPassword(e.target.value)}
            className="h-10 rounded-control border border-border-strong bg-surface px-3 text-fg"
          />
        </div>
        {failure && (
          <p role="alert" className="m-0 text-[13px] text-danger-fg">
            {failure}
          </p>
        )}
      </form>
    </Dialog>
  );
}

/** Tokens for scripts (CWBA-786: its own page under People & access, was on Plugins). */
export function TokensPage() {
  return (
    <div className="flex max-w-[860px] flex-col gap-5">
      <ScriptTokens errorText={errorText} />
    </div>
  );
}

/** Connector drivers (CWBA-786: its own page under Data & pipelines, was on Plugins); only on a server with the store. */
export function DriversPage({ onOpenPlugins }: { onOpenPlugins?: () => void } = {}) {
  const source = useAdminSource();
  return (
    <div className="flex max-w-[860px] flex-col gap-5">
      <Suspense fallback={<p className="m-0 text-fg-muted">{t('common.loading')}</p>}>
        {source.connectorDrivers && <ConnectorDriversCard api={source.connectorDrivers} onOpenPlugins={onOpenPlugins} />}
      </Suspense>
    </div>
  );
}
