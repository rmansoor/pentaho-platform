/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useEffect, useId, useState, type FormEvent } from 'react';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { Copy, Trash2 } from 'lucide-react';
import { Button, Dialog, toast } from '@helix/ui';
import { adminKeys, SCOPE_RUN_NOW, useAdminSource, useMyTokens, type AccessTokenInfo } from '../api/admin';
import { formatDateTime } from '../features/files/format';
import { t } from '../i18n';

const when = (iso: string | null) => (iso ? (formatDateTime(new Date(iso)) ?? iso) : '');

/**
 * Personal access tokens (Helix SSO plugin): desktop and command-line tools sign in with the user
 * name and a token as the password. A new token is shown once, here, with Copy.
 */
export function AccessTokensDialog({ open, user, onClose }: { open: boolean; user: string; onClose: () => void }) {
  const source = useAdminSource();
  const queryClient = useQueryClient();
  const mine = useMyTokens();
  const formId = useId();
  const nameId = useId();
  const daysId = useId();
  const scopeId = useId();
  const [name, setName] = useState('');
  const [days, setDays] = useState<number | null>(null);
  const [runNowOnly, setRunNowOnly] = useState(false);
  const [created, setCreated] = useState<{ token: AccessTokenInfo; secret: string } | null>(null);

  useEffect(() => {
    if (open) {
      setName('');
      setDays(null);
      setRunNowOnly(false);
      setCreated(null);
    }
  }, [open]);

  const limits = mine.data;
  const choices = limits ? [30, 90, 180, 365].filter((d) => d <= limits.maxDays) : [];
  const chosenDays = days ?? limits?.defaultDays ?? 90;
  const offersRunNow = !!limits?.scopes.includes(SCOPE_RUN_NOW);
  const atLimit = !!limits && limits.tokens.length >= limits.maxPerUser;
  const refresh = () => queryClient.invalidateQueries({ queryKey: adminKeys.all });

  const create = useMutation({
    mutationFn: () => source.createToken(name.trim(), chosenDays, offersRunNow && runNowOnly ? [SCOPE_RUN_NOW] : undefined),
    onSuccess: (result) => {
      setCreated(result);
      setName('');
    },
    onSettled: refresh,
    onError: (e: Error) => toast(e.message, { tone: 'danger' }),
  });
  const revoke = useMutation({
    mutationFn: (token: AccessTokenInfo) => source.revokeToken(token.id),
    onSuccess: (_, token) => toast(t('shell.tokens.revoked', { name: token.name })),
    onSettled: refresh,
    onError: (e: Error) => toast(e.message, { tone: 'danger' }),
  });

  const problem = atLimit ? t('shell.tokens.limit', { max: limits?.maxPerUser ?? 0 }) : !name.trim() ? t('shell.tokens.enterName') : null;
  const submit = (e: FormEvent) => {
    e.preventDefault();
    if (!problem && !create.isPending) create.mutate();
  };
  const copy = async () => {
    try {
      await navigator.clipboard.writeText(created!.secret);
      toast(t('shell.tokens.copied'));
    } catch {
      toast(t('shell.tokens.copyFailed'), { tone: 'danger' });
    }
  };

  return (
    <Dialog
      open={open}
      onClose={onClose}
      title={t('shell.tokens.title')}
      description={t('shell.tokens.description')}
      actions={
        <Button size="sm" onClick={onClose}>
          {t('shell.tokens.done')}
        </Button>
      }
    >
      <div className="flex flex-col gap-5">
        {created && (
          <section aria-label={t('shell.tokens.newTitle')} className="flex flex-col gap-2 rounded-card bg-accent-soft p-4">
            <p className="m-0 font-bold">{t('shell.tokens.newTitle')}</p>
            <p className="m-0 text-[13px] text-fg-soft">{t('shell.tokens.newHint', { user })}</p>
            <div className="flex gap-2">
              <input
                readOnly
                aria-label={created.token.name}
                value={created.secret}
                onFocus={(e) => e.currentTarget.select()}
                className="h-10 min-w-0 flex-1 rounded-control border border-border-strong bg-surface px-3 font-mono text-[13px] text-fg"
              />
              <Button size="sm" variant="primary" icon={<Copy size={15} aria-hidden="true" />} onClick={() => void copy()}>
                {t('shell.tokens.copy')}
              </Button>
            </div>
          </section>
        )}

        <form id={formId} onSubmit={submit} className="flex flex-wrap items-end gap-3">
          <label htmlFor={nameId} className="flex min-w-[12rem] flex-1 flex-col gap-1.5">
            <span className="text-[13px] font-semibold text-fg-soft">{t('shell.tokens.name')}</span>
            <input
              id={nameId}
              value={name}
              maxLength={64}
              placeholder={t('shell.tokens.namePlaceholder')}
              onChange={(e) => setName(e.target.value)}
              className="h-10 rounded-control border border-border-strong bg-surface px-3 text-fg"
            />
          </label>
          <label htmlFor={daysId} className="flex flex-col gap-1.5">
            <span className="text-[13px] font-semibold text-fg-soft">{t('shell.tokens.expires')}</span>
            <select
              id={daysId}
              value={chosenDays}
              onChange={(e) => setDays(Number(e.target.value))}
              className="h-10 rounded-control border border-border-strong bg-surface px-2 text-fg"
            >
              {[...new Set([...choices, chosenDays])].sort((a, b) => a - b).map((d) => (
                <option key={d} value={d}>
                  {t('shell.tokens.days', { count: d })}
                </option>
              ))}
            </select>
          </label>
          {offersRunNow && (
            <label htmlFor={scopeId} className="flex flex-col gap-1.5">
              <span className="text-[13px] font-semibold text-fg-soft">{t('shell.tokens.scope')}</span>
              <select
                id={scopeId}
                value={runNowOnly ? SCOPE_RUN_NOW : ''}
                onChange={(e) => setRunNowOnly(e.target.value === SCOPE_RUN_NOW)}
                className="h-10 rounded-control border border-border-strong bg-surface px-2 text-fg"
              >
                <option value="">{t('shell.tokens.scopeAll')}</option>
                <option value={SCOPE_RUN_NOW}>{t('shell.tokens.scopeRunNow')}</option>
              </select>
            </label>
          )}
          <Button size="sm" variant="primary" type="submit" aria-disabled={!!problem || create.isPending} title={problem ?? undefined}>
            {t('shell.tokens.create')}
          </Button>
        </form>
        {offersRunNow && runNowOnly && <p className="m-0 text-[13px] text-fg-muted">{t('shell.tokens.scopeRunNowHint')}</p>}
        {atLimit && <p className="m-0 text-[13px] text-fg-muted">{problem}</p>}

        <section aria-label={t('shell.tokens.yours')} className="flex flex-col gap-2">
          <h3 className="m-0 text-[13px] font-semibold text-fg-muted">{t('shell.tokens.yours')}</h3>
          {mine.isPending ? (
            <p className="m-0 text-fg-muted">{t('common.loading')}</p>
          ) : !limits?.tokens.length ? (
            <p className="m-0 text-fg-muted">{t('shell.tokens.none')}</p>
          ) : (
            <TokenList tokens={limits.tokens} onRevoke={(token) => revoke.mutate(token)} busy={revoke.isPending} />
          )}
        </section>
      </div>
    </Dialog>
  );
}

