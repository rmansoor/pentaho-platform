/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useEffect, useId, useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Cloud, Pencil, Plus, Trash2, X } from 'lucide-react';
import { Button, Card, Dialog, Switch, toast } from '@helix/ui';
import {
  DatasetError,
  datasetKeys,
  describeError,
  useDatasetSource,
  VFS_ACCESS,
  type VfsAccess,
  type VfsConnection,
  type VfsConnectionChange,
  type VfsField,
  type VfsShare,
  type VfsType,
  type Problem,
} from '../../api/datasets';
import { USABLE_BY_WORKERS } from '../../api/datasources';
import { QueryError } from '../files/QueryError';
import { t } from '../../i18n';

const inputClass = 'h-9 rounded-control border border-border-strong bg-surface px-2 text-fg';

/** The editor's state: secrets typed in this session only; a saved one shows as saved and is kept unless replaced. */
interface Draft {
  id?: string;
  name: string;
  type: string;
  settings: Record<string, string>;
  secrets: Record<string, string>;
  /** Saved secrets the administrator chose to remove. */
  cleared: string[];
  saved: Record<string, boolean>;
  container: string;
  prefix: string;
  /** Who the connection is shared with, and what each may do (CWBA-392). */
  shares: VfsShare[];
  /** Names typed in this session that the server's lists don't have (CWBA-376: shown as not found; saved anyway). */
  unknown: string[];
}

const draftOf = (c: VfsConnection | undefined, types: VfsType[]): Draft =>
  c
    ? {
        id: c.id,
        name: c.name,
        type: c.type,
        settings: { ...c.settings },
        secrets: {},
        cleared: [],
        saved: { ...c.secrets },
        container: c.container,
        prefix: c.prefix ?? '',
        shares: c.shares.map((x) => ({ ...x, access: [...x.access] })),
        unknown: [],
      }
    : { name: '', type: types[0]?.key ?? 's3', settings: {}, secrets: {}, cleared: [], saved: {}, container: '', prefix: '', shares: [], unknown: [] };

/** What the server takes: only the chosen method's fields; secrets left empty are left out (kept). */
function changeOf(d: Draft, type: VfsType | undefined): VfsConnectionChange {
  const method = d.settings.auth || type?.auth[0] || '';
  const applies = (f: VfsField) => !f.auth || f.auth.includes(method);
  const fields = (type?.fields ?? []).filter(applies);
  const settings: Record<string, string | null> = {};
  const secrets: Record<string, string | null> = {};
  for (const f of fields) {
    if (f.secret) {
      if (d.secrets[f.name]) secrets[f.name] = d.secrets[f.name]!;
      else if (d.cleared.includes(f.name)) secrets[f.name] = '';
    } else {
      settings[f.name] = d.settings[f.name]?.trim() || (f.name === 'auth' ? method : null);
    }
  }
  // whether worker runs may use the connection through their run's grant (CWBA-741); on unless switched off
  settings[USABLE_BY_WORKERS] = d.settings[USABLE_BY_WORKERS] === 'N' ? 'N' : 'Y';
  return {
    name: d.name.trim(),
    type: d.type,
    settings,
    secrets,
    container: d.container.trim(),
    prefix: d.prefix.trim(), // '' clears it: null would keep the saved one
    shares: d.shares,
  };
}

/**
 * Administration: VFS connections (CWBA-367, renamed from cloud connections by CWBA-392). Administrators make S3, Azure and
 * GCS connections here, limit each to a bucket and folder, and choose who may read it, write to it or receive scheduled
 * output; dataset authors then pick it in the dataset wizard without ever seeing its credentials. Secrets are write-only: once saved, they are never shown again.
 */
