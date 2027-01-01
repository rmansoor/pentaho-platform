/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { createContext, useContext, type ReactNode, createElement } from 'react';
import { useQuery } from '@tanstack/react-query';
import { z } from 'zod/mini';
import { t } from '../i18n';
import { modelPage, useConsoleExtensions, type ModelEditorDeclaration } from './plugin-extensions';
import { httpConnectorConnections, type ConnectorConnectionsApi } from './connector-connections';

/*
 * Data sources from the data-access plugin (/pentaho/plugin/data-access/api/datasource):
 *   jdbc/connection, analysis/catalog, metadata/domain, dsw/domain -> {"Item": string | string[]}
 *   jdbc/connection/{name} -> connection details (databaseType.name, hostname, port, accessType)
 *   DELETE <list>/{id}; analysis and metadata GET <list>/{id} download the definition.
 * Data source wizard (DSW) models are also listed as metadata domains; they are shown once, as DSW.
 */


export type DataSourceKind = 'jdbc' | 'analysis' | 'metadata' | 'dsw';

/**
 * The name to show for a data source: metadata models are stored as "<name>.xmi", and the file extension means nothing
 * to users (CWBA-785, C1). The id stays as it is for every request.
 */
export const dataSourceName = (source: { kind: DataSourceKind; id: string }): string =>
  source.kind === 'metadata' || source.kind === 'dsw' ? source.id.replace(/\.xmi$/i, '') : source.id;

/** "Database connection", "Analysis"…, in the console's language. */
export const dataSourceLabel = (kind: DataSourceKind): string => t(`datasources.kind.${kind}`);

export interface DataSource {
  kind: DataSourceKind;
  id: string;
  /** Connection type, host and database for JDBC; the file for the others. */
  detail?: string;
  /** Same-origin URL that downloads the definition, where the server offers one. */
  downloadUrl?: string;
}


const connectionSchema = z.object({
  name: z.string(),
  accessType: z.nullish(z.string()),
  hostname: z.nullish(z.string()),
  databasePort: z.nullish(z.union([z.string(), z.number()])),
  databaseName: z.nullish(z.string()),
  databaseType: z.nullish(z.object({ name: z.nullish(z.string()), shortName: z.nullish(z.string()) })),
});

/** "Hypersonic · localhost:9001/SampleData (JNDI)". Exported for tests. */
export function describeConnection(json: unknown): string {
  const c = connectionSchema.parse(json);
  const type = c.databaseType?.name ?? c.databaseType?.shortName ?? t('common.database');
  const where = [c.hostname, c.databasePort].filter(Boolean).join(':');
  const target = [where, c.databaseName].filter(Boolean).join('/');
  const access = c.accessType && c.accessType !== 'NATIVE' ? ` (${c.accessType})` : '';
  return target ? `${type} · ${target}${access}` : `${type}${access}`;
}


export interface DatabaseType {
  name: string;
  shortName: string;
  accessTypes: string[];
  defaultPort?: number;
}

/** A setting of a connector plugin's connection form (CWBA-622), from its descriptor. */
export interface ConnectorProperty {
  name: string;
  label: string;
  type: 'string' | 'int' | 'bool' | 'enum' | 'file' | 'text' | 'vfs-connection' | 'server-choice';
  required: boolean;
  /** Stored encrypted and never sent back: the field shows only whether one is saved. */
  secret: boolean;
  default: string | number | boolean | null;
  values: string[] | null;
  group: 'basic' | 'auth' | 'advanced';
  showWhen: { property: string; equals: unknown[] } | null;
  help: string | null;
}

