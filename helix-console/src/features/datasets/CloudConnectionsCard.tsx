import { useEffect, useId, useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Cloud, Pencil, Plus, Trash2, X } from 'lucide-react';
import { Button, Card, Checkbox, Dialog, toast } from '@helix/ui';
import {
  DatasetError,
  datasetKeys,
  describeError,
  useDatasetSource,
  type CloudConnection,
  type CloudConnectionChange,
  type CloudField,
  type CloudType,
  type Problem,
} from '../../api/datasets';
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
  bucket: string;
  prefix: string;
  roles: string[];
  users: string[];
  allowOutput: boolean;
  /** Names typed in this session that the server's lists don't have (CWBA-376: shown as not found; saved anyway). */
  unknown: string[];
}

const draftOf = (c: CloudConnection | undefined, types: CloudType[]): Draft =>
  c
    ? {
        id: c.id,
        name: c.name,
        type: c.type,
        settings: { ...c.settings },
        secrets: {},
        cleared: [],
        saved: { ...c.secrets },
        bucket: c.bucket,
        prefix: c.prefix ?? '',
        roles: [...c.roles],
        users: [...c.users],
        allowOutput: c.allowOutput === true,
        unknown: [],
      }
    : { name: '', type: types[0]?.key ?? 's3', settings: {}, secrets: {}, cleared: [], saved: {}, bucket: '', prefix: '', roles: [], users: [], allowOutput: false, unknown: [] };

/** What the server takes: only the chosen method's fields; secrets left empty are left out (kept). */
function changeOf(d: Draft, type: CloudType | undefined): CloudConnectionChange {
  const method = d.settings.auth || type?.auth[0] || '';
  const applies = (f: CloudField) => !f.auth || f.auth.includes(method);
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
  return {
    name: d.name.trim(),
    type: d.type,
    settings,
    secrets,
    bucket: d.bucket.trim(),
    prefix: d.prefix.trim() || null,
    roles: d.roles,
    users: d.users,
    allowOutput: d.allowOutput,
  };
}

/**
 * Administration: cloud storage connections for datasets (CWBA-367). Administrators make S3, Azure and GCS connections
 * here, limit each to a bucket and folder, and choose who may use it; dataset authors then pick it in the dataset
 * wizard without ever seeing its credentials. Secrets are write-only: once saved, they are never shown again.
 */
