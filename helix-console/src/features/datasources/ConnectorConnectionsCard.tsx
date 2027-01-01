/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useId, useState, type ReactNode } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Pencil, Plug, Plus, Trash2, X } from 'lucide-react';
import { Button, Card, Dialog, Switch, cn, toast } from '@helix/ui';
import { DatasetError, datasetKeys, describeError, useDatasetSource, type Problem } from '../../api/datasets';
import { useDataSourceSource, type Connector, type ConnectorProperty } from '../../api/datasources';
import {
  CONNECTOR_ACCESS,
  connectorConnectionKeys,
  type ConnectorAccess,
  type ConnectorConnection,
  type ConnectorConnectionChange,
  type ConnectorShare,
} from '../../api/connector-connections';
import { useSession } from '../../api/repo-context';
import { QueryError } from '../files/QueryError';
import { useConnectors } from './connectors';
import { t } from '../../i18n';

const inputClass = 'h-9 w-full rounded-control border border-border-strong bg-surface px-2 text-fg';

/** The editor's state. Secrets typed in this session only: a set one is never shown or filled in, only said to be set. */
interface Draft {
  id?: string;
  name: string;
  connector: string;
  settings: Record<string, string>;
  secrets: Record<string, string>;
  /** Set secrets to remove on save. */
  cleared: string[];
  /** Which secrets are set on the server. */
  set: Record<string, boolean>;
  shares: ConnectorShare[];
  usableByWorkers: boolean;
}

const draftOf = (c: ConnectorConnection | undefined, connectors: Connector[]): Draft =>
  c
    ? { id: c.id, name: c.name, connector: c.connector, settings: { ...c.settings }, secrets: {}, cleared: [], set: { ...c.secrets }, shares: c.shares.map((s) => ({ ...s, access: [...s.access] })), usableByWorkers: c.usableByWorkers ?? true }
    : { name: '', connector: connectors.length === 1 ? connectors[0]!.id : '', settings: defaultsOf(connectors.length === 1 ? connectors[0] : undefined), secrets: {}, cleared: [], set: {}, shares: [], usableByWorkers: connectors.length === 1 ? connectors[0]!.workersDefault !== false : true };

/** A new connection starts with the connector's defaults, so what the form shows is what is saved. */
function defaultsOf(connector: Connector | undefined): Record<string, string> {
  const out: Record<string, string> = {};
  for (const p of connector?.properties ?? []) if (!p.secret && p.default != null) out[p.name] = String(p.default);
  return out;
}

const shownIn = (settings: Record<string, string>, p: ConnectorProperty) => !p.showWhen || p.showWhen.equals.some((e) => String(e) === (settings[p.showWhen!.property] ?? ''));

/** What the server takes: the settings that apply, secrets typed now, '' for each removed; one left out is kept. */
function changeOf(d: Draft, connector: Connector | undefined): ConnectorConnectionChange {
  const settings: Record<string, string> = {};
  const secrets: Record<string, string> = {};
  for (const p of connector?.properties ?? []) {
    if (!shownIn(d.settings, p)) continue;
    if (p.secret) {
      if (d.secrets[p.name]) secrets[p.name] = d.secrets[p.name]!;
      else if (d.cleared.includes(p.name)) secrets[p.name] = '';
    } else if ((d.settings[p.name] ?? '').trim() !== '') {
      settings[p.name] = d.settings[p.name]!.trim();
    }
  }
  return { name: d.name.trim(), connector: d.connector, settings, secrets, shares: d.shares.filter((s) => s.name.trim()).map((s) => ({ ...s, name: s.name.trim() })), usableByWorkers: d.usableByWorkers };
}

/**
 * Data sources: native connector connections (CWBA-717), for connector plugins that need no database driver. Shown to
 * those who may manage data sources (Manage Data Sources and Create Content), as the server checks. Each is shared with
 * roles and users for Read (datasets load from it) or Write (datasets write their rows to it).
 */
