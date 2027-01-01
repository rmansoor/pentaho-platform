/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { isValidRoleName, isValidUserName } from './account-names';
import { lazy, Suspense, useEffect, useId, useMemo, useRef, useState, type FormEvent, type ReactNode } from 'react';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { KeyRound, Lock, LogIn, Plus, Search, Shield, Trash2, User, Users } from 'lucide-react';
import { Button, Card, Checkbox, cn, Dialog, toast } from '@helix/ui';
import {
  adminKeys,
  useAdminSource,
  useMemberCounts,
  useMembersOf,
  useRoles,
  useRolesOf,
  useSsoSettings,
  useSsoUsers,
  useSystemRoles,
  useTokensOf,
  useSignInLocks,
  useUsers,
  useUsersEditable,
  type SsoUser,
} from '../../api/admin';
import { useSession } from '../../api/repo-context';
import { TokenList } from '../../shell/AccessTokensDialog';
import { formatDateTime } from '../files/format';
import { QueryError } from '../files/QueryError';
import { usePluginAdminPanels } from '../../api/plugin-menu';
import { entryState, useConsoleExtensions } from '../../api/plugin-extensions';
import { LeaveMailDialog, MailTab, useMailDirty } from './MailTab';
import { PdiStatusTab } from './PdiStatusTab';
import { PipelineSettingsCard } from './PipelineSettingsCard';
import { PermissionsTab } from './PermissionsTab';
import { PluginPanelTab } from './PluginPanelTab';
import { DriversPage, PluginsTab, TokensPage } from './PluginsTab';
import { PortalPlugins } from './PortalPlugins';
import { ClusterWarnings, useClusterDanger } from './ClusterWarnings';
import { AdminNav } from './AdminNav';
import { adminPages, pageOf, type PageId } from './admin-pages';
import { AiProvidersPage, ConnectionsPage, StoragePage } from './DataSettingsPages';
import { askToLeaveAdminPanel } from '../../compat/plugin-state';
import { MaintenancePage } from './MaintenancePage';
import { useSamplePackages } from './SampleUsersDialog';
import { LicensePage } from './LicensePage';
import { SsoTab } from './SsoTab';
import { useEngines } from '../../api/engines';
import { useHidden, useRefreshHidden } from '../../api/hidden';
import { missingForPage } from './admin-permissions';
import { NeedsPermission } from './NeedsPermission';
import { EngineMissing } from '../files/EngineMissing';
import { loadTexts, t } from '../../i18n';

// CWBA-1020: the audit trail's page is loaded only when it is opened
const AuditPage = lazy(() => import('./AuditPage'));
// CWBA-1489: Administration › Branding, with its own texts
const BrandingPage = lazy(() => Promise.all([import('./branding/BrandingPage'), loadTexts('branding')]).then(([m]) => m));

/**
 * Administration (CWBA-786): grouped pages, one job each: People & access, Data & pipelines, Server and Plugins, with
 * the panels plugins add (such as Tray) and, with the SSO plugin, single sign-on. From 1024 px the pages are a side
 * list, below that a page picker; Find a setting searches their names.
 */
/** What the console's address says about Administration: the open page, and the place inside a plugin's panel. */
export interface AdminAddress {
  tab?: string;
  at?: string;
}

/**
 * `address` says where to start; from then on the page decides and reports through `onAddress`, so leaving a page always
 * goes through the questions below (unsaved mail settings, a plugin's own).
 */