export function VfsConnectionsCard() {
  const api = useDatasetSource();
  const queryClient = useQueryClient();
  const connections = useQuery({ queryKey: datasetKeys.vfsConnections, queryFn: ({ signal }) => api.vfsConnections(signal) });
  const types = useQuery({ queryKey: datasetKeys.vfsConnectionTypes, queryFn: ({ signal }) => api.vfsConnectionTypes(signal) });
  const [editing, setEditing] = useState<Draft | null>(null);
  const [deleting, setDeleting] = useState<{ connection: VfsConnection; inUse?: Problem[] } | null>(null);

  const refresh = () => {
    void queryClient.invalidateQueries({ queryKey: datasetKeys.vfsConnections });
    void queryClient.invalidateQueries({ queryKey: datasetKeys.fileConnections });
  };

  const remove = useMutation({
    mutationFn: ({ id, confirm }: { id: string; confirm: boolean }) => api.deleteVfsConnection(id, confirm),
    onSuccess: () => {
      toast(t('datasets.vfs.deleted', { name: deleting?.connection.name ?? '' }));
      setDeleting(null);
      refresh();
    },
    onError: (e: Error) => {
      if (e instanceof DatasetError && e.code === 'in-use' && deleting) setDeleting({ ...deleting, inUse: e.problems });
      else toast(t('datasets.vfs.deleteFailed', { message: describeError(e) }), { tone: 'danger' });
    },
  });

  const typeLabel = (key: string) => types.data?.find((x) => x.key === key)?.label ?? key;

  return (
    <Card className="flex flex-col gap-4 p-6">
      <div>
        <h2 className="m-0 flex items-center gap-2 text-[17px] font-extrabold">
          <Cloud size={18} aria-hidden="true" />
          {t('datasets.vfs.title')}
        </h2>
        <p className="m-0 mt-1 text-fg-muted">{t('datasets.vfs.intro')}</p>
      </div>
      {connections.isPending ? (
        <p className="m-0 text-fg-muted">{t('datasets.vfs.loading')}</p>
      ) : connections.isError ? (
        <QueryError error={connections.error} onRetry={() => void connections.refetch()} />
      ) : (
        <>
          {connections.data.length === 0 ? (
            <p className="m-0 text-[13.5px] text-fg-muted">{t('datasets.vfs.none')}</p>
          ) : (
            <ul aria-label={t('datasets.vfs.title')} className="m-0 flex list-none flex-col gap-2 p-0">
              {connections.data.map((c) => (
                <li key={c.id} aria-label={c.name} className="flex flex-wrap items-center gap-3 rounded-card border border-border px-3 py-2">
                  <div className="flex min-w-0 flex-1 flex-col">
                    <span className="font-semibold">
                      {c.name} <span className="font-normal text-fg-muted">· {typeLabel(c.type)}</span>
                    </span>
                    <span className="font-mono text-[12.5px] text-fg-muted">{c.prefix ? `${c.container}/${c.prefix}` : c.container}</span>
                    <span className="text-[12.5px] text-fg-muted">
                      {c.shares.length
                        ? t('datasets.vfs.sharedWith', {
                            who: c.shares.map((x) => t('datasets.vfs.sharedWithAccess', { name: x.name, access: x.access.map((a) => t(`datasets.vfs.access.${a}`)).join(', ') })).join('; '),
                          })
                        : t('datasets.vfs.adminsOnly')}
                    </span>
                  </div>
                  <Button size="sm" variant="ghost" aria-label={t('datasets.vfs.editNamed', { name: c.name })} onClick={() => setEditing(draftOf(c, types.data ?? []))}>
                    <Pencil size={13} aria-hidden="true" />
                    {t('common.edit')}
                  </Button>
                  <Button size="sm" variant="ghost" aria-label={t('datasets.vfs.deleteNamed', { name: c.name })} onClick={() => setDeleting({ connection: c })}>
                    <Trash2 size={13} aria-hidden="true" />
                    {t('common.delete')}
                  </Button>
                </li>
              ))}
            </ul>
          )}
          {types.data && types.data.length === 0 ? (
            <p className="m-0 text-[13px] text-fg-muted">{t('datasets.vfs.noTypes')}</p>
          ) : (
            <div>
              <Button size="sm" disabled={!types.data} onClick={() => setEditing(draftOf(undefined, types.data ?? []))}>
                <Plus size={14} aria-hidden="true" />
                {t('datasets.vfs.add')}
              </Button>
            </div>
          )}
        </>
      )}
      {editing && types.data && (
        <ConnectionEditor
          draft={editing}
          types={types.data}
          onClose={() => setEditing(null)}
          onSaved={(c) => {
            toast(t('datasets.vfs.saved', { name: c.name }));
            // CWBA-376: names the server doesn't list were kept; say so
            for (const w of c.warnings ?? []) toast(w);
            setEditing(null);
            refresh();
          }}
        />
      )}
      <Dialog
        open={!!deleting}
        onClose={() => setDeleting(null)}
        title={t('datasets.vfs.deleteTitle', { name: deleting?.connection.name ?? '' })}
        description={deleting?.inUse ? t('datasets.vfs.deleteInUse', { count: deleting.inUse.length }) : t('datasets.vfs.deleteIntro')}
        actions={
          <>
            <Button size="sm" onClick={() => setDeleting(null)}>
              {t('common.cancel')}
            </Button>
            <Button
              size="sm"
              variant="danger"
              disabled={remove.isPending}
              onClick={() => deleting && remove.mutate({ id: deleting.connection.id, confirm: !!deleting.inUse })}
            >
              {deleting?.inUse ? t('datasets.vfs.deleteAnyway') : t('common.delete')}
            </Button>
          </>
        }
      >
        {deleting?.inUse && (
          <ul aria-label={t('datasets.vfs.usedBy')} className="m-0 flex list-disc flex-col gap-0.5 pl-5 text-[13.5px]">
            {deleting.inUse.map((p) => (
              <li key={p.path}>{p.message}</li>
            ))}
          </ul>
        )}
      </Dialog>
    </Card>
  );
}

