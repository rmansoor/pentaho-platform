/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useEffect, useId, useMemo, useState, type FormEvent } from 'react';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { Button, Checkbox, Dialog, toast } from '@helix/ui';
import { adminKeys, useAdminSource, useRoles, useUsers } from '../../api/admin';
import { useSession } from '../../api/repo-context';
import { offeredUsers, type OfferedUser } from '../../api/sample-packages';
import { t } from '../../i18n';
import {
  KNOWN_SAMPLE_USERS,
  MIN_PASSWORD_LENGTH,
  createSampleUsers,
  passwordProblem,
  removeSampleUsers,
  sampleState,
  MissingRolesError,
  type PasswordProblem,
} from './sample-users';

function PasswordField({ label, value, onChange, problem }: { label: string; value: string; onChange: (v: string) => void; problem?: string | null }) {
  const id = useId();
  return (
    <div className="flex flex-col gap-1.5">
      <label htmlFor={id} className="text-[13px] font-semibold text-fg-soft">
        {label}
      </label>
      <input
        id={id}
        type="password"
        value={value}
        autoComplete="new-password"
        aria-invalid={!!problem}
        onChange={(e) => onChange(e.target.value)}
        className="h-10 rounded-control border border-border-strong bg-surface px-3 text-fg"
      />
      {problem && (
        <span role="alert" className="text-[12.5px] text-danger-fg">
          {problem}
        </span>
      )}
    </div>
  );
}

const problemText = (p: PasswordProblem) => t(`admin.samples.problem.${p}`, { min: MIN_PASSWORD_LENGTH });

export const samplePackagesKey = ['sample-packages'] as const;

/**
 * CWBA-1123: the installed samples packages and their sample users, for the Maintenance card (offered only when there is
 * one) and the dialog. Administrators only.
 */
export function useSamplePackages(enabled: boolean) {
  const source = useAdminSource();
  return useQuery({ queryKey: samplePackagesKey, queryFn: ({ signal }) => source.samplePackages(signal), enabled, retry: false });
}

/** What a user is for: the known ones have a line of their own; another gets the packages that list it. */
const whoText = (u: OfferedUser) =>
  KNOWN_SAMPLE_USERS.includes(u.name)
    ? t(`admin.samples.who.${u.name as 'power'}`)
    : t('admin.samples.who.other', { packages: u.businesses.join(', ') });

/**
 * Administration > Server > Maintenance > Sample users (CWBA-525): makes the sample users with passwords the administrator chooses, or
 * removes them. A new server has none of them, and no password is shipped.
 */
