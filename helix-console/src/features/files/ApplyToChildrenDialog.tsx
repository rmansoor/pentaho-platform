/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useEffect, useRef, useState } from 'react';
import { useQueryClient } from '@tanstack/react-query';
import { useBlocker } from '@tanstack/react-router';
import { AlertTriangle } from 'lucide-react';
import { Button, Dialog } from '@helix/ui';
import { repoKeys, useRepoSource } from '../../api/repo-context';
import type { FileAcl, RepoItem } from '../../api/repo';
import { applyChanges, previewApply, undoChanges, type Change, type Outcome, type Preview, type Who } from './apply-to-children';
import { displayFolder } from './columns';
import { t } from '../../i18n';

type Phase =
  | { kind: 'scanning' }
  | { kind: 'preview'; preview: Preview; folderAcl: FileAcl }
  | { kind: 'applying' }
  | { kind: 'applied'; outcome: Outcome }
  | { kind: 'undoing' }
  | { kind: 'undone'; outcome: Outcome }
  | { kind: 'error'; message: string };

const who = (list: Who[]) =>
  list.map((w) => `${w.recipient} (${w.permissions.map((p) => t(`files.props.permission.${p}`)).join(', ')})`).join('; ');

/** PRP-05: preview, apply and undo "use this folder's permissions" for everything inside it. */
export function ApplyToChildrenDialog({ target, onClose }: { target: { folder: RepoItem; acl: FileAcl } | null; onClose: () => void }) {
  const source = useRepoSource();
  const queryClient = useQueryClient();
  const [phase, setPhase] = useState<Phase>({ kind: 'scanning' });
  const [progress, setProgress] = useState<[number, number]>([0, 0]);
  const started = useRef<string | null>(null);
  const busy = phase.kind === 'scanning' || phase.kind === 'applying' || phase.kind === 'undoing';
  // Leaving the page mid-run would stop it half way: ask first (with PRP-07's prompt wording).
  const blocker = useBlocker({ shouldBlockFn: () => busy, enableBeforeUnload: () => busy, withResolver: true });

  useEffect(() => {
    if (!target || started.current === target.folder.path) return;
    started.current = target.folder.path;
    setPhase({ kind: 'scanning' });
    const abort = new AbortController();
    previewApply(source, target.folder.path, target.acl, (d, n) => setProgress([d, n]), abort.signal).then(
      (preview) => setPhase({ kind: 'preview', preview, folderAcl: target.acl }),
      (e: unknown) => setPhase({ kind: 'error', message: e instanceof Error ? e.message : String(e) }),
    );
    return () => abort.abort();
  }, [target, source]);

  if (!target) return null;
  const refresh = () => queryClient.invalidateQueries({ queryKey: ['repo'] });
  const preview = () => {
    started.current = null;
    setPhase({ kind: 'scanning' });
    void queryClient.fetchQuery({ queryKey: repoKeys.acl(target.folder.path), queryFn: () => source.getAcl(target.folder.path), staleTime: 0 }).then((acl) =>
      previewApply(source, target.folder.path, acl, (d, n) => setProgress([d, n])).then(
        (p) => setPhase({ kind: 'preview', preview: p, folderAcl: acl }),
        (e: unknown) => setPhase({ kind: 'error', message: e instanceof Error ? e.message : String(e) }),
      ),
    );
  };
  const run = (changes: Change[], folderAcl: FileAcl) => {
    setPhase({ kind: 'applying' });
    void applyChanges(source, { path: target.folder.path, acl: folderAcl }, changes, (d, n) => setProgress([d, n])).then((outcome) => {
      setPhase({ kind: 'applied', outcome });
      void refresh();
    });
  };
  const undo = (done: Change[]) => {
    setPhase({ kind: 'undoing' });
    void undoChanges(source, done, (d, n) => setProgress([d, n])).then((outcome) => {
      setPhase({ kind: 'undone', outcome });
      void refresh();
      void queryClient.invalidateQueries({ queryKey: repoKeys.acl(target.folder.path) });
    });
  };
  const close = () => {
    if (busy) return;
    started.current = null;
    onClose();
  };

  let body: React.ReactNode = null;
  let actions: React.ReactNode = (
    <Button size="sm" onClick={close} aria-disabled={busy}>
      {t('common.close')}
    </Button>
  );
  if (busy) {
    const [d, n] = progress;
    body = (
      <div role="status" className="flex flex-col gap-2">
        <p className="m-0">{t(phase.kind === 'scanning' ? 'applyChildren.scanning' : phase.kind === 'applying' ? 'applyChildren.applying' : 'applyChildren.undoing', { done: d, total: n })}</p>
        <progress max={Math.max(n, 1)} value={d} className="h-2 w-full accent-[var(--hx-accent)]" aria-label={t('applyChildren.progress')} />
      </div>
    );
  } else if (phase.kind === 'error') {
    body = <p role="alert" className="m-0 text-danger-fg">{phase.message}</p>;
  } else if (phase.kind === 'preview') {
    const p = phase.preview;
    if (p.kind === 'refused') body = <p className="m-0">{t(p.reason)}</p>;
    else if (p.kind === 'tooMany') body = <p className="m-0">{t('applyChildren.tooMany', { count: p.count })}</p>;
    else if (p.changes.length === 0) body = <p className="m-0">{t('applyChildren.nothing', { count: p.scanned })}</p>;
    else {
      const opens = p.opening;
      const folderAcl = phase.folderAcl;
      body = (
        <div className="flex flex-col gap-3">
          <p className="m-0">{t('applyChildren.summary', { count: p.changes.length, scanned: p.scanned })}</p>
          {p.affected > p.changes.length && <p className="m-0 text-[13px]">{t('applyChildren.withFollowers', { count: p.affected })}</p>}
          {opens > 0 && (
            <p className="m-0 flex items-start gap-2 rounded-[10px] bg-danger-bg px-3 py-2.5 text-danger-fg">
              <AlertTriangle size={16} aria-hidden="true" className="mt-0.5 shrink-0" />
              {t('applyChildren.opens', { count: opens })}
            </p>
          )}
          {p.unreadable.length > 0 && <p className="m-0 text-[13px] text-fg-muted">{t('applyChildren.unreadable', { count: p.unreadable.length })}</p>}
          <ul aria-label={t('applyChildren.list')} className="m-0 flex max-h-72 list-none flex-col gap-1.5 overflow-auto p-0">
            {p.changes.map((c) => (
              <li key={c.item.path} className="rounded-[8px] bg-bg px-3 py-2 text-[13px]">
                <span className="block font-semibold break-words">
                  {c.item.title} <span className="font-normal text-fg-muted">· {displayFolder(c.item.path.slice(0, c.item.path.lastIndexOf('/')))}</span>
                </span>
                {c.gains.length > 0 && <span className={c.opens ? 'block text-danger-fg' : 'block'}>{t('applyChildren.gains', { who: who(c.gains) })}</span>}
                {c.loses.length > 0 && <span className="block text-fg-muted">{t('applyChildren.loses', { who: who(c.loses) })}</span>}
                {!c.gains.length && !c.loses.length && <span className="block text-fg-muted">{t('applyChildren.same')}</span>}
                {c.followers > 0 && <span className={c.opens ? 'block text-danger-fg' : 'block text-fg-muted'}>{t('applyChildren.followers', { count: c.followers })}</span>}
              </li>
            ))}
          </ul>
        </div>
      );
      actions = (
        <>
          <Button size="sm" onClick={close}>
            {t('common.cancel')}
          </Button>
          <Button size="sm" variant="danger" onClick={() => run(p.changes, folderAcl)}>
            {opens > 0 ? t('applyChildren.confirmOpens', { count: p.changes.length, opens }) : t('applyChildren.confirm', { count: p.changes.length })}
          </Button>
        </>
      );
    }
  } else if (phase.kind === 'applied' && phase.outcome.folderChanged) {
    body = <p className="m-0">{t('applyChildren.folderChanged')}</p>;
    actions = (
      <>
        <Button size="sm" onClick={close}>
          {t('common.close')}
        </Button>
        <Button size="sm" variant="primary" onClick={preview}>
          {t('applyChildren.previewAgain')}
        </Button>
      </>
    );
  } else if (phase.kind === 'applied' || phase.kind === 'undone') {
    const o = phase.outcome;
    body = (
      <div className="flex flex-col gap-2" role="status">
        <p className="m-0">{t(phase.kind === 'applied' ? 'applyChildren.done' : 'applyChildren.undone', { count: o.done.length })}</p>
        {o.changed.length > 0 && (
          <div>
            <p className="m-0 text-[13px]">{t('applyChildren.changedSince', { count: o.changed.length })}</p>
            <ul className="m-0 list-disc pl-5 text-[13px] text-fg-muted">
              {o.changed.map((c) => (
                <li key={c.item.path}>{c.item.path}</li>
              ))}
            </ul>
          </div>
        )}
        {o.failed.length > 0 && (
          <div>
            <p className="m-0 text-[13px] text-danger-fg">{t('applyChildren.failed', { count: o.failed.length })}</p>
            <ul className="m-0 list-disc pl-5 text-[13px] text-danger-fg">
              {o.failed.map((f) => (
                <li key={f.change.item.path}>
                  {f.change.item.path}: {f.reason}
                </li>
              ))}
            </ul>
          </div>
        )}
      </div>
    );
    if (phase.kind === 'applied' && o.done.length > 0) {
      actions = (
        <>
          <Button size="sm" onClick={() => undo(o.done)}>
            {t('applyChildren.undo')}
          </Button>
          <Button size="sm" variant="primary" onClick={close}>
            {t('common.close')}
          </Button>
        </>
      );
    }
  }

  return (
    <>
      <Dialog open onClose={close} dismissible={!busy} title={t('applyChildren.title', { name: target.folder.title })} actions={actions}>
        {body}
      </Dialog>
      {blocker.status === 'blocked' && (
        <Dialog
          open
          onClose={() => blocker.reset?.()}
          title={t('applyChildren.leaveTitle')}
          description={t('applyChildren.leaveDescription')}
          actions={
            <>
              <Button size="sm" onClick={() => blocker.reset?.()}>
                {t('applyChildren.stay')}
              </Button>
              <Button size="sm" variant="danger" onClick={() => blocker.proceed?.()}>
                {t('applyChildren.leave')}
              </Button>
            </>
          }
        />
      )}
    </>
  );
}
