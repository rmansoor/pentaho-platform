/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useEffect, useId, useState, type FormEvent, type ReactNode } from 'react';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { useBlocker } from '@tanstack/react-router';
import { create } from 'zustand';
import { CheckCircle2, Send, XCircle } from 'lucide-react';
import { Button, Card, Checkbox, Dialog, toast } from '@helix/ui';
import {
  adminKeys,
  SAVED_SECRET,
  sameMailDestination,
  useAdminSource,
  useMailConfig,
  type MailAuth,
  type MailConfig,
  type MailGrant,
  type MailSecret,
  type MailTestResult,
} from '../../api/admin';
import { QueryError } from '../files/QueryError';
import { t } from '../../i18n';

const inputClass = 'h-10 w-full rounded-control border border-border-strong bg-surface px-3 text-fg';

/** Whether the Mail tab has unsaved changes: the Administration tabs ask before leaving it (MAIL-05). */
export const useMailDirty = create<{ dirty: boolean }>(() => ({ dirty: false }));

function Field({ label, hint, children }: { label: string; hint?: string; children: (id: string) => ReactNode }) {
  const id = useId();
  return (
    <div className="flex flex-col gap-1.5">
      <label htmlFor={id} className="text-[13px] font-semibold text-fg-soft">
        {label}
      </label>
      {children(id)}
      {hint && <p className="m-0 text-[12.5px] text-fg-muted">{hint}</p>}
    </div>
  );
}

/**
 * A write-only secret: a saved one is never shown, only that it is saved. Typing replaces it; emptying the field
 * goes back to the saved one; only Remove clears it. `hadSaved`: the server has one. `moved`: the form now sends mail
 * somewhere else, so the saved one won't be used and must be typed again.
 */
function SecretField({ label, value, hadSaved, moved, onChange }: { label: string; value: string; hadSaved: boolean; moved: boolean; onChange: (v: string) => void }) {
  const saved = value === SAVED_SECRET;
  const [removed, setRemoved] = useState(false);
  return (
    <Field label={label} hint={saved ? (moved ? t('admin.mail.secretMovedHint') : t('admin.mail.secretSaved')) : removed ? t('admin.mail.secretRemoved') : undefined}>
      {(id) => (
        <div className="flex items-center gap-2">
          <input
            id={id}
            type="password"
            value={saved ? '' : value}
            placeholder={saved ? t('admin.mail.secretPlaceholder') : undefined}
            autoComplete="new-password"
            onChange={(e) => onChange(e.target.value === '' && hadSaved && !removed ? SAVED_SECRET : e.target.value)}
            className={inputClass}
          />
          {saved && (
            <Button
              size="sm"
              variant="ghost"
              onClick={() => {
                setRemoved(true);
                onChange('');
              }}
              aria-label={t('admin.mail.removeSecret', { name: label })}
            >
              {t('admin.mail.remove')}
            </Button>
          )}
        </div>
      )}
    </Field>
  );
}

/** "Leave without saving?" for the Mail tab's unsaved changes. */
export function LeaveMailDialog({ open, onStay, onLeave }: { open: boolean; onStay: () => void; onLeave: () => void }) {
  if (!open) return null;
  return (
    <Dialog
      open
      onClose={onStay}
      title={t('admin.mail.leaveTitle')}
      description={t('admin.mail.leaveDescription')}
      actions={
        <>
          <Button size="sm" onClick={onStay}>
            {t('admin.mail.stay')}
          </Button>
          <Button size="sm" variant="danger" onClick={onLeave}>
            {t('admin.mail.leave')}
          </Button>
        </>
      }
    />
  );
}

/** The secrets the chosen sign-in uses. */
function secretsInUse(form: MailConfig): MailSecret[] {
  if (form.authMechanism === 'basic') return ['password'];
  if (form.authMechanism !== 'XOAUTH2') return [];
  return ['clientSecret', ...(form.grantType === 'refresh_token' ? (['refreshToken'] as const) : form.grantType === 'authorization_code' ? (['authorizationCode'] as const) : [])];
}

