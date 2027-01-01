/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useId, useState, type FormEvent } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Button, Card, Checkbox, toast } from '@helix/ui';
import { adminKeys, useAdminSource } from '../../api/admin';
import { MirrorProblemError, PluginRefusedError, PortalNotLinkedError, type PluginActions, type PortalOffer } from '../../api/plugin-manager';
import { SignInCheckDialog, errorText } from './PluginsTab';
import { stagedText } from './plugin-change-text';
import { t } from '../../i18n';

const field = 'h-10 rounded-control border border-border-strong bg-surface px-3 text-fg';
export const portalKeys = {
  link: ['admin', 'portal-link'] as const,
  offers: (beta: boolean) => ['admin', 'portal-offers', beta] as const,
};

const size = (bytes: number | null) => (bytes == null ? '' : bytes >= 1_048_576 ? `${(bytes / 1_048_576).toFixed(1)} MB` : `${Math.max(1, Math.round(bytes / 1024))} KB`);

/** The portal's catalog of this server (CWBA-588), shared by this page and the warning on Installed plugins. */
export function usePortalOffers(actions: PluginActions, beta: boolean, enabled = true) {
  return useQuery({
    queryKey: portalKeys.offers(beta),
    queryFn: () => actions.portalOffers(beta),
    enabled,
    staleTime: 60_000,
    retry: false,
  });
}

/**
 * Warnings for installed versions the portal's catalog marks withdrawn (CWBA-588), on Installed plugins. Nothing
 * when the server isn't linked, the catalog can't be read, or nothing is withdrawn.
 */
export function WithdrawnWarnings({ actions, nameOf, onOpenCatalog }: { actions: PluginActions; nameOf: (id: string) => string; onOpenCatalog?: () => void }) {
  // the catalog is read only for a linked server or one with a catalog mirror, so another asks nothing
  const link = useQuery({ queryKey: portalKeys.link, queryFn: () => actions.portalLink(), staleTime: 60_000 });
  const offers = usePortalOffers(actions, false, link.data?.linked === true || !!link.data?.mirror);
  const withdrawn = offers.data?.withdrawn ?? [];
  if (withdrawn.length === 0) return null;
  return (
    <section role="alert" aria-label={t('admin.plugins.portal.withdrawnTitle')} className="rounded-control bg-danger-bg px-3.5 py-2.5 text-danger-fg">
      <p className="m-0 font-semibold">{t('admin.plugins.portal.withdrawnTitle')}</p>
      <ul className="m-0 mt-1 list-disc pl-5 text-[13.5px]">
        {withdrawn.map((w) => (
          <li key={`${w.id}@${w.version}`}>
            {t('admin.plugins.portal.withdrawnLine', { name: nameOf(w.id), version: w.version, reason: w.reason ?? t('admin.plugins.portal.noReason') })}
          </li>
        ))}
      </ul>
      {onOpenCatalog && (
        <Button size="sm" variant="ghost" className="mt-2" onClick={onOpenCatalog}>
          {t('admin.plugins.portal.openCatalog')}
        </Button>
      )}
    </section>
  );
}

/**
 * Administration > Plugins from the portal (CWBA-588): link the server to the license portal once, with a server link
 * token, then install plugins and updates this server can run. Each goes through the same staged path as a package
 * file and applies at the next start. A server without internet keeps using Install or upgrade… with files.
 */