/** A connector plugin installed on the server (CWBA-622). */
export interface Connector {
  id: string;
  name: string;
  description: string | null;
  category: string;
  /** jdbc: its connections are database connections; native: they are connector connections (CWBA-717). */
  kind: 'jdbc' | 'native';
  /** The database type of its connections (CONNECTOR_<ID>); null for connectors that aren't JDBC. */
  type: string | null;
  /** Where its icon is, below the API root; null when it has none. */
  icon: string | null;
  properties: ConnectorProperty[];
  capabilities: string[];
  /**
   * CWBA-1369: false when a new connection starts not usable by workers, because it names something only this server
   * reaches (DuckDB's and SQLite's database files). Missing (an older server) means true.
   */
  workersDefault?: boolean;
}

/**
 * A connector connection's "Usable by workers" switch (CWBA-624d): `N` keeps the connection on the server only (no Tray
 * or Carte worker, no PDI designer); anything else, or nothing, means usable. New connections save `Y`.
 */
export const USABLE_BY_WORKERS = 'HELIX_USABLE_BY_WORKERS';

/** A connection type whose connector waits for a driver the customer installs (CWBA-772). */
export interface DriverNeeded {
  id: string;
  name: string;
  /** CONNECTOR_<ID> for a JDBC connector. */
  type: string | null;
  driver: string | null;
  acceptedVersions: string | null;
  licence: string | null;
  downloadUrl: string | null;
}

/** Connector connections' types start with this. */
export const CONNECTOR_TYPE_PREFIX = 'CONNECTOR_';

/** Settings that are fields of every connection rather than attributes, by the connector's name for them. */
export const CONNECTOR_FIELDS = { host: 'host', port: 'port', database: 'database', user: 'username', password: 'password' } as const;

/** A JDBC connection as edited in the console. `raw` keeps every server field we don't edit. */
export interface ConnectionForm {
  name: string;
  typeShortName: string;
  access: 'NATIVE' | 'JNDI';
  host: string;
  port: string;
  /** Database name, or the JNDI name for JNDI access. */
  database: string;
  username: string;
  /** Blank keeps the saved password when editing. */
  password: string;
  /** A connector connection's other settings (its attributes); a secret left blank keeps the saved one. */
  settings?: Record<string, string>;
  raw: Record<string, unknown>;
}

export function connectionBody(form: ConnectionForm, types: DatabaseType[]): string {
  const type = types.find((t) => t.shortName === form.typeShortName);
  const connector = form.typeShortName.startsWith(CONNECTOR_TYPE_PREFIX);
  const rawAttributes = (form.raw.attributes as Record<string, string> | undefined) ?? {};
  return JSON.stringify({
    attributes: {},
    extraOptions: {},
    connectionPoolingProperties: {},
    ...form.raw,
    ...(connector ? { attributes: { ...rawAttributes, ...(form.settings ?? {}) } } : {}),
    name: form.name.trim(),
    databaseType: { ...((form.raw.databaseType as object) ?? {}), name: type?.name ?? form.typeShortName, shortName: form.typeShortName },
    accessType: form.access,
    hostname: form.access === 'JNDI' ? '' : form.host.trim(),
    databasePort: form.access === 'JNDI' ? '' : form.port.trim(),
    databaseName: form.database.trim(),
    username: form.access === 'JNDI' ? '' : form.username,
    password: form.access === 'JNDI' ? '' : form.password,
  });
}

export function connectionFormFrom(raw: Record<string, unknown>): ConnectionForm {
  const type = (raw.databaseType ?? {}) as { shortName?: string };
  return {
    name: String(raw.name ?? ''),
    typeShortName: type.shortName ?? 'GENERIC',
    access: raw.accessType === 'JNDI' ? 'JNDI' : 'NATIVE',
    host: String(raw.hostname ?? ''),
    port: raw.databasePort == null ? '' : String(raw.databasePort),
    database: String(raw.databaseName ?? ''),
    username: String(raw.username ?? ''),
    password: '',
    settings: Object.fromEntries(
      Object.entries((raw.attributes ?? {}) as Record<string, unknown>)
        .filter(([, v]) => v != null)
        .map(([k, v]) => [k, String(v)]),
    ),
    raw,
  };
}

