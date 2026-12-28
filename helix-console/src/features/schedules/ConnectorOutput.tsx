/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useId } from 'react';
import { useQuery } from '@tanstack/react-query';
import { Input, Select } from '@helix/ui';
import { useDataSourceSource } from '../../api/datasources';
import { connectorConnectionKeys, tableLabel, type SharedConnectorConnection } from '../../api/connector-connections';
import { useConnectors } from '../datasources/connectors';
import { Field } from './RecurrenceFields';
import { t } from '../../i18n';

/*
 * A report's rows written to a connector table (CWBA-729). A schedule names it in its output location as
 * "connector:<connection>/<table>?mode=APPEND|REPLACE", both parts URL-encoded. The table must already exist; each run
 * writes the report's rows (its main query, with the schedule's parameter values) as the schedule's owner, who needs
 * the connection shared with them for Write. The server checks all of it on save and again on every run.
 */

export const CONNECTOR_PREFIX = 'connector:';

export type ConnectorMode = 'APPEND' | 'REPLACE';

export interface ConnectorTarget {
  connection: string;
  table: string;
  mode: ConnectorMode;
}

export const isConnectorOutput = (output: string) => output.startsWith(CONNECTOR_PREFIX);

/** Only a report's rows can go to a table. */
export const canWriteRows = (file: string) => file.toLowerCase().endsWith('.prpt');

const decode = (s: string) => {
  try {
    return decodeURIComponent(s);
  } catch {
    return s;
  }
};

/** "connector:<connection>/<table>?mode=…" -> its parts; null for any other output. */
export function parseConnectorOutput(output: string): ConnectorTarget | null {
  if (!isConnectorOutput(output)) return null;
  let rest = output.slice(CONNECTOR_PREFIX.length);
  let mode: ConnectorMode = 'APPEND';
  const q = rest.indexOf('?');
  if (q >= 0) {
    const m = /(?:^|&)mode=([^&]*)/i.exec(rest.slice(q + 1));
    if (m && decode(m[1]!).toUpperCase() === 'REPLACE') mode = 'REPLACE';
    rest = rest.slice(0, q);
  }
  const slash = rest.indexOf('/');
  return {
    connection: decode(slash < 0 ? rest : rest.slice(0, slash)),
    table: slash < 0 ? '' : decode(rest.slice(slash + 1)),
    mode,
  };
}

export const connectorOutput = ({ connection, table, mode }: ConnectorTarget) =>
  `${CONNECTOR_PREFIX}${encodeURIComponent(connection)}/${encodeURIComponent(table)}?mode=${mode}`;

/** A connector output as people read it: "<connection> / <table> (adds rows)". */
export function describeConnectorOutput(output: string): string {
  const target = parseConnectorOutput(output);
  if (!target) return output;
  return t('schedules.connector.describe', { connection: target.connection, table: target.table, mode: target.mode });
}

/** Why the form can't be saved with this output as things stand, or null. The server checks it again. */
export function connectorTargetProblem(output: string, writable: SharedConnectorConnection[] | undefined, canReplace: boolean | undefined): string | null {
  const target = parseConnectorOutput(output);
  if (!target) return null;
  if (!target.connection) return t('schedules.connector.chooseConnection');
  if (writable && !writable.some((c) => c.name === target.connection)) return t('schedules.connector.notOpen');
  if (!target.table.trim()) return t('schedules.connector.chooseTable');
  if (target.mode === 'REPLACE' && canReplace === false) return t('schedules.connector.replaceUnsupported');
  return null;
}

/** The connector connections shared with the signed-in user for Write, asked for only when `enabled`. */
export function useWritableConnections(enabled: boolean) {
  const api = useDataSourceSource().connectorConnections;
  return useQuery({
    queryKey: connectorConnectionKeys.shared('WRITE'),
    queryFn: ({ signal }) => api!.shared('WRITE', signal),
    enabled: enabled && !!api,
    retry: false,
    staleTime: 30_000,
  });
}

/** Whether the connection's connector replaces a table's rows in one transaction; undefined while not known. */
export function useCanReplace(connection: string, writable: SharedConnectorConnection[] | undefined): boolean | undefined {
  const connectors = useConnectors();
  const shared = writable?.find((c) => c.name === connection);
  // the connector list is for data source managers; anyone else doesn't learn the capabilities, and the server decides
  const connector = shared && connectors.data?.find((c) => c.id === shared.connector);
  if (!connector) return undefined;
  return connector.capabilities.includes('replace') && connector.capabilities.includes('transactions');
}

