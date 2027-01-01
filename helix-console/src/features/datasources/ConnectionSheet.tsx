/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { lazy, Suspense, useEffect, useId, useRef, useState, type FormEvent, type ReactNode } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { CheckCircle2, PlugZap, XCircle } from 'lucide-react';
import { Button, cn, Dialog, toast } from '@helix/ui';
import {
  CONNECTOR_TYPE_PREFIX,
  connectionBody,
  dataSourceKeys,
  useDatabaseTypes,
  useDataSourceSource,
  type ConnectionForm,
  UPGRADE_STATUS,
} from '../../api/datasources';
import { ApiError } from '../../api/http';
import { QueryError } from '../files/QueryError';
import { t } from '../../i18n';
import { missingSetting, startValues, useConnectors, useDriverNeeded, type Applied } from './connectors';
import { hasBuiltInNamed, twinOf, typeOptions } from './typeChoices';
import { NewNativeConnection } from './ConnectorConnectionsCard';
import { NotInstalledConnectors, useNotInstalledConnectors } from './NotInstalledConnectors';

/** A connector plugin's settings (CWBA-622), loaded only when a connector type is chosen. */
const ConnectorFields = lazy(() => import('./ConnectorFields'));
/** CWBA-1370: the files of a saved connection whose connector takes uploads (DuckDB). */
const ConnectionFiles = lazy(() => import('./ConnectionFiles'));

export type ConnectionTarget = { kind: 'new' } | { kind: 'edit'; name: string };

const inputClass = 'h-10 w-full rounded-control border border-border-strong bg-surface px-3 text-fg';

const empty = (): ConnectionForm => ({
  name: '',
  typeShortName: '',
  access: 'NATIVE',
  host: 'localhost',
  port: '',
  database: '',
  username: '',
  password: '',
  raw: {},
});

/** New or edit a database (JDBC) connection, with a server-side connection test. */
export function ConnectionSheet({ target, onClose }: { target: ConnectionTarget | null; onClose: () => void }) {
  // CWBA-946: a native connector chosen in the type list opens its own editor instead of this form
  const [native, setNative] = useState<string | null>(null);
  return (
    <>
    <Dialog
      variant="sheet"
      open={target !== null}
      onClose={onClose}
      title={target?.kind === 'edit' ? t('datasources.connection.edit', { name: target.name }) : t('datasources.newConnection')}
      description={t('datasources.connection.description')}
      actions={null}
    >
      {target && (
        <ConnectionBody
          key={target.kind === 'edit' ? target.name : 'new'}
          target={target}
          onClose={onClose}
          onNative={(id) => {
            setNative(id);
            onClose();
          }}
        />
      )}
    </Dialog>
    {native && <NewNativeConnection connectorId={native} onClose={() => setNative(null)} />}
    </>
  );
}

/** CWBA-946: the type list's value for a native connector, which opens the connector's own editor. */
const NATIVE_PREFIX = 'native:';