export function PortalPlugins() {
  const actions = useAdminSource().pluginActions;
  const queryClient = useQueryClient();
  const link = useQuery({ queryKey: portalKeys.link, queryFn: () => actions.portalLink() });
  const [beta, setBeta] = useState(false);
  const linked = link.data?.linked === true;
  // CWBA-568: a catalog mirror (set in plugin-manager.properties) is read instead of the portal, with no link
  const mirror = link.data?.mirror ?? null;
  // CWBA-1432: a mirror address the server won't use is said once, here; the catalog isn't asked for then
  const mirrorNotAllowed = link.data?.mirrorProblem === 'NOT_ALLOWED';
  const offers = usePortalOffers(actions, beta, (linked || !!mirror) && !mirrorNotAllowed);
  const [signIn, setSignIn] = useState<PortalOffer | null>(null);
  const refresh = () => {
    void queryClient.invalidateQueries({ queryKey: portalKeys.link });
    void queryClient.invalidateQueries({ queryKey: ['admin', 'portal-offers'] });
    void queryClient.invalidateQueries({ queryKey: adminKeys.installedPlugins });
  };

  const unlink = useMutation({
    mutationFn: () => actions.unlinkPortal(),
    onSuccess: () => toast(t('admin.plugins.portal.unlinked')),
    onSettled: refresh,
    onError: (e) => toast(errorText(e), { tone: 'danger' }),
  });
  const install = useMutation({
    mutationFn: ({ offer, ticket }: { offer: PortalOffer; ticket?: string }) => actions.installFromPortal(offer.id, offer.version, beta, ticket),
    // CWBA-1236: a new connector is in use at once; the server's answer says so
    onSuccess: (result, { offer }) =>
      toast(
        stagedText({ action: offer.installed ? 'upgrade' : 'install', name: offer.name, version: offer.version ?? '' }, result, {
          install: 'admin.plugins.portal.installStaged',
          upgrade: 'admin.plugins.portal.upgradeStaged',
        }),
      ),
    onError: (e, { offer, ticket }) => {
      if (!ticket && e instanceof PluginRefusedError && e.needsSignInCheck) setSignIn(offer);
      else toast(errorText(e), { tone: 'danger' });
    },
    onSettled: refresh,
  });

  return (
    <div className="flex max-w-[960px] flex-col gap-5">
      <Card className="flex flex-col gap-3 p-[18px]">
        <div>
          <h2 className="m-0 text-[15px] font-bold">{t('admin.plugins.portal.title')}</h2>
          <p className="m-0 mt-1 text-[13.5px] text-fg-muted">{t('admin.plugins.portal.intro')}</p>
        </div>
        {link.isPending ? (
          <p className="m-0 text-fg-muted">{t('common.loading')}</p>
        ) : link.isError ? (
          <p role="alert" className="m-0 text-[13px] text-danger-fg">{errorText(link.error)}</p>
        ) : linked ? (
          <div className="flex flex-wrap items-center gap-3">
            <p className="m-0 text-[13.5px]">
              {t('admin.plugins.portal.linkedTo', { portal: link.data.portal ?? '', who: link.data.linkedBy ?? '', date: (link.data.linkedAt ?? '').slice(0, 10) })}
            </p>
            <div className="flex-1" />
            <Button size="sm" variant="ghost" aria-disabled={unlink.isPending} onClick={() => !unlink.isPending && unlink.mutate()}>
              {t('admin.plugins.portal.unlink')}
            </Button>
          </div>
        ) : (
          <LinkForm actions={actions} onLinked={refresh} />
        )}
        {mirror && mirrorNotAllowed ? (
          <p role="alert" className="m-0 text-[13px] text-danger-fg">{t('admin.plugins.portal.mirrorProblem.MIRROR_NOT_ALLOWED', { mirror })}</p>
        ) : (
          mirror && <p className="m-0 text-[13.5px]">{t('admin.plugins.portal.mirror', { mirror })}</p>
        )}
        {link.data && link.data.catalogKeys === 0 && (
          <p role="alert" className="m-0 text-[13px] text-danger-fg">{t('admin.plugins.portal.noCatalogKeys')}</p>
        )}
      </Card>

      {(linked || mirror) && !mirrorNotAllowed && (
        <Card className="flex flex-col gap-4 p-[18px]">
          <div className="flex items-center gap-3">
            <h2 className="m-0 text-[15px] font-bold">{t('admin.plugins.portal.catalogTitle')}</h2>
            <div className="flex-1" />
            <Checkbox checked={beta} onChange={setBeta} label={t('admin.plugins.portal.beta')} />
          </div>
          {offers.isPending ? (
            <p className="m-0 text-fg-muted">{t('common.loading')}</p>
          ) : offers.isError ? (
            <p role="alert" className="m-0 text-[13px] text-danger-fg">
              {offers.error instanceof PortalNotLinkedError
                ? offers.error.message
                : offers.error instanceof MirrorProblemError
                  ? errorText(offers.error)
                  : t('admin.plugins.portal.catalogFailed', { why: errorText(offers.error) })}
            </p>
          ) : (
            <>
              {offers.data.generatedAt && offers.data.ageDays !== null && (
                <p className="m-0 text-[13px] text-fg-muted">
                  {t('admin.plugins.portal.catalogAge', { date: offers.data.generatedAt.slice(0, 10), days: offers.data.ageDays })}
                </p>
              )}
              {offers.data.old && (
                <p role="alert" className="m-0 text-[13px] text-danger-fg">
                  {t('admin.plugins.portal.oldCatalog', { days: offers.data.ageDays ?? 0 })}
                </p>
              )}
              {offers.data.withdrawn.length > 0 && (
                <section role="alert" aria-label={t('admin.plugins.portal.withdrawnTitle')} className="rounded-control bg-danger-bg px-3.5 py-2.5 text-danger-fg">
                  <p className="m-0 font-semibold">{t('admin.plugins.portal.withdrawnTitle')}</p>
                  <ul className="m-0 mt-1 list-disc pl-5 text-[13.5px]">
                    {offers.data.withdrawn.map((w) => (
                      <li key={`${w.id}@${w.version}`}>
                        {t('admin.plugins.portal.withdrawnLine', { name: w.id, version: w.version, reason: w.reason ?? t('admin.plugins.portal.noReason') })}
                      </li>
                    ))}
                  </ul>
                </section>
              )}
              <OfferList
                title={t('admin.plugins.portal.updates')}
                empty={t('admin.plugins.portal.noUpdates')}
                offers={offers.data.updates}
                busy={install.isPending}
                onInstall={(offer) => install.mutate({ offer })}
              />
              <OfferList
                title={t('admin.plugins.portal.available')}
                empty={t('admin.plugins.portal.noneAvailable')}
                offers={offers.data.available}
                busy={install.isPending}
                onInstall={(offer) => install.mutate({ offer })}
              />
              {offers.data.notOffered.length > 0 && (
                <section aria-label={t('admin.plugins.portal.notHere')}>
                  <h3 className="m-0 text-[13.5px] font-semibold">{t('admin.plugins.portal.notHere')}</h3>
                  <ul className="m-0 mt-1 list-disc pl-5 text-[13px] text-fg-muted">
                    {offers.data.notOffered.map((n) => (
                      <li key={n}>{n}</li>
                    ))}
                  </ul>
                </section>
              )}
            </>
          )}
        </Card>
      )}
      {signIn && (
        <SignInCheckDialog
          onClose={() => setSignIn(null)}
          check={(user, password) => actions.signInCheck(user, password)}
          onPassed={(ticket) => {
            const offer = signIn;
            setSignIn(null);
            install.mutate({ offer, ticket });
          }}
        />
      )}
    </div>
  );
}

