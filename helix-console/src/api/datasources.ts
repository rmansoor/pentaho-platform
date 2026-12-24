import { createContext, useContext, type ReactNode, createElement } from 'react';
import { useQuery } from '@tanstack/react-query';
import { z } from 'zod/mini';
import { getJson, PLUGIN_ROOT, send } from './http';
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

const BASE = `${PLUGIN_ROOT}/data-access/api/datasource`;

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

const itemsSchema = z.object({
  Item: z.pipe(z.nullish(z.union([z.string(), z.array(z.string())])), z.transform((v) => (v == null ? [] : Array.isArray(v) ? v : [v]))),
});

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

const enc = encodeURIComponent;
const PATHS: Record<DataSourceKind, string> = {
  jdbc: 'jdbc/connection',
  analysis: 'analysis/catalog',
  metadata: 'metadata/domain',
  dsw: 'dsw/domain',
};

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
  type: 'string' | 'int' | 'bool' | 'enum' | 'file' | 'text';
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

// Studio Models' lists; canSave is there with ?access=true (a Studio Models without it gives none: then each model
// counts as editable, and Studio Models still checks on save)
const editableSchema = (key: 'catalogs' | 'domains', id: 'name' | 'id') =>
  z.object({ [key]: z.array(z.looseObject({ [id]: z.string(), canSave: z.optional(z.boolean()) })) });

const testAnswerSchema = z.object({ connected: z.optional(z.boolean()), reason: z.optional(z.string()), path: z.optional(z.string()) });

/** What a connection test's answer means (CWBA-438). The server sends a reason, never the database's own text. */
export function describeTest(
  connection: Record<string, unknown>,
  status: number,
  answer: { connected?: boolean; reason?: string; path?: string },
): { ok: boolean; message: string } {
  const database = String(connection.databaseName ?? '');
  const server = [connection.hostname, connection.databasePort].filter(Boolean).join(':') || database;
  if (status === 200 && answer.connected) return { ok: true, message: t('datasources.connection.connected', { database }) };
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
      default:
        return failed(t('datasources.connection.failed.other'));
    }
  }
  if (status === 422 && answer.path === 'password') return failed(t('datasources.connection.failed.password'));
  if (status === 429) return failed(t('datasources.connection.failed.busy'));
  if (status === 403) return failed(t('datasources.connection.failed.forbidden'));
  return failed(t('datasources.connection.failed.notRun'));
}

