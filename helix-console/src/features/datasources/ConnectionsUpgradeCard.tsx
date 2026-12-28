/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useQuery } from '@tanstack/react-query';
import { Card } from '@helix/ui';
import { useDataSourceSource, type UpgradedConnection } from '../../api/datasources';
import { t } from '../../i18n';

/**
 * CWBA-999: what the server's last start did with the connections made before connectors, for those who manage data
 * sources. Shown only when some connection still needs something: a connector to install, or an administrator's look
 * at a security setting. Names only, never a value.
 */
export function ConnectionsUpgradeCard() {
  const api = useDataSourceSource();
  const report = useQuery({
    queryKey: ['datasources', 'upgrade-report'],
    queryFn: ({ signal }) => (api.upgradeReport ? api.upgradeReport(signal) : Promise.resolve(null)),
  });
  const open = (report.data?.connections ?? []).filter((c) => c.result !== 'upgraded');
  if (open.length === 0) return null;
  return (
    <Card className="overflow-hidden">
      <section aria-labelledby="connections-upgrade-title" className="flex flex-col gap-2 p-5">
        <h2 id="connections-upgrade-title" className="m-0 text-[15px] font-semibold">
          {t('datasources.upgrade.title')}
        </h2>
        <p className="m-0 text-fg-muted">{t('datasources.upgrade.intro')}</p>
        <ul aria-label={t('datasources.upgrade.title')} className="m-0 flex list-none flex-col gap-1 p-0">
          {open.map((c) => (
            <li key={c.name} className="text-[13px]">
              <span className="font-semibold">{c.name}</span> <span className="text-fg-muted">({c.type})</span>: {why(c)}
            </li>
          ))}
        </ul>
      </section>
    </Card>
  );
}

function why(c: UpgradedConnection): string {
  switch (c.result) {
    case 'connector-not-installed':
      return t('datasources.upgrade.install', { connector: c.connector ?? '' });
    case 'needs-administrator':
      return t('datasources.upgrade.administrator', { detail: c.detail ?? '' });
    default:
      return t('datasources.upgrade.noConnector', { type: c.type });
  }
}