function ConnectionEditor({ draft, types, onClose, onSaved }: { draft: Draft; types: VfsType[]; onClose: () => void; onSaved: (c: VfsConnection) => void }) {
  const api = useDatasetSource();
  const [d, setD] = useState<Draft>(draft);
  const [tested, setTested] = useState<{ ok: boolean; error?: string } | null>(null);
  const [problem, setProblem] = useState<{ path?: string; message: string } | null>(null);
  const ids = useId();
  const type = types.find((x) => x.key === d.type);
  // CWBA-1080: a local connection's folder is one of the chosen server folders (a folder inside it goes in the prefix)
  const serverFolders = useQuery({
    queryKey: datasetKeys.serverFolders,
    queryFn: ({ signal }) => api.serverFolders(signal),
    enabled: d.type === 'local',
    retry: false,
  });
  const method = d.settings.auth || type?.auth[0] || '';
  const fields = (type?.fields ?? []).filter((f) => f.name !== 'auth' && f.name !== 'preset' && (!f.auth || f.auth.includes(method)));
  // A problem with a secret that is on the form is shown at that field, not again below.
  const problemShownAtASecretField = !!problem?.path && fields.some((f) => f.secret && problem.path === `secrets.${f.name}`);
  const preset = type?.presets?.find((p) => p.key === d.settings.preset);
  // CWBA-376: a preset's endpoint is a template; the placeholders must be filled in before testing or saving
  const unfilled = /\{[^}]*\}/.test(d.settings.endpoint ?? '');
  const choosePreset = (key: string) => {
    const p = type?.presets?.find((x) => x.key === key);
    const settings = { ...d.settings };
    if (!p) {
      delete settings.preset;
    } else {
      settings.preset = p.key;
      settings.endpoint = p.endpoint;
      if (p.region) settings.region = p.region;
      settings.pathStyleAccess = String(p.pathStyle);
    }
    update({ settings });
  };
  const update = (patch: Partial<Draft>) => {
    setD({ ...d, ...patch });
    setTested(null);
  };

  const fail = (e: Error) => setProblem({ path: e instanceof DatasetError ? e.path : undefined, message: describeError(e) });
  const test = useMutation({
    mutationFn: () => api.testVfsConnection(changeOf(d, type), d.id),
    onSuccess: setTested,
    onError: fail,
  });
  const save = useMutation({
    mutationFn: () => (d.id ? api.updateVfsConnection(d.id, changeOf(d, type)) : api.createVfsConnection(changeOf(d, type))),
    onSuccess: onSaved,
    onError: fail,
  });

  const text = (label: string, value: string, onChange: (v: string) => void, opts: { placeholder?: string; mono?: boolean; hint?: string; path?: string } = {}) => {
    const id = `${ids}-${label.replace(/[^A-Za-z0-9]+/g, '-')}`;
    const bad = problem?.path && opts.path && problem.path === opts.path;
    return (
      <div className="flex flex-col gap-1">
        <label htmlFor={id} className="text-[13px] font-semibold text-fg-soft">
          {label}
        </label>
        <input
          id={id}
          value={value}
          placeholder={opts.placeholder}
          aria-invalid={bad || undefined}
          onChange={(e) => onChange(e.target.value)}
          className={`${inputClass} ${opts.mono ? 'font-mono text-[12.5px]' : ''}`}
        />
        {opts.hint && <span className="text-[12px] text-fg-muted">{opts.hint}</span>}
      </div>
    );
  };

  return (
    <Dialog
      open
      onClose={onClose}
      title={d.id ? t('datasets.vfs.editTitle', { name: draft.name }) : t('datasets.vfs.addTitle')}
      description={t('datasets.vfs.editorIntro')}
      actions={
        <>
          <Button size="sm" onClick={onClose}>
            {t('common.cancel')}
          </Button>
          <Button
            size="sm"
            disabled={test.isPending}
            onClick={() => (unfilled ? setProblem({ path: 'settings.endpoint', message: t('datasets.vfs.fillEndpoint') }) : (setProblem(null), test.mutate()))}
          >
            {test.isPending ? t('datasets.vfs.testing') : t('datasets.vfs.test')}
          </Button>
          <Button
            size="sm"
            variant="primary"
            disabled={save.isPending}
            onClick={() => (unfilled ? setProblem({ path: 'settings.endpoint', message: t('datasets.vfs.fillEndpoint') }) : (setProblem(null), save.mutate()))}
          >
            {save.isPending ? t('datasets.vfs.saving') : t('common.save')}
          </Button>
        </>
      }
    >
      <div className="flex flex-col gap-3">
        <div className="grid gap-3 sm:grid-cols-2">
          {text(t('datasets.vfs.name'), d.name, (name) => update({ name }), { placeholder: 'Sales bucket', path: 'name' })}
          <label htmlFor={`${ids}-type`} className="flex flex-col gap-1">
            <span className="text-[13px] font-semibold text-fg-soft">{t('datasets.vfs.type')}</span>
            <select id={`${ids}-type`} value={d.type} onChange={(e) => update({ type: e.target.value, settings: {}, secrets: {}, cleared: [] })} className={inputClass}>
              {types.map((x) => (
                <option key={x.key} value={x.key}>
                  {x.label}
                </option>
              ))}
            </select>
          </label>
        </div>
        {type?.presets && type.presets.length > 0 && (
          <label htmlFor={`${ids}-preset`} className="flex flex-col gap-1">
            <span className="text-[13px] font-semibold text-fg-soft">{t('datasets.vfs.store')}</span>
            <select id={`${ids}-preset`} value={d.settings.preset ?? ''} onChange={(e) => choosePreset(e.target.value)} className={inputClass}>
              <option value="">{t('datasets.vfs.amazonS3')}</option>
              {type.presets.map((p) => (
                <option key={p.key} value={p.key}>
                  {p.label}
                </option>
              ))}
            </select>
            {preset && <span className="text-[12px] text-fg-muted">{t('datasets.vfs.presetHint', { hint: presetHint(preset.key, preset.hint) })}</span>}
          </label>
        )}
        {type && type.auth.length > 1 && (
          <label htmlFor={`${ids}-auth`} className="flex flex-col gap-1">
            <span className="text-[13px] font-semibold text-fg-soft">{t('datasets.vfs.auth')}</span>
            <select id={`${ids}-auth`} value={method} onChange={(e) => update({ settings: { ...d.settings, auth: e.target.value } })} className={inputClass}>
              {type.auth.map((a) => (
                <option key={a} value={a}>
                  {authLabel(a)}
                </option>
              ))}
            </select>
          </label>
        )}
        {d.type === 's3' && method === 'iam' && <p className="m-0 text-[12.5px] text-danger-fg">{t('datasets.vfs.iamWarning')}</p>}
        <div className="grid gap-3 sm:grid-cols-2">
          {fields.map((f) =>
            f.secret ? (
              <SecretField
                key={f.name}
                id={`${ids}-${f.name}`}
                label={fieldLabel(f.name)}
                value={d.secrets[f.name] ?? ''}
                saved={!!d.saved[f.name] && !d.cleared.includes(f.name)}
                multiline={f.name === 'serviceAccountKey'}
                error={problem?.path === `secrets.${f.name}` ? problem.message : undefined}
                onChange={(v) => update({ secrets: { ...d.secrets, [f.name]: v } })}
                onClear={() => update({ cleared: [...d.cleared, f.name], secrets: { ...d.secrets, [f.name]: '' } })}
              />
            ) : f.choices ? (
              <label key={f.name} htmlFor={`${ids}-${f.name}`} className="flex flex-col gap-1">
                <span className="text-[13px] font-semibold text-fg-soft">{fieldLabel(f.name)}</span>
                <select id={`${ids}-${f.name}`} value={d.settings[f.name] ?? ''} onChange={(e) => update({ settings: { ...d.settings, [f.name]: e.target.value } })} className={inputClass}>
                  <option value="">{t('datasets.vfs.default')}</option>
                  {f.choices.map((c) => (
                    <option key={c} value={c}>
                      {choiceLabel(f.name, c)}
                    </option>
                  ))}
                </select>
              </label>
            ) : (
              <div key={f.name}>{text(fieldLabel(f.name), d.settings[f.name] ?? '', (v) => update({ settings: { ...d.settings, [f.name]: v } }), { mono: true, path: `settings.${f.name}`, hint: fieldHint(f.name) })}</div>
            ),
          )}
        </div>
        <div className="grid gap-3 sm:grid-cols-2">
          {d.type === 'local' ? (
            <label htmlFor={`${ids}-server-folder`} className="flex flex-col gap-1">
              <span className="text-[13px] font-semibold text-fg-soft">{t('datasets.vfs.serverFolder')}</span>
              <select
                id={`${ids}-server-folder`}
                value={d.container}
                onChange={(e) => update({ container: e.target.value })}
                className={`${inputClass} font-mono`}
              >
                <option value="">{t('datasets.vfs.serverFolderChoose')}</option>
                {/* a saved folder that is no longer chosen stays visible, so the form shows what is saved */}
                {[...new Set([...(serverFolders.data?.chosen ?? []), ...(d.container ? [d.container] : [])])].map((f) => (
                  <option key={f} value={f}>
                    {f}
                  </option>
                ))}
              </select>
              <span className="text-[12px] text-fg-muted">{t('datasets.vfs.serverFolderHint')}</span>
            </label>
          ) : d.type === 'smb' ? (
            // CWBA-1046: an SMB connection's container is the share's address
            text(t('datasets.vfs.share'), d.container, (container) => update({ container }), { mono: true, placeholder: '\\\\files.example.com\\reports', hint: t('datasets.vfs.shareHint'), path: 'container' })
          ) : (
            text(d.type === 'azure' ? t('datasets.vfs.container') : t('datasets.vfs.bucket'), d.container, (container) => update({ container }), { mono: true, placeholder: 'sales-data', path: 'container' })
          )}
          {text(d.type === 'local' ? t('datasets.vfs.prefixLocal') : d.type === 'smb' ? t('datasets.vfs.prefixShare') : t('datasets.vfs.prefix'), d.prefix, (prefix) => update({ prefix }), { mono: true, placeholder: 'exports/daily', hint: t('datasets.vfs.prefixHint'), path: 'prefix' })}
        </div>
        {/* CWBA-1046: Samba follows links on the server and hides them from clients; only the share's settings keep a
            connection inside its folder (vfs-smb README, "Links: Samba follows them itself") */}
        {d.type === 'smb' && (
          <p role="note" className="m-0 rounded-card border border-border bg-surface-muted p-3 text-[12.5px] text-fg-soft">
            {t('datasets.vfs.smbHelp')}
          </p>
        )}
        <div className="grid gap-3 sm:grid-cols-2">
          <PrincipalPicker
            kind="roles"
            label={t('datasets.vfs.roles')}
            hint={t('datasets.vfs.rolesHint')}
            names={namesOf(d.shares, 'role')}
            unknown={d.unknown}
            onChange={(names, unknown) => update({ shares: withNames(d.shares, 'role', names), unknown })}
          />
          <PrincipalPicker
            kind="users"
            label={t('datasets.vfs.users')}
            names={namesOf(d.shares, 'user')}
            unknown={d.unknown}
            onChange={(names, unknown) => update({ shares: withNames(d.shares, 'user', names), unknown })}
          />
        </div>
        {d.shares.length > 0 && <SharePermissions shares={d.shares} onChange={(shares) => update({ shares })} />}
        <Switch
          label={t('datasources.connector.usableByWorkers')}
          description={t('datasets.vfs.usableByWorkersHelp')}
          checked={d.settings[USABLE_BY_WORKERS] !== 'N'}
          onChange={(on) => update({ settings: { ...d.settings, [USABLE_BY_WORKERS]: on ? 'Y' : 'N' } })}
        />
        {problem && !problemShownAtASecretField && (
          <p role="alert" className="m-0 text-[13px] text-danger-fg">
            {problem.message}
          </p>
        )}
        {tested && (
          <p role="status" className={`m-0 text-[13px] ${tested.ok ? 'text-success-fg' : 'text-danger-fg'}`}>
            {tested.ok ? t('datasets.vfs.testOk') : t('datasets.vfs.testFailed', { message: tested.error ?? '' })}
          </p>
        )}
      </div>
    </Dialog>
  );
}