export function AdminPage({ address = {}, onAddress }: { address?: AdminAddress; onAddress?: (address: AdminAddress) => void }) {
  const [page, setPageOnly] = useState<PageId>(pageOf(address.tab));
  const [at, setAt] = useState(address.at ?? '');
  // Find a setting: the card to show once its page is open
  const [card, setCard] = useState<string | null>(null);
  const content = useRef<HTMLElement>(null);
  const setPage = (next: PageId) => {
    setPageOnly(next);
    setAt('');
  };
  useEffect(() => {
    const next: AdminAddress = { ...(page === 'users' ? {} : { tab: page }), ...(page.startsWith('plugin:') && at ? { at } : {}) };
    if (next.tab !== address.tab || next.at !== address.at) onAddress?.(next);
  }, [page, at, address.tab, address.at, onAddress]);
  // MAIL-05: leaving the Mail server page with unsaved changes asks first.
  const [leavingFor, setLeavingFor] = useState<PageId | null>(null);
  // The Single sign-on page appears when an installed plugin declares it (CWBA-590: helix-sso's plugin.xml) and its
  // settings answer; removing the plugin removes the page.
  const extensions = useConsoleExtensions();
  const ssoTab = extensions.data?.adminTabs.find((x) => x.view === 'sso');
  // asked only when helix-sso declares its page, so a server without it sees no 404 (CWBA-844)
  const sso = useSsoSettings(!!ssoTab);
  const showSso = !!ssoTab && entryState(ssoTab.plugin) === 'open' && !!sso.data;
  // without helix-sso its settings are never asked, so they don't count as loading
  const ssoLoading = extensions.isPending || (!!ssoTab && sso.isPending);
  // Panels from plugins' admin overlays, e.g. the helix-tray plugin's Tray.
  const pluginPanels = usePluginAdminPanels();
  // CWBA-1131: a plugin's panel whose menu entry or tab the user may not see is left out (the server refuses it too)
  const hidden = useHidden();
  const panels = useMemo(
    () => (pluginPanels.data ?? []).filter((p) => !(p.overlay && hidden.menu(p.overlay)) && !hidden.adminTab(p.id)),
    [pluginPanels.data, hidden],
  );
  const source = useAdminSource();
  const { editable: usersEditable } = useUsersEditable();
  const sampleUsers = (useSamplePackages(usersEditable).data?.length ?? 0) > 0;
  const danger = useClusterDanger();
  // CWBA-1034: PDI status and the Transformations card need the Pipelines engine
  const pipelines = useEngines().state('pipelines').runtime;
  const pages = useMemo(
    () =>
      adminPages({ panels, sso: showSso, drivers: !!source.connectorDrivers, usersEditable, sampleUsers, pipelines }).filter((p) => !hidden.adminTab(p.id)),
    [panels, showSso, source.connectorDrivers, usersEditable, sampleUsers, pipelines, hidden],
  );
  // CWBA-169: PDI status points to Tray's own page for runs on Tray workers
  const trayPanel = panels.find((p) => /helix-tray/.test(p.id) || /\/helix-tray\//.test(p.url));
  const panelOf = (id: PageId) => (id.startsWith('plugin:') ? panels.find((p) => `plugin:${p.id}` === id) : undefined);
  const entry = pages.find((p) => p.id === page);
  // CWBA-1231: pages that need a permission the user lacks stay listed with a lock, and ask the server nothing
  const permissions = useSession().data?.permissions;
  const locked = useMemo(() => pages.filter((p) => missingForPage(permissions, p.id).length > 0).map((p) => p.id), [pages, permissions]);
  const missingHere = missingForPage(permissions, page);
  const open = (next: PageId, wanted?: string) => {
    setCard(wanted ?? null);
    // A plugin panel that registered (mantle_registerSysAdminPanel) may keep the user, e.g. with unsaved changes.
    if (next === page) return;
    if (page === 'mail' && useMailDirty.getState().dirty) return setLeavingFor(next);
    if (!page.startsWith('plugin:')) return setPage(next);
    void askToLeaveAdminPanel(page.slice('plugin:'.length)).then((ok) => ok && setPage(next));
  };
  // Find a setting: show the card asked for, once its page has drawn it
  useEffect(() => {
    if (!card) return;
    const heading = [...(content.current?.querySelectorAll('h2') ?? [])].find((h) => h.textContent?.trim() === card);
    if (!heading) return;
    heading.setAttribute('tabindex', '-1');
    heading.scrollIntoView?.({ block: 'start' });
    heading.focus();
    setCard(null);
  });
  return (
    <div className="flex flex-col gap-5 pt-1">
      <h1 className="m-0 text-[28px] font-extrabold tracking-[-0.02em]">{t('admin.title')}</h1>
      <div className="flex flex-col gap-5 lg:flex-row lg:items-start lg:gap-7">
        <AdminNav pages={pages} current={page} attention={danger ? ['pdi'] : []} locked={locked} onOpen={open} />
        <section ref={content} aria-label={entry?.label ?? t('admin.title')} className="min-w-0 flex-1">
          {missingHere.length > 0 ? (
            <NeedsPermission missing={missingHere} />
          ) : panelOf(page) ? (
            <PluginPanelTab key={page} panel={panelOf(page)!} at={at} onAt={setAt} />
          ) : page.startsWith('plugin:') ? (
            // From an address: the panel isn't known yet, or its plugin isn't installed.
            <p role={pluginPanels.isPending ? 'status' : 'alert'} className="m-0 text-fg-muted">
              {pluginPanels.isPending ? t('common.loading') : t('shell.plugins.notFoundTitle')}
            </p>
          ) : page === 'users' ? (
            <UsersTab />
          ) : page === 'roles' ? (
            <RolesTab />
          ) : page === 'permissions' ? (
            <PermissionsTab />
          ) : page === 'tokens' ? (
            <TokensPage />
          ) : page === 'audit' ? (
            <Suspense
              fallback={
                <p role="status" className="m-0 text-fg-muted">
                  {t('common.loading')}
                </p>
              }
            >
              <AuditPage />
            </Suspense>
          ) : page === 'pdi' && !pipelines ? (
            <EngineMissing engine="pipelines" isAdministrator />
          ) : page === 'pdi' ? (
            <div className="flex flex-col gap-5">
              <ClusterWarnings />
              <PdiStatusTab onOpenTray={trayPanel ? () => setPage(`plugin:${trayPanel.id}`) : undefined} />
              <PipelineSettingsCard />
            </div>
          ) : page === 'connections' ? (
            <ConnectionsPage />
          ) : page === 'storage' ? (
            <StoragePage />
          ) : page === 'ai-providers' ? (
            <AiProvidersPage />
          ) : page === 'drivers' ? (
            <DriversPage onOpenPlugins={() => setPage('plugins')} />
          ) : page === 'license' ? (
            <LicensePage />
          ) : page === 'branding' ? (
            <Suspense
              fallback={
                <p role="status" className="m-0 text-fg-muted">
                  {t('common.loading')}
                </p>
              }
            >
              <BrandingPage />
            </Suspense>
          ) : page === 'maintenance' ? (
            <MaintenancePage usersEditable={usersEditable} />
          ) : page === 'plugins' ? (
            <PluginsTab onOpenCatalog={() => setPage('catalog')} />
          ) : page === 'catalog' ? (
            <PortalPlugins />
          ) : page === 'sso' ? (
            showSso ? (
              <SsoTab />
            ) : (
              // From an address: not known yet, or no installed plugin declares it.
              <p role={ssoLoading ? 'status' : 'alert'} className="m-0 text-fg-muted">
                {ssoLoading ? t('common.loading') : t('shell.plugins.notFoundTitle')}
              </p>
            )
          ) : (
            <MailTab />
          )}
        </section>
      </div>
      <LeaveMailDialog
        open={leavingFor !== null}
        onStay={() => setLeavingFor(null)}
        onLeave={() => {
          useMailDirty.setState({ dirty: false });
          setPage(leavingFor!);
          setLeavingFor(null);
        }}
      />
    </div>
  );
}

function useAdminMutation<T>(fn: (vars: T) => Promise<void>, success: (vars: T) => string) {
  const queryClient = useQueryClient();
  const refreshHidden = useRefreshHidden();
  return useMutation({
    mutationFn: fn,
    // CWBA-1131: a change to roles may change what the console hides for the signed-in user
    onSuccess: (_, vars) => {
      toast(success(vars));
      void refreshHidden();
    },
    onSettled: () => queryClient.invalidateQueries({ queryKey: adminKeys.all }),
    onError: (e: Error) => toast(e.message, { tone: 'danger' }),
  });
}

function MasterList({
  label,
  icon,
  items,
  selected,
  onSelect,
  checked,
  onCheck,
  lockedReason,
  badge,
}: {
  label: string;
  icon: 'user' | 'role';
  items: string[];
  selected: string | null;
  onSelect: (item: string) => void;
  /** Ticked for a bulk action; leave out for a list without one. */
  checked?: ReadonlySet<string>;
  onCheck?: (item: string, on: boolean) => void;
  /** Why an item can't be ticked (yourself, a built-in role), or null when it can. */
  lockedReason?: (item: string) => string | null;
  badge?: (item: string) => ReactNode;
}) {
  return (
    <ul aria-label={label} className="m-0 flex list-none flex-col gap-0.5 p-0">
      {items.map((item) => {
        const locked = lockedReason?.(item) ?? null;
        return (
          <li key={item} className="flex items-center gap-1">
            {checked && onCheck && (
              <input
                type="checkbox"
                aria-label={t('admin.select', { name: item })}
                title={locked ?? undefined}
                checked={checked.has(item)}
                disabled={!!locked}
                onChange={(e) => onCheck(item, e.target.checked)}
                className="ml-1 size-6 shrink-0 accent-[var(--hx-accent)] disabled:opacity-40"
              />
            )}
            <button
              type="button"
              aria-current={item === selected ? 'true' : undefined}
              onClick={() => onSelect(item)}
              className={cn(
                'flex h-10 min-w-0 flex-1 items-center gap-2.5 rounded-[8px] px-2.5 text-left',
                item === selected ? 'bg-accent-soft font-bold text-accent' : 'hover:bg-bg',
              )}
            >
              {icon === 'user' ? <User size={15} aria-hidden="true" /> : <Users size={15} aria-hidden="true" />}
              <span className="min-w-0 flex-1 truncate">{item}</span>
              {badge?.(item)}
            </button>
          </li>
        );
      })}
    </ul>
  );
}

/** A search box over a list; `count` is how many match. */
function ListSearch({ label, value, onChange }: { label: string; value: string; onChange: (v: string) => void }) {
  return (
    <div className="relative">
      <Search size={15} aria-hidden="true" className="pointer-events-none absolute left-2.5 top-1/2 -translate-y-1/2 text-fg-muted" />
      <input
        type="search"
        data-shortcut="filter"
        aria-label={label}
        placeholder={label}
        value={value}
        onChange={(e) => onChange(e.target.value)}
        className="h-9 w-full rounded-control border border-border-strong bg-surface pl-8 pr-2.5 text-[14px] text-fg"
      />
    </div>
  );
}

const matches = (query: string) => {
  const q = query.trim().toLocaleLowerCase();
  return (name: string) => !q || name.toLocaleLowerCase().includes(q);
};

/** Ticked items, kept to those still listed. */
function useChecked(items: string[] | undefined) {
  const [checked, setChecked] = useState<ReadonlySet<string>>(new Set());
  useEffect(() => {
    if (!items) return;
    setChecked((c) => (([...c].every((x) => items.includes(x)) ? c : new Set([...c].filter((x) => items.includes(x))))));
  }, [items]);
  const set = (item: string, on: boolean) =>
    setChecked((c) => {
      const next = new Set(c);
      if (on) next.add(item);
      else next.delete(item);
      return next;
    });
  return [checked, set, () => setChecked(new Set())] as const;
}

/** USR-06: users and roles kept by LDAP or a database are changed there, not here. */
function ReadOnlyBanner({ provider }: { provider: string }) {
  return (
    <div role="status" className="flex items-start gap-2.5 rounded-[10px] border border-border bg-accent-soft px-4 py-3 text-[14px]">
      <Lock size={16} aria-hidden="true" className="mt-0.5 shrink-0 text-accent" />
      <span>{t('admin.readOnly', { provider: provider.toUpperCase() })}</span>
    </div>
  );
}

/** A bulk delete: "Delete 3 users?" with the names. */
function BulkDeleteDialog({
  open,
  names,
  title,
  description,
  action,
  onClose,
  onConfirm,
}: {
  open: boolean;
  names: string[];
  title: string;
  description: string;
  action: string;
  onClose: () => void;
  onConfirm: () => void;
}) {
  return (
    <Dialog
      open={open}
      onClose={onClose}
      title={title}
      description={description}
      actions={
        <>
          <Button size="sm" onClick={onClose}>
            {t('common.cancel')}
          </Button>
          <Button size="sm" variant="danger" onClick={onConfirm}>
            {action}
          </Button>
        </>
      }
    >
      <p className="m-0 max-h-40 overflow-auto text-[14px] text-fg-soft">{names.join(', ')}</p>
    </Dialog>
  );
}

/** An SSO user: read-only, since their roles come from the identity provider; can be removed. */
function SsoUserCard({ user }: { user: SsoUser }) {
  const source = useAdminSource();
  const [confirm, setConfirm] = useState(false);
  const remove = useAdminMutation((name: string) => source.removeSsoUser(name), (name) => t('admin.users.sso.removed', { name }));
  const tokens = useTokensOf(user.name);
  const revoke = useAdminMutation((token: { id: string; name: string }) => source.revokeToken(token.id), (token) => t('shell.tokens.revoked', { name: token.name }));
  const lastSignIn = user.lastSignIn ? formatDateTime(new Date(user.lastSignIn)) : undefined;
  return (
    <Card className="flex min-w-0 flex-[999_1_420px] flex-col gap-5 p-6">
      <div className="flex flex-wrap items-center gap-2">
        <h2 className="m-0 min-w-0 flex-1 truncate text-xl font-extrabold">{user.name}</h2>
        <Button size="sm" variant="danger-outline" icon={<Trash2 size={15} aria-hidden="true" />} onClick={() => setConfirm(true)}>
          {t('admin.users.sso.remove')}
        </Button>
      </div>
      <p className="m-0 flex items-center gap-2 text-fg-muted">
        <LogIn size={15} aria-hidden="true" />
        {t('admin.users.sso.badge', { idp: user.idp ?? '?' })}
      </p>
      <dl className="m-0 grid grid-cols-[max-content_1fr] gap-x-4 gap-y-1.5">
        <dt className="text-[13px] font-semibold text-fg-muted">{t('admin.users.sso.email')}</dt>
        <dd className="m-0">{user.email ?? t('admin.users.sso.never')}</dd>
        <dt className="text-[13px] font-semibold text-fg-muted">{t('admin.users.sso.lastSignIn')}</dt>
        <dd className="m-0">{lastSignIn ?? t('admin.users.sso.never')}</dd>
        {user.tenantId && (
          <>
            <dt className="text-[13px] font-semibold text-fg-muted">{t('admin.users.sso.tenantId')}</dt>
            <dd className="m-0 break-all">{user.tenantId}</dd>
          </>
        )}
        {user.objectId && (
          <>
            <dt className="text-[13px] font-semibold text-fg-muted">{t('admin.users.sso.objectId')}</dt>
            <dd className="m-0 break-all">{user.objectId}</dd>
          </>
        )}
      </dl>
      <section aria-label={t('admin.users.roles')} className="flex flex-col gap-2">
        <h3 className="m-0 text-[13px] font-semibold text-fg-muted">{t('admin.users.roles')}</h3>
        <ul className="m-0 flex list-none flex-wrap gap-1.5 p-0">
          {user.roles.map((role) => (
            <li key={role} className="rounded-full bg-bg px-2.5 py-1 text-[13px]">
              {role}
            </li>
          ))}
        </ul>
        <p className="m-0 text-[13px] text-fg-muted">{t('admin.users.sso.rolesHint')}</p>
      </section>
      {!!tokens.data?.length && (
        <section aria-label={t('admin.users.sso.tokens')} className="flex flex-col gap-2">
          <h3 className="m-0 text-[13px] font-semibold text-fg-muted">{t('admin.users.sso.tokens')}</h3>
          <TokenList tokens={tokens.data} onRevoke={(token) => revoke.mutate(token)} busy={revoke.isPending} />
        </section>
      )}
      <Dialog
        open={confirm}
        onClose={() => setConfirm(false)}
        title={t('admin.users.sso.removeTitle', { name: user.name })}
        description={t('admin.users.sso.removeDescription')}
        actions={
          <>
            <Button size="sm" onClick={() => setConfirm(false)}>
              {t('common.cancel')}
            </Button>
            <Button size="sm" variant="danger" onClick={() => remove.mutate(user.name, { onSuccess: () => setConfirm(false) })}>
              {t('admin.users.sso.remove')}
            </Button>
          </>
        }
      />
    </Card>
  );
}


function UsersTab() {
  const source = useAdminSource();
  const users = useUsers();
  const roles = useRoles();
  const sso = useSsoUsers();
  const me = useSession().data?.userName ?? null;
  const { editable, provider } = useUsersEditable();
  const [query, setQuery] = useState('');
  const [selected, setSelected] = useState<string | null>(null);
  // An SSO user (Helix SSO plugin) shown instead of the selected local user.
  const [ssoSelected, setSsoSelected] = useState<string | null>(null);
  const [dialog, setDialog] = useState<'new' | 'delete' | 'bulk' | 'password' | null>(null);
  const [checked, check, clearChecked] = useChecked(users.data);
  const userRoles = useRolesOf(ssoSelected ? null : selected);
  const ssoUser = sso.data?.find((u) => u.name === ssoSelected) ?? null;
  const shown = useMemo(() => users.data?.filter(matches(query)) ?? [], [users.data, query]);
  const ssoShown = useMemo(() => sso.data?.filter((u) => matches(query)(u.name)) ?? [], [sso.data, query]);
  const notYou = (name: string) => (name === me ? t('admin.users.notYourself') : null);

  useEffect(() => {
    if (ssoSelected) return;
    if (users.data && (!selected || !users.data.includes(selected))) setSelected(users.data[0] ?? null);
  }, [users.data, selected, ssoSelected]);
  useEffect(() => {
    if (ssoSelected && sso.data && !sso.data.some((u) => u.name === ssoSelected)) setSsoSelected(null);
  }, [sso.data, ssoSelected]);

  const toggleRole = useAdminMutation(
    ({ role, on }: { role: string; on: boolean }) => (on ? source.assignRoles(selected!, [role]) : source.removeRoles(selected!, [role])),
    ({ role, on }) => t(on ? 'admin.users.gaveRole' : 'admin.users.removedRole', { user: selected ?? '', role }),
  );
  const create = useAdminMutation(
    async ({ name, password, roles: chosen }: { name: string; password: string; roles: string[] }) => {
      await source.createUser(name, password);
      if (chosen.length) await source.assignRoles(name, chosen);
    },
    ({ name }) => t('admin.users.created', { name }),
  );
  const remove = useAdminMutation(
    (names: string[]) => source.deleteUsers(names),
    (names) => (names.length === 1 ? t('admin.users.deleted', { name: names[0]! }) : t('admin.users.deletedMany', { count: names.length })),
  );
  const password = useAdminMutation(
    ({ pw, adminPw }: { pw: string; adminPw: string }) => source.setPassword(selected!, pw, adminPw),
    () => t('admin.users.passwordChanged', { name: selected ?? '' }),
  );
  // CWBA-1105: password sign-ins locked after failed attempts, and Unlock
  const locks = useSignInLocks();
  const unlock = useAdminMutation(
    (lock: { name: string } | { address: string }) => source.unlockSignIn!(lock),
    (lock) => ('name' in lock ? t('admin.users.unlocked', { name: lock.name }) : t('admin.users.unlockedAddress', { address: lock.address })),
  );
  const until = (iso: string) => formatDateTime(new Date(iso)) ?? iso;
  const lockOf = (name: string) => locks.data?.accounts.find((a) => a.name === name.trim().toLowerCase()) ?? null;
  const selectedLock = selected ? lockOf(selected) : null;

  if (users.isError) return <QueryError error={users.error} onRetry={() => void users.refetch()} />;

  return (
    <div className="flex flex-col gap-4">
      {!editable && provider && <ReadOnlyBanner provider={provider} />}
      <div className="flex flex-wrap items-start gap-5">
        <Card className="flex max-w-full flex-[1_1_220px] flex-col gap-2 p-3 md:max-w-[300px]">
          {editable && (
            <div className="flex flex-wrap gap-2">
              <Button size="sm" variant="primary" icon={<Plus size={15} aria-hidden="true" />} onClick={() => setDialog('new')}>
                {t('admin.users.new')}
              </Button>
              {checked.size > 0 && (
                <Button size="sm" variant="danger-outline" icon={<Trash2 size={15} aria-hidden="true" />} onClick={() => setDialog('bulk')}>
                  {t('admin.deleteChecked', { count: checked.size })}
                </Button>
              )}
            </div>
          )}
          <ListSearch label={t('admin.users.search')} value={query} onChange={setQuery} />
          {users.isPending ? (
            <p className="m-0 p-2 text-fg-muted">{t('common.loading')}</p>
          ) : (
            <MasterList
              label={t('admin.users.list')}
              icon="user"
              items={shown}
              selected={ssoSelected ? null : selected}
              onSelect={(name) => {
                setSsoSelected(null);
                setSelected(name);
              }}
              checked={editable ? checked : undefined}
              onCheck={check}
              lockedReason={notYou}
            />
          )}
          {!users.isPending && !shown.length && !ssoShown.length && <p className="m-0 p-2 text-[13px] text-fg-muted">{t('admin.noMatch')}</p>}
          {!!ssoShown.length && (
            <>
              <p className="m-0 mt-2 px-2.5 text-[13px] font-semibold text-fg-muted">{t('admin.users.sso.list')}</p>
              <MasterList label={t('admin.users.sso.list')} icon="user" items={ssoShown.map((u) => u.name)} selected={ssoSelected} onSelect={setSsoSelected} />
            </>
          )}
        </Card>

        {ssoUser && <SsoUserCard user={ssoUser} />}

        {selected && !ssoUser && (
          <Card className="flex min-w-0 flex-[999_1_420px] flex-col gap-5 p-6">
            <div className="flex flex-col gap-2">
              <div className="flex flex-wrap items-center gap-2">
                <h2 className="m-0 min-w-0 flex-1 truncate text-xl font-extrabold">{selected}</h2>
                {editable && (
                  <>
                    <Button size="sm" icon={<KeyRound size={15} aria-hidden="true" />} onClick={() => setDialog('password')}>
                      {t('admin.dialog.changePassword')}
                    </Button>
                    <Button
                      size="sm"
                      variant="danger-outline"
                      icon={<Trash2 size={15} aria-hidden="true" />}
                      aria-disabled={selected === me}
                      title={notYou(selected) ?? undefined}
                      onClick={() => selected !== me && setDialog('delete')}
                    >
                      {t('admin.users.delete')}
                    </Button>
                  </>
                )}
              </div>
              {selectedLock && (
                <div role="status" className="flex flex-wrap items-center gap-2 rounded-control bg-warning-bg px-3 py-2 text-[13.5px] text-warning-fg">
                  <Lock size={15} aria-hidden="true" />
                  <span className="min-w-0 flex-1">{t('admin.users.lockedUntil', { time: until(selectedLock.until) })}</span>
                  <Button size="sm" disabled={unlock.isPending} onClick={() => unlock.mutate({ name: selectedLock.name })}>
                    {t('admin.users.unlock')}
                  </Button>
                </div>
              )}
              {!!userRoles.data?.length && (
                <ul aria-label={t('admin.users.hasRoles')} className="m-0 flex list-none flex-wrap gap-1.5 p-0">
                  {userRoles.data.map((r) => (
                    <li key={r} className="rounded-full bg-accent-soft px-2.5 py-0.5 text-[12.5px] font-semibold text-accent">
                      {r}
                    </li>
                  ))}
                </ul>
              )}
            </div>
            <fieldset className="m-0 flex flex-col gap-2.5 border-0 p-0" disabled={!editable}>
              <legend className="mb-2.5 p-0 text-[13px] font-semibold text-fg-muted">{t('admin.users.roles')}</legend>
              {userRoles.isPending || roles.isPending ? (
                <p className="m-0 text-fg-muted">{t('admin.users.loadingRoles')}</p>
              ) : (
                roles.data?.map((role) => (
                  <Checkbox
                    key={role}
                    label={role}
                    checked={userRoles.data?.includes(role) ?? false}
                    disabled={!editable || toggleRole.isPending}
                    onChange={(on) => toggleRole.mutate({ role, on })}
                  />
                ))
              )}
            </fieldset>
          </Card>
        )}
      </div>

      {!!locks.data?.addresses.length && (
        <Card className="flex flex-col gap-2 p-4">
          <h2 className="m-0 text-[15px] font-bold">{t('admin.users.lockedAddresses')}</h2>
          <ul className="m-0 flex list-none flex-col gap-1.5 p-0">
            {locks.data.addresses.map((a) => (
              <li key={a.address} className="flex flex-wrap items-center gap-2 text-[13.5px]">
                <span className="min-w-0 flex-1">{t('admin.users.lockedAddress', { address: a.address, time: until(a.until) })}</span>
                <Button size="sm" aria-label={t('admin.users.unlockAddress', { address: a.address })} disabled={unlock.isPending} onClick={() => unlock.mutate({ address: a.address })}>
                  {t('admin.users.unlock')}
                </Button>
              </li>
            ))}
          </ul>
        </Card>
      )}

      <NewNameDialog
        open={dialog === 'new'}
        title={t('admin.users.new')}
        nameLabel={t('admin.users.nameLabel')}
        nameMissing={t('admin.users.enterName')}
        nameRule={(name) => (isValidUserName(name) ? null : t('admin.users.nameRule'))}
        withPassword
        choices={{ legend: t('admin.users.roles'), items: roles.data ?? [] }}
        onClose={() => setDialog(null)}
        onSubmit={(name, pw, chosen) => create.mutateAsync({ name, password: pw ?? '', roles: chosen }).then(() => setSelected(name))}
      />
      <Dialog
        open={dialog === 'delete'}
        onClose={() => setDialog(null)}
        title={t('admin.users.deleteTitle', { name: selected ?? '' })}
        description={t('admin.users.deleteDescription')}
        actions={
          <>
            <Button size="sm" onClick={() => setDialog(null)}>
              {t('common.cancel')}
            </Button>
            <Button size="sm" variant="danger" onClick={() => selected && remove.mutate([selected], { onSuccess: () => setDialog(null) })}>
              {t('admin.users.delete')}
            </Button>
          </>
        }
      />
      <BulkDeleteDialog
        open={dialog === 'bulk'}
        names={[...checked].sort()}
        title={t('admin.users.deleteManyTitle', { count: checked.size })}
        description={t('admin.users.deleteDescription')}
        action={t('admin.deleteChecked', { count: checked.size })}
        onClose={() => setDialog(null)}
        onConfirm={() =>
          remove.mutate([...checked].filter((n) => n !== me), {
            onSuccess: () => {
              clearChecked();
              setDialog(null);
            },
          })
        }
      />
      <PasswordDialog
        open={dialog === 'password'}
        user={selected ?? ''}
        onClose={() => setDialog(null)}
        onSubmit={(pw, adminPw) => password.mutateAsync({ pw, adminPw })}
      />
    </div>
  );
}

function RolesTab() {
  const source = useAdminSource();
  const roles = useRoles();
  const users = useUsers();
  const builtIn = useSystemRoles().data ?? [];
  const { editable, provider } = useUsersEditable();
  const [query, setQuery] = useState('');
  const [selected, setSelected] = useState<string | null>(null);
  const [dialog, setDialog] = useState<'new' | 'delete' | 'bulk' | null>(null);
  const [checked, check, clearChecked] = useChecked(roles.data);
  const members = useMembersOf(selected);
  const counts = useMemberCounts(roles.data ?? []);
  const shown = useMemo(() => roles.data?.filter(matches(query)) ?? [], [roles.data, query]);
  const lockedReason = (role: string) => (builtIn.includes(role) ? t('admin.roles.builtIn') : null);

  useEffect(() => {
    if (roles.data && (!selected || !roles.data.includes(selected))) setSelected(roles.data[0] ?? null);
  }, [roles.data, selected]);

  const toggleMember = useAdminMutation(
    ({ user, on }: { user: string; on: boolean }) => (on ? source.assignRoles(user, [selected!]) : source.removeRoles(user, [selected!])),
    ({ user, on }) => t(on ? 'admin.roles.added' : 'admin.roles.removed', { user, role: selected ?? '' }),
  );
  const create = useAdminMutation(
    async ({ name, members: chosen }: { name: string; members: string[] }) => {
      await source.createRole(name);
      for (const user of chosen) await source.assignRoles(user, [name]);
    },
    ({ name }) => t('admin.roles.created', { name }),
  );
  const remove = useAdminMutation(
    (names: string[]) => source.deleteRoles(names),
    (names) => (names.length === 1 ? t('admin.roles.deleted', { name: names[0]! }) : t('admin.roles.deletedMany', { count: names.length })),
  );

  if (roles.isError) return <QueryError error={roles.error} onRetry={() => void roles.refetch()} />;
  const selectedLocked = selected ? lockedReason(selected) : null;

  return (
    <div className="flex flex-col gap-4">
      {!editable && provider && <ReadOnlyBanner provider={provider} />}
      <div className="flex flex-wrap items-start gap-5">
        <Card className="flex max-w-full flex-[1_1_220px] flex-col gap-2 p-3 md:max-w-[300px]">
          {editable && (
            <div className="flex flex-wrap gap-2">
              <Button size="sm" variant="primary" icon={<Plus size={15} aria-hidden="true" />} onClick={() => setDialog('new')}>
                {t('admin.roles.new')}
              </Button>
              {checked.size > 0 && (
                <Button size="sm" variant="danger-outline" icon={<Trash2 size={15} aria-hidden="true" />} onClick={() => setDialog('bulk')}>
                  {t('admin.deleteChecked', { count: checked.size })}
                </Button>
              )}
            </div>
          )}
          <ListSearch label={t('admin.roles.search')} value={query} onChange={setQuery} />
          {roles.isPending ? (
            <p className="m-0 p-2 text-fg-muted">{t('common.loading')}</p>
          ) : (
            <MasterList
              label={t('admin.roles.list')}
              icon="role"
              items={shown}
              selected={selected}
              onSelect={setSelected}
              checked={editable ? checked : undefined}
              onCheck={check}
              lockedReason={lockedReason}
              badge={(role) => {
                const n = counts.get(role);
                return n === undefined ? null : (
                  <span title={t('admin.roles.memberCount', { count: n })} className="shrink-0 rounded-full bg-bg px-2 text-[12px] font-semibold tabular-nums text-fg-muted">
                    <span aria-hidden="true">{n}</span>
                    <span className="sr-only">, {t('admin.roles.memberCount', { count: n })}</span>
                  </span>
                );
              }}
            />
          )}
          {!roles.isPending && !shown.length && <p className="m-0 p-2 text-[13px] text-fg-muted">{t('admin.noMatch')}</p>}
        </Card>

        {selected && (
          <Card className="flex min-w-0 flex-[999_1_420px] flex-col gap-5 p-6">
            <div className="flex flex-wrap items-center gap-2">
              <h2 className="m-0 flex min-w-0 flex-1 items-center gap-2 truncate text-xl font-extrabold">
                {selected === 'Administrator' && <Shield size={18} className="text-accent" aria-hidden="true" />}
                {selected}
              </h2>
              {selectedLocked && (
                <span className="flex items-center gap-1.5 text-[13px] font-semibold text-fg-muted">
                  <Lock size={14} aria-hidden="true" />
                  {selectedLocked}
                </span>
              )}
              {editable && !selectedLocked && (
                <Button size="sm" variant="danger-outline" icon={<Trash2 size={15} aria-hidden="true" />} onClick={() => setDialog('delete')}>
                  {t('admin.roles.delete')}
                </Button>
              )}
            </div>
            <fieldset className="m-0 flex flex-col gap-2.5 border-0 p-0" disabled={!editable}>
              <legend className="mb-2.5 p-0 text-[13px] font-semibold text-fg-muted">{t('admin.roles.members')}</legend>
              {members.isPending || users.isPending ? (
                <p className="m-0 text-fg-muted">{t('admin.roles.loadingMembers')}</p>
              ) : (
                users.data?.map((user) => (
                  <Checkbox
                    key={user}
                    label={user}
                    checked={members.data?.includes(user) ?? false}
                    disabled={!editable || toggleMember.isPending}
                    onChange={(on) => toggleMember.mutate({ user, on })}
                  />
                ))
              )}
            </fieldset>
          </Card>
        )}
      </div>

      <NewNameDialog
        open={dialog === 'new'}
        title={t('admin.roles.new')}
        nameLabel={t('admin.roles.nameLabel')}
        nameMissing={t('admin.roles.enterName')}
        nameRule={(name) => (isValidRoleName(name) ? null : t('admin.roles.nameRule'))}
        choices={{ legend: t('admin.roles.members'), items: users.data ?? [] }}
        onClose={() => setDialog(null)}
        onSubmit={(name, _pw, chosen) => create.mutateAsync({ name, members: chosen }).then(() => setSelected(name))}
      />
      <Dialog
        open={dialog === 'delete'}
        onClose={() => setDialog(null)}
        title={t('admin.roles.deleteTitle', { name: selected ?? '' })}
        description={t('admin.roles.deleteDescription')}
        actions={
          <>
            <Button size="sm" onClick={() => setDialog(null)}>
              {t('common.cancel')}
            </Button>
            <Button size="sm" variant="danger" onClick={() => selected && remove.mutate([selected], { onSuccess: () => setDialog(null) })}>
              {t('admin.roles.delete')}
            </Button>
          </>
        }
      />
      <BulkDeleteDialog
        open={dialog === 'bulk'}
        names={[...checked].sort()}
        title={t('admin.roles.deleteManyTitle', { count: checked.size })}
        description={t('admin.roles.deleteDescription')}
        action={t('admin.deleteChecked', { count: checked.size })}
        onClose={() => setDialog(null)}
        onConfirm={() =>
          remove.mutate([...checked].filter((r) => !builtIn.includes(r)), {
            onSuccess: () => {
              clearChecked();
              setDialog(null);
            },
          })
        }
      />
    </div>
  );
}

function Field({
  label,
  type = 'text',
  value,
  onChange,
  autoComplete,
  error,
  field,
}: {
  label: string;
  type?: string;
  value: string;
  onChange: (v: string) => void;
  autoComplete?: string;
  /** what is wrong with this field, said under it (CWBA-785) */
  error?: string | null;
  /** names the field, so the dialog can put the cursor in it */
  field?: string;
}) {
  const id = useId();
  const errorId = `${id}-error`;
  return (
    <div className="flex flex-col gap-1.5">
      <label htmlFor={id} className="text-[13px] font-semibold text-fg-soft">
        {label}
      </label>
      <input
        id={id}
        type={type}
        value={value}
        autoComplete={autoComplete}
        data-field={field}
        aria-invalid={error ? true : undefined}
        aria-describedby={error ? errorId : undefined}
        onChange={(e) => onChange(e.target.value)}
        className={cn('h-10 rounded-control border bg-surface px-3 text-fg', error ? 'border-danger-fg' : 'border-border-strong')}
      />
      {error && (
        <p id={errorId} className="m-0 text-[12.5px] font-semibold text-danger-fg">
          {error}
        </p>
      )}
    </div>
  );
}

function NewNameDialog({
  open,
  title,
  nameLabel,
  nameMissing,
  nameRule,
  withPassword,
  choices,
  onClose,
  onSubmit,
}: {
  open: boolean;
  title: string;
  nameLabel: string;
  /** Shown while the name is empty. */
  nameMissing: string;
  /** What is wrong with a typed name (the trimmed name), or null (CWBA-951). */
  nameRule?: (name: string) => string | null;
  withPassword?: boolean;
  /** A checklist to start with: roles for a new user, members for a new role. */
  choices?: { legend: string; items: string[] };
  onClose: () => void;
  onSubmit: (name: string, password: string | undefined, chosen: string[]) => Promise<unknown>;
}) {
  const [name, setName] = useState('');
  const [chosen, setChosen] = useState<string[]>([]);
  const [pw, setPw] = useState('');
  const [confirm, setConfirm] = useState('');
  const [busy, setBusy] = useState(false);
  // set once Create was pressed with something missing (CWBA-785)
  const [tried, setTried] = useState(false);
  const formRef = useRef<HTMLFormElement>(null);
  const formId = useId();
  useEffect(() => {
    if (open) {
      setName('');
      setPw('');
      setConfirm('');
      setChosen([]);
      setTried(false);
    }
  }, [open]);

  const nameProblem = nameRule && name.trim() ? nameRule(name.trim()) : null;
  const problem = !name.trim()
    ? nameMissing
    : nameProblem
      ? nameProblem
      : withPassword && !pw
      ? t('admin.dialog.enterPassword')
      : withPassword && pw !== confirm
        ? t('admin.dialog.mismatch')
        : null;
  // Where the problem is: said under that field (the mismatch as soon as both are typed), and the cursor goes there on Create (CWBA-785, AD3).
  const problemField = !name.trim() || nameProblem ? 'name' : withPassword && !pw ? 'password' : withPassword && pw !== confirm ? 'confirm' : null;
  const errorAt = (field: string) =>
    problemField === field && (tried || (field === 'confirm' && confirm !== '') || (field === 'name' && !!nameProblem)) ? problem : null;

  async function submit(e: FormEvent) {
    e.preventDefault();
    if (problem) {
      setTried(true);
      formRef.current?.querySelector<HTMLInputElement>(`[data-field="${problemField}"]`)?.focus();
      return;
    }
    if (busy) return;
    setBusy(true);
    try {
      await onSubmit(name.trim(), withPassword ? pw : undefined, chosen);
      onClose();
    } catch {
      // The toast already says why; keep the dialog open to fix it.
    } finally {
      setBusy(false);
    }
  }

  return (
    <Dialog
      open={open}
      onClose={onClose}
      title={title}
      actions={
        <>
          <Button size="sm" onClick={onClose}>
            {t('common.cancel')}
          </Button>
          <Button size="sm" variant="primary" type="submit" form={formId} aria-disabled={!!problem || busy} title={problem ?? undefined}>
            {t('admin.dialog.create')}
          </Button>
        </>
      }
    >
      <form id={formId} ref={formRef} onSubmit={submit} className="flex flex-col gap-3">
        <Field label={nameLabel} value={name} onChange={setName} autoComplete="off" field="name" error={errorAt('name')} />
        {withPassword && (
          <>
            <Field label={t('admin.dialog.password')} type="password" value={pw} onChange={setPw} autoComplete="new-password" field="password" error={errorAt('password')} />
            <Field
              label={t('admin.dialog.confirmPassword')}
              type="password"
              value={confirm}
              onChange={setConfirm}
              autoComplete="new-password"
              field="confirm"
              error={errorAt('confirm')}
            />
          </>
        )}
        {!!choices?.items.length && (
          <fieldset className="m-0 flex max-h-56 flex-col gap-2 overflow-auto border-0 p-0">
            <legend className="mb-2 p-0 text-[13px] font-semibold text-fg-soft">{choices.legend}</legend>
            {choices.items.map((item) => (
              <Checkbox
                key={item}
                label={item}
                checked={chosen.includes(item)}
                onChange={(on) => setChosen((c) => (on ? [...c, item] : c.filter((x) => x !== item)))}
              />
            ))}
          </fieldset>
        )}
      </form>
    </Dialog>
  );
}

function PasswordDialog({
  open,
  user,
  onClose,
  onSubmit,
}: {
  open: boolean;
  user: string;
  onClose: () => void;
  onSubmit: (password: string, administratorPassword: string) => Promise<unknown>;
}) {
  const [pw, setPw] = useState('');
  const [confirm, setConfirm] = useState('');
  const [adminPw, setAdminPw] = useState('');
  const [busy, setBusy] = useState(false);
  const formId = useId();
  useEffect(() => {
    if (open) {
      setPw('');
      setConfirm('');
      setAdminPw('');
    }
  }, [open]);
  const problem = !pw ? t('admin.dialog.enterNewPassword') : pw !== confirm ? t('admin.dialog.mismatch') : !adminPw ? t('admin.dialog.enterYourPassword') : null;

  async function submit(e: FormEvent) {
    e.preventDefault();
    if (problem || busy) return;
    setBusy(true);
    try {
      await onSubmit(pw, adminPw);
      onClose();
    } catch {
      // Toast explains (e.g. wrong administrator password).
    } finally {
      setBusy(false);
    }
  }

  return (
    <Dialog
      open={open}
      onClose={onClose}
      title={t('admin.dialog.passwordTitle', { name: user })}
      description={t('admin.dialog.passwordDescription')}
      actions={
        <>
          <Button size="sm" onClick={onClose}>
            {t('common.cancel')}
          </Button>
          <Button size="sm" variant="primary" type="submit" form={formId} aria-disabled={!!problem || busy} title={problem ?? undefined}>
            {t('admin.dialog.changePassword')}
          </Button>
        </>
      }
    >
      <form id={formId} onSubmit={submit} className="flex flex-col gap-3">
        <Field label={t('admin.dialog.newPassword')} type="password" value={pw} onChange={setPw} autoComplete="new-password" />
        <Field label={t('admin.dialog.confirmNewPassword')} type="password" value={confirm} onChange={setConfirm} autoComplete="new-password" />
        <Field label={t('admin.dialog.yourPassword')} type="password" value={adminPw} onChange={setAdminPw} autoComplete="current-password" />
      </form>
    </Dialog>
  );
}
