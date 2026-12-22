import { useId, useRef, useState } from 'react';
import { CheckCircle2, ExternalLink, Trash2, Upload, XCircle } from 'lucide-react';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { Button, Card, IconButton, toast } from '@helix/ui';
import type { DriverConnector, DriversApi } from '../../api/connector-drivers';
import { t } from '../../i18n';

const KEY = ['admin', 'connector-drivers'];

/**
 * Connector drivers the customer supplies (CWBA-623), on the Plugins tab: for each connector that needs one, what it
 * expects and accepts, the vendor's download page, the files there and why one isn't used, and an upload. Shows
 * nothing when no connector needs a driver or the server has no such list. Loaded lazily with the tab.
 */
export default function ConnectorDriversCard({ api }: { api: DriversApi }) {
  const drivers = useQuery({ queryKey: KEY, queryFn: ({ signal }) => api.list(signal), retry: false });
  if (!drivers.data?.length) return null;
  return (
    <section aria-labelledby="connector-drivers-title" role="region" className="flex flex-col gap-3">
      <div className="flex flex-col gap-1">
        <h2 id="connector-drivers-title" className="m-0 text-[15px] font-semibold">
          {t('admin.connectorDrivers.title')}
        </h2>
        <p className="m-0 text-fg-muted">{t('admin.connectorDrivers.intro')}</p>
      </div>
      {drivers.data.map((c) => (
        <DriverRow key={c.id} connector={c} api={api} />
      ))}
    </section>
  );
}

function DriverRow({ connector: c, api }: { connector: DriverConnector; api: DriversApi }) {
  const queryClient = useQueryClient();
  const input = useRef<HTMLInputElement>(null);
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
          {c.status === 'loaded' ? t('admin.connectorDrivers.loaded') : t('admin.connectorDrivers.waiting')}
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
        <Button size="sm" aria-disabled={busy} onClick={() => !busy && input.current?.click()} aria-label={t('admin.connectorDrivers.uploadFor', { name: c.name })}>
          <Upload size={15} aria-hidden="true" />
          {t('admin.connectorDrivers.upload')}
        </Button>
      </div>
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
                  ? [t('admin.connectorDrivers.accepted'), f.version ? t('admin.connectorDrivers.version', { version: f.version }) : null].filter(Boolean).join(', ')
                  : t('admin.connectorDrivers.notUsed', { why: f.reason ?? '' })}
              </span>
              {c.status === 'waiting' && (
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
      {c.restartToLoad && (
        <p role="status" className="m-0 rounded-card bg-accent-soft px-3 py-2 text-[13px]">
          {t('admin.connectorDrivers.restartToLoad')}
        </p>
      )}
    </Card>
  );
}