const namesOf = (shares: VfsShare[], kind: VfsShare['kind']) => shares.filter((x) => x.kind === kind).map((x) => x.name);

/** The shares of one kind made to match the picked names: a name already there keeps what it may do, a new one may read. */
function withNames(shares: VfsShare[], kind: VfsShare['kind'], names: string[]): VfsShare[] {
  const others = shares.filter((x) => x.kind !== kind);
  const mine = names.map((name) => shares.find((x) => x.kind === kind && x.name === name) ?? { kind, name, access: ['READ'] as VfsAccess[] });
  return kind === 'role' ? [...mine, ...others] : [...others, ...mine];
}

/**
 * CWBA-392: what each role or user the connection is shared with may do. Read, write and scheduled output are
 * separate permissions; a share that grants nothing is not saved, so the last one can't be unchecked.
 */
function SharePermissions({ shares, onChange }: { shares: VfsShare[]; onChange: (shares: VfsShare[]) => void }) {
  const toggle = (share: VfsShare, access: VfsAccess) => {
    const has = share.access.includes(access);
    if (has && share.access.length === 1) return;
    onChange(shares.map((x) => (x === share ? { ...x, access: VFS_ACCESS.filter((a) => (a === access ? !has : x.access.includes(a))) } : x)));
  };
  return (
    <fieldset className="m-0 flex flex-col gap-2 rounded-card border border-border p-3">
      <legend className="px-1 text-[13px] font-semibold text-fg-soft">{t('datasets.vfs.shares')}</legend>
      <p className="m-0 text-[12.5px] text-fg-muted">{t('datasets.vfs.sharesHint')}</p>
      {/* CWBA-753: one line per share, the three permissions in aligned columns under a header; each checkbox keeps
          its own name ("Read for Role Power User"). */}
      <table className="w-full border-collapse text-[13.5px]">
        <thead>
          <tr>
            <th scope="col" className="sr-only">{t('datasets.vfs.shareName')}</th>
            {VFS_ACCESS.map((a) => (
              <th key={a} scope="col" className="w-px min-w-14 break-keep px-2 pb-1 text-center align-bottom text-[12px] font-semibold leading-tight text-fg-muted">
                {t(`datasets.vfs.access.${a}`)}
              </th>
            ))}
          </tr>
        </thead>
        <tbody>
          {shares.map((share) => {
            const who = `${share.kind === 'role' ? t('datasets.vfs.kindRole') : t('datasets.vfs.kindUser')} ${share.name}`;
            return (
              <tr key={`${share.kind}:${share.name}`} className="border-t border-border">
                <th scope="row" className="max-w-0 truncate py-1.5 pr-2 text-left font-normal" title={who}>
                  <span className="text-fg-muted">{share.kind === 'role' ? t('datasets.vfs.kindRole') : t('datasets.vfs.kindUser')}</span> {share.name}
                </th>
                {VFS_ACCESS.map((a) => (
                  <td key={a} className="px-2 py-1.5 text-center">
                    <input
                      type="checkbox"
                      className="size-4 align-middle"
                      checked={share.access.includes(a)}
                      aria-label={t('datasets.vfs.accessFor', { access: t(`datasets.vfs.access.${a}`), name: who })}
                      onChange={() => toggle(share, a)}
                    />
                  </td>
                ))}
              </tr>
            );
          })}
        </tbody>
      </table>
    </fieldset>
  );
}