export function ConnectorConnectionsCard() {
  const source = useDataSourceSource();
  const session = useSession();
  const p = session.data?.permissions;
  const mayManage = !!p?.hasDataAccess && !!p.canCreate && !!source.connectorConnections;
  if (!mayManage) return null;
  return <ConnectionsList />;
}

function ConnectionsList() {
  const api = useDataSourceSource().connectorConnections!;
  const queryClient = useQueryClient();
  const connections = useQuery({ queryKey: connectorConnectionKeys.list, queryFn: ({ signal }) => api.list(signal) });
  const connectors = useConnectors();
  const native = (connectors.data ?? []).filter((c) => c.kind === 'native');
  const [editing, setEditing] = useState<Draft | null>(null);
  const [deleting, setDeleting] = useState<{ connection: ConnectorConnection; inUse?: Problem[] } | null>(null);
  const refresh = () => void queryClient.invalidateQueries({ queryKey: connectorConnectionKeys.all });

  const remove = useMutation({
    mutationFn: ({ id, confirm }: { id: string; confirm: boolean }) => api.remove(id, confirm),
    onSuccess: () => {
      toast(t('datasets.connectors.deleted', { name: deleting?.connection.name ?? '' }));
      setDeleting(null);
      refresh();
    },
    onError: (e: Error) => {
      if (e instanceof DatasetError && e.code === 'in-use' && deleting) setDeleting({ ...deleting, inUse: e.problems });
      else toast(t('datasets.connectors.deleteFailed', { message: describeError(e) }), { tone: 'danger' });
    },
  });

  // A server without any native connector and without connections has nothing to show here.
  if (connectors.isSuccess && native.length === 0 && connections.isSuccess && connections.data.length === 0) return null;
  const connectorName = (id: string) => (connectors.data ?? []).find((c) => c.id === id)?.name ?? id;

  return (
    <Card className="flex flex-col gap-4 p-[18px]">
      <div>
        <h2 className="m-0 flex items-center gap-2 text-[17px] font-extrabold">
          <Plug size={18} aria-hidden="true" />
          {t('datasets.connectors.title')}
        </h2>
        <p className="m-0 mt-1 text-[13.5px] text-fg-muted">{t('datasets.connectors.intro')}</p>
      </div>
      {connections.isPending ? (
        <p className="m-0 text-fg-muted">{t('datasets.connectors.loading')}</p>
      ) : connections.isError ? (
        <QueryError error={connections.error} onRetry={() => void connections.refetch()} />
      ) : (
        <>
          {connections.data.length === 0 ? (
            <p className="m-0 text-[13.5px] text-fg-muted">{t('datasets.connectors.none')}</p>
          ) : (
            <ul aria-label={t('datasets.connectors.title')} className="m-0 flex list-none flex-col gap-2 p-0">
              {connections.data.map((c) => (
                <li key={c.id} aria-label={c.name} className="flex flex-wrap items-center gap-3 rounded-card border border-border px-3 py-2">
                  <div className="flex min-w-0 flex-1 flex-col">
                    <span className="font-semibold">
                      {c.name} <span className="font-normal text-fg-muted">· {connectorName(c.connector)}</span>
                      {!c.installed && <span className="ml-2 text-[12px] font-normal text-danger-fg">{t('datasets.connectors.notInstalled')}</span>}
                    </span>
                    <span className="text-[12.5px] text-fg-muted">
                      {c.shares.length
                        ? t('datasets.connectors.sharedWith', {
                            who: c.shares.map((s) => t('datasets.connectors.sharedWithAccess', { name: s.name, access: s.access.map((a) => t(`datasets.connectors.access.${a}`)).join(', ') })).join('; '),
                          })
                        : t('datasets.connectors.notShared')}
                    </span>
                  </div>
                  <Button size="sm" variant="ghost" aria-label={t('datasets.connectors.editNamed', { name: c.name })} onClick={() => setEditing(draftOf(c, native))}>
                    <Pencil size={13} aria-hidden="true" />
                    {t('common.edit')}
                  </Button>
                  <Button size="sm" variant="ghost" aria-label={t('datasets.connectors.deleteNamed', { name: c.name })} onClick={() => setDeleting({ connection: c })}>
                    <Trash2 size={13} aria-hidden="true" />
                    {t('common.delete')}
                  </Button>
                </li>
              ))}
            </ul>
          )}
          {connectors.isSuccess && native.length === 0 ? (
            <p className="m-0 text-[13px] text-fg-muted">{t('datasets.connectors.noConnectors')}</p>
          ) : (
            <div>
              <Button size="sm" disabled={!connectors.isSuccess} onClick={() => setEditing(draftOf(undefined, native))}>
                <Plus size={14} aria-hidden="true" />
                {t('datasets.connectors.add')}
              </Button>
            </div>
          )}
        </>
      )}
      {editing && (
        <ConnectionEditor
          draft={editing}
          connectors={native}
          onClose={() => setEditing(null)}
          onSaved={(c) => {
            toast(t('datasets.connectors.saved', { name: c.name }));
            setEditing(null);
            refresh();
          }}
        />
      )}
      <Dialog
        open={!!deleting}
        onClose={() => setDeleting(null)}
        title={t('datasets.connectors.deleteTitle', { name: deleting?.connection.name ?? '' })}
        description={deleting?.inUse ? t('datasets.connectors.deleteInUse', { count: deleting.inUse.length }) : t('datasets.connectors.deleteIntro')}
        actions={
          <>
            <Button size="sm" onClick={() => setDeleting(null)}>
              {t('common.cancel')}
            </Button>
            <Button size="sm" variant="danger" disabled={remove.isPending} onClick={() => deleting && remove.mutate({ id: deleting.connection.id, confirm: !!deleting.inUse })}>
              {deleting?.inUse ? t('datasets.connectors.deleteAnyway') : t('common.delete')}
            </Button>
          </>
        }
      >
        {deleting?.inUse && (
          <ul aria-label={t('datasets.connectors.usedBy')} className="m-0 flex list-disc flex-col gap-0.5 pl-5 text-[13.5px]">
            {deleting.inUse.map((p) => (
              <li key={p.path}>{p.message}</li>
            ))}
          </ul>
        )}
      </Dialog>
    </Card>
  );
}

