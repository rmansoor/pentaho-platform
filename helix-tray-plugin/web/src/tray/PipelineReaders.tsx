/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { Button, Card } from '@helix/ui';
import { usePipelineReaders, useScanPipelineReaders, type ReaderEntry } from '../api/tray';
import { QueryError } from '../ui/QueryError';
import { t } from '../i18n';

type Use = ReaderEntry['uses'][number];

/** Where a used transformation stands, in a few words. */
function where(u: Use): string {
  if (u.state === 'INSIDE') return t('tray.readers.inside');
  if (u.state === 'COMPUTED') return t('tray.readers.computed');
  if (u.state === 'OUTSIDE') return t('tray.readers.outside');
  if (u.exists === false) return t('tray.readers.missing');
  return u.via === 'cda' ? t('tray.readers.throughCda') : '';
}

/**
 * Before you switch (CWDI-331): reports, CDA files, dashboards and action sequences that read rows from a transformation.
 * They keep running in this server when pipelines move to Tray workers. Only files the administrator may read are listed.
 */
export function PipelineReaders() {
  const readers = usePipelineReaders();
  const scan = useScanPipelineReaders();
  const state = readers.data?.state;
  const running = state === 'running' || state === 'busy' || scan.isPending;
  const r = readers.data?.result;
  return (
    <Card className="p-5">
      <div className="mb-2 flex items-center gap-2">
        <h2 className="m-0 text-[15px] font-bold">{t('tray.readers.title')}</h2>
        <div className="flex-1" />
        <Button size="sm" variant="secondary" disabled={running} onClick={() => scan.mutate()}>
          {running ? t('tray.readers.scanning') : r ? t('tray.readers.scanAgain') : t('tray.readers.scan')}
        </Button>
      </div>
      <p className="m-0 max-w-[80ch] text-fg-muted">{t('tray.readers.hint')}</p>
      {readers.isError && <QueryError error={readers.error} onRetry={() => void readers.refetch()} />}
      {scan.isError && <QueryError error={scan.error} onRetry={() => scan.mutate()} />}
      {state === 'busy' && <p className="mb-0 mt-3">{t('tray.readers.busy')}</p>}
      {state === 'failed' && <p className="mb-0 mt-3 text-danger-fg">{t('tray.readers.failed')}</p>}
      {r && (
        <>
          <p className="mb-0 mt-3">
            {t('tray.readers.found', { count: r.entries.length, looked: r.looked, at: new Date(r.finished) })}
            {r.notYours > 0 && <> {t('tray.readers.notYours', { count: r.notYours })}</>}
            {r.cut && <> {t('tray.readers.cut')}</>}
          </p>
          {r.entries.length > 0 && (
            <table className="mt-3 w-full border-collapse text-left text-[13.5px]">
              <thead>
                <tr className="border-b border-divider text-fg-muted">
                  <th className="py-1.5 pr-3 font-semibold">{t('tray.readers.columns.file')}</th>
                  <th className="py-1.5 pr-3 font-semibold">{t('tray.readers.columns.kind')}</th>
                  <th className="py-1.5 pr-3 font-semibold">{t('tray.readers.columns.owner')}</th>
                  <th className="py-1.5 font-semibold">{t('tray.readers.columns.reads')}</th>
                </tr>
              </thead>
              <tbody>
                {r.entries.map((e) => (
                  <tr key={e.path} className="border-b border-divider align-top">
                    <td className="break-all py-1.5 pr-3">{e.path}</td>
                    <td className="py-1.5 pr-3">{t(`tray.readers.kinds.${e.kind}`)}</td>
                    <td className="py-1.5 pr-3">{e.owner ?? '—'}</td>
                    <td className="py-1.5">
                      <ul className="m-0 list-none p-0">
                        {e.uses.map((u) => (
                          <li key={u.target} className="break-all">
                            {u.target}
                            {where(u) && <span className={u.exists === false ? 'text-danger-fg' : 'text-fg-muted'}> · {where(u)}</span>}
                          </li>
                        ))}
                      </ul>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          )}
          {r.tooLarge.length > 0 && (
            <details className="mt-3">
              <summary className="cursor-pointer">{t('tray.readers.tooLarge', { count: r.tooLarge.length })}</summary>
              <ul className="mb-0 mt-1 break-all">
                {r.tooLarge.map((p) => (
                  <li key={p}>{p}</li>
                ))}
              </ul>
            </details>
          )}
          {r.unreadable.length > 0 && (
            <details className="mt-3">
              <summary className="cursor-pointer">{t('tray.readers.unreadable', { count: r.unreadable.length })}</summary>
              <ul className="mb-0 mt-1 break-all">
                {r.unreadable.map((p) => (
                  <li key={p}>{p}</li>
                ))}
              </ul>
            </details>
          )}
        </>
      )}
    </Card>
  );
}
