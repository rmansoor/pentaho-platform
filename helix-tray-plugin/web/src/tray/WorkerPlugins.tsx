/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import type { TrayWorker } from '../api/tray';
import { t } from '../i18n';

/** The plugins a worker reported at registration (CWDI-364). Built-in PDI steps aren't listed: the PDI version covers them. */
export function WorkerPlugins({ worker }: { worker: TrayWorker }) {
  const plugins = worker.plugins;
  return (
    <section aria-labelledby="tray-sheet-plugins">
      <h3 id="tray-sheet-plugins" className="m-0 mb-3 text-[14px] font-bold">
        {t('tray.sheet.plugins')}
      </h3>
      {plugins == null ? (
        <p className="m-0 text-fg-muted">{t('tray.sheet.pluginsNotReported')}</p>
      ) : plugins.length === 0 ? (
        <p className="m-0 text-fg-muted">{t('tray.sheet.pluginsNone')}</p>
      ) : (
        <table className="w-full border-collapse text-left text-[13.5px]" aria-label={t('tray.sheet.plugins')}>
          <thead>
            <tr className="border-b border-divider text-fg-muted">
              <th className="py-1.5 pr-3 font-semibold">{t('tray.sheet.pluginName')}</th>
              <th className="py-1.5 pr-3 font-semibold">{t('tray.sheet.pluginVersion')}</th>
              <th className="py-1.5 pr-3 font-semibold">{t('tray.sheet.pluginSource')}</th>
              <th className="py-1.5 font-semibold">{t('tray.sheet.pluginProvides')}</th>
            </tr>
          </thead>
          <tbody>
            {plugins.map((p) => (
              <tr key={`${p.folder ?? ''}/${p.id}`} className="border-b border-divider align-top">
                <td className="break-all py-1.5 pr-3">
                  {p.id}
                  {p.folder && <span className="block text-[12.5px] text-fg-muted">{p.folder}</span>}
                </td>
                <td className="py-1.5 pr-3 tabular-nums">{p.version ?? '—'}</td>
                <td className="py-1.5 pr-3">
                  {p.source === 'plugin-manager' ? t('tray.sheet.sourceManager') : t('tray.sheet.sourceFolder')}
                </td>
                <td className="break-words py-1.5">
                  {(p.steps?.length ?? 0) === 0 && (p.jobEntries?.length ?? 0) === 0 ? (
                    '—'
                  ) : (
                    <>
                      {p.steps && p.steps.length > 0 && <span className="block">{t('tray.sheet.steps', { ids: p.steps.join(', ') })}</span>}
                      {p.jobEntries && p.jobEntries.length > 0 && (
                        <span className="block">{t('tray.sheet.jobEntries', { ids: p.jobEntries.join(', ') })}</span>
                      )}
                    </>
                  )}
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      )}
    </section>
  );
}
