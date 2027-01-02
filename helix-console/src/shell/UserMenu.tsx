/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useEffect, useId, useState, type FormEvent } from 'react';
import { resetPluginModal } from '../compat/plugin-modal';
import { useMutation } from '@tanstack/react-query';
import { DatabaseZap, KeyRound, KeySquare, LogOut, Palette } from 'lucide-react';
import { Button, cn, Dialog, Menu, toast } from '@helix/ui';
import { useSession } from '../api/repo-context';
import { useAdminSource, useMyTokens } from '../api/admin';
import { usePluginUserLinks, useSsoInstalled } from '../api/plugin-extensions';
import { lazyDialog } from './lazy-sheet';

const AccessTokensDialog = lazyDialog(() => import('./AccessTokensDialog').then((m) => m.AccessTokensDialog));
import { pick, toMenuItem, useHelpCommands } from './commands';
import { useLayoutStore } from './layout-store';
import { useTabsStore } from './tabs-store';
import { ApiError } from '../api/http';
import { LOGOUT_URL } from '../api/http';
import { currentLanguage, LANGUAGES, t, type Language, type LanguageInfo } from '../i18n';
import { saveServerLocale } from '../i18n/server';

const initials = (name: string) =>
  name
    .split(/[\s._-]+/)
    .filter(Boolean)
    .slice(0, 2)
    .map((p) => p[0]!.toUpperCase())
    .join('') || '?';

/** Signed-in user at the foot of the rail: language, password, tokens, documentation, about, sign out. */
export function UserMenu({ collapsed, align = 'start' }: { collapsed: boolean; align?: 'start' | 'end' }) {
  const session = useSession();
  const [changing, setChanging] = useState(false);
  const [tokensOpen, setTokensOpen] = useState(false);
  const setShellDialog = useLayoutStore((s) => s.setShellDialog);
  // the language, Help › Documentation (pentaho.xml's documentation-url) and About, as the palette has them
  const help = useHelpCommands();
  // The menu item shows only where the SSO plugin offers access tokens; without the plugin nothing is asked (CWBA-844).
  const tokens = useMyTokens(useSsoInstalled());
  // Links plugins add for users they allow (CWDI-515), e.g. Helix Data Services' connect page; each opens in a new tab.
  const links = usePluginUserLinks();
  const name = session.data?.userName ?? '';

  return (
    <>
      <Menu
        align={align}
        items={[
          ...pick(help, ['help:language']).map(toMenuItem),
          { label: t('shell.appearance.menu'), icon: <Palette size={15} aria-hidden="true" />, onSelect: () => setShellDialog('appearance') },
          // Hidden for LDAP and other external user stores (ACC-01); the bootstrap says which.
          ...(session.data?.canChangePassword === false
            ? []
            : [{ label: t('shell.account.changePassword'), icon: <KeyRound size={15} aria-hidden="true" />, onSelect: () => setChanging(true), disabled: !name }]),
          ...(tokens.data
            ? [{ label: t('shell.account.accessTokens'), icon: <KeySquare size={15} aria-hidden="true" />, onSelect: () => setTokensOpen(true), disabled: !name }]
            : []),
          ...(links.data ?? []).map((l) => ({
            label: l.label,
            icon: <DatabaseZap size={15} aria-hidden="true" />,
            onSelect: () => window.open(l.url, '_blank', 'noopener'),
          })),
          ...pick(help, ['help:docs', 'help:about']).map(toMenuItem),
          {
            label: t('shell.account.signOut'),
            icon: <LogOut size={15} aria-hidden="true" />,
            onSelect: () => {
              // the sign-in page says "You have signed out." once (CWBA-785)
              try {
                window.sessionStorage.setItem('helix.signedOut', '1');
              } catch {
                /* storage blocked: no notice */
              }
              resetPluginModal(); // CWBA-829: nothing stays blocked while signing out
              // the next person to sign in here must not see this user's open documents
              useTabsStore.getState().closeAll();
              window.location.assign(LOGOUT_URL);
            },
          },
        ]}
        trigger={(props) => (
          <button
            type="button"
            {...props}
            title={collapsed ? name : undefined}
            className={cn(
              'flex w-full items-center gap-2.5 rounded-control py-1.5 text-left text-rail-fg-strong hover:bg-rail-hover',
              collapsed ? 'justify-center px-0' : 'px-2',
            )}
          >
            {/* The initials are drawn by CSS, so the button's name, "Account: admin", holds all of its visible text. */}
            <span
              aria-hidden="true"
              data-initials={session.isPending ? '' : initials(name)}
              className="grid size-8 shrink-0 place-items-center rounded-full bg-rail-active text-xs font-bold before:content-[attr(data-initials)]"
            />
            <span className={cn('truncate text-[13px]', collapsed && 'sr-only')}>
              <span className="sr-only">{name ? t('shell.account.labelPrefix') : t('shell.account.label')}</span>{' '}
              {name || (session.isError ? t('shell.account.signedOut') : '')}
            </span>
          </button>
        )}
      />
      <ChangeOwnPasswordDialog open={changing} user={name} onClose={() => setChanging(false)} />
      <AccessTokensDialog open={tokensOpen} user={name} onClose={() => setTokensOpen(false)} />
    </>
  );
}