/**
 * CWBA-376: roles or users as removable chips, picked from the server's list (searched on the server as you type) or
 * typed: LDAP, AD and SSO names may not be listed until they sign in, so a typed name is kept and marked not found.
 */
function PrincipalPicker({
  kind,
  label,
  hint,
  names,
  unknown,
  onChange,
}: {
  kind: 'roles' | 'users';
  label: string;
  hint?: string;
  names: string[];
  unknown: string[];
  onChange: (names: string[], unknown: string[]) => void;
}) {
  const api = useDatasetSource();
  const id = useId();
  const [q, setQ] = useState('');
  const [open, setOpen] = useState(false);
  const [debounced, setDebounced] = useState('');
  useEffect(() => {
    const h = setTimeout(() => setDebounced(q.trim()), 200);
    return () => clearTimeout(h);
  }, [q]);
  const found = useQuery({
    queryKey: ['datasets', 'cloud-principals', kind, debounced],
    queryFn: ({ signal }) => api.vfsPrincipals(kind, debounced, signal),
    enabled: open,
    staleTime: 30_000,
  });
  const options = (found.data?.names ?? []).filter((n) => !names.includes(n));
  const add = (name: string, listed: boolean) => {
    const v = name.trim();
    if (!v || names.includes(v)) return;
    onChange([...names, v], listed ? unknown.filter((x) => x !== v) : [...unknown, v]);
    setQ('');
  };
  const typed = q.trim();
  const typedListed = !!found.data?.names.includes(typed);
  return (
    <div className="flex flex-col gap-1">
      <label htmlFor={id} className="text-[13px] font-semibold text-fg-soft">
        {label}
      </label>
      {names.length > 0 && (
        <ul aria-label={t('datasets.vfs.chosen', { label })} className="m-0 flex list-none flex-wrap gap-1 p-0">
          {names.map((n) => (
            <li key={n} className="flex items-center gap-1 rounded-control border border-border px-2 py-0.5 text-[12.5px]">
              <span>{n}</span>
              {unknown.includes(n) && <span className="text-[12px] text-danger-fg">{t('datasets.vfs.notFound')}</span>}
              <button
                type="button"
                aria-label={t('datasets.vfs.removeShare', { name: n })}
                onClick={() => onChange(names.filter((x) => x !== n), unknown.filter((x) => x !== n))}
                className="text-fg-muted"
              >
                <X size={12} aria-hidden="true" />
              </button>
            </li>
          ))}
        </ul>
      )}
      <div className="relative">
        <input
          id={id}
          role="combobox"
          aria-expanded={open}
          aria-controls={`${id}-list`}
          aria-autocomplete="list"
          value={q}
          placeholder={kind === 'roles' ? t('datasets.vfs.findRole') : t('datasets.vfs.findUser')}
          onFocus={() => setOpen(true)}
          onBlur={() => setTimeout(() => setOpen(false), 150)}
          onChange={(e) => (setQ(e.target.value), setOpen(true))}
          onKeyDown={(e) => {
            if (e.key === 'Enter') {
              e.preventDefault();
              add(typed, typedListed);
            }
          }}
          className={`${inputClass} w-full`}
        />
        {open && (
          <ul id={`${id}-list`} role="listbox" aria-label={t('datasets.vfs.matches', { label })} className="absolute z-10 m-0 mt-1 max-h-48 w-full list-none overflow-auto rounded-card border border-border bg-surface p-1 shadow-overlay">
            {options.map((n) => (
              <li key={n} role="option" aria-selected={false} onMouseDown={(e) => (e.preventDefault(), add(n, true))} className="cursor-pointer rounded px-2 py-1 text-[13px] hover:bg-accent-soft">
                {n}
              </li>
            ))}
            {typed && !typedListed && !names.includes(typed) && (
              <li role="option" aria-selected={false} onMouseDown={(e) => (e.preventDefault(), add(typed, false))} className="cursor-pointer rounded px-2 py-1 text-[13px] hover:bg-accent-soft">
                {t('datasets.vfs.addTyped', { name: typed })}
              </li>
            )}
            {found.data?.more && <li className="px-2 py-1 text-[12px] text-fg-muted">{t('datasets.vfs.moreFound')}</li>}
            {found.isSuccess && options.length === 0 && !typed && <li className="px-2 py-1 text-[12px] text-fg-muted">{t('datasets.vfs.noneFound')}</li>}
          </ul>
        )}
      </div>
      {hint && <span className="text-[12px] text-fg-muted">{hint}</span>}
    </div>
  );
}

