/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useId, useRef, useState } from 'react';
import { CheckCircle2, ExternalLink, RefreshCw, Trash2, Undo2, Upload, XCircle } from 'lucide-react';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { Button, Card, IconButton, toast } from '@helix/ui';
import type { DriverConnector, DriversApi } from '../../api/connector-drivers';
import { t } from '../../i18n';
import { QueryError } from '../files/QueryError';

const KEY = ['admin', 'connector-drivers'];

/**
 * Connector drivers the customer supplies (CWBA-623, CWBA-772), on their own page under Data & pipelines: for each
 * connector that needs one, the driver and its licence, what it expects and accepts, the vendor's download page, the
 * files there with who installed them and when, or why one isn't used; an upload, and for a driver in use a replace and
 * one roll back. The title and intro always show (CWBA-944): with no connector needing a driver it says so and points
 * to Installed plugins; a list that couldn't be read shows why, with Retry. Loaded lazily with the page.
 */
export default function ConnectorDriversCard({ api, onOpenPlugins }: { api: DriversApi; onOpenPlugins?: () => void }) {
  const drivers = useQuery({ queryKey: KEY, queryFn: ({ signal }) => api.list(signal), retry: false });
  return (
    <section aria-labelledby="connector-drivers-title" role="region" className="flex flex-col gap-3">
      <div className="flex flex-col gap-1">
        <h2 id="connector-drivers-title" className="m-0 text-[15px] font-semibold">
          {t('admin.connectorDrivers.title')}
        </h2>
        <p className="m-0 text-fg-muted">{t('admin.connectorDrivers.intro')}</p>
      </div>
      {drivers.isPending ? (
        <p className="m-0 text-fg-muted">{t('common.loading')}</p>
      ) : drivers.isError ? (
        <Card>
          <QueryError error={drivers.error} onRetry={() => void drivers.refetch()} />
        </Card>
      ) : drivers.data.length === 0 ? (
        <Card className="flex flex-col gap-1 px-[18px] py-4">
          <p className="m-0 font-semibold">{t('admin.connectorDrivers.none')}</p>
          <p className="m-0 text-[13px] text-fg-muted">
            {t('admin.connectorDrivers.noneHint')}
            {onOpenPlugins && (
              <>
                {' '}
                <button type="button" onClick={onOpenPlugins} className="cursor-pointer border-0 bg-transparent p-0 text-accent underline">
                  {t('admin.connectorDrivers.openPlugins')}
                </button>
              </>
            )}
          </p>
        </Card>
      ) : (
        drivers.data.map((c) => <DriverRow key={c.id} connector={c} api={api} />)
      )}
    </section>
  );
}