function ChangeOwnPasswordDialog({ open, user, onClose }: { open: boolean; user: string; onClose: () => void }) {
  const admin = useAdminSource();
  const formId = useId();
  const [current, setCurrent] = useState('');
  const [next, setNext] = useState('');
  const [confirm, setConfirm] = useState('');
  // ACC-01: why the server refused, in the dialog: a wrong current password, or its password rules.
  const [refused, setRefused] = useState<string | null>(null);
  useEffect(() => {
    if (open) {
      setCurrent('');
      setNext('');
      setConfirm('');
      setRefused(null);
    }
  }, [open]);

  const change = useMutation({
    mutationFn: () => admin.changeOwnPassword(user, current, next),
    onMutate: () => setRefused(null),
    onSuccess: () => {
      toast(t('shell.password.changed'));
      onClose();
    },
    onError: (e: Error) =>
      setRefused(
        e instanceof ApiError && e.status === 403
          ? t('shell.password.wrongCurrent')
          : e instanceof ApiError && e.status === 400
            ? t('shell.password.rules', { message: e.message })
            : e.message,
      ),
  });

  const problem = !current
    ? t('shell.password.enterCurrent')
    : !next
      ? t('shell.password.enterNew')
      : next !== confirm
        ? t('shell.password.mismatch')
        : null;
  const submit = (e: FormEvent) => {
    e.preventDefault();
    if (!problem && !change.isPending) change.mutate();
  };

  const field = (label: string, value: string, set: (v: string) => void, autoComplete: string) => (
    <label className="flex flex-col gap-1.5">
      <span className="text-[13px] font-semibold text-fg-soft">{label}</span>
      <input
        type="password"
        value={value}
        autoComplete={autoComplete}
        onChange={(e) => set(e.target.value)}
        className="h-10 rounded-control border border-border-strong bg-surface px-3 text-fg"
      />
    </label>
  );

  return (
    <Dialog
      open={open}
      onClose={onClose}
      title={t('shell.password.title')}
      actions={
        <>
          <Button size="sm" onClick={onClose}>
            {t('common.cancel')}
          </Button>
          <Button size="sm" variant="primary" type="submit" form={formId} aria-disabled={!!problem || change.isPending} title={problem ?? undefined}>
            {t('shell.password.submit')}
          </Button>
        </>
      }
    >
      <form id={formId} onSubmit={submit} className="flex flex-col gap-3">
        {field(t('shell.password.current'), current, setCurrent, 'current-password')}
        {field(t('shell.password.new'), next, setNext, 'new-password')}
        {field(t('shell.password.confirm'), confirm, setConfirm, 'new-password')}
        {refused && (
          <p role="alert" className="m-0 rounded-[10px] bg-danger-bg px-3 py-2.5 text-[14px] text-danger-fg">
            {refused}
          </p>
        )}
      </form>
    </Dialog>
  );
}

/**
 * Choose the console's language. It is saved as the user's Pentaho locale and the page reloads, so
 * report prompts and embedded pages, which the server renders, switch too (PUC does the same).
 */
export function LanguageDialog({ open, onClose }: { open: boolean; onClose: () => void }) {
  const [choice, setChoice] = useState<Language>(currentLanguage());
  useEffect(() => {
    if (open) setChoice(currentLanguage());
  }, [open]);
  const apply = useMutation({
    mutationFn: () => saveServerLocale(choice),
    onSuccess: () => {
      toast(t('shell.account.languageChanged', { language: LANGUAGES.find((l) => l.code === choice)?.name ?? choice }));
      window.location.reload();
    },
    onError: (e: Error) => toast(t('shell.account.languageFailed', { message: e.message }), { tone: 'danger' }),
  });
  const unchanged = choice === currentLanguage();

  return (
    <Dialog
      open={open}
      onClose={onClose}
      title={t('shell.account.language')}
      description={t('shell.account.languageHint')}
      actions={
        <>
          <Button size="sm" onClick={onClose}>
            {t('common.cancel')}
          </Button>
          <Button
            size="sm"
            variant="primary"
            aria-disabled={unchanged || apply.isPending}
            onClick={() => !unchanged && !apply.isPending && apply.mutate()}
          >
            {t('shell.account.switchLanguage')}
          </Button>
        </>
      }
    >
      <fieldset className="m-0 flex flex-col gap-1 border-0 p-0">
        <legend className="sr-only">{t('shell.account.language')}</legend>
        {LANGUAGES.map((l) => (
          <label key={l.code} lang={l.code} className="flex h-10 cursor-pointer items-center gap-3 rounded-control px-2 hover:bg-accent-soft">
            <input type="radio" name="language" value={l.code} checked={choice === l.code} onChange={() => setChoice(l.code)} className="size-4 accent-accent" />
            {l.name}
            {(l as LanguageInfo).preview && (
              <>
                {' '}
                <span className="text-fg-muted">{t('shell.account.previewLanguage')}</span>
              </>
            )}
          </label>
        ))}
      </fieldset>
    </Dialog>
  );
}