function SecretField({
  id,
  label,
  value,
  saved,
  multiline,
  error,
  onChange,
  onClear,
}: {
  id: string;
  label: string;
  value: string;
  saved: boolean;
  multiline: boolean;
  /** What the server said is wrong with this secret, shown under it. */
  error?: string;
  onChange: (v: string) => void;
  onClear: () => void;
}) {
  const placeholder = saved ? t('datasets.vfs.secretSaved') : '';
  const errorId = error ? `${id}-error` : undefined;
  return (
    <div className={`flex flex-col gap-1 ${multiline ? 'sm:col-span-2' : ''}`}>
      <span className="flex items-center gap-2">
        <label htmlFor={id} className="text-[13px] font-semibold text-fg-soft">
          {label}
        </label>
        {saved && (
          <button type="button" aria-label={t('datasets.vfs.removeSecretNamed', { name: label })} onClick={onClear} className="text-[12px] text-fg-muted underline">
            {t('datasets.vfs.removeSecret')}
          </button>
        )}
      </span>
      {multiline ? (
        <textarea id={id} value={value} placeholder={placeholder} autoComplete="off" spellCheck={false} aria-invalid={error ? true : undefined} aria-describedby={errorId} onChange={(e) => onChange(e.target.value)} rows={4} className="rounded-control border border-border-strong bg-surface p-2 font-mono text-[12px] text-fg" />
      ) : (
        <input id={id} type="password" autoComplete="new-password" value={value} placeholder={placeholder} aria-invalid={error ? true : undefined} aria-describedby={errorId} onChange={(e) => onChange(e.target.value)} className={inputClass} />
      )}
      {error && (
        <p id={errorId} role="alert" className="m-0 text-[12.5px] text-danger-fg">
          {error}
        </p>
      )}
    </div>
  );
}