export const httpDataSourceSource: DataSourceSource = {
  connectorConnections: httpConnectorConnections,
  async list(signal) {
    const names = async (kind: DataSourceKind) => (await getJson(`${BASE}/${PATHS[kind]}`, itemsSchema, signal)).Item;
    // data-access lists connections only to those who may manage data sources, and refuses others with an error:
    // they still see the models they may use and edit (CWBA-360)
    const connectionNames = names('jdbc').catch((e: unknown) => {
      if (signal?.aborted) throw e;
      return [] as string[];
    });
    const [jdbc, analysis, metadata, dsw] = await Promise.all([connectionNames, names('analysis'), names('metadata'), names('dsw')]);
    const dswSet = new Set(dsw);
    const connections = await Promise.all(
      jdbc.map(async (id) => {
        let detail: string | undefined;
        try {
          detail = describeConnection(await getJson(`${BASE}/jdbc/connection/${enc(id)}`, z.unknown(), signal));
        } catch {
          detail = undefined;
        }
        return { kind: 'jdbc' as const, id, detail };
      }),
    );
    return [
      ...connections,
      ...analysis.map((id) => ({ kind: 'analysis' as const, id, downloadUrl: `${BASE}/analysis/catalog/${enc(id)}` })),
      ...metadata
        .filter((id) => !dswSet.has(id))
        .map((id) => ({ kind: 'metadata' as const, id, downloadUrl: `${BASE}/metadata/domain/${enc(id)}` })),
      ...dsw.map((id) => ({ kind: 'dsw' as const, id, downloadUrl: `${BASE}/dsw/${enc(id)}/download` })),
    ];
  },
  async databaseTypes(signal) {
    const schema = z.object({
      dbTypes: z.pipe(z.union([z.array(z.record(z.string(), z.unknown())), z.record(z.string(), z.unknown())]), z.transform((v) => (Array.isArray(v) ? v : [v]))),
    });
    const { dbTypes } = await getJson(`${PLUGIN_ROOT}/data-access/api/dialect/getDatabaseTypes`, schema, signal);
    return dbTypes
      .map((t) => ({
        name: String(t.name),
        shortName: String(t.shortName),
        accessTypes: (Array.isArray(t.supportedAccessTypes) ? t.supportedAccessTypes : [t.supportedAccessTypes]).map(String).filter((a) => a === 'NATIVE' || a === 'JNDI'),
        defaultPort: Number(t.defaultDatabasePort) > 0 ? Number(t.defaultDatabasePort) : undefined,
      }))
      .sort((a, b) => a.name.localeCompare(b.name));
  },
  async getConnection(name, signal) {
    return connectionFormFrom((await getJson(`${BASE}/jdbc/connection/${enc(name)}`, z.record(z.string(), z.unknown()), signal)) as Record<string, unknown>);
  },
  async testConnection(body) {
    const response = await send('POST', `${PLUGIN_ROOT}/data-access/api/v2/connections/test`, { body, contentType: 'application/json', accept: 'application/json' });
    const answer = testAnswerSchema.safeParse(await response.json().catch(() => null));
    return describeTest(JSON.parse(body) as Record<string, unknown>, response.status, answer.success ? answer.data : {});
  },
  async connectors(signal) {
    // Lenient: a field the console doesn't know as given falls back rather than failing the whole list.
    const or = <T,>(schema: z.ZodMiniType<T>, fallback: T) => z.catch(schema, fallback);
    const nullable = <T,>(schema: z.ZodMiniType<T>) =>
      or(
        z.pipe(
          z.nullable(z.optional(schema)),
          z.transform((v) => v ?? null),
        ),
        null,
      ) as z.ZodMiniType<T | null>;
    const property = z.object({
      name: z.string(),
      label: z.string(),
      type: or(z.enum(['string', 'int', 'bool', 'enum', 'file', 'text']), 'string'),
      required: or(z.boolean(), false),
      secret: or(z.boolean(), false),
      default: nullable(z.union([z.string(), z.number(), z.boolean()])),
      values: nullable(z.array(z.string())),
      group: or(z.enum(['basic', 'auth', 'advanced']), 'basic'),
      showWhen: nullable(z.object({ property: z.string(), equals: z.array(z.unknown()) })),
      help: nullable(z.string()),
    });
    const schema = z.object({
      connectors: z.array(
        z.object({
          id: z.string(),
          name: z.string(),
          description: nullable(z.string()),
          category: z.string(),
          kind: or(z.enum(['jdbc', 'native']), 'jdbc'),
          type: nullable(z.string()),
          icon: nullable(z.string()),
          properties: z.array(property),
          capabilities: or(z.array(z.string()), []),
        }),
      ),
    });
    return (await getJson('/connectors/v1/installed', schema, signal)).connectors;
  },
  async driverNeeded(signal) {
    const text = z.catch(z.nullable(z.optional(z.string())), null);
    const schema = z.object({
      driverNeeded: z.catch(
        z.array(
          z.object({
            id: z.string(),
            name: z.string(),
            type: text,
            driver: text,
            acceptedVersions: text,
            licence: text,
            downloadUrl: text,
          }),
        ),
        [],
      ),
    });
    const list = (await getJson('/connectors/v1/installed', schema, signal)).driverNeeded;
    return list.map((d) => ({
      id: d.id,
      name: d.name,
      type: d.type ?? null,
      driver: d.driver ?? null,
      acceptedVersions: d.acceptedVersions ?? null,
      licence: d.licence ?? null,
      downloadUrl: d.downloadUrl?.startsWith('https://') ? d.downloadUrl : null,
    }));
  },
  async saveConnection(name, body) {
    const response = await send('PUT', `${BASE}/jdbc/connection/${enc(name)}`, { body, contentType: 'application/json' });
    if (!response.ok) throw new Error(response.status === 304 ? t('common.errors.nothingChanged') : t('common.errors.connectionNotSaved', { status: response.status }));
  },
  async modelDesigner(editor, signal) {
    try {
      const r = await getJson(editor.access, z.object({ canDesign: z.boolean() }), signal);
      return r.canDesign;
    } catch {
      return false; // not installed, or not allowed
    }
  },
  async editableModels(editor, signal) {
    const pick = (items: Array<Record<string, unknown>>, id: string) =>
      new Set(items.filter((i) => i.canSave !== false).map((i) => String(i[id])));
    const [a, m] = await Promise.all([
      editor.analysisModels ? getJson(editor.analysisModels, editableSchema('catalogs', 'name'), signal) : { catalogs: [] },
      editor.metadataModels ? getJson(editor.metadataModels, editableSchema('domains', 'id'), signal) : { domains: [] },
    ]);
    return { analysis: pick(a.catalogs as Array<Record<string, unknown>>, 'name'), metadata: pick(m.domains as Array<Record<string, unknown>>, 'id') };
  },
  async remove(source) {
    const response = await send('DELETE', `${BASE}/${PATHS[source.kind]}/${enc(source.id)}`);
    // JDBC answers 304 when nothing was removed.
    if (!response.ok) throw new Error(response.status === 304 ? t('common.errors.nothingRemoved') : t('common.errors.deleteFailed', { status: response.status }));
  },
};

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