export function CloudConnectionsCard() {
  const api = useDatasetSource();
  const queryClient = useQueryClient();
  const connections = useQuery({ queryKey: datasetKeys.cloudConnections, queryFn: ({ signal }) => api.cloudConnections(signal) });
  const types = useQuery({ queryKey: datasetKeys.cloudConnectionTypes, queryFn: ({ signal }) => api.cloudConnectionTypes(signal) });
  const [editing, setEditing] = useState<Draft | null>(null);
  const [deleting, setDeleting] = useState<{ connection: CloudConnection; inUse?: Problem[] } | null>(null);

  const refresh = () => {
    void queryClient.invalidateQueries({ queryKey: datasetKeys.cloudConnections });
    void queryClient.invalidateQueries({ queryKey: datasetKeys.fileConnections });
  };

  const remove = useMutation({
    mutationFn: ({ id, confirm }: { id: string; confirm: boolean }) => api.deleteCloudConnection(id, confirm),
    onSuccess: () => {
      toast(t('datasets.cloud.deleted', { name: deleting?.connection.name ?? '' }));
      setDeleting(null);
      refresh();
    },
    onError: (e: Error) => {
      if (e instanceof DatasetError && e.code === 'in-use' && deleting) setDeleting({ ...deleting, inUse: e.problems });
      else toast(t('datasets.cloud.deleteFailed', { message: describeError(e) }), { tone: 'danger' });
    },
  });

  const typeLabel = (key: string) => types.data?.find((x) => x.key === key)?.label ?? key;

  return (
    <Card className="flex flex-col gap-4 p-6">
      <div>
        <h2 className="m-0 flex items-center gap-2 text-[17px] font-extrabold">
          <Cloud size={18} aria-hidden="true" />
          {t('datasets.cloud.title')}
        </h2>
        <p className="m-0 mt-1 text-fg-muted">{t('datasets.cloud.intro')}</p>
      </div>
      {connections.isPending ? (
        <p className="m-0 text-fg-muted">{t('datasets.cloud.loading')}</p>
      ) : connections.isError ? (
        <QueryError error={connections.error} onRetry={() => void connections.refetch()} />
      ) : (
        <>
          {connections.data.length === 0 ? (
            <p className="m-0 text-[13.5px] text-fg-muted">{t('datasets.cloud.none')}</p>
          ) : (
            <ul aria-label={t('datasets.cloud.title')} className="m-0 flex list-none flex-col gap-2 p-0">
              {connections.data.map((c) => (
                <li key={c.id} aria-label={c.name} className="flex flex-wrap items-center gap-3 rounded-card border border-border px-3 py-2">
                  <div className="flex min-w-0 flex-1 flex-col">
                    <span className="font-semibold">
                      {c.name} <span className="font-normal text-fg-muted">· {typeLabel(c.type)}</span>
                    </span>
                    <span className="font-mono text-[12.5px] text-fg-muted">{c.prefix ? `${c.bucket}/${c.prefix}` : c.bucket}</span>
                    <span className="text-[12.5px] text-fg-muted">
                      {c.roles.length || c.users.length
                        ? t('datasets.cloud.sharedWith', { who: [...c.roles, ...c.users].join(', ') })
                        : t('datasets.cloud.adminsOnly')}
                      {c.allowOutput && ` · ${t('datasets.cloud.outputAllowed')}`}
                    </span>
                  </div>
                  <Button size="sm" variant="ghost" aria-label={t('datasets.cloud.editNamed', { name: c.name })} onClick={() => setEditing(draftOf(c, types.data ?? []))}>
                    <Pencil size={13} aria-hidden="true" />
                    {t('common.edit')}
                  </Button>
                  <Button size="sm" variant="ghost" aria-label={t('datasets.cloud.deleteNamed', { name: c.name })} onClick={() => setDeleting({ connection: c })}>
                    <Trash2 size={13} aria-hidden="true" />
                    {t('common.delete')}
                  </Button>
                </li>
              ))}
            </ul>
          )}
          {types.data && types.data.length === 0 ? (
            <p className="m-0 text-[13px] text-fg-muted">{t('datasets.cloud.noTypes')}</p>
          ) : (
            <div>
              <Button size="sm" disabled={!types.data} onClick={() => setEditing(draftOf(undefined, types.data ?? []))}>
                <Plus size={14} aria-hidden="true" />
                {t('datasets.cloud.add')}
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
            toast(t('datasets.cloud.saved', { name: c.name }));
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
        title={t('datasets.cloud.deleteTitle', { name: deleting?.connection.name ?? '' })}
        description={deleting?.inUse ? t('datasets.cloud.deleteInUse', { count: deleting.inUse.length }) : t('datasets.cloud.deleteIntro')}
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
              {deleting?.inUse ? t('datasets.cloud.deleteAnyway') : t('common.delete')}
            </Button>
          </>
        }
      >
        {deleting?.inUse && (
          <ul aria-label={t('datasets.cloud.usedBy')} className="m-0 flex list-disc flex-col gap-0.5 pl-5 text-[13.5px]">
            {deleting.inUse.map((p) => (
              <li key={p.path}>{p.message}</li>
            ))}
          </ul>
        )}
      </Dialog>
    </Card>
  );
}

function ConnectionEditor({ draft, types, onClose, onSaved }: { draft: Draft; types: CloudType[]; onClose: () => void; onSaved: (c: CloudConnection) => void }) {
  const api = useDatasetSource();
  const [d, setD] = useState<Draft>(draft);
  const [tested, setTested] = useState<{ ok: boolean; error?: string } | null>(null);
  const [problem, setProblem] = useState<{ path?: string; message: string } | null>(null);
  const ids = useId();
  const type = types.find((x) => x.key === d.type);
  const method = d.settings.auth || type?.auth[0] || '';
  const fields = (type?.fields ?? []).filter((f) => f.name !== 'auth' && f.name !== 'preset' && (!f.auth || f.auth.includes(method)));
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
    mutationFn: () => api.testCloudConnection(changeOf(d, type), d.id),
    onSuccess: setTested,
    onError: fail,
  });
  const save = useMutation({
    mutationFn: () => (d.id ? api.updateCloudConnection(d.id, changeOf(d, type)) : api.createCloudConnection(changeOf(d, type))),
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
      title={d.id ? t('datasets.cloud.editTitle', { name: draft.name }) : t('datasets.cloud.addTitle')}
      description={t('datasets.cloud.editorIntro')}
      actions={
        <>
          <Button size="sm" onClick={onClose}>
            {t('common.cancel')}
          </Button>
          <Button
            size="sm"
            disabled={test.isPending}
            onClick={() => (unfilled ? setProblem({ path: 'settings.endpoint', message: t('datasets.cloud.fillEndpoint') }) : (setProblem(null), test.mutate()))}
          >
            {test.isPending ? t('datasets.cloud.testing') : t('datasets.cloud.test')}
          </Button>
          <Button
            size="sm"
            variant="primary"
            disabled={save.isPending}
            onClick={() => (unfilled ? setProblem({ path: 'settings.endpoint', message: t('datasets.cloud.fillEndpoint') }) : (setProblem(null), save.mutate()))}
          >
            {save.isPending ? t('datasets.cloud.saving') : t('common.save')}
          </Button>
        </>
      }
    >
      <div className="flex flex-col gap-3">
        <div className="grid gap-3 sm:grid-cols-2">
          {text(t('datasets.cloud.name'), d.name, (name) => update({ name }), { placeholder: 'Sales bucket', path: 'name' })}
          <label htmlFor={`${ids}-type`} className="flex flex-col gap-1">
            <span className="text-[13px] font-semibold text-fg-soft">{t('datasets.cloud.type')}</span>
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
            <span className="text-[13px] font-semibold text-fg-soft">{t('datasets.cloud.store')}</span>
            <select id={`${ids}-preset`} value={d.settings.preset ?? ''} onChange={(e) => choosePreset(e.target.value)} className={inputClass}>
              <option value="">{t('datasets.cloud.amazonS3')}</option>
              {type.presets.map((p) => (
                <option key={p.key} value={p.key}>
                  {p.label}
                </option>
              ))}
            </select>
            {preset && <span className="text-[12px] text-fg-muted">{t('datasets.cloud.presetHint', { hint: preset.hint ?? '' })}</span>}
          </label>
        )}
        {type && type.auth.length > 1 && (
          <label htmlFor={`${ids}-auth`} className="flex flex-col gap-1">
            <span className="text-[13px] font-semibold text-fg-soft">{t('datasets.cloud.auth')}</span>
            <select id={`${ids}-auth`} value={method} onChange={(e) => update({ settings: { ...d.settings, auth: e.target.value } })} className={inputClass}>
              {type.auth.map((a) => (
                <option key={a} value={a}>
                  {authLabel(a)}
                </option>
              ))}
            </select>
          </label>
        )}
        {d.type === 's3' && method === 'iam' && <p className="m-0 text-[12.5px] text-danger-fg">{t('datasets.cloud.iamWarning')}</p>}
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
                onChange={(v) => update({ secrets: { ...d.secrets, [f.name]: v } })}
                onClear={() => update({ cleared: [...d.cleared, f.name], secrets: { ...d.secrets, [f.name]: '' } })}
              />
            ) : f.choices ? (
              <label key={f.name} htmlFor={`${ids}-${f.name}`} className="flex flex-col gap-1">
                <span className="text-[13px] font-semibold text-fg-soft">{fieldLabel(f.name)}</span>
                <select id={`${ids}-${f.name}`} value={d.settings[f.name] ?? ''} onChange={(e) => update({ settings: { ...d.settings, [f.name]: e.target.value } })} className={inputClass}>
                  <option value="">{t('datasets.cloud.default')}</option>
                  {f.choices.map((c) => (
                    <option key={c} value={c}>
                      {c}
                    </option>
                  ))}
                </select>
              </label>
            ) : (
              <div key={f.name}>{text(fieldLabel(f.name), d.settings[f.name] ?? '', (v) => update({ settings: { ...d.settings, [f.name]: v } }), { mono: true, path: `settings.${f.name}` })}</div>
            ),
          )}
        </div>
        <div className="grid gap-3 sm:grid-cols-2">
          {text(d.type === 'azure' ? t('datasets.cloud.container') : t('datasets.cloud.bucket'), d.bucket, (bucket) => update({ bucket }), { mono: true, placeholder: 'sales-data', path: 'bucket' })}
          {text(t('datasets.cloud.prefix'), d.prefix, (prefix) => update({ prefix }), { mono: true, placeholder: 'exports/daily', hint: t('datasets.cloud.prefixHint'), path: 'prefix' })}
        </div>
        <div className="grid gap-3 sm:grid-cols-2">
          <PrincipalPicker
            kind="roles"
            label={t('datasets.cloud.roles')}
            hint={t('datasets.cloud.rolesHint')}
            names={d.roles}
            unknown={d.unknown}
            onChange={(roles, unknown) => update({ roles, unknown })}
          />
          <PrincipalPicker kind="users" label={t('datasets.cloud.users')} names={d.users} unknown={d.unknown} onChange={(users, unknown) => update({ users, unknown })} />
        </div>
        <div className="flex flex-col gap-1">
          <Checkbox checked={d.allowOutput} onChange={(allowOutput) => update({ allowOutput })} label={t('datasets.cloud.allowOutput')} />
          <p className="m-0 pl-6 text-[12.5px] text-fg-muted">{t('datasets.cloud.allowOutputHint')}</p>
        </div>
        {problem && (
          <p role="alert" className="m-0 text-[13px] text-danger-fg">
            {problem.message}
          </p>
        )}
        {tested && (
          <p role="status" className={`m-0 text-[13px] ${tested.ok ? 'text-success-fg' : 'text-danger-fg'}`}>
            {tested.ok ? t('datasets.cloud.testOk') : t('datasets.cloud.testFailed', { message: tested.error ?? '' })}
          </p>
        )}
      </div>
    </Dialog>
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
    queryFn: ({ signal }) => api.cloudPrincipals(kind, debounced, signal),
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
        <ul aria-label={t('datasets.cloud.chosen', { label })} className="m-0 flex list-none flex-wrap gap-1 p-0">
          {names.map((n) => (
            <li key={n} className="flex items-center gap-1 rounded-control border border-border px-2 py-0.5 text-[12.5px]">
              <span>{n}</span>
              {unknown.includes(n) && <span className="text-[11.5px] text-danger-fg">{t('datasets.cloud.notFound')}</span>}
              <button
                type="button"
                aria-label={t('datasets.cloud.removeShare', { name: n })}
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
          placeholder={kind === 'roles' ? t('datasets.cloud.findRole') : t('datasets.cloud.findUser')}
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
          <ul id={`${id}-list`} role="listbox" aria-label={t('datasets.cloud.matches', { label })} className="absolute z-10 m-0 mt-1 max-h-48 w-full list-none overflow-auto rounded-card border border-border bg-surface p-1 shadow-overlay">
            {options.map((n) => (
              <li key={n} role="option" aria-selected={false} onMouseDown={(e) => (e.preventDefault(), add(n, true))} className="cursor-pointer rounded px-2 py-1 text-[13px] hover:bg-accent-soft">
                {n}
              </li>
            ))}
            {typed && !typedListed && !names.includes(typed) && (
              <li role="option" aria-selected={false} onMouseDown={(e) => (e.preventDefault(), add(typed, false))} className="cursor-pointer rounded px-2 py-1 text-[13px] hover:bg-accent-soft">
                {t('datasets.cloud.addTyped', { name: typed })}
              </li>
            )}
            {found.data?.more && <li className="px-2 py-1 text-[12px] text-fg-muted">{t('datasets.cloud.moreFound')}</li>}
            {found.isSuccess && options.length === 0 && !typed && <li className="px-2 py-1 text-[12px] text-fg-muted">{t('datasets.cloud.noneFound')}</li>}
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
  onChange,
  onClear,
}: {
  id: string;
  label: string;
  value: string;
  saved: boolean;
  multiline: boolean;
  onChange: (v: string) => void;
  onClear: () => void;
}) {
  const placeholder = saved ? t('datasets.cloud.secretSaved') : '';
  return (
    <div className={`flex flex-col gap-1 ${multiline ? 'sm:col-span-2' : ''}`}>
      <span className="flex items-center gap-2">
        <label htmlFor={id} className="text-[13px] font-semibold text-fg-soft">
          {label}
        </label>
        {saved && (
          <button type="button" aria-label={t('datasets.cloud.removeSecretNamed', { name: label })} onClick={onClear} className="text-[12px] text-fg-muted underline">
            {t('datasets.cloud.removeSecret')}
          </button>
        )}
      </span>
      {multiline ? (
        <textarea id={id} value={value} placeholder={placeholder} autoComplete="off" spellCheck={false} onChange={(e) => onChange(e.target.value)} rows={4} className="rounded-control border border-border-strong bg-surface p-2 font-mono text-[12px] text-fg" />
      ) : (
        <input id={id} type="password" autoComplete="new-password" value={value} placeholder={placeholder} onChange={(e) => onChange(e.target.value)} className={inputClass} />
      )}
    </div>
  );
}

const FIELD_KEYS: Record<string, string> = {
  accessKey: 'datasets.cloud.field.accessKey',
  secretKey: 'datasets.cloud.field.secretKey',
  sessionToken: 'datasets.cloud.field.sessionToken',
  region: 'datasets.cloud.field.region',
  endpoint: 'datasets.cloud.field.endpoint',
  pathStyleAccess: 'datasets.cloud.field.pathStyleAccess',
  accountName: 'datasets.cloud.field.accountName',
  sharedKey: 'datasets.cloud.field.sharedKey',
  sasToken: 'datasets.cloud.field.sasToken',
  tenantId: 'datasets.cloud.field.tenantId',
  clientId: 'datasets.cloud.field.clientId',
  clientSecret: 'datasets.cloud.field.clientSecret',
  serviceAccountKey: 'datasets.cloud.field.serviceAccountKey',
};

const AUTH_KEYS: Record<string, string> = {
  keys: 'datasets.cloud.authMethod.keys',
  iam: 'datasets.cloud.authMethod.iam',
  sharedKey: 'datasets.cloud.authMethod.sharedKey',
  sas: 'datasets.cloud.authMethod.sas',
  servicePrincipal: 'datasets.cloud.authMethod.servicePrincipal',
};

const fieldLabel = (name: string) => (FIELD_KEYS[name] ? t(FIELD_KEYS[name] as Parameters<typeof t>[0]) : name);
const authLabel = (name: string) => (AUTH_KEYS[name] ? t(AUTH_KEYS[name] as Parameters<typeof t>[0]) : name);