const FIELD_KEYS: Record<string, string> = {
  accessKey: 'datasets.vfs.field.accessKey',
  secretKey: 'datasets.vfs.field.secretKey',
  sessionToken: 'datasets.vfs.field.sessionToken',
  region: 'datasets.vfs.field.region',
  endpoint: 'datasets.vfs.field.endpoint',
  pathStyleAccess: 'datasets.vfs.field.pathStyleAccess',
  accountName: 'datasets.vfs.field.accountName',
  sharedKey: 'datasets.vfs.field.sharedKey',
  sasToken: 'datasets.vfs.field.sasToken',
  tenantId: 'datasets.vfs.field.tenantId',
  clientId: 'datasets.vfs.field.clientId',
  clientSecret: 'datasets.vfs.field.clientSecret',
  serviceAccountKey: 'datasets.vfs.field.serviceAccountKey',
  port: 'datasets.vfs.field.port',
  username: 'datasets.vfs.field.username',
  domain: 'datasets.vfs.field.domain',
  encryption: 'datasets.vfs.field.encryption',
  password: 'datasets.vfs.field.password',
};

const AUTH_KEYS: Record<string, string> = {
  keys: 'datasets.vfs.authMethod.keys',
  iam: 'datasets.vfs.authMethod.iam',
  sharedKey: 'datasets.vfs.authMethod.sharedKey',
  sas: 'datasets.vfs.authMethod.sas',
  servicePrincipal: 'datasets.vfs.authMethod.servicePrincipal',
};