export interface DataSourceSource {
  list(signal?: AbortSignal): Promise<DataSource[]>;
  remove(source: DataSource): Promise<void>;
  databaseTypes(signal?: AbortSignal): Promise<DatabaseType[]>;
  getConnection(name: string, signal?: AbortSignal): Promise<ConnectionForm>;
  /** Tries the connection on the server without saving it; never throws for a failed connection. `message` is for people. */
  testConnection(body: string): Promise<{ ok: boolean; message: string }>;
  saveConnection(name: string, body: string): Promise<void>;
  /** The connector plugins installed on the server (CWBA-622); none when the server has no connector list. */
  connectors?(signal?: AbortSignal): Promise<Connector[]>;
  /** Connection types that need a driver an administrator installs first (CWBA-772); none when the server has none. */
  driverNeeded?(signal?: AbortSignal): Promise<DriverNeeded[]>;
  /** What the server's last start did with connections of built-in types (CWBA-999); null when it can't say. */
  upgradeReport?(signal?: AbortSignal): Promise<UpgradeReport | null>;
  /** Native connector connections (CWBA-717); none on a server without them. */
  connectorConnections?: ConnectorConnectionsApi;
  /**
   * Whether the model editor an installed plugin declares (Studio Models, CWBA-309, CWBA-590) lets this user design
   * models. False when it can't say, so the console shows no designer actions.
   */
  modelDesigner(editor: ModelEditorDeclaration, signal?: AbortSignal): Promise<boolean>;
  /**
   * The analysis models and metadata domains this user may change in that editor, by name (CWBA-360): the check it
   * makes on save. Asked only when {@link modelDesigner} is true.
   */
  editableModels(editor: ModelEditorDeclaration, signal?: AbortSignal): Promise<EditableModels>;
}

export interface EditableModels {
  analysis: ReadonlySet<string>;
  metadata: ReadonlySet<string>;
}

/**
 * Where Edit opens a data source in the declared model editor, or nothing when it can't be edited there (CWBA-314,
 * CWBA-360, CWBA-590).
 */
export function modelEditUrl(source: DataSource, editable: EditableModels | undefined, editor: ModelEditorDeclaration | undefined): string | undefined {
  if (!editable || !editor) return undefined;
  if (source.kind === 'analysis') return editor.analysis && editable.analysis.has(source.id) ? modelPage(editor.analysis, source.id) : undefined;
  // a wizard data source is its metadata domain (with the analysis model made from it), by the domain's id
  if (source.kind === 'metadata' || source.kind === 'dsw') return editor.metadata && editable.metadata.has(source.id) ? modelPage(editor.metadata, source.id) : undefined;
  return undefined;
}



/** What a connection test's answer means (CWBA-438). The server sends a reason, never the database's own text. */
export function describeTest(
  connection: Record<string, unknown>,
  status: number,
  answer: { connected?: boolean; reason?: string; path?: string },
): { ok: boolean; message: string } {
  const database = String(connection.databaseName ?? '');
  const server = [connection.hostname, connection.databasePort].filter(Boolean).join(':') || database;
  if (status === 200 && answer.connected) {
    // CWBA-1452: a file database (SQLite, DuckDB) has no database name: name its file as typed (always relative to the
    // connector's folder, CWBA-1407), or nothing
    const file = String((connection.attributes as Record<string, unknown> | undefined)?.file ?? '').trim();
    const named = database.trim() || file;
    return { ok: true, message: named ? t('datasources.connection.connected', { database: named }) : t('datasources.connection.connectedNoName') };
  }
  const failed = (message: string) => ({ ok: false, message });
  if (status === 200) {
    switch (answer.reason) {
      case 'sign-in':
        return failed(t('datasources.connection.failed.signIn'));
      case 'database':
        return failed(t('datasources.connection.failed.database', { database }));
      case 'unreachable':
        return failed(t('datasources.connection.failed.unreachable', { server }));
      case 'timeout':
        return failed(t('datasources.connection.failed.timeout', { server }));
      case 'driver':
        return failed(t('datasources.connection.failed.driver'));
      // CWBA-1407: named causes, with no host or path in the text
      case 'tls':
        return failed(t('datasources.connection.failed.tls'));
      case 'refused':
        return failed(t('datasources.connection.failed.refused'));
      case 'path':
        return failed(t('datasources.connection.failed.path'));
      default:
        return failed(t('datasources.connection.failed.other'));
    }
  }
  if (status === 422 && answer.path === 'password') return failed(t('datasources.connection.failed.password'));
  if (status === 429) return failed(t('datasources.connection.failed.busy'));
  if (status === 403) return failed(t('datasources.connection.failed.forbidden'));
  return failed(t('datasources.connection.failed.notRun'));
}