/**
 * CWBA-946: a new connector connection for one native connector, opened from New database connection's type list.
 * The same editor the card's New button opens, already set to that connector; saving refreshes the card's list.
 */
export function NewNativeConnection({ connectorId, onClose }: { connectorId: string; onClose: () => void }) {
  const queryClient = useQueryClient();
  const connectors = useConnectors();
  const native = (connectors.data ?? []).filter((c) => c.kind === 'native');
  const chosen = native.find((c) => c.id === connectorId);
  if (!chosen) return null;
  return (
    <ConnectionEditor
      draft={draftOf(undefined, [chosen])}
      connectors={native}
      onClose={onClose}
      onSaved={(c) => {
        toast(t('datasets.connectors.saved', { name: c.name }));
        void queryClient.invalidateQueries({ queryKey: connectorConnectionKeys.all });
        onClose();
      }}
    />
  );
}

function ConnectionEditor({ draft, connectors, onClose, onSaved }: { draft: Draft; connectors: Connector[]; onClose: () => void; onSaved: (c: ConnectorConnection) => void }) {
  const api = useDataSourceSource().connectorConnections!;
  const [d, setD] = useState<Draft>(draft);
  const [tested, setTested] = useState<{ ok: boolean; error?: string } | null>(null);
  const [problem, setProblem] = useState<{ path?: string; message: string } | null>(null);
  const ids = useId();
  const connector = connectors.find((c) => c.id === d.connector);
  const installed = !d.id || !!connector;
  const visible = (connector?.properties ?? []).filter((p) => shownIn(d.settings, p));
  const update = (patch: Partial<Draft>) => {
    setD({ ...d, ...patch });
    setTested(null);
  };
  const missing = visible.find((p) => p.required && (p.secret ? !d.secrets[p.name] && !(d.set[p.name] && !d.cleared.includes(p.name)) : !(d.settings[p.name] ?? '').trim()));
  const check = () => {
    if (!d.name.trim()) return { path: 'name', message: t('datasets.connectors.required', { label: t('datasets.connectors.name') }) };
    if (!connector) return { path: 'connector', message: t('datasets.connectors.chooseConnector') };
    if (missing) return { path: missing.secret ? `secrets.${missing.name}` : `settings.${missing.name}`, message: t('datasets.connectors.required', { label: missing.label }) };
    return null;
  };
  const fail = (e: Error) => setProblem({ path: e instanceof DatasetError ? e.path : undefined, message: describeError(e) });
  const test = useMutation({ mutationFn: () => api.test(changeOf(d, connector), d.id), onSuccess: setTested, onError: fail });
  const save = useMutation({
    mutationFn: () => (d.id ? api.update(d.id, changeOf(d, connector)) : api.create(changeOf(d, connector))),
    onSuccess: onSaved,
    onError: fail,
  });
  const run = (what: typeof test | typeof save) => {
    const found = check();
    setProblem(found);
    if (!found) what.mutate();
  };
  const at = (path: string) => (problem?.path === path ? problem.message : undefined);
  const shownAtAField = !!problem?.path && (problem.path === 'name' || visible.some((p) => problem.path === (p.secret ? `secrets.${p.name}` : `settings.${p.name}`)));

  return (
    <Dialog
      open
      onClose={onClose}
      title={d.id ? t('datasets.connectors.editTitle', { name: draft.name }) : t('datasets.connectors.addTitle')}
      description={t('datasets.connectors.editorIntro')}
      actions={
        <>
          <Button size="sm" onClick={onClose}>
            {t('common.cancel')}
          </Button>
          <Button size="sm" disabled={test.isPending || !installed} onClick={() => run(test)}>
            {test.isPending ? t('datasets.connectors.testing') : t('datasets.connectors.test')}
          </Button>
          <Button size="sm" variant="primary" disabled={save.isPending || !installed} onClick={() => run(save)}>
            {save.isPending ? t('datasets.connectors.saving') : t('common.save')}
          </Button>
        </>
      }
    >
      <div className="flex flex-col gap-3">
        {!installed && (
          <p role="note" className="m-0 text-[13px] text-danger-fg">
            {t('datasets.connectors.notInstalledHint')}
          </p>
        )}
        <div className="grid gap-3 sm:grid-cols-2">
          <Labelled id={`${ids}-name`} label={t('datasets.connectors.name')} error={at('name')}>
            {(props) => <input {...props} value={d.name} onChange={(e) => update({ name: e.target.value })} className={inputClass} />}
          </Labelled>
          <Labelled id={`${ids}-connector`} label={t('datasets.connectors.connector')} error={at('connector')}>
            {(props) => (
              <select
                {...props}
                value={d.connector}
                disabled={!!d.id}
                onChange={(e) => {
                  const picked = connectors.find((c) => c.id === e.target.value);
                  // CWBA-1369: a new connection starts with the connector's own "Usable by workers" default
                  update({ connector: e.target.value, settings: defaultsOf(picked), secrets: {}, cleared: [], usableByWorkers: picked?.workersDefault !== false });
                }}
                className={inputClass}
              >
                <option value="">{t('datasets.connectors.chooseConnector')}</option>
                {connectors.map((c) => (
                  <option key={c.id} value={c.id}>
                    {c.name}
                  </option>
                ))}
                {d.id && !connector && <option value={d.connector}>{d.connector}</option>}
              </select>
            )}
          </Labelled>
        </div>
        {connector?.description && <p className="m-0 text-[13px] text-fg-soft">{connector.description}</p>}
        <div className="grid gap-3 sm:grid-cols-2">
          {visible.map((p) =>
            p.secret ? (
              <SecretField
                key={p.name}
                id={`${ids}-${p.name}`}
                property={p}
                value={d.secrets[p.name] ?? ''}
                set={!!d.set[p.name]}
                cleared={d.cleared.includes(p.name)}
                error={at(`secrets.${p.name}`)}
                onChange={(v) => update({ secrets: { ...d.secrets, [p.name]: v }, cleared: d.cleared.filter((x) => x !== p.name) })}
                onClear={() => update({ cleared: [...d.cleared, p.name], secrets: { ...d.secrets, [p.name]: '' } })}
              />
            ) : (
              <Setting key={p.name} id={`${ids}-${p.name}`} property={p} value={d.settings[p.name] ?? ''} error={at(`settings.${p.name}`)} onChange={(v) => update({ settings: { ...d.settings, [p.name]: v } })} />
            ),
          )}
        </div>
        <SharesEditor shares={d.shares} onChange={(shares) => update({ shares })} />
        <Switch
          label={t('datasets.connectors.usableByWorkers')}
          description={
            connector?.workersDefault === false
              ? `${t('datasets.connectors.usableByWorkersHelp')} ${t('datasets.connectors.usableByWorkersFileNote')}`
              : t('datasets.connectors.usableByWorkersHelp')
          }
          checked={d.usableByWorkers}
          onChange={(on) => update({ usableByWorkers: on })}
        />
        {problem && !shownAtAField && (
          <p role="alert" className="m-0 text-[13px] text-danger-fg">
            {problem.message}
          </p>
        )}
        {tested && (
          <p role="status" className={cn('m-0 text-[13px]', tested.ok ? 'text-success-fg' : 'text-danger-fg')}>
            {tested.ok ? t('datasets.connectors.testOk') : t('datasets.connectors.testFailed', { message: tested.error ?? '' })}
          </p>
        )}
      </div>
    </Dialog>
  );
}