/** What to fill in for the presets the server comes with, in the console's language; another preset shows the server's own hint. */
const PRESET_HINT_KEYS: Record<string, string> = {
  minio: 'datasets.vfs.presetHints.minio',
  wasabi: 'datasets.vfs.presetHints.wasabi',
  r2: 'datasets.vfs.presetHints.r2',
  b2: 'datasets.vfs.presetHints.b2',
  ibm: 'datasets.vfs.presetHints.ibm',
  oci: 'datasets.vfs.presetHints.oci',
};

const presetHint = (key: string, fromServer?: string) => (PRESET_HINT_KEYS[key] ? t(PRESET_HINT_KEYS[key] as Parameters<typeof t>[0]) : (fromServer ?? ''));
const FIELD_HINT_KEYS: Record<string, string> = {
  port: 'datasets.vfs.fieldHint.port',
  username: 'datasets.vfs.fieldHint.username',
  domain: 'datasets.vfs.fieldHint.domain',
};

/** Choices whose value is a word of the server's (SMB's encryption), shown in the console's language. */
const CHOICE_KEYS: Record<string, Record<string, string>> = {
  encryption: { 'when available': 'datasets.vfs.choice.encryption.whenAvailable', required: 'datasets.vfs.choice.encryption.required' },
};

const fieldHint = (name: string) => (FIELD_HINT_KEYS[name] ? t(FIELD_HINT_KEYS[name] as Parameters<typeof t>[0]) : undefined);
const choiceLabel = (field: string, value: string) => (CHOICE_KEYS[field]?.[value] ? t(CHOICE_KEYS[field][value] as Parameters<typeof t>[0]) : value);
const fieldLabel = (name: string) => (FIELD_KEYS[name] ? t(FIELD_KEYS[name] as Parameters<typeof t>[0]) : name);
const authLabel = (name: string) => (AUTH_KEYS[name] ? t(AUTH_KEYS[name] as Parameters<typeof t>[0]) : name);