const http = () => import('./datasources-http').then((m) => m.httpDataSourceSource);

/** Every call loads the HTTP implementation first, then forwards (CWBA-1058: not in the first download). */
export const httpDataSourceSource = new Proxy({} as DataSourceSource, {
  get: (_, name) =>
    name === 'connectorConnections'
      ? httpConnectorConnections
      : (...args: unknown[]) => http().then((source) => (source[name as keyof typeof source] as (...a: unknown[]) => unknown)(...args)),
});

const Context = createContext<DataSourceSource>(httpDataSourceSource);

export function DataSourceSourceProvider({ source, children }: { source: DataSourceSource; children: ReactNode }) {
  return createElement(Context.Provider, { value: source }, children);
}

export const dataSourceKeys = { all: ['datasources'] as const, types: ['datasources', 'types'] as const };

export function useDataSourceSource() {
  return useContext(Context);
}

export function useDataSources() {
  const source = useContext(Context);
  // always: coming back from Studio Models' tab, a model made there is listed
  return useQuery({ queryKey: dataSourceKeys.all, queryFn: ({ signal }) => source.list(signal), refetchOnMount: 'always' });
}

/**
 * The model editor an installed plugin declares (CWBA-590), when this user may design models there (CWBA-314); asked
 * once per session. Undefined when no plugin declares one: then the console shows no designer actions.
 */
export function useModelDesigner() {
  const source = useContext(Context);
  const editor = useConsoleExtensions().data?.modelEditor;
  return useQuery({
    queryKey: ['datasources', 'modelDesigner', editor?.access ?? null],
    queryFn: async ({ signal }) => (editor && (await source.modelDesigner(editor, signal)) ? editor : null),
    enabled: !!editor,
    staleTime: Infinity,
    retry: false,
  });
}

/** The models this user may edit in the declared editor; not asked when there is none. */
export function useEditableModels(editor: ModelEditorDeclaration | undefined) {
  const source = useContext(Context);
  return useQuery({
    queryKey: ['datasources', 'editableModels', editor?.access ?? null],
    queryFn: ({ signal }) => source.editableModels(editor!, signal),
    enabled: !!editor,
    retry: false,
    refetchOnMount: 'always',
  });
}

export function useDatabaseTypes(enabled = true) {
  const source = useContext(Context);
  return useQuery({ queryKey: dataSourceKeys.types, queryFn: ({ signal }) => source.databaseTypes(signal), enabled, staleTime: Infinity });
}

/** CWBA-999: one connection of a built-in type, as the last start left it. Names only, never a value. */
export interface UpgradedConnection {
  name: string;
  type: string;
  result: 'upgraded' | 'connector-not-installed' | 'needs-administrator' | 'no-connector';
  connector: string | null;
  detail: string | null;
  notCarried: string[];
  securityDefaults: string[];
}

export interface UpgradeReport {
  at: string | null;
  connections: UpgradedConnection[];
}

/** The attribute the server leaves on a connection of a built-in type it couldn't move to its connector (CWBA-999). */
export const UPGRADE_STATUS = 'HELIX_UPGRADE';