type InputProps = { id: string; 'aria-describedby'?: string; 'aria-invalid'?: boolean; 'aria-required'?: boolean };

function Labelled({ id, label, hint, error, required, children }: { id: string; label: string; hint?: string; error?: string; required?: boolean; children: (props: InputProps) => ReactNode }) {
  const described = [hint ? `${id}-hint` : '', error ? `${id}-error` : ''].filter(Boolean).join(' ') || undefined;
  return (
    <div className="flex flex-col gap-1">
      <label htmlFor={id} className="text-[13px] font-semibold text-fg-soft">
        {required ? `${label} *` : label}
      </label>
      {children({ id, 'aria-describedby': described, 'aria-invalid': error ? true : undefined, 'aria-required': required || undefined })}
      {hint && (
        <span id={`${id}-hint`} className="text-[12px] text-fg-muted">
          {hint}
        </span>
      )}
      {error && (
        <span id={`${id}-error`} role="alert" className="text-[12.5px] text-danger-fg">
          {error}
        </span>
      )}
    </div>
  );
}

/** CWBA-652: one of the server's VFS connections, by id; the connector gets that connection's files. */
function VfsConnectionSetting({ id, property: p, value, error, onChange }: { id: string; property: ConnectorProperty; value: string; error?: string; onChange: (v: string) => void }) {
  const api = useDatasetSource();
  const connections = useQuery({ queryKey: datasetKeys.vfsConnections, queryFn: ({ signal }) => api.vfsConnections(signal) });
  const list = connections.data ?? [];
  const hint = connections.isSuccess && list.length === 0 ? t('datasources.connector.noVfsConnections') : (p.help ?? undefined);
  return (
    <Labelled id={id} label={p.label} hint={hint} error={error} required={p.required}>
      {(props) => (
        <select {...props} value={value} disabled={connections.isLoading} onChange={(e) => onChange(e.target.value)} className={inputClass}>
          <option value="">{t('datasources.connector.notSet')}</option>
          {value && !list.some((c) => c.id === value) && <option value={value}>{value}</option>}
          {list.map((c) => (
            <option key={c.id} value={c.id}>
              {c.name}
            </option>
          ))}
        </select>
      )}
    </Labelled>
  );
}

