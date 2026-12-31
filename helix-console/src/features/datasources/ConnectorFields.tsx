/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useEffect, useId, type ReactNode } from 'react';
import { cn, Switch } from '@helix/ui';
import { API_ROOT } from '../../api/http';
import { CONNECTOR_FIELDS, USABLE_BY_WORKERS, type ConnectionForm, type Connector, type ConnectorProperty } from '../../api/datasources';
import { settingValue, shown, usableByWorkers, type FieldKey } from './connectors';
import { t, type MessageKey } from '../../i18n';

const inputClass = 'h-10 w-full rounded-control border border-border-strong bg-surface px-3 text-fg';

/**
 * A connector plugin's connection settings (CWBA-622), generated from its descriptor: basic and sign-in settings,
 * advanced ones folded away, settings that depend on another one shown only when they apply. Secrets are write-only:
 * when editing, a blank one keeps the saved value.
 */
export default function ConnectorFields({
  connector,
  form,
  editing,
  onChange,
}: {
  connector: Connector;
  form: ConnectionForm;
  editing: boolean;
  onChange: (next: ConnectionForm) => void;
}) {
  // Defaults become values, so that what the form shows is what is saved.
  useEffect(() => {
    const settings = { ...(form.settings ?? {}) };
    let changed = false;
    for (const p of connector.properties) {
      const field = (CONNECTOR_FIELDS as Record<string, FieldKey>)[p.name];
      if (!field && !p.secret && p.default != null && (settings[p.name] == null || settings[p.name] === '')) {
        settings[p.name] = String(p.default);
        changed = true;
      }
    }
    // CWBA-624d: usable by workers unless an administrator turns it off. CWBA-1369: a new connection starts with the
    // connector's default (off for a database file on this server); an existing one keeps what it has.
    const fresh = !editing ? (connector.workersDefault === false ? 'N' : 'Y') : null;
    if (fresh != null && settings[USABLE_BY_WORKERS] !== fresh) {
      settings[USABLE_BY_WORKERS] = fresh;
      changed = true;
    } else if (settings[USABLE_BY_WORKERS] == null || settings[USABLE_BY_WORKERS] === '') {
      settings[USABLE_BY_WORKERS] = 'Y';
      changed = true;
    }
    if (changed) onChange({ ...form, settings });
    // only when the connector changes
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [connector.id]);

  const set = (p: ConnectorProperty, value: string) => {
    const field = (CONNECTOR_FIELDS as Record<string, FieldKey>)[p.name];
    onChange(field ? { ...form, [field]: value } : { ...form, settings: { ...(form.settings ?? {}), [p.name]: value } });
  };
  const visible = connector.properties.filter((p) => shown(form, p, connector.properties));
  const group = (g: ConnectorProperty['group']) => visible.filter((p) => p.group === g);
  const field = (p: ConnectorProperty) => <Setting key={p.name} property={p} value={settingValue(form, p)} editing={editing} onChange={(v) => set(p, v)} />;
  const advanced = group('advanced');

  return (
    <div className="flex flex-col gap-5">
      <div className="flex items-start gap-3">
        {connector.icon && <img src={`${API_ROOT}/${connector.icon}`} alt="" width={28} height={28} className="mt-0.5 shrink-0" />}
        <div className="flex flex-col gap-1">
          {connector.description && <p className="m-0 text-[13px] text-fg-soft">{connector.description}</p>}
          {connector.capabilities.length > 0 && (
            <p className="m-0 text-[12.5px] text-fg-muted">
              {t('datasources.connector.capabilities', {
                list: connector.capabilities.map((c) => capabilityLabel(c)).join(', '),
              })}
            </p>
          )}
        </div>
      </div>
      {group('basic').map(field)}
      {group('auth').length > 0 && (
        <fieldset className="m-0 flex flex-col gap-4 border-0 p-0">
          <legend className="mb-2 p-0 text-[13px] font-semibold text-fg-soft">{t('datasources.connector.signIn')}</legend>
          {group('auth').map(field)}
        </fieldset>
      )}
      <Switch
        label={t('datasources.connector.usableByWorkers')}
        description={
          connector.workersDefault === false
            ? `${t('datasources.connector.usableByWorkersHelp')} ${t('datasources.connector.usableByWorkersFileNote')}`
            : t('datasources.connector.usableByWorkersHelp')
        }
        checked={usableByWorkers(form)}
        onChange={(on) => onChange({ ...form, settings: { ...(form.settings ?? {}), [USABLE_BY_WORKERS]: on ? 'Y' : 'N' } })}
      />
      {advanced.length > 0 && (
        <details className="flex flex-col gap-4">
          <summary className="cursor-pointer text-[13px] font-semibold text-fg-soft">{t('datasources.connector.advanced')}</summary>
          <div className="mt-4 flex flex-col gap-4">{advanced.map(field)}</div>
        </details>
      )}
    </div>
  );
}

const CAPABILITIES: Record<string, MessageKey> = {
  read: 'datasources.connector.can.read',
  write: 'datasources.connector.can.write',
  replace: 'datasources.connector.can.replace',
  upsert: 'datasources.connector.can.upsert',
  'bulk-load': 'datasources.connector.can.bulkLoad',
  pushdown: 'datasources.connector.can.pushdown',
  browse: 'datasources.connector.can.browse',
  sql: 'datasources.connector.can.sql',
  test: 'datasources.connector.can.test',
  transactions: 'datasources.connector.can.transactions',
  files: 'datasources.connector.can.files',
};

function capabilityLabel(c: string): string {
  const key = CAPABILITIES[c];
  return key ? t(key) : c;
}

function Setting({
  property: p,
  value,
  editing,
  onChange,
}: {
  property: ConnectorProperty;
  value: string;
  editing: boolean;
  onChange: (value: string) => void;
}) {
  const hint = p.secret && editing ? t('datasources.connector.keepSecret') : (p.help ?? undefined);
  if (p.type === 'bool') {
    return (
      <Labelled label={p.label} hint={hint} inline>
        {(id, describedBy) => (
          <input
            id={id}
            type="checkbox"
            checked={value === 'true'}
            aria-describedby={describedBy}
            onChange={(e) => onChange(e.target.checked ? 'true' : 'false')}
            className="size-4"
          />
        )}
      </Labelled>
    );
  }
  return (
    <Labelled label={p.required ? `${p.label} *` : p.label} hint={hint}>
      {(id, describedBy) =>
        p.type === 'enum' && p.values ? (
          <select id={id} value={value} aria-describedby={describedBy} aria-required={p.required} onChange={(e) => onChange(e.target.value)} className={inputClass}>
            {!p.required && <option value="">{t('datasources.connector.notSet')}</option>}
            {p.values.map((v) => (
              <option key={v} value={v}>
                {v}
              </option>
            ))}
          </select>
        ) : p.type === 'text' && !p.secret ? (
          <textarea id={id} value={value} rows={4} aria-describedby={describedBy} aria-required={p.required} onChange={(e) => onChange(e.target.value)} className={cn(inputClass, 'h-auto py-2 font-mono text-[13px]')} />
        ) : (
          <input
            id={id}
            type={p.secret ? 'password' : 'text'}
            inputMode={p.type === 'int' ? 'numeric' : undefined}
            autoComplete={p.secret ? 'new-password' : 'off'}
            value={value}
            aria-describedby={describedBy}
            aria-required={p.required}
            onChange={(e) => onChange(e.target.value)}
            className={inputClass}
          />
        )
      }
    </Labelled>
  );
}

function Labelled({
  label,
  hint,
  inline,
  children,
}: {
  label: string;
  hint?: string;
  inline?: boolean;
  children: (id: string, describedBy: string | undefined) => ReactNode;
}) {
  const id = useId();
  const hintId = `${id}-hint`;
  const labelEl = (
    <label htmlFor={id} className="text-[13px] font-semibold text-fg-soft">
      {label}
    </label>
  );
  return (
    <div className="flex flex-col gap-1.5">
      {inline ? (
        <div className="flex items-center gap-2">
          {children(id, hint ? hintId : undefined)}
          {labelEl}
        </div>
      ) : (
        <>
          {labelEl}
          {children(id, hint ? hintId : undefined)}
        </>
      )}
      {hint && (
        <p id={hintId} className="m-0 text-[12.5px] text-fg-muted">
          {hint}
        </p>
      )}
    </div>
  );
}