/**
 * A connector connection shared with you for Write, one of its tables and how a run writes to it. Only connectors that
 * replace in one transaction offer REPLACE. `otherOwner`: an administrator scheduling for someone else.
 */
export function ConnectorTargetField({ value, onChange, otherOwner }: { value: string; onChange: (output: string) => void; otherOwner?: string }) {
  const api = useDataSourceSource().connectorConnections;
  const id = useId();
  const target = parseConnectorOutput(value) ?? { connection: '', table: '', mode: 'APPEND' as ConnectorMode };
  const writable = useWritableConnections(true);
  const canReplace = useCanReplace(target.connection, writable.data);
  const known = writable.data?.some((c) => c.name === target.connection) ?? false;
  const tables = useQuery({
    queryKey: connectorConnectionKeys.tables(target.connection),
    queryFn: ({ signal }) => api!.tables(target.connection, signal),
    enabled: !!api && known,
    retry: false,
    staleTime: 30_000,
  });
  const set = (patch: Partial<ConnectorTarget>) => onChange(connectorOutput({ ...target, ...patch }));
  const listed = (tables.data ?? []).map(tableLabel);

  const connectionHint = writable.isError
    ? t('schedules.connector.connectionsFailed', { message: (writable.error as Error).message })
    : writable.data?.length === 0
      ? t('schedules.connector.noConnections')
      : otherOwner
        ? t('schedules.connector.checkedFor', { owner: otherOwner })
        : t('schedules.connector.connectionHint');

  return (
    <div className="flex flex-col gap-4">
      <Field label={t('schedules.connector.connection')} hint={connectionHint}>
        {(fid) => (
          <Select id={fid} value={target.connection} onChange={(e) => set({ connection: e.target.value, table: '', mode: 'APPEND' })} size="md" className="w-full">
            <option value="">{t('schedules.connector.chooseConnection')}</option>
            {(writable.data ?? []).map((c) => (
              <option key={c.id} value={c.name}>
                {c.name}
              </option>
            ))}
            {target.connection && !known && <option value={target.connection}>{t('schedules.connector.unavailable', { name: target.connection })}</option>}
          </Select>
        )}
      </Field>
      {target.connection && (
        <Field label={t('schedules.connector.table')} hint={tables.isError ? t('schedules.connector.tablesFailed') : t('schedules.connector.tableHint')}>
          {(fid) =>
            tables.isError || !known ? (
              <Input id={fid} value={target.table} onChange={(e) => set({ table: e.target.value })} className="w-full font-mono text-[13px]" />
            ) : (
              <Select id={fid} value={target.table} onChange={(e) => set({ table: e.target.value })} size="md" className="w-full">
                <option value="">{tables.isPending ? t('common.loading') : t('schedules.connector.chooseTable')}</option>
                {listed.map((name) => (
                  <option key={name} value={name}>
                    {name}
                  </option>
                ))}
                {target.table && !listed.includes(target.table) && !tables.isPending && <option value={target.table}>{target.table}</option>}
              </Select>
            )
          }
        </Field>
      )}
      <fieldset className="m-0 flex flex-col gap-2 border-0 p-0">
        <legend className="mb-1 p-0 text-[13px] font-semibold text-fg-soft">{t('schedules.connector.mode')}</legend>
        {(['APPEND', 'REPLACE'] as const).map((m) => {
          const off = m === 'REPLACE' && canReplace === false;
          return (
            <label key={m} className={`flex items-start gap-2 text-[13.5px] ${off ? 'opacity-60' : 'cursor-pointer'}`}>
              <input
                type="radio"
                name={`${id}-mode`}
                checked={target.mode === m}
                disabled={off && target.mode !== m}
                onChange={() => set({ mode: m })}
                aria-describedby={`${id}-${m}-hint`}
                className="mt-1 size-4 accent-[var(--hx-accent)]"
              />
              <span className="flex flex-col">
                <span>{t(`schedules.connector.modes.${m}`)}</span>
                <span id={`${id}-${m}-hint`} className="text-[12.5px] text-fg-muted">
                  {off ? t('schedules.connector.replaceUnsupported') : t(`schedules.connector.modeHints.${m}`)}
                </span>
              </span>
            </label>
          );
        })}
      </fieldset>
      <p className="m-0 text-[12.5px] text-fg-muted">{t('schedules.connector.rowsNote')}</p>
    </div>
  );
}
