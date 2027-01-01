/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useQuery } from '@tanstack/react-query';
import {
  CONNECTOR_FIELDS,
  USABLE_BY_WORKERS,
  useDataSourceSource,
  type ConnectionForm,
  type Connector,
  type ConnectorProperty,
  type DriverNeeded,
} from '../../api/datasources';

export type FieldKey = (typeof CONNECTOR_FIELDS)[keyof typeof CONNECTOR_FIELDS];

/** The value a setting has in the form: a connection field, else its attribute, else its default (never a secret's). */
export function settingValue(form: ConnectionForm, p: ConnectorProperty): string {
  const field = (CONNECTOR_FIELDS as Record<string, FieldKey>)[p.name];
  const v = field ? form[field] : form.settings?.[p.name];
  if (v != null && v !== '') return String(v);
  return p.secret || p.default == null ? '' : String(p.default);
}

/** The connection fields a new connection's type can start with a value in (CWBA-1420). */
export type StartField = 'host' | 'port' | 'database' | 'username';
export type Applied = Partial<Record<StartField, string>>;

/** The value a new form starts a connection field with, before anything is typed or a type is chosen. */
const START: Record<StartField, string> = { host: 'localhost', port: '', database: '', username: '' };

/**
 * CWBA-1420: choosing a connector type for a NEW connection starts its connection fields (host, port, ...) with the
 * descriptor's defaults, so the Google connectors show Google's endpoint instead of the form's `localhost`. Only a field
 * still holding an untouched value changes: empty, the form's starting value, or what the previous choice put there.
 * A value the person typed stays. Returns the form's changes and what was put there (to recognise it next time).
 * A type without a default for a field returns the field to its starting value when it still holds the previous one.
 */
export function startValues(form: ConnectionForm, applied: Applied, connector: Connector | undefined): { changes: Partial<ConnectionForm>; applied: Applied } {
  const changes: Partial<ConnectionForm> = {};
  const next: Applied = {};
  for (const field of Object.keys(START) as StartField[]) {
    const current = String(form[field] ?? '');
    const untouched = current === '' || current === START[field] || current === applied[field];
    const wanted = connector?.properties.find((p) => (CONNECTOR_FIELDS as Record<string, string>)[p.name] === field && !p.secret && p.default != null);
    if (!untouched) continue;
    const value = wanted ? String(wanted.default) : applied[field] !== undefined && current === applied[field] ? START[field] : current;
    if (value !== current) changes[field] = value;
    if (wanted) next[field] = value;
  }
  return { changes, applied: next };
}

/** Whether a setting is shown: always, or when another setting has one of the listed values. */
export function shown(form: ConnectionForm, p: ConnectorProperty, all: ConnectorProperty[]): boolean {
  if (!p.showWhen) return true;
  const other = all.find((o) => o.name === p.showWhen!.property);
  if (!other) return true;
  const value = settingValue(form, other);
  return p.showWhen.equals.some((e) => String(e) === value);
}

/** The first required setting left empty, for the editor's message; a saved secret counts as filled when editing. */
export function missingSetting(form: ConnectionForm, connector: Connector, editing: boolean): ConnectorProperty | null {
  return (
    connector.properties.find(
      (p) => p.required && shown(form, p, connector.properties) && !settingValue(form, p).trim() && !(p.secret && editing),
    ) ?? null
  );
}

/** The connectors installed on the server, once per session of the sheet. */
export function useConnectors() {
  const source = useDataSourceSource();
  return useQuery({
    queryKey: ['datasources', 'connectors'],
    queryFn: async ({ signal }) => (source.connectors ? source.connectors(signal).catch(() => [] as Connector[]) : []),
    staleTime: 60_000,
  });
}

/** Connection types that wait for a driver an administrator installs (CWBA-772). */
export function useDriverNeeded() {
  const source = useDataSourceSource();
  return useQuery({
    queryKey: ['datasources', 'driver-needed'],
    queryFn: async ({ signal }) => (source.driverNeeded ? source.driverNeeded(signal).catch(() => [] as DriverNeeded[]) : []),
    staleTime: 60_000,
  });
}

/** Whether a connector connection may be used by workers and the PDI designer (CWBA-624d): on unless it says `N`. */
export function usableByWorkers(form: ConnectionForm): boolean {
  const v = (form.settings ?? {})[USABLE_BY_WORKERS];
  return !(v != null && ['n', 'false'].includes(v.trim().toLowerCase()));
}
