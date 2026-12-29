/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

/*
 * Native connector connections (CWBA-717, CWBA-627, CWBA-628): connections on connector plugins that aren't JDBC, kept by
 * data-access with sealed secrets and shared with roles and users for Read or Write.
 *
 *   GET    /data-access/api/v2/connector-connections                  -> [connection]  (managers)
 *   POST   /data-access/api/v2/connector-connections                  change -> 201 connection
 *   GET|PUT|DELETE /data-access/api/v2/connector-connections/{id}     DELETE: 409 in-use unless ?confirm=true
 *   POST   /data-access/api/v2/connector-connections/test?id=         change -> {ok, error}
 *   GET    /data-access/api/v2/connector-connections/shared?access=   -> [{id, name, connector, access}]  (anyone)
 *   GET    /data-access/api/v2/connector-connections/shared/{name}/tables
 *   POST   /data-access/api/v2/connector-connections/shared/{name}/columns  {namespace, name}
 *   POST   /data-access/api/v2/connector-connections/shared/{name}/preview?limit=  {namespace, name, columns}
 *
 * Managers need Manage Data Sources and Create Content. A secret is never sent back: `secrets` only says which are set.
 * The HTTP implementation loads with the first call (./connector-connections-http), not in the first download.
 */

export type ConnectorAccess = 'READ' | 'WRITE';
export const CONNECTOR_ACCESS: ConnectorAccess[] = ['READ', 'WRITE'];

/** A role or user a connection is shared with, and what it may do. */
export interface ConnectorShare {
  kind: 'role' | 'user';
  name: string;
  access: ConnectorAccess[];
}

/** A connection as its managers see it. */
export interface ConnectorConnection {
  id: string;
  name: string;
  /** The connector's id. */
  connector: string;
  /** Whether its connector is installed now. */
  installed: boolean;
  settings: Record<string, string>;
  /** Which secrets are set; never their values. */
  secrets: Record<string, boolean>;
  shares: ConnectorShare[];
  /** Whether Tray and Carte workers and the PDI designer may use it (CWBA-624e); absent from older servers means yes. */
  usableByWorkers?: boolean;
  createdBy?: string;
  created?: string;
  changedBy?: string;
  changed?: string;
}

/** A connection as sent. A secret left out keeps the saved one while the settings stay the same; '' removes it. */
export interface ConnectorConnectionChange {
  name: string;
  connector: string;
  settings: Record<string, string>;
  secrets: Record<string, string>;
  shares: ConnectorShare[];
  usableByWorkers: boolean;
}

/** A connection shared with the caller. */
export interface SharedConnectorConnection {
  id: string;
  name: string;
  connector: string;
  access: ConnectorAccess[];
}

/** A table a connector offers: its namespace (such as a schema) and name. */
export interface ConnectorTable {
  namespace: string[];
  name: string;
}

export interface ConnectorColumn {
  name: string;
  /** The connector's portable type: STRING, INTEGER, DECIMAL, BOOLEAN, DATE, TIMESTAMP… */
  type: string;
  nullable: boolean;
}

export interface ConnectorPreview {
  columns: ConnectorColumn[];
  rows: unknown[][];
  truncated: boolean;
}

export interface ConnectorConnectionsApi {
  list(signal?: AbortSignal): Promise<ConnectorConnection[]>;
  create(change: ConnectorConnectionChange): Promise<ConnectorConnection>;
  update(id: string, change: ConnectorConnectionChange): Promise<ConnectorConnection>;
  /** Refused (DatasetError 'in-use', the datasets in `problems`) while datasets read from it, unless `confirm`. */
  remove(id: string, confirm?: boolean): Promise<void>;
  /** Without saving; with `id`, the saved secrets fill those left out. The error holds no secret. */
  test(change: ConnectorConnectionChange | null, id?: string): Promise<{ ok: boolean; error?: string }>;
  /** The connections shared with the caller, those granting `access` when given. */
  shared(access?: ConnectorAccess, signal?: AbortSignal): Promise<SharedConnectorConnection[]>;
  tables(connection: string, signal?: AbortSignal): Promise<ConnectorTable[]>;
  columns(connection: string, table: ConnectorTable, signal?: AbortSignal): Promise<ConnectorColumn[]>;
  preview(connection: string, table: ConnectorTable, limit?: number, signal?: AbortSignal): Promise<ConnectorPreview>;
}

export const connectorConnectionKeys = {
  all: ['connector-connections'] as const,
  list: ['connector-connections', 'list'] as const,
  shared: (access?: ConnectorAccess) => ['connector-connections', 'shared', access ?? 'any'] as const,
  tables: (connection: string) => ['connector-connections', 'tables', connection] as const,
};

/** The table as the API takes it; a namespace of '' is the connector's default. */
export const tableLabel = (t: ConnectorTable) => [...t.namespace, t.name].join('.');

/** Every call loads the HTTP implementation first, then forwards. */
export const httpConnectorConnections = new Proxy({} as ConnectorConnectionsApi, {
  get: (_, name) =>
    (...args: unknown[]) =>
      import('./connector-connections-http').then((m) => (m.connectorConnectionsHttp[name as keyof ConnectorConnectionsApi] as (...a: unknown[]) => unknown)(...args)),
});