/** What is missing, in the order the form asks for it; null when the settings can be saved and tested. */
export function mailProblem(form: MailConfig, saved?: MailConfig): string | null {
  const blank = (s: string) => !s.trim();
  // A saved secret goes only where it went before (the server refuses otherwise).
  if (saved && !sameMailDestination(form, saved) && secretsInUse(form).some((k) => form[k] === SAVED_SECRET)) return t('admin.mail.problems.reenter');
  if (blank(form.smtpHost)) return t('admin.mail.problems.host');
  if (!(form.smtpPort > 0 && form.smtpPort < 65536)) return t('admin.mail.problems.port');
  if (form.authMechanism === 'basic' && blank(form.userId)) return t('admin.mail.problems.user');
  if (form.authMechanism === 'XOAUTH2') {
    if (blank(form.clientId)) return t('admin.mail.problems.clientId');
    if (blank(form.clientSecret)) return t('admin.mail.problems.clientSecret');
    if (blank(form.tokenUrl)) return t('admin.mail.problems.tokenUrl');
    if (form.grantType === 'refresh_token' && blank(form.refreshToken)) return t('admin.mail.problems.refreshToken');
    if (form.grantType === 'authorization_code' && (blank(form.redirectUri) || blank(form.authorizationCode))) return t('admin.mail.problems.authorizationCode');
  }
  if (!/^\S+@\S+\.\S+$/.test(form.defaultFrom)) return t('admin.mail.problems.from');
  return null;
}