/** Tokens with their expiry and last use, each with Revoke. Also used in Administration. */
export function TokenList({ tokens, onRevoke, busy }: { tokens: AccessTokenInfo[]; onRevoke: (token: AccessTokenInfo) => void; busy?: boolean }) {
  return (
    <ul className="m-0 flex list-none flex-col gap-1 p-0">
      {tokens.map((token) => (
        <li key={token.id} className="flex flex-wrap items-center gap-3 rounded-control border border-border px-3 py-2">
          <div className="flex min-w-0 flex-1 flex-col">
            <span className="truncate font-semibold">{token.name}</span>
            <span className="text-[13px] text-fg-muted">
              {token.expires ? t('shell.tokens.expiresOn', { date: when(token.expires) }) : t('shell.tokens.never')}
              {' · '}
              {token.lastUsed ? t('shell.tokens.lastUsed', { date: when(token.lastUsed) }) : t('shell.tokens.unused')}
              {token.scopes?.includes(SCOPE_RUN_NOW) ? ` · ${t('shell.tokens.runNowOnly')}` : ''}
            </span>
          </div>
          <Button
            size="sm"
            variant="danger-outline"
            icon={<Trash2 size={15} aria-hidden="true" />}
            aria-label={`${t('shell.tokens.revoke')} ${token.name}`}
            disabled={busy}
            onClick={() => onRevoke(token)}
          >
            {t('shell.tokens.revoke')}
          </Button>
        </li>
      ))}
    </ul>
  );
}