function OfferList({ title, empty, offers, busy, onInstall }: { title: string; empty: string; offers: PortalOffer[]; busy: boolean; onInstall: (o: PortalOffer) => void }) {
  const id = useId();
  return (
    <section aria-labelledby={id} className="flex flex-col gap-2">
      <h3 id={id} className="m-0 text-[13.5px] font-semibold">{title}</h3>
      {offers.length === 0 ? (
        <p className="m-0 text-[13px] text-fg-muted">{empty}</p>
      ) : (
        <ul aria-labelledby={id} className="m-0 flex list-none flex-col gap-2 p-0">
          {offers.map((o) => (
            <li key={o.id} className="flex flex-wrap items-center gap-3 rounded-control border border-divider px-3 py-2">
              <div className="min-w-0 flex-1">
                <p className="m-0 font-semibold">{o.name}</p>
                <p className="m-0 text-[12.5px] text-fg-muted">
                  {o.version == null
                    ? t('admin.plugins.portal.installedOnly', { installed: o.installed ?? '' })
                    : o.installed
                      ? t('admin.plugins.portal.fromTo', { installed: o.installed, version: o.version })
                      : t('admin.plugins.portal.version', { version: o.version })}
                  {o.channel === 'beta' ? ` · ${t('admin.plugins.portal.betaChannel')}` : ''}
                  {o.size != null ? ` · ${size(o.size)}` : ''}
                </p>
                {o.newerVersion && (
                  <p className="m-0 text-[12.5px] text-fg-muted">
                    {t('admin.plugins.portal.newerNotHere', { version: o.newerVersion, why: o.newerNotHere.join('; ') })}
                  </p>
                )}
              </div>
              {o.version != null && (
                <Button
                  size="sm"
                  variant="primary"
                  aria-disabled={busy}
                  aria-label={t(o.installed ? 'admin.plugins.portal.upgradeNamed' : 'admin.plugins.portal.installNamed', { name: o.name, version: o.version })}
                  onClick={() => !busy && onInstall(o)}
                >
                  {t(o.installed ? 'admin.plugins.portal.upgrade' : 'admin.plugins.portal.install')}
                </Button>
              )}
            </li>
          ))}
        </ul>
      )}
    </section>
  );
}

