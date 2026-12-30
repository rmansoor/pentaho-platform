/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { z } from 'zod/mini';
import { getJson, PLUGIN_ROOT, send } from './http';
import { serverHas } from './server-features';
import { t } from '../i18n';
import { connectionFormFrom, describeConnection, describeTest, type DataSourceKind, type DataSourceSource } from './datasources';

/*
 * The data-access plugin's HTTP client for data sources, loaded with the first call (CWBA-1058): ./datasources.ts keeps
 * the types and helpers and forwards each call here, so none of this is in the first download. The API is described
 * in ./datasources.ts.
 */

const BASE = `${PLUGIN_ROOT}/data-access/api/datasource`;

const itemsSchema = z.object({
  Item: z.pipe(z.nullish(z.union([z.string(), z.array(z.string())])), z.transform((v) => (v == null ? [] : Array.isArray(v) ? v : [v]))),
});

const enc = encodeURIComponent;

const PATHS: Record<DataSourceKind, string> = {
  jdbc: 'jdbc/connection',
  analysis: 'analysis/catalog',
  metadata: 'metadata/domain',
  dsw: 'dsw/domain',
};

// Studio Models' lists; canSave is there with ?access=true (a Studio Models without it gives none: then each model
// counts as editable, and Studio Models still checks on save)
const editableSchema = (key: 'catalogs' | 'domains', id: 'name' | 'id') =>
  z.object({ [key]: z.array(z.looseObject({ [id]: z.string(), canSave: z.optional(z.boolean()) })) });

const testAnswerSchema = z.object({ connected: z.optional(z.boolean()), reason: z.optional(z.string()), path: z.optional(z.string()) });

export const httpDataSourceSource: Omit<DataSourceSource, 'connectorConnections'> = {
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
      type: or(z.enum(['string', 'int', 'bool', 'enum', 'file', 'text', 'vfs-connection', 'server-choice']), 'string'),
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
    if (!(await serverHas('connectors'))) return [];
    return (await getJson('/connectors/v1/installed', schema, signal)).connectors;
  },
  async upgradeReport(signal) {
    const text = z.catch(z.nullable(z.optional(z.string())), null);
    const schema = z.object({
      at: text,
      connections: z.catch(
        z.array(
          z.object({
            name: z.string(),
            type: z.string(),
            result: z.enum(['upgraded', 'connector-not-installed', 'needs-administrator', 'no-connector']),
            connector: text,
            detail: text,
            notCarried: z.catch(z.array(z.string()), []),
            securityDefaults: z.catch(z.array(z.string()), []),
          }),
        ),
        [],
      ),
    });
    if (!(await serverHas('connectors'))) return null;
    try {
      const r = await getJson('/connectors/v1/upgrade-report', schema, signal);
      return { at: r.at ?? null, connections: r.connections.map((c) => ({ ...c, connector: c.connector ?? null, detail: c.detail ?? null })) };
    } catch {
      return null; // not allowed, or an older server
    }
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
    if (!(await serverHas('connectors'))) return [];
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
