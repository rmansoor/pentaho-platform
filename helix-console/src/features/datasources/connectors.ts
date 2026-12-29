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