export function SampleUsersDialog({ open, onClose }: { open: boolean; onClose: () => void }) {
  const source = useAdminSource();
  const queryClient = useQueryClient();
  const users = useUsers();
  const roles = useRoles();
  const packages = useSamplePackages(open);
  const offered = useMemo(() => offeredUsers(packages.data ?? []), [packages.data]);
  const me = useSession().data?.userName ?? null;
  const { present, todo } = useMemo(() => sampleState(users.data ?? [], offered), [users.data, offered]);
  const [shared, setShared] = useState('');
  const [confirm, setConfirm] = useState('');
  const [separate, setSeparate] = useState(false);
  const [own, setOwn] = useState<Record<string, string>>({});
  const [busy, setBusy] = useState(false);
  const [removing, setRemoving] = useState(false);
  const [failure, setFailure] = useState<string | null>(null);
  const formId = useId();

  useEffect(() => {
    if (open) {
      setShared('');
      setConfirm('');
      setSeparate(false);
      setOwn({});
      setRemoving(false);
      setFailure(null);
    }
  }, [open]);

  const passwordOf = (name: string) => (separate ? (own[name] ?? '') : shared);
  // Problems are shown once something is typed; the button stays off until there are none.
  const problems = todo.map((u) => ({ name: u.name, problem: passwordProblem(u.name, passwordOf(u.name)) }));
  const mismatch = !separate && shared !== confirm;
  const blocked =
    todo.length === 0 || problems.some((p) => p.problem) || mismatch || users.isPending || roles.isPending || packages.isPending;
  const shownProblem = (name: string): string | null => {
    const p = problems.find((x) => x.name === name)?.problem;
    return p && passwordOf(name) ? problemText(p) : null;
  };

  async function create(e: FormEvent) {
    e.preventDefault();
    if (blocked || busy) return;
    setBusy(true);
    setFailure(null);
    try {
      const made = await createSampleUsers(source, todo, Object.fromEntries(todo.map((u) => [u.name, passwordOf(u.name)])), roles.data ?? []);
      toast(t('admin.samples.created', { count: made.length }));
      onClose();
    } catch (error) {
      setFailure(error instanceof MissingRolesError ? t('admin.samples.missingRoles', { roles: error.roles.join(', ') }) : (error as Error).message);
    } finally {
      setBusy(false);
      void queryClient.invalidateQueries({ queryKey: adminKeys.all });
    }
  }

  async function remove() {
    setBusy(true);
    try {
      const gone = await removeSampleUsers(source, present, me);
      toast(t('admin.samples.removed', { count: gone.length }));
      onClose();
    } catch (error) {
      toast((error as Error).message, { tone: 'danger' });
      setRemoving(false);
    } finally {
      setBusy(false);
      void queryClient.invalidateQueries({ queryKey: adminKeys.all });
    }
  }

  return (
    <>
      <Dialog
        open={open && !removing}
        onClose={onClose}
        title={t('admin.samples.title')}
        description={t('admin.samples.intro', { packages: (packages.data ?? []).map((p) => p.business).join(', ') })}
        actions={
          <>
            {present.length > 0 && (
              <Button size="sm" variant="danger-outline" onClick={() => setRemoving(true)}>
                {t('admin.samples.remove')}
              </Button>
            )}
            <Button size="sm" onClick={onClose}>
              {t('common.cancel')}
            </Button>
            {todo.length > 0 && (
              <Button size="sm" variant="primary" type="submit" form={formId} aria-disabled={blocked || busy}>
                {t('admin.samples.create', { count: todo.length })}
              </Button>
            )}
          </>
        }
      >
        <form id={formId} onSubmit={create} className="flex flex-col gap-3">
          <ul aria-label={t('admin.samples.list')} className="m-0 flex list-none flex-col gap-2.5 p-0">
            {offered.map((u) => (
              <li key={u.name} className="flex items-start justify-between gap-3">
                <div className="flex min-w-0 flex-col">
                  <span className="font-mono font-semibold">{u.name}</span>
                  <span className="text-[13px] text-fg-muted">
                    {whoText(u)}
                    {u.roles.length > 0 && ` (${u.roles.join(', ')})`}
                  </span>
                </div>
                <span className="mt-0.5 shrink-0 whitespace-nowrap rounded-full bg-accent-soft px-2 py-0.5 text-[12px] font-semibold text-accent">
                  {present.some((p) => p.name === u.name) ? t('admin.samples.exists') : t('admin.samples.new')}
                </span>
              </li>
            ))}
          </ul>
          {todo.length === 0 && <p className="m-0 text-[13.5px] text-fg-muted">{t('admin.samples.allExist')}</p>}
          {present.length > 0 && todo.length > 0 && <p className="m-0 text-[13.5px] text-fg-muted">{t('admin.samples.someExist')}</p>}
          {todo.length > 0 && (
            <>
              <p className="m-0 text-[13px] text-fg-muted">{t('admin.samples.rule', { min: MIN_PASSWORD_LENGTH })}</p>
              {!separate && (
                <>
                  <PasswordField label={t('admin.samples.passwordAll')} value={shared} onChange={setShared} problem={shared ? problemOfShared(todo, shared) : null} />
                  <PasswordField label={t('admin.dialog.confirmPassword')} value={confirm} onChange={setConfirm} problem={confirm && mismatch ? t('admin.dialog.mismatch') : null} />
                </>
              )}
              <Checkbox label={t('admin.samples.separate')} checked={separate} onChange={setSeparate} />
              {separate &&
                todo.map((u) => (
                  <PasswordField
                    key={u.name}
                    label={t('admin.samples.passwordFor', { name: u.name })}
                    value={own[u.name] ?? ''}
                    onChange={(v) => setOwn((o) => ({ ...o, [u.name]: v }))}
                    problem={shownProblem(u.name)}
                  />
                ))}
            </>
          )}
          {failure && (
            <p role="alert" className="m-0 text-[13px] text-danger-fg">
              {failure}
            </p>
          )}
        </form>
      </Dialog>
      <Dialog
        open={open && removing}
        onClose={() => setRemoving(false)}
        title={t('admin.samples.removeTitle')}
        description={t('admin.samples.removeDescription', { names: present.map((u) => u.name).join(', ') })}
        actions={
          <>
            <Button size="sm" onClick={() => setRemoving(false)}>
              {t('common.cancel')}
            </Button>
            <Button size="sm" variant="danger" aria-disabled={busy} onClick={() => !busy && void remove()}>
              {t('admin.samples.remove')}
            </Button>
          </>
        }
      />
    </>
  );
}

/** With one password for all, the first problem any of the users' names makes with it. */
function problemOfShared(todo: readonly { name: string }[], password: string): string | null {
  for (const u of todo) {
    const p = passwordProblem(u.name, password);
    if (p) return problemText(p);
  }
  return null;
}