/** Mail server used for emailed schedule output and test messages (S21). */
export function MailTab() {
  const source = useAdminSource();
  const queryClient = useQueryClient();
  const saved = useMailConfig();
  const [form, setForm] = useState<MailConfig | null>(null);
  const [result, setResult] = useState<MailTestResult | null>(null);
  const formId = useId();

  useEffect(() => {
    if (saved.data && !form) setForm(structuredClone(saved.data));
  }, [saved.data, form]);

  const dirty = !!form && !!saved.data && JSON.stringify(form) !== JSON.stringify(saved.data);
  useEffect(() => {
    useMailDirty.setState({ dirty });
    return () => useMailDirty.setState({ dirty: false });
  }, [dirty]);
  // MAIL-05: leaving the page (or closing the browser tab) with unsaved changes asks first.
  const blocker = useBlocker({ shouldBlockFn: () => useMailDirty.getState().dirty, enableBeforeUnload: () => useMailDirty.getState().dirty, withResolver: true });

  const save = useMutation({
    mutationFn: (config: MailConfig) => source.setMailConfig(config),
    onSuccess: async () => {
      await queryClient.invalidateQueries({ queryKey: adminKeys.mail });
      // Start again from what the server now has: its saved secrets come back masked.
      setForm(null);
      toast(t('admin.mail.saved'));
    },
    onError: (e: Error) => toast(e.message, { tone: 'danger' }),
  });
  const test = useMutation({
    mutationFn: (config: MailConfig) => source.testMail(config),
    onMutate: () => setResult(null),
    onSuccess: setResult,
    onError: (e: Error) => setResult({ ok: false, reason: e.message }),
  });

  if (saved.isError) return <QueryError error={saved.error} onRetry={() => void saved.refetch()} />;
  if (!form) return <p className="m-0 text-fg-muted">{t('admin.mail.loading')}</p>;

  const set = <K extends keyof MailConfig>(key: K, value: MailConfig[K]) => {
    setForm({ ...form, [key]: value });
    setResult(null);
  };
  const problem = mailProblem(form, saved.data);
  const moved = !!saved.data && !sameMailDestination(form, saved.data);
  const secret = (key: MailSecret, label: string) => (
    <SecretField label={label} value={form[key]} hadSaved={saved.data?.[key] === SAVED_SECRET} moved={moved} onChange={(v) => set(key, v)} />
  );

  const submit = (e: FormEvent) => {
    e.preventDefault();
    if (!problem && !save.isPending && dirty) save.mutate(form);
  };
  const auths: { value: MailAuth; label: string }[] = [
    { value: 'no_auth', label: t('admin.mail.authNone') },
    { value: 'basic', label: t('admin.mail.authBasic') },
    { value: 'XOAUTH2', label: t('admin.mail.authOAuth') },
  ];
  const grants: { value: MailGrant; label: string }[] = [
    { value: 'client_credentials', label: t('admin.mail.grantClient') },
    { value: 'refresh_token', label: t('admin.mail.grantRefresh') },
    { value: 'authorization_code', label: t('admin.mail.grantCode') },
  ];

  return (
    <Card className="max-w-[720px] p-6">
      <form id={formId} onSubmit={submit} className="flex flex-col gap-5">
        <h2 className="m-0 text-[15px] font-bold">{t('admin.mail.server')}</h2>
        <div className="grid grid-cols-[minmax(0,1fr)_120px] gap-3">
          <Field label={t('admin.mail.host')}>
            {(id) => <input id={id} value={form.smtpHost} onChange={(e) => set('smtpHost', e.target.value)} placeholder="smtp.example.com" className={inputClass} />}
          </Field>
          <Field label={t('admin.mail.port')}>
            {(id) => <input id={id} type="number" value={form.smtpPort} onChange={(e) => set('smtpPort', Number(e.target.value))} className={inputClass} />}
          </Field>
        </div>
        <Field label={t('admin.mail.protocol')}>
          {(id) => (
            <select id={id} value={form.smtpProtocol} onChange={(e) => set('smtpProtocol', e.target.value)} className={`${inputClass} w-48`}>
              <option value="smtp">SMTP</option>
              <option value="smtps">SMTPS</option>
            </select>
          )}
        </Field>
        <div className="flex flex-wrap gap-x-6 gap-y-2">
          <Checkbox label={t('admin.mail.useSsl')} checked={form.useSsl} onChange={(v) => set('useSsl', v)} />
          <Checkbox label={t('admin.mail.useStartTls')} checked={form.useStartTls} onChange={(v) => set('useStartTls', v)} />
        </div>

        <fieldset className="m-0 flex flex-col gap-3 border-0 border-t border-divider p-0 pt-5">
          <legend className="float-left mb-1 p-0 text-[15px] font-bold">{t('admin.mail.signIn')}</legend>
          <div role="radiogroup" aria-label={t('admin.mail.signIn')} className="clear-left flex flex-wrap gap-x-6 gap-y-2">
            {auths.map((a) => (
              <label key={a.value} className="flex items-center gap-2">
                <input
                  type="radio"
                  name={`${formId}-auth`}
                  checked={form.authMechanism === a.value}
                  onChange={() => setForm({ ...form, authMechanism: a.value, authenticate: a.value !== 'no_auth' })}
                  className="accent-[var(--hx-accent)]"
                />
                {a.label}
              </label>
            ))}
          </div>
          {form.authMechanism === 'basic' && (
            <div className="grid grid-cols-2 gap-3">
              <Field label={t('admin.mail.user')}>
                {(id) => <input id={id} value={form.userId} autoComplete="off" onChange={(e) => set('userId', e.target.value)} className={inputClass} />}
              </Field>
              {secret('password', t('admin.mail.password'))}
            </div>
          )}
          {form.authMechanism === 'XOAUTH2' && (
            <div className="grid grid-cols-2 gap-3">
              <Field label={t('admin.mail.user')} hint={t('admin.mail.oauthUserHint')}>
                {(id) => <input id={id} value={form.userId} autoComplete="off" onChange={(e) => set('userId', e.target.value)} className={inputClass} />}
              </Field>
              <Field label={t('admin.mail.grantType')}>
                {(id) => (
                  <select id={id} value={form.grantType} onChange={(e) => set('grantType', e.target.value as MailGrant)} className={inputClass}>
                    {grants.map((g) => (
                      <option key={g.value} value={g.value}>
                        {g.label}
                      </option>
                    ))}
                  </select>
                )}
              </Field>
              <Field label={t('admin.mail.clientId')}>
                {(id) => <input id={id} value={form.clientId} autoComplete="off" onChange={(e) => set('clientId', e.target.value)} className={inputClass} />}
              </Field>
              {secret('clientSecret', t('admin.mail.clientSecret'))}
              <Field label={t('admin.mail.tokenUrl')}>
                {(id) => <input id={id} type="url" value={form.tokenUrl} onChange={(e) => set('tokenUrl', e.target.value)} className={inputClass} />}
              </Field>
              <Field label={t('admin.mail.scope')}>
                {(id) => <input id={id} value={form.scope} onChange={(e) => set('scope', e.target.value)} className={inputClass} />}
              </Field>
              {form.grantType === 'refresh_token' && (
                secret('refreshToken', t('admin.mail.refreshToken'))
              )}
              {form.grantType === 'authorization_code' && (
                <>
                  <Field label={t('admin.mail.redirectUri')}>
                    {(id) => <input id={id} type="url" value={form.redirectUri} onChange={(e) => set('redirectUri', e.target.value)} className={inputClass} />}
                  </Field>
                  {secret('authorizationCode', t('admin.mail.authorizationCode'))}
                </>
              )}
            </div>
          )}
        </fieldset>

        <h2 className="m-0 border-t border-divider pt-5 text-[15px] font-bold">{t('admin.mail.sender')}</h2>
        <div className="grid grid-cols-2 gap-3">
          <Field label={t('admin.mail.from')}>
            {(id) => <input id={id} type="email" value={form.defaultFrom} onChange={(e) => set('defaultFrom', e.target.value)} className={inputClass} />}
          </Field>
          <Field label={t('admin.mail.fromName')}>
            {(id) => <input id={id} value={form.fromName} onChange={(e) => set('fromName', e.target.value)} className={inputClass} />}
          </Field>
        </div>

        {/* MAIL-04: the test's result in place, with the mail server's own words when it fails. */}
        <div role="status" aria-live="polite">
          {result && (
            <p className={`m-0 flex items-start gap-2 rounded-[10px] px-3 py-2.5 text-[14px] ${result.ok ? 'bg-accent-soft' : 'bg-danger-bg text-danger-fg'}`}>
              {result.ok ? <CheckCircle2 size={16} aria-hidden="true" className="mt-0.5 shrink-0" /> : <XCircle size={16} aria-hidden="true" className="mt-0.5 shrink-0" />}
              <span>
                {result.ok ? t('admin.mail.testSent') : t('admin.mail.testFailed')}
                {!result.ok && result.reason && <span className="mt-1 block font-mono text-[12.5px] break-words">{result.reason}</span>}
              </span>
            </p>
          )}
        </div>

        {/* MAIL-05: the save bar. */}
        <div className="flex flex-wrap items-center justify-end gap-2 border-t border-divider pt-5">
          <span className="mr-auto text-[13px] text-fg-muted">{problem ?? (dirty ? t('admin.mail.unsaved') : '')}</span>
          <Button
            size="sm"
            icon={<Send size={15} aria-hidden="true" />}
            aria-disabled={!!problem || test.isPending}
            title={problem ?? t('admin.mail.testHint')}
            onClick={() => !problem && !test.isPending && test.mutate(form)}
          >
            {test.isPending ? t('admin.mail.sending') : t('admin.mail.sendTest')}
          </Button>
          {dirty && (
            <Button size="sm" variant="ghost" onClick={() => saved.data && setForm(structuredClone(saved.data))}>
              {t('admin.mail.discard')}
            </Button>
          )}
          <Button size="sm" variant="primary" type="submit" form={formId} aria-disabled={!!problem || !dirty || save.isPending} title={problem ?? (dirty ? undefined : t('files.props.noChanges'))}>
            {save.isPending ? t('common.saving') : t('common.save')}
          </Button>
        </div>
      </form>
      <LeaveMailDialog open={blocker.status === 'blocked'} onStay={() => blocker.reset?.()} onLeave={() => blocker.proceed?.()} />
    </Card>
  );
}
