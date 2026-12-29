/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useId, useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { Button } from '@helix/ui';
import { API_ROOT } from '../../api/http';
import { LEGACY_DASHBOARDS_CSV_PATH, type PluginActions } from '../../api/plugin-manager';
import { t } from '../../i18n';

const KINDS = ['xcdf', 'wcdf', 'cdfde', 'cda', 'xaction'] as const;
const isKind = (kind: string): kind is (typeof KINDS)[number] => (KINDS as readonly string[]).includes(kind);
const kindLabel = (kind: string) => (isKind(kind) ? t(`admin.plugins.legacy.kind.${kind}`) : kind);

/**
 * The upgrade check for the Legacy dashboards (CWBA-774): the CDF and CDE dashboards, CDA queries and action
 * sequences that use CDF on this server. When there are some and the Legacy dashboards packages aren't installed, a
 * notice says what to do: install them to keep these files, or rebuild the dashboards in Studio Dashboards. Nothing
 * is installed automatically. Shows nothing when there are none (a new server) or the check can't be read.
 */
export function LegacyDashboardsCheck({ actions }: { actions: PluginActions }) {
  const check = useQuery({ queryKey: ['admin', 'legacy-dashboards'], queryFn: () => actions.legacyDashboards(), staleTime: 60_000 });
  const [open, setOpen] = useState(false);
  const listId = useId();
  if (!check.data || check.data.files.length === 0) return null;
  const { installed, files, truncated } = check.data;
  const count = truncated ? `${files.length}+` : String(files.length);
  return (
    <section
      role={installed ? undefined : 'status'}
      aria-label={t('admin.plugins.legacy.title')}
      className={installed ? 'rounded-control border border-divider px-3.5 py-2.5' : 'rounded-control bg-warning-bg px-3.5 py-2.5 text-warning-fg'}
    >
      <p className="m-0 font-semibold">{t(installed ? 'admin.plugins.legacy.inUse' : 'admin.plugins.legacy.found', { count })}</p>
      {!installed && <p className="m-0 mt-1 text-[13.5px]">{t('admin.plugins.legacy.advice')}</p>}
      <div className="mt-2 flex items-center gap-3">
        <Button size="sm" variant="ghost" aria-expanded={open} aria-controls={listId} onClick={() => setOpen(!open)}>
          {t(open ? 'admin.plugins.legacy.hide' : 'admin.plugins.legacy.show')}
        </Button>
        <a className="text-[13.5px] underline" href={`${API_ROOT}${LEGACY_DASHBOARDS_CSV_PATH}`} download="legacy-dashboards.csv">
          {t('admin.plugins.legacy.csv')}
        </a>
      </div>
      {open && (
        <div id={listId} className="mt-2 max-h-80 overflow-auto rounded-control bg-surface text-fg">
          <table className="w-full border-collapse text-left text-[13px]">
            <caption className="sr-only">{t('admin.plugins.legacy.caption')}</caption>
            <thead>
              <tr className="text-fg-muted">
                <th scope="col" className="px-3 py-1.5 font-semibold">{t('admin.plugins.legacy.columns.file')}</th>
                <th scope="col" className="px-3 py-1.5 font-semibold">{t('admin.plugins.legacy.columns.kind')}</th>
                <th scope="col" className="px-3 py-1.5 font-semibold">{t('admin.plugins.legacy.columns.owner')}</th>
                <th scope="col" className="px-3 py-1.5 font-semibold">{t('admin.plugins.legacy.columns.changed')}</th>
              </tr>
            </thead>
            <tbody>
              {files.map((f) => (
                <tr key={f.path} className="border-t border-divider">
                  <th scope="row" className="px-3 py-1.5 font-normal break-all">{f.path}</th>
                  <td className="px-3 py-1.5 whitespace-nowrap">{kindLabel(f.kind)}</td>
                  <td className="px-3 py-1.5">{f.owner ?? '—'}</td>
                  <td className="px-3 py-1.5 whitespace-nowrap">{f.lastModified ? f.lastModified.slice(0, 10) : '—'}</td>
                </tr>
              ))}
            </tbody>
          </table>
          {truncated && <p className="m-0 px-3 py-1.5 text-fg-muted">{t('admin.plugins.legacy.truncated', { count: files.length })}</p>}
        </div>
      )}
    </section>
  );
}