/**
 * CWBA-1061: one of the names an administrator lists in a server setting (for example the DuckDB S3 endpoints). The
 * server sends the names only, never what they stand for; a saved name no longer listed stays shown, so it isn't lost.
 */
function ServerChoiceSetting({ id, property: p, value, error, onChange }: { id: string; property: ConnectorProperty; value: string; error?: string; onChange: (v: string) => void }) {
  const list = p.values ?? [];
  const hint = list.length === 0 ? t('datasources.connector.noServerChoices') : (p.help ?? undefined);
  return (
    <Labelled id={id} label={p.label} hint={hint} error={error} required={p.required}>
      {(props) => (
        <select {...props} value={value} onChange={(e) => onChange(e.target.value)} className={inputClass}>
          {(!p.required || list.length === 0) && <option value="">{t('datasources.connector.notSet')}</option>}
          {value && !list.includes(value) && <option value={value}>{value}</option>}
          {list.map((v) => (
            <option key={v} value={v}>
              {v}
            </option>
          ))}
        </select>
      )}
    </Labelled>
  );
}

function Setting({ id, property: p, value, error, onChange }: { id: string; property: ConnectorProperty; value: string; error?: string; onChange: (v: string) => void }) {
  if (p.type === 'vfs-connection') {
    return <VfsConnectionSetting id={id} property={p} value={value} error={error} onChange={onChange} />;
  }
  if (p.type === 'server-choice') {
    return <ServerChoiceSetting id={id} property={p} value={value} error={error} onChange={onChange} />;
  }
  if (p.type === 'bool') {
    return (
      <label htmlFor={id} className="flex items-center gap-2 text-[13px] font-semibold text-fg-soft">
        <input id={id} type="checkbox" checked={value === 'true'} onChange={(e) => onChange(e.target.checked ? 'true' : 'false')} className="size-4" />
        {p.label}
      </label>
    );
  }
  return (
    <Labelled id={id} label={p.label} hint={p.help ?? undefined} error={error} required={p.required}>
      {(props) =>
        p.type === 'enum' && p.values ? (
          <select {...props} value={value} onChange={(e) => onChange(e.target.value)} className={inputClass}>
            {!p.required && <option value="">{t('datasources.connector.notSet')}</option>}
            {p.values.map((v) => (
              <option key={v} value={v}>
                {v}
              </option>
            ))}
          </select>
        ) : p.type === 'text' ? (
          <textarea {...props} value={value} rows={3} onChange={(e) => onChange(e.target.value)} className={cn(inputClass, 'h-auto py-2 font-mono text-[12.5px]')} />
        ) : (
          <input {...props} value={value} inputMode={p.type === 'int' ? 'numeric' : undefined} autoComplete="off" onChange={(e) => onChange(e.target.value)} className={inputClass} />
        )
      }
    </Labelled>
  );
}

