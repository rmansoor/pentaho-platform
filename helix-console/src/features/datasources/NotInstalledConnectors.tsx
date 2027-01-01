/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useQuery } from '@tanstack/react-query';
import { Link } from '@tanstack/react-router';
import { useAdminSource } from '../../api/admin';
import { useSession } from '../../api/repo-context';
import { t } from '../../i18n';
import { useConnectors } from './connectors';

/** A plugin id of the portal's catalog that is a connector (helix-connectors names them connector-<id>). */
const CONNECTOR_PLUGIN = /^connector-(.+)$/;

/**
 * CWBA-946: the connectors the license portal's catalog offers this server and that aren't installed, for New database
 * connection. Only for those who may manage plugins, and only when the server is linked to the portal (or has a
 * catalog mirror); otherwise, or when the catalog can't be read, none, and nothing fails. The queries are the Plugins
 * from the portal page's own, so the catalog is read once.
 */
export function useNotInstalledConnectors(enabled: boolean): { id: string; name: string }[] {
  const permissions = useSession().data?.permissions;
  // as the Administration pages: missing on an older server means not refused
  const mayManagePlugins = !!permissions?.canAdminister && permissions.canManagePlugins !== false;
  const actions = useAdminSource().pluginActions;
  const on = enabled && mayManagePlugins && !!actions;
  const link = useQuery({ queryKey: ['admin', 'portal-link'], queryFn: () => actions!.portalLink(), enabled: on, staleTime: 60_000, retry: false });
  const linked = link.data?.linked === true || !!link.data?.mirror;
  const offers = useQuery({ queryKey: ['admin', 'portal-offers', false], queryFn: () => actions!.portalOffers(false), enabled: on && linked, staleTime: 60_000, retry: false });
  const installed = new Set((useConnectors().data ?? []).map((c) => c.id));
  if (!on || !linked || !offers.data) return [];
  return offers.data.available
    .filter((o) => o.installed == null)
    .map((o) => ({ offer: o, match: CONNECTOR_PLUGIN.exec(o.id) }))
    .filter(({ match }) => match && !installed.has(match[1]!))
    .map(({ offer }) => ({ id: offer.id, name: offer.name }))
    .sort((a, b) => a.name.localeCompare(b.name));
}

/** The line under the type list when some connectors aren't installed: where an administrator installs them. */
export function NotInstalledConnectors() {
  return (
    <p className="m-0 -mt-3 text-[13px] text-fg-muted">
      {t('datasources.connector.notInstalledHint')}{' '}
      <Link to="/admin" search={{ tab: 'catalog' }} className="text-accent underline">
        {t('datasources.connector.notInstalledLink')}
      </Link>
    </p>
  );
}