function DriverRow({ connector: c, api }: { connector: DriverConnector; api: DriversApi }) {
  const queryClient = useQueryClient();
  const input = useRef<HTMLInputElement>(null);
  const replaceInput = useRef<HTMLInputElement>(null);
  const [busy, setBusy] = useState(false);
  const titleId = useId();
  const refresh = () => void queryClient.invalidateQueries({ queryKey: KEY });

  async function upload(file: File | undefined) {
    if (input.current) input.current.value = '';
    if (!file) return;
    setBusy(true);
    try {
      const r = await api.upload(c.id, file);
      if (r.accepted) toast(t('admin.connectorDrivers.added', { file: file.name }));
      else toast(t('admin.connectorDrivers.refused', { file: file.name, why: r.reason ?? '' }), { tone: 'danger' });
    } catch (e) {
      toast(t('admin.connectorDrivers.refused', { file: file.name, why: e instanceof Error ? e.message : String(e) }), { tone: 'danger' });
    } finally {
      setBusy(false);
      refresh();
    }
  }

  async function replace(file: File | undefined) {
    if (replaceInput.current) replaceInput.current.value = '';
    if (!file) return;
    setBusy(true);
    try {
      const r = await api.replace(c.id, file);
      if (r.accepted) toast(t('admin.connectorDrivers.staged', { file: file.name }));
      else toast(t('admin.connectorDrivers.refused', { file: file.name, why: r.reason ?? '' }), { tone: 'danger' });
    } catch (e) {
      toast(t('admin.connectorDrivers.refused', { file: file.name, why: e instanceof Error ? e.message : String(e) }), { tone: 'danger' });
    } finally {
      setBusy(false);
      refresh();
    }
  }

  async function rollback() {
    setBusy(true);
    try {
      await api.rollback(c.id);
      toast(t('admin.connectorDrivers.rolledBack'));
    } catch (e) {
      toast(t('admin.connectorDrivers.rollbackFailed', { why: e instanceof Error ? e.message : String(e) }), { tone: 'danger' });
    } finally {
      setBusy(false);
      refresh();
    }
  }

  async function remove(file: string) {
    setBusy(true);
    try {
      await api.remove(c.id, file);
      toast(t('admin.connectorDrivers.removed', { file }));
    } catch (e) {
      toast(t('admin.connectorDrivers.removeFailed', { file, why: e instanceof Error ? e.message : String(e) }), { tone: 'danger' });
    } finally {
      setBusy(false);
      refresh();
    }
  }

  const accepts = [
    c.acceptedVersions ? t('admin.connectorDrivers.acceptsVersions', { range: c.acceptedVersions }) : null,
    c.acceptedChecksums ? t('admin.connectorDrivers.acceptsChecksums', { count: c.acceptedChecksums }) : null,
  ].filter(Boolean);

  return (
    <Card className="flex flex-col gap-3 px-[18px] py-4" aria-labelledby={titleId} role="group">
      <div className="flex flex-wrap items-center gap-2">
        <h3 id={titleId} className="m-0 text-[14px] font-semibold">
          {c.name}
        </h3>
        <span className={c.status === 'loaded' ? 'rounded-full bg-success-bg px-2 text-[12px] text-success-fg' : 'rounded-full bg-warning-bg px-2 text-[12px] text-warning-fg'}>
          {c.status === 'loaded' ? t('admin.connectorDrivers.loaded') : t('admin.connectorDrivers.driverNeeded')}
        </span>
        <div className="flex-1" />
        <input
          ref={input}
          type="file"
          accept=".jar"
          className="sr-only"
          tabIndex={-1}
          aria-label={t('admin.connectorDrivers.uploadFor', { name: c.name })}
          onChange={(e) => void upload(e.target.files?.[0])}
        />
        {c.status === 'waiting' ? (
          <Button size="sm" aria-disabled={busy} onClick={() => !busy && input.current?.click()} aria-label={t('admin.connectorDrivers.uploadFor', { name: c.name })}>
            <Upload size={15} aria-hidden="true" />
            {t('admin.connectorDrivers.upload')}
          </Button>
        ) : (
          <>
            <input
              ref={replaceInput}
              type="file"
              accept=".jar"
              className="sr-only"
              tabIndex={-1}
              aria-label={t('admin.connectorDrivers.replaceFor', { name: c.name })}
              onChange={(e) => void replace(e.target.files?.[0])}
            />
            <Button size="sm" variant="secondary" aria-disabled={busy} onClick={() => !busy && replaceInput.current?.click()} aria-label={t('admin.connectorDrivers.replaceFor', { name: c.name })}>
              <RefreshCw size={15} aria-hidden="true" />
              {t('admin.connectorDrivers.replace')}
            </Button>
          </>
        )}
        {(c.previous?.length ?? 0) > 0 && !(c.staged?.length ?? 0) && (
          <Button size="sm" variant="ghost" aria-disabled={busy} onClick={() => !busy && void rollback()}>
            <Undo2 size={15} aria-hidden="true" />
            {t('admin.connectorDrivers.rollback', { files: c.previous!.join(', ') })}
          </Button>
        )}
      </div>
      {(c.driver || c.licence) && (
        <p className="m-0 text-[13px] text-fg-soft">
          {c.driver && <span className="font-semibold">{c.driver}</span>}
          {c.className && <span className="font-mono text-fg-muted"> ({c.className})</span>}
          {c.licence && (
            <>
              {' · '}
              {c.licenceUrl ? (
                <a href={c.licenceUrl} target="_blank" rel="noopener noreferrer" className="text-accent underline">
                  {t('admin.connectorDrivers.licence', { licence: c.licence })}
                </a>
              ) : (
                t('admin.connectorDrivers.licence', { licence: c.licence })
              )}
            </>
          )}
        </p>
      )}
      <p className="m-0 text-[13px] text-fg-soft">
        {t('admin.connectorDrivers.expects', { files: c.files.join(', ') })}
        {accepts.length > 0 && ` · ${accepts.join(' · ')}`}
        {c.downloadUrl && (
          <>
            {' · '}
            <a href={c.downloadUrl} target="_blank" rel="noopener noreferrer" className="inline-flex items-center gap-1 text-accent underline">
              {t('admin.connectorDrivers.vendor')}
              <ExternalLink size={13} aria-hidden="true" />
            </a>
          </>
        )}
      </p>
      {c.found.length > 0 && (
        <ul className="m-0 flex list-none flex-col gap-1.5 p-0">
          {c.found.map((f) => (
            <li key={f.file} className="flex items-center gap-2 text-[13px]">
              {f.accepted ? <CheckCircle2 size={16} aria-hidden="true" className="text-success-fg" /> : <XCircle size={16} aria-hidden="true" className="text-danger-fg" />}
              <span className="font-mono">{f.file}</span>
              <span className="text-fg-muted">
                {f.accepted
                  ? [
                      t('admin.connectorDrivers.accepted'),
                      f.version ? t('admin.connectorDrivers.version', { version: f.version }) : null,
                      f.installedBy && f.installedAt ? t('admin.connectorDrivers.installed', { by: f.installedBy, at: new Date(f.installedAt).toLocaleString(), how: f.source ?? '' }) : null,
                    ]
                      .filter(Boolean)
                      .join(', ')
                  : t('admin.connectorDrivers.notUsed', { why: f.reason ?? '' })}
              </span>
              {(
                <IconButton
                  size="sm"
                  variant="ghost"
                  aria-label={t('admin.connectorDrivers.remove', { file: f.file })}
                  title={t('admin.connectorDrivers.remove', { file: f.file })}
                  aria-disabled={busy}
                  onClick={() => !busy && void remove(f.file)}
                >
                  <Trash2 size={15} aria-hidden="true" />
                </IconButton>
              )}
            </li>
          ))}
        </ul>
      )}
      {c.status === 'waiting' && c.missing.length > 0 && (
        <p className="m-0 text-[13px] text-fg-muted">{t('admin.connectorDrivers.missing', { files: c.missing.join(', ') })}</p>
      )}
      {(c.staged?.length ?? 0) > 0 && (
        <p role="status" className="m-0 rounded-card bg-accent-soft px-3 py-2 text-[13px]">
          {t('admin.connectorDrivers.stagedNote', { files: c.staged!.join(', ') })}
        </p>
      )}
      {c.restartToLoad && (
        <p role="status" className="m-0 rounded-card bg-accent-soft px-3 py-2 text-[13px]">
          {t('admin.connectorDrivers.restartToLoad')}
        </p>
      )}
    </Card>
  );
}