/** A secret: never filled in. A set one says so, and can be replaced (typed) or removed. */
function SecretField({
  id,
  property: p,
  value,
  set,
  cleared,
  error,
  onChange,
  onClear,
}: {
  id: string;
  property: ConnectorProperty;
  value: string;
  set: boolean;
  cleared: boolean;
  error?: string;
  onChange: (v: string) => void;
  onClear: () => void;
}) {
  const kept = set && !cleared;
  const hint = kept ? t('datasets.connectors.keepSecret') : set && cleared ? t('datasets.connectors.secretRemoved') : t('datasets.connectors.secretNotSet');
  return (
    <div className={cn('flex flex-col gap-1', p.type === 'text' && 'sm:col-span-2')}>
      <Labelled id={id} label={p.label} hint={hint} error={error} required={p.required && !kept}>
        {(props) =>
          p.type === 'text' ? (
            <textarea {...props} value={value} rows={3} autoComplete="off" spellCheck={false} onChange={(e) => onChange(e.target.value)} className={cn(inputClass, 'h-auto py-2 font-mono text-[12px]')} />
          ) : (
            <input {...props} type="password" autoComplete="new-password" value={value} onChange={(e) => onChange(e.target.value)} className={inputClass} />
          )
        }
      </Labelled>
      {kept && (
        <button type="button" aria-label={t('datasets.connectors.removeSecretNamed', { name: p.label })} onClick={onClear} className="self-start text-[12px] text-fg-muted underline">
          {t('datasets.connectors.removeSecret')}
        </button>
      )}
    </div>
  );
}