function LinkForm({ actions, onLinked }: { actions: PluginActions; onLinked: () => void }) {
  const [portal, setPortal] = useState('');
  const [token, setToken] = useState('');
  const ids = { portal: useId(), token: useId() };
  const save = useMutation({
    mutationFn: () => actions.linkPortal(portal.trim(), token.trim()),
    onSuccess: () => {
      setToken('');
      toast(t('admin.plugins.portal.linked'));
      onLinked();
    },
    onError: (e) => toast(errorText(e), { tone: 'danger' }),
  });
  const problem = !/^https:\/\/\S+$/.test(portal.trim()) && !/^http:\/\/(localhost|127\.0\.0\.1)(:\d+)?(\/\S*)?$/.test(portal.trim())
    ? t('admin.plugins.portal.badPortal')
    : !token.trim()
      ? t('admin.plugins.portal.enterToken')
      : null;
  const submit = (e: FormEvent) => {
    e.preventDefault();
    if (!problem && !save.isPending) save.mutate();
  };
  return (
    <form onSubmit={submit} className="flex flex-col gap-3">
      <p className="m-0 text-[13.5px]">{t('admin.plugins.portal.notLinked')}</p>
      <div className="flex flex-wrap items-end gap-3">
        <label htmlFor={ids.portal} className="flex min-w-[16rem] flex-1 flex-col gap-1.5">
          <span className="text-[13px] font-semibold text-fg-soft">{t('admin.plugins.portal.portal')}</span>
          <input id={ids.portal} value={portal} placeholder={t('admin.plugins.portal.portalPlaceholder')} spellCheck={false} onChange={(e) => setPortal(e.target.value)} className={field} />
        </label>
        <label htmlFor={ids.token} className="flex min-w-[16rem] flex-1 flex-col gap-1.5">
          <span className="text-[13px] font-semibold text-fg-soft">{t('admin.plugins.portal.token')}</span>
          <input id={ids.token} type="password" autoComplete="off" value={token} placeholder={t('admin.plugins.portal.tokenPlaceholder')} onChange={(e) => setToken(e.target.value)} className={`${field} font-mono`} />
        </label>
        <Button size="sm" variant="primary" type="submit" aria-disabled={!!problem || save.isPending} title={problem ?? undefined}>
          {t('admin.plugins.portal.link')}
        </Button>
      </div>
      <p className="m-0 text-[12.5px] text-fg-muted">{t('admin.plugins.portal.tokenHint')}</p>
    </form>
  );
}
