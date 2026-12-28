/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useEffect, useId, useState } from 'react';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { Button, Dialog, Select, toast } from '@helix/ui';
import { useSsoUsers, useUsers } from '../../api/admin';
import { schedulerKeys, useSchedulerSource } from '../../api/scheduler-context';
import type { ScheduledJob } from '../../api/scheduler';
import { Field } from './RecurrenceFields';
import { t } from '../../i18n';

/**
 * Who a schedule can be handed to (CWBA-373): the repository's users and, with the SSO plugin, the
 * users who sign in through it. For administrators only: mount it only for them.
 */
export function useOwnerCandidates(current: string[] = []): string[] {
  const users = useUsers();
  const sso = useSsoUsers();
  return [...new Set([...(users.data ?? []), ...(sso.data ?? []).map((u) => u.name), ...current.filter(Boolean)])].sort((a, b) =>
    a.localeCompare(b, undefined, { sensitivity: 'base' }),
  );
}

/** The schedule's owner, chosen from the users (create and edit schedule, administrators only). */
export function OwnerField({ value, onChange }: { value: string; onChange: (owner: string) => void }) {
  const candidates = useOwnerCandidates([value]);
  return (
    <Field label={t('schedules.ownership.label')} hint={t('schedules.ownership.hint')}>
      {(id) => (
        <Select id={id} value={value} onChange={(e) => onChange(e.target.value)} size="md" className="w-full">
          {candidates.map((u) => (
            <option key={u} value={u}>
              {u}
            </option>
          ))}
        </Select>
      )}
    </Field>
  );
}

/**
 * Change owner… for one or several schedules (CWBA-373). Each one the server can't hand over (the new
 * owner can't write to its output folder, say) stays as it was, and the message says why.
 */
export function ChangeOwnerDialog({ jobs, onClose }: { jobs: ScheduledJob[] | null; onClose: () => void }) {
  if (!jobs) return null;
  return <Body jobs={jobs} onClose={onClose} />;
}

function Body({ jobs, onClose }: { jobs: ScheduledJob[]; onClose: () => void }) {
  const scheduler = useSchedulerSource();
  const queryClient = useQueryClient();
  const formId = useId();
  const owners = [...new Set(jobs.map((j) => j.owner))].sort((a, b) => a.localeCompare(b, undefined, { sensitivity: 'base' }));
  const candidates = useOwnerCandidates(owners);
  const [owner, setOwner] = useState(owners.length === 1 ? owners[0]! : '');
  useEffect(() => {
    if (!owner && candidates.length) setOwner(candidates[0]!);
  }, [owner, candidates]);
  const unchanged = owners.length === 1 && owner === owners[0];

  const change = useMutation({
    mutationFn: () => scheduler.changeOwner(jobs.map((j) => j.id), owner),
    onSuccess: async (results) => {
      await queryClient.invalidateQueries({ queryKey: schedulerKeys.all });
      const done = results.filter((r) => r.ok).length;
      const refused = results.flatMap((r) => (r.ok ? [] : [r.problem]));
      if (done) toast(t('schedules.ownership.changed', { count: done, owner }));
      if (refused.length) toast(t('schedules.ownership.refused', { count: refused.length, problem: refused[0] }), { tone: 'danger' });
      onClose();
    },
    onError: (e: Error) => toast(t('schedules.ownership.failed', { message: e.message }), { tone: 'danger' }),
  });

  return (
    <Dialog
      open
      onClose={() => !change.isPending && onClose()}
      title={t('schedules.ownership.title', { count: jobs.length, name: jobs[0]?.name ?? '' })}
      description={owners.length === 1 ? t('schedules.ownership.current', { owner: owners[0] }) : t('schedules.ownership.currentMany', { owners: owners.join(', ') })}
      actions={
        <>
          <Button size="sm" onClick={onClose}>
            {t('common.cancel')}
          </Button>
          <Button size="sm" variant="primary" type="submit" form={formId} aria-disabled={!owner || unchanged || change.isPending}>
            {change.isPending ? t('schedules.ownership.changing') : t('schedules.ownership.submit')}
          </Button>
        </>
      }
    >
      <form
        id={formId}
        className="flex flex-col gap-3"
        onSubmit={(e) => {
          e.preventDefault();
          if (owner && !unchanged && !change.isPending) change.mutate();
        }}
      >
        <Field label={t('schedules.ownership.newOwner')} hint={t('schedules.ownership.newOwnerHint')}>
          {(id) => (
            <Select id={id} value={owner} onChange={(e) => setOwner(e.target.value)} size="md" className="w-full">
              {candidates.map((u) => (
                <option key={u} value={u}>
                  {u}
                </option>
              ))}
            </Select>
          )}
        </Field>
      </form>
    </Dialog>
  );
}