/** Who may use the connection: roles and users by name, each with Read, Write or both (at least one). */
function SharesEditor({ shares, onChange }: { shares: ConnectorShare[]; onChange: (shares: ConnectorShare[]) => void }) {
  const id = useId();
  const change = (i: number, patch: Partial<ConnectorShare>) => onChange(shares.map((s, j) => (j === i ? { ...s, ...patch } : s)));
  const toggle = (i: number, a: ConnectorAccess) => {
    const s = shares[i]!;
    const has = s.access.includes(a);
    if (has && s.access.length === 1) return;
    change(i, { access: CONNECTOR_ACCESS.filter((x) => (x === a ? !has : s.access.includes(x))) });
  };
  return (
    <fieldset className="m-0 flex flex-col gap-2 rounded-card border border-border p-3">
      <legend className="px-1 text-[13px] font-semibold text-fg-soft">{t('datasets.connectors.shares')}</legend>
      <p id={`${id}-hint`} className="m-0 text-[12.5px] text-fg-muted">
        {shares.length ? t('datasets.connectors.sharesHint') : t('datasets.connectors.noShares')}
      </p>
      {shares.length > 0 && (
        <ul className="m-0 flex list-none flex-col gap-2 p-0">
          {shares.map((s, i) => (
            <li key={i} className="flex flex-wrap items-center gap-x-3 gap-y-1">
              <select
                aria-label={t('datasets.connectors.kindFor', { number: i + 1 })}
                value={s.kind}
                onChange={(e) => change(i, { kind: e.target.value as ConnectorShare['kind'] })}
                className={cn(inputClass, 'w-auto')}
              >
                <option value="role">{t('datasets.connectors.kindRole')}</option>
                <option value="user">{t('datasets.connectors.kindUser')}</option>
              </select>
              <input
                aria-label={t('datasets.connectors.shareNameFor', { number: i + 1 })}
                value={s.name}
                placeholder={s.kind === 'role' ? 'Business Analyst' : 'suzy'}
                onChange={(e) => change(i, { name: e.target.value })}
                className={cn(inputClass, 'w-auto min-w-[10rem] flex-1')}
              />
              {CONNECTOR_ACCESS.map((a) => (
                <label key={a} className="flex items-center gap-1.5 text-[13px]">
                  <input
                    type="checkbox"
                    checked={s.access.includes(a)}
                    aria-label={t('datasets.connectors.accessFor', { access: t(`datasets.connectors.access.${a}`), name: s.name || String(i + 1) })}
                    onChange={() => toggle(i, a)}
                  />
                  {t(`datasets.connectors.access.${a}`)}
                </label>
              ))}
              <button
                type="button"
                aria-label={t('datasets.connectors.removeShareNamed', { name: s.name || String(i + 1) })}
                onClick={() => onChange(shares.filter((_, j) => j !== i))}
                className="text-fg-muted"
              >
                <X size={14} aria-hidden="true" />
              </button>
            </li>
          ))}
        </ul>
      )}
      <div>
        <Button size="sm" variant="ghost" onClick={() => onChange([...shares, { kind: 'role', name: '', access: ['READ'] }])}>
          <Plus size={13} aria-hidden="true" />
          {t('datasets.connectors.addShare')}
        </Button>
      </div>
    </fieldset>
  );
}