function ConnectionBody({ target, onClose, onNative }: { target: ConnectionTarget; onClose: () => void; onNative: (connectorId: string) => void }) {
  const source = useDataSourceSource();
  const queryClient = useQueryClient();
  const types = useDatabaseTypes();
  const connectors = useConnectors();
  const driverNeeded = useDriverNeeded();
  const notInstalledOffers = useNotInstalledConnectors(target.kind === 'new');
  const existing = useQuery({
    queryKey: ['datasources', 'connection', target.kind === 'edit' ? target.name : ''],
    queryFn: ({ signal }) => source.getConnection((target as { name: string }).name, signal),
    enabled: target.kind === 'edit',
  });
  const [form, setForm] = useState<ConnectionForm | null>(target.kind === 'new' ? empty() : null);
  // set once Test or Create was pressed with something missing (CWBA-785)
  const [tried, setTried] = useState(false);
  const formRef = useRef<HTMLFormElement>(null);
  const [result, setResult] = useState<{ ok: boolean; message: string } | null>(null);
  const formId = useId();
  // CWBA-1420: what choosing a type put in the form's connection fields, to tell it from what the person typed
  const applied = useRef<Applied>({});

  useEffect(() => {
    if (target.kind === 'edit' && existing.data && !form) setForm(existing.data);
  }, [existing.data, form, target.kind]);
  // New connections start with no type chosen: the first in the list was a demo database (CWBA-785, C3).

  const test = useMutation({
    mutationFn: (body: string) => source.testConnection(body),
    onSuccess: setResult,
    onError: (e: Error) => setResult({ ok: false, message: e instanceof ApiError && e.status >= 500 ? t('datasources.connection.failed.notRun') : e.message }),
  });
  const save = useMutation({
    mutationFn: ({ name, body }: { name: string; body: string }) => source.saveConnection(name, body),
    onSuccess: async (_, { name }) => {
      await queryClient.invalidateQueries({ queryKey: dataSourceKeys.all });
      toast(t(target.kind === 'edit' ? 'datasources.connection.saved' : 'datasources.connection.created', { name }));
      onClose();
    },
    onError: (e: Error) => toast(t('datasources.connection.saveFailed', { message: e.message }), { tone: 'danger' }),
  });

  if (existing.isError) return <QueryError error={existing.error} onRetry={() => void existing.refetch()} />;
  if (types.isError) return <QueryError error={types.error} onRetry={() => void types.refetch()} />;
  if (!form || !types.data) return <p className="m-0 text-fg-muted">{t('common.loading')}</p>;

  const type = types.data.find((t) => t.shortName === form.typeShortName);
  const isConnector = form.typeShortName.startsWith(CONNECTOR_TYPE_PREFIX);
  const connector = isConnector ? connectors.data?.find((c) => c.type === form.typeShortName) : undefined;
  // A connector connection whose plugin isn't installed: shown, but not tested or saved
  const notInstalled = isConnector && (!type || (connectors.data !== undefined && !connector));
  // CWBA-772: types whose connector waits for a driver are listed but can't be picked
  const needingDriver = (driverNeeded.data ?? []).filter((d) => !d.type || !types.data.some((ty) => ty.shortName === d.type));
  const waitsForDriver = notInstalled ? (driverNeeded.data ?? []).find((d) => d.type === form.typeShortName) : undefined;
  // CWBA-999: a connection of a built-in type the server couldn't move to its connector says why
  const upgradeStatus = isConnector ? undefined : (form.raw.attributes as Record<string, string> | undefined)?.[UPGRADE_STATUS];
  const notInstalledText = waitsForDriver
    ? t('datasources.connector.waitsForDriver', { name: waitsForDriver.name, driver: waitsForDriver.driver ?? waitsForDriver.name })
    : t('datasources.connector.notInstalled');
  const accessTypes = type?.accessTypes.length ? type.accessTypes : ['NATIVE', 'JNDI'];
  // CWBA-1037: one entry per database; a connector and a built-in type of the same name share it
  const options = typeOptions(types.data, form.typeShortName, (name) => t('datasources.connection.builtInDriverOption', { name }));
  const twin = twinOf(types.data, form.typeShortName);
  // CWBA-946: native connectors (no database driver) in the same list, for a new connection by someone who may make them
  const mayMakeNative = target.kind === 'new' && !!source.connectorConnections;
  const nativeOptions = mayMakeNative
    ? (connectors.data ?? []).filter((c) => c.kind === 'native').map((c) => ({ value: `${NATIVE_PREFIX}${c.id}`, label: c.name }))
    : [];
  const connectorOptions = [...options.connectors, ...nativeOptions].sort((a, b) => a.label.localeCompare(b.label));
  const chooseType = (shortName: string) => {
    if (shortName.startsWith(NATIVE_PREFIX)) {
      onNative(shortName.slice(NATIVE_PREFIX.length));
      return;
    }
    const next = types.data.find((ty) => ty.shortName === shortName);
    // CWBA-1420: a NEW connection's connector starts its host, port ... with the descriptor's defaults; never on edit
    const start = target.kind === 'new' ? startValues(form, applied.current, connectors.data?.find((c) => c.type === shortName)) : null;
    if (start) applied.current = start.applied;
    setForm({
      ...form,
      ...start?.changes,
      typeShortName: shortName,
      port: start?.changes.port ?? (next?.defaultPort ? String(next.defaultPort) : form.port),
      access: next && !next.accessTypes.includes(form.access) ? (next.accessTypes[0] as 'NATIVE' | 'JNDI') : form.access,
    });
    setResult(null);
  };
  const set = <K extends keyof ConnectionForm>(key: K, value: ConnectionForm[K]) => {
    setForm({ ...form, [key]: value });
    setResult(null);
  };
  const native = form.access === 'NATIVE';
  const missing = connector ? missingSetting(form, connector, target.kind === 'edit') : null;
  const problem = !form.name.trim()
    ? t('datasources.connection.problems.name')
    : /[/\\:]/.test(form.name)
      ? t('datasources.connection.problems.nameCharacters')
      : !form.typeShortName
        ? t('datasources.connection.problems.type')
        : notInstalled
        ? notInstalledText
        : isConnector
          ? connector
            ? missing
              ? t('datasources.connector.required', { label: missing.label })
              : null
            : t('datasources.connector.loading')
          : native && !form.host.trim()
        ? t('datasources.connection.problems.host')
        : !form.database.trim()
          ? native
            ? t('datasources.connection.problems.database')
            : t('datasources.connection.problems.jndi')
          : null;
  const body = () => connectionBody(form, types.data);

  // Test or Create pressed with something missing: mark that field, say why under it and go there (CWBA-785, C3).
  const problemField: 'name' | 'type' | 'host' | 'database' | null =
    !form.name.trim() || /[/\\:]/.test(form.name)
      ? 'name'
      : !form.typeShortName
        ? 'type'
        : isConnector
        ? null
        : native && !form.host.trim()
          ? 'host'
          : !form.database.trim()
            ? 'database'
            : null;
  const errorAt = (field: 'name' | 'type' | 'host' | 'database') => (tried && problemField === field ? problem : null);
  const showProblem = () => {
    setTried(true);
    if (problemField) formRef.current?.querySelector<HTMLElement>(`[data-field="${problemField}"]`)?.focus();
  };

  const submit = (e: FormEvent) => {
    e.preventDefault();
    if (problem) return showProblem();
    if (!save.isPending) save.mutate({ name: form.name.trim(), body: body() });
  };

  return (
    <div className="flex h-full flex-col">
      <form id={formId} ref={formRef} onSubmit={submit} className="flex flex-col gap-5">
        <Field label={t('datasources.connection.name')} error={errorAt('name')}>
          {(id, { className, ...invalid }) => (
            <input
              id={id}
              data-field="name"
              value={form.name}
              disabled={target.kind === 'edit'}
              onChange={(e) => set('name', e.target.value)}
              {...invalid}
              className={cn(inputClass, className)}
            />
          )}
        </Field>
        <Field label={t('datasources.connection.type')} error={errorAt('type')}>
          {(id, { className, ...invalid }) => (
            <select
              id={id}
              data-field="type"
              value={form.typeShortName}
              onChange={(e) => chooseType(e.target.value)}
              {...invalid}
              className={cn(inputClass, className)}
            >
              {!form.typeShortName && (
                <option value="" disabled>
                  {t('datasources.connection.chooseType')}
                </option>
              )}
              {options.main.map((o) => (
                <option key={o.value} value={o.value}>
                  {o.label}
                </option>
              ))}
              {(connectorOptions.length > 0 || needingDriver.length > 0) && (
                <optgroup label={t('datasources.connector.group')}>
                  {connectorOptions.map((o) => (
                    <option key={o.value} value={o.value}>
                      {o.label}
                    </option>
                  ))}
                  {needingDriver.map((d) => (
                    <option key={d.id} value={d.type ?? d.id} disabled>
                      {hasBuiltInNamed(types.data, d.name)
                        ? t('datasources.connector.driverNeededTwinOption', { name: d.name })
                        : t('datasources.connector.driverNeededOption', { name: d.name })}
                    </option>
                  ))}
                </optgroup>
              )}
              {notInstalledOffers.length > 0 && (
                <optgroup label={t('datasources.connector.notInstalledGroup')}>
                  {notInstalledOffers.map((o) => (
                    <option key={o.id} value={`offer:${o.id}`} disabled>
                      {o.name}
                    </option>
                  ))}
                </optgroup>
              )}
              {notInstalled && !type && <option value={form.typeShortName}>{form.typeShortName}</option>}
            </select>
          )}
        </Field>

        {notInstalledOffers.length > 0 && <NotInstalledConnectors />}
        {twin && (
          <label className="-mt-3 flex items-start gap-2 text-[13px]">
            <input
              type="checkbox"
              data-field="builtInDriver"
              checked={form.typeShortName === twin.builtIn}
              onChange={(e) => chooseType(e.target.checked ? twin.builtIn : twin.connector)}
              aria-describedby={`${formId}-builtin-help`}
              className="mt-0.5 size-4"
            />
            <span>
              {t('datasources.connection.useBuiltInDriver')}
              <span id={`${formId}-builtin-help`} className="block text-fg-muted">
                {t('datasources.connection.useBuiltInDriverHelp')}
              </span>
            </span>
          </label>
        )}

        {needingDriver.length > 0 && (
          <p className="m-0 -mt-3 text-[13px] text-fg-muted">
            {t('datasources.connector.driverNeededHint', { names: needingDriver.map((d) => d.name).join(', ') })}
            {needingDriver
              .filter((d) => d.downloadUrl)
              .map((d) => (
                <span key={d.id}>
                  {' · '}
                  <a href={d.downloadUrl!} target="_blank" rel="noopener noreferrer" className="text-accent underline">
                    {t('datasources.connector.driverNeededLink', { driver: d.driver ?? d.name })}
                  </a>
                </span>
              ))}
          </p>
        )}

        <fieldset className="m-0 flex flex-col gap-2 border-0 p-0">
          <legend className="mb-2 p-0 text-[13px] font-semibold text-fg-soft">{t('datasources.connection.connectUsing')}</legend>
          <div className="flex flex-wrap gap-1.5">
            {accessTypes.map((a) => (
              <label
                key={a}
                className={cn(
                  'inline-flex h-9 cursor-pointer items-center rounded-full border px-3.5 text-[13px] font-semibold has-focus-visible:outline-2 has-focus-visible:outline-focus',
                  form.access === a ? 'border-accent bg-accent text-accent-ink' : 'border-border-strong bg-surface text-fg-soft hover:bg-accent-soft',
                )}
              >
                <input type="radio" name="access" value={a} checked={form.access === a} onChange={() => set('access', a as 'NATIVE' | 'JNDI')} className="sr-only" />
                {a === 'NATIVE' ? t('datasources.connection.native') : t('datasources.connection.jndi')}
              </label>
            ))}
          </div>
        </fieldset>

        {upgradeStatus && (
          <p role="status" className="m-0 rounded-card bg-warning-bg px-4 py-3 text-warning-fg">
            {t('datasources.upgrade.notMoved', { status: upgradeStatus })}
          </p>
        )}
        {notInstalled ? (
          <p role="alert" className="m-0 rounded-card bg-danger-bg px-4 py-3 text-danger-fg">
            {notInstalledText}
          </p>
        ) : isConnector ? (
          connector ? (
            <Suspense fallback={<p className="m-0 text-fg-muted">{t('datasources.connector.loading')}</p>}>
              <ConnectorFields
                connector={connector}
                form={form}
                editing={target.kind === 'edit'}
                onChange={(next) => {
                  setForm(next);
                  setResult(null);
                }}
              />
              {target.kind === 'edit' && connector.capabilities.includes('files') && (
                <ConnectionFiles connection={target.name} hasFolder={!!existing.data?.settings?.files?.trim()} />
              )}
            </Suspense>
          ) : connectors.isError ? (
            <QueryError error={connectors.error} onRetry={() => void connectors.refetch()} />
          ) : (
            <p className="m-0 text-fg-muted">{t('datasources.connector.loading')}</p>
          )
        ) : native ? (
          <>
            <div className="grid grid-cols-[minmax(0,1fr)_120px] gap-3">
              <Field label={t('datasources.connection.host')} error={errorAt('host')}>
                {(id, { className, ...invalid }) => (
                  <input id={id} data-field="host" value={form.host} onChange={(e) => set('host', e.target.value)} {...invalid} className={cn(inputClass, className)} />
                )}
              </Field>
              <Field label={t('datasources.connection.port')}>
                {(id) => <input id={id} inputMode="numeric" value={form.port} onChange={(e) => set('port', e.target.value)} className={inputClass} />}
              </Field>
            </div>
            <Field label={t('datasources.connection.database')} error={errorAt('database')}>
              {(id, { className, ...invalid }) => (
                <input id={id} data-field="database" value={form.database} onChange={(e) => set('database', e.target.value)} {...invalid} className={cn(inputClass, className)} />
              )}
            </Field>
            <div className="grid grid-cols-2 gap-3">
              <Field label={t('datasources.connection.user')}>
                {(id) => <input id={id} value={form.username} autoComplete="off" onChange={(e) => set('username', e.target.value)} className={inputClass} />}
              </Field>
              <Field label={t('datasources.connection.password')} hint={target.kind === 'edit' ? t('datasources.connection.keepPassword') : undefined}>
                {(id) => <input id={id} type="password" value={form.password} autoComplete="new-password" onChange={(e) => set('password', e.target.value)} className={inputClass} />}
              </Field>
            </div>
          </>
        ) : (
          <Field label={t('datasources.connection.jndiName')} hint={t('datasources.connection.jndiHint')} error={errorAt('database')}>
            {(id, { className, ...invalid }) => (
              <input
                id={id}
                data-field="database"
                value={form.database}
                onChange={(e) => set('database', e.target.value)}
                {...invalid}
                className={cn(inputClass, 'font-mono text-[13px]', className)}
              />
            )}
          </Field>
        )}

        {result && (
          <div
            role="status"
            className={cn('flex items-center gap-3 rounded-card px-4 py-3', result.ok ? 'bg-success-bg text-success-fg' : 'bg-danger-bg text-danger-fg')}
          >
            {result.ok ? <CheckCircle2 size={18} aria-hidden="true" /> : <XCircle size={18} aria-hidden="true" />}
            <span>{result.message}</span>
          </div>
        )}
      </form>

      <div className="sticky bottom-0 -mx-6 mt-auto -mb-5 flex items-center justify-end gap-2 border-t border-divider bg-surface px-6 py-4">
        {problem && <span className="mr-auto text-[13px] text-fg-muted">{problem}</span>}
        <Button
          size="sm"
          icon={<PlugZap size={15} aria-hidden="true" />}
          aria-disabled={!!problem || test.isPending}
          onClick={() => (problem ? showProblem() : !test.isPending && test.mutate(body()))}
        >
          {test.isPending ? t('datasources.connection.testing') : t('datasources.connection.test')}
        </Button>
        <Button size="sm" variant="primary" type="submit" form={formId} aria-disabled={!!problem || save.isPending} title={problem ?? undefined}>
          {save.isPending ? t('common.saving') : target.kind === 'edit' ? t('common.save') : t('datasources.connection.create')}
        </Button>
      </div>
    </div>
  );
}

function Field({
  label,
  hint,
  error,
  children,
}: {
  label: string;
  hint?: string;
  /** what is missing here, once Test or Create was pressed (CWBA-785) */
  error?: string | null;
  children: (id: string, invalid: { 'aria-invalid'?: true; 'aria-describedby'?: string; className?: string }) => ReactNode;
}) {
  const id = useId();
  const errorId = `${id}-error`;
  return (
    <div className="flex flex-col gap-1.5">
      <label htmlFor={id} className="text-[13px] font-semibold text-fg-soft">
        {label}
      </label>
      {children(id, error ? { 'aria-invalid': true, 'aria-describedby': errorId, className: 'border-danger-fg' } : {})}
      {error && (
        <p id={errorId} className="m-0 text-[12.5px] font-semibold text-danger-fg">
          {error}
        </p>
      )}
      {hint && <p className="m-0 text-[12.5px] text-fg-muted">{hint}</p>}
    </div>
  );
}
