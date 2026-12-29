/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useId, useState, type FormEvent } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Copy } from 'lucide-react';
import { Button, Card, toast } from '@helix/ui';
import { adminKeys, useAdminSource } from '../../api/admin';
import { SCRIPT_ACCOUNT, type ScriptToken } from '../../api/plugin-manager';
import { TokenList } from '../../shell/AccessTokensDialog';
import { t } from '../../i18n';

const DAYS = [30, 90, 180, 366];
const field = 'h-10 rounded-control border border-border-strong bg-surface px-3 text-fg';

/**
 * Administration > Plugins > Tokens for scripts (CWBA-565): a script signs in with a script account and a token, on
 * the Plugin Manager's API only. A new token is shown once, here, with Copy.
 */
export function ScriptTokens({ errorText }: { errorText: (e: unknown) => string }) {
  const actions = useAdminSource().pluginActions;
  const queryClient = useQueryClient();
  const tokens = useQuery({ queryKey: adminKeys.pluginTokens, queryFn: () => actions.listTokens() });
  const [account, setAccount] = useState('');
  const [name, setName] = useState('');
  const [days, setDays] = useState(90);
  const [created, setCreated] = useState<{ token: ScriptToken; secret: string } | null>(null);
  const ids = { form: useId(), account: useId(), name: useId(), days: useId() };
  const refresh = () => void queryClient.invalidateQueries({ queryKey: adminKeys.pluginTokens });

  const create = useMutation({
    mutationFn: () => actions.createToken(account, name.trim(), days),
    onSuccess: (result) => {
      setCreated(result);
      setName('');
    },
    onSettled: refresh,
    onError: (e) => toast(errorText(e), { tone: 'danger' }),
  });
  const revoke = useMutation({
    mutationFn: (token: ScriptToken) => actions.revokeToken(token.id),
    onSuccess: (_, token) => {
      toast(t('admin.plugins.tokens.revoked', { name: token.name, account: token.account }));
      if (created?.token.id === token.id) setCreated(null);
    },
    onSettled: refresh,
    onError: (e) => toast(errorText(e), { tone: 'danger' }),
  });

  const problem = !SCRIPT_ACCOUNT.test(account)
    ? t('admin.plugins.tokens.badAccount')
    : !name.trim()
      ? t('admin.plugins.tokens.enterName')
      : null;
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
  const list = tokens.data ?? [];

  return (
    <Card className="flex flex-col gap-4 p-[18px]">
      <section aria-labelledby={`${ids.form}-title`} className="flex flex-col gap-4">
        <div>
          <h2 id={`${ids.form}-title`} className="m-0 text-[15px] font-bold">
            {t('admin.plugins.tokens.title')}
          </h2>
          <p className="m-0 mt-1 text-[13.5px] text-fg-muted">{t('admin.plugins.tokens.intro')}</p>
        </div>

        {created && (
          <section aria-label={t('shell.tokens.newTitle')} className="flex flex-col gap-2 rounded-card bg-accent-soft p-4">
            <p className="m-0 font-bold">{t('shell.tokens.newTitle')}</p>
            <p className="m-0 text-[13px] text-fg-soft">{t('admin.plugins.tokens.newHint', { account: created.token.account })}</p>
            <div className="flex gap-2">
              <input
                readOnly
                aria-label={created.token.name}
                value={created.secret}
                onFocus={(e) => e.currentTarget.select()}
                className={`${field} min-w-0 flex-1 font-mono text-[13px]`}
              />
              <Button size="sm" variant="primary" icon={<Copy size={15} aria-hidden="true" />} onClick={() => void copy()}>
                {t('shell.tokens.copy')}
              </Button>
            </div>
          </section>
        )}

        <form id={ids.form} onSubmit={submit} className="flex flex-wrap items-end gap-3">
          <label htmlFor={ids.account} className="flex min-w-[10rem] flex-col gap-1.5">
            <span className="text-[13px] font-semibold text-fg-soft">{t('admin.plugins.tokens.account')}</span>
            <input
              id={ids.account}
              value={account}
              maxLength={40}
              autoComplete="off"
              spellCheck={false}
              placeholder="deploy-bot"
              onChange={(e) => setAccount(e.target.value.toLowerCase())}
              className={`${field} font-mono`}
            />
          </label>
          <label htmlFor={ids.name} className="flex min-w-[12rem] flex-1 flex-col gap-1.5">
            <span className="text-[13px] font-semibold text-fg-soft">{t('shell.tokens.name')}</span>
            <input
              id={ids.name}
              value={name}
              maxLength={80}
              placeholder={t('admin.plugins.tokens.namePlaceholder')}
              onChange={(e) => setName(e.target.value)}
              className={field}
            />
          </label>
          <label htmlFor={ids.days} className="flex flex-col gap-1.5">
            <span className="text-[13px] font-semibold text-fg-soft">{t('shell.tokens.expires')}</span>
            <select id={ids.days} value={days} onChange={(e) => setDays(Number(e.target.value))} className={`${field} px-2`}>
              {DAYS.map((d) => (
                <option key={d} value={d}>
                  {t('shell.tokens.days', { count: d })}
                </option>
              ))}
            </select>
          </label>
          <Button size="sm" variant="primary" type="submit" aria-disabled={!!problem || create.isPending} title={problem ?? undefined}>
            {t('shell.tokens.create')}
          </Button>
        </form>

        {tokens.isPending ? (
          <p className="m-0 text-fg-muted">{t('common.loading')}</p>
        ) : tokens.isError ? (
          <p role="alert" className="m-0 text-[13px] text-danger-fg">
            {errorText(tokens.error)}
          </p>
        ) : list.length === 0 ? (
          <p className="m-0 text-fg-muted">{t('admin.plugins.tokens.none')}</p>
        ) : (
          <TokenList
            tokens={list.map((x) => ({ ...x, name: t('admin.plugins.tokens.row', { account: x.account, name: x.name }) }))}
            onRevoke={(x) => revoke.mutate(list.find((y) => y.id === x.id)!)}
            busy={revoke.isPending}
          />
        )}
      </section>
    </Card>
  );
}
