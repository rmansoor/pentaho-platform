/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useState } from 'react';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { Pause, Play, Square, Trash2 } from 'lucide-react';
import { Button, ConfirmDialog, toast } from '@helix/ui';
import { adminKeys, useAdminSource } from '../../api/admin';
import { pdiRunEnded, PdiRunRefused, type PdiRun, type PdiRunAction } from '../../api/pdi-status';
import { t } from '../../i18n';

/*
 * CWBA-169: stop, pause, resume and remove a run on this server. Only for rows from this server's PDI status: runs on
 * Tray workers are stopped on the Tray page. Stop and Remove ask first; a disabled action says why.
 */

/** A stopped run ends when its steps notice; Kettle's own wait between checks is about a second. */
const SETTLE_MS = 2_000;

const ICON = { stop: Square, pause: Pause, resume: Play, remove: Trash2 } as const;

export function PdiRunActions({ run }: { run: PdiRun }) {
  const source = useAdminSource();
  const queryClient = useQueryClient();
  const [asking, setAsking] = useState<'stop' | 'remove' | null>(null);
  const ended = pdiRunEnded(run);
  const name = run.name;

  const change = useMutation({
    mutationFn: (action: PdiRunAction) => source.controlPdiRun(run, action),
    onSuccess: (_, action) => toast(t(`admin.pdi.actions.done.${action}`, { name })),
    onError: (e) => {
      // The list was out of date: say what happened in words, then show the run as it is now.
      const reason = e instanceof PdiRunRefused ? e.reason : null;
      toast(reason && reason !== 'other' ? t(`admin.pdi.actions.refused.${reason}`, { name }) : t('admin.pdi.actions.failed', { name, message: e.message }), { tone: 'danger' });
    },
    onSettled: () => {
      setAsking(null);
      // now, and again once a stopping run has had time to end (Kettle says Halting meanwhile)
      const reload = () => void queryClient.invalidateQueries({ queryKey: adminKeys.pdiStatus });
      reload();
      setTimeout(reload, SETTLE_MS);
    },
  });

  const button = (action: PdiRunAction, why: string | null, onClick: () => void) => {
    const Icon = ICON[action];
    const label = t(`admin.pdi.actions.${action}`);
    return (
      <Button
        size="sm"
        variant="ghost"
        icon={<Icon size={14} aria-hidden="true" />}
        // focusable while disabled, so the reason can be read
        aria-disabled={why ? true : undefined}
        aria-label={t('admin.pdi.actions.named', { action: label, name })}
        title={why ?? undefined}
        className={why ? 'cursor-not-allowed opacity-50' : undefined}
        onClick={() => !why && !change.isPending && onClick()}
      >
        {label}
      </Button>
    );
  };

  const endedWhy = ended ? t('admin.pdi.actions.why.ended') : null;
  return (
    <div className="flex flex-wrap items-center justify-end gap-1">
      {run.kind === 'transformation' &&
        (run.paused
          ? button('resume', endedWhy, () => change.mutate('resume'))
          : button('pause', endedWhy, () => change.mutate('pause')))}
      {button('stop', endedWhy, () => setAsking('stop'))}
      {button('remove', ended ? null : t('admin.pdi.actions.why.active'), () => setAsking('remove'))}
      <ConfirmDialog
        open={asking !== null}
        title={asking === 'remove' ? t('admin.pdi.actions.ask.removeTitle', { name }) : t('admin.pdi.actions.ask.stopTitle', { name })}
        description={asking === 'remove' ? t('admin.pdi.actions.ask.removeBody') : t('admin.pdi.actions.ask.stopBody', { kind: run.kind })}
        confirmLabel={asking === 'remove' ? t('admin.pdi.actions.ask.remove') : t('admin.pdi.actions.ask.stop')}
        cancelLabel={t('common.cancel')}
        tone="danger"
        busy={change.isPending}
        onConfirm={() => asking && change.mutate(asking)}
        onClose={() => setAsking(null)}
      />
    </div>
  );
}
