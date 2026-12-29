/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { z } from 'zod';
import { ApiError, PLUGIN_ROOT, getJson, getResponse, send } from './http';
import { AGGREGATIONS, COLUMN_TYPES, DatasetError, BASE, VFS } from './datasets';
import type { DatasetSource, Definition, WizardPreview } from './datasets';

/*
 * The HTTP implementation of DatasetSource (CWBA-597). It loads with the first dataset call, not in the
 * console's first download: ./datasets.ts's httpDatasetSource forwards each call here. The API is
 * described at the top of ./datasets.ts.
 */

const columnType = z.enum(COLUMN_TYPES);
const detachedSchema = z.object({ at: z.string().optional(), by: z.string().optional() });
const summarySchema = z.object({
  id: z.string(),
  name: z.string(),
  description: z.string().optional(),
  owner: z.string().optional(),
  sourceType: z.enum(['FILE', 'SQL', 'TABLES']).optional(),
  version: z.string(),
  updated: z.string(),
  published: z
    .object({ domainId: z.string(), catalogName: z.string(), domainDetached: detachedSchema.optional(), catalogDetached: detachedSchema.optional() })
    .optional(),
  certification: z.object({ by: z.string().optional(), at: z.string().optional(), note: z.string().optional() }).optional(),
  warning: z
    .object({ kind: z.literal('REFRESH_FAILED'), at: z.string().optional(), trigger: z.enum(['USER', 'SCHEDULE']).optional(), message: z.string().optional() })
    .optional(),
  upgraded: z.object({ from: z.enum(['CSV', 'SQL', 'MULTI_TABLE']), domainId: z.string(), at: z.string().optional() }).optional(),
});
const wizardKind = z.enum(['CSV', 'SQL', 'MULTI_TABLE']);
const wizardSourcesSchema = z.object({
  sources: z.array(
    z.object({
      domainId: z.string(),
      name: z.string().optional(),
      kind: wizardKind,
      status: z.enum(['READY', 'UPGRADED', 'UNREADABLE']),
      reason: z.string().optional(),
      datasetId: z.string().optional(),
    }),
  ),
});
const wizardPreviewSchema = z.object({
  domainId: z.string(),
  name: z.string().optional(),
  kind: wizardKind,
  datasetId: z.string().optional(),
  unreadable: z.string().optional(),
  definition: z.looseObject({ name: z.string() }).optional(),
  notes: z.array(z.string()),
  publish: z.object({ unpublishable: z.string().optional(), differences: z.array(z.string()) }).optional(),
}) as unknown as z.ZodType<WizardPreview>;
const sharingSchema = z.object({
  restricted: z.boolean(),
  entries: z.array(z.object({ recipient: z.string(), type: z.enum(['USER', 'ROLE']), access: z.enum(['READ', 'WRITE']) })),
});
const listSchema = z.object({ datasets: z.array(summarySchema), canCertify: z.boolean().optional() });
const definitionSchema = z.looseObject({ name: z.string() }) as unknown as z.ZodType<Definition>;
const sampleSchema = z.object({
  columns: z.array(
    z.object({ name: z.string(), type: columnType, sourceType: z.string().optional(), nullable: z.boolean().optional(), table: z.string().optional() }),
  ),
  rows: z.array(z.array(z.union([z.string(), z.number(), z.boolean(), z.null()]))),
  truncated: z.boolean(),
  sheets: z.array(z.string()).optional(),
});
const versionsSchema = z.object({
  versions: z.array(
    z.object({ number: z.number(), author: z.string(), at: z.string(), note: z.string().optional(), restoredFrom: z.number().optional() }),
  ),
});
const changesSchema = z.object({
  changes: z.array(
    z.object({
      section: z.enum(['name', 'description', 'source', 'columns', 'dimensions', 'measures', 'relationships', 'security']),
      kind: z.enum(['ADDED', 'REMOVED', 'CHANGED']),
      name: z.string().optional(),
      fields: z.array(z.string()).optional(),
      before: z.unknown().optional(),
      after: z.unknown().optional(),
    }),
  ),
});
const importSchema = z.object({
  datasetId: z.string(),
  exists: z.boolean(),
  applied: z.boolean(),
  problems: z.array(z.object({ path: z.string(), message: z.string() })),
  changes: changesSchema.shape.changes.optional(),
  versions: z.number().optional(),
  published: z.object({ domainId: z.string(), catalogName: z.string(), analysis: z.boolean() }).optional(),
  warnings: z.array(z.string()).optional(),
});
const previewSchema = z.object({
  columns: z.array(
    z.object({
      name: z.string(),
      label: z.string(),
      role: z.enum(['FIELD', 'MEASURE']),
      type: columnType,
      aggregation: z.enum(AGGREGATIONS).optional(),
      format: z.string().optional(),
    }),
  ),
  rows: z.array(z.array(z.union([z.string(), z.number(), z.boolean(), z.null()]))),
  truncated: z.boolean(),
  millis: z.number(),
});
const profileSchema = z.object({
  rows: z.number(),
  truncated: z.boolean(),
  typesFrom: z.enum(['FILE', 'DATABASE']).optional(),
  columns: z.array(
    z.object({
      name: z.string(),
      table: z.string().optional(),
      type: columnType,
      values: z.number(),
      empty: z.number(),
      distinct: z.number(),
      distinctAtLeast: z.boolean().optional(),
      typeConfidence: z.number().optional(),
      min: z.union([z.string(), z.number()]).optional(),
      max: z.union([z.string(), z.number()]).optional(),
      minLength: z.number().optional(),
      maxLength: z.number().optional(),
      histogram: z
        .object({
          kind: z.enum(['RANGE', 'TOP']),
          approximate: z.boolean().optional(),
          bins: z.array(z.object({ from: z.number().optional(), to: z.number().optional(), value: z.string().optional(), count: z.number() })),
        })
        .optional(),
      problems: z.array(
        z.object({
          kind: z.enum(['ALL_EMPTY', 'MOSTLY_EMPTY', 'TYPE_MISMATCH', 'MOSTLY_NUMBERS', 'CONSTANT']),
          share: z.number().optional(),
          examples: z.array(z.object({ value: z.string().optional(), line: z.number().optional() })).optional(),
        }),
      ),
    }),
  ),
});
const stagedSchema = z.object({
  connection: z.string(),
  table: z.string(),
  rows: z.number(),
  columns: z.array(z.object({ sourceName: z.string(), name: z.string(), type: columnType, sqlType: z.string() })),
  warnings: z.array(z.string()),
});
/** An optional string the server may send as null: read as absent. */
const optionalString = z
  .string()
  .nullish()
  .transform((v) => v ?? undefined);
const publishedSchema = z.object({
  domainId: z.string(),
  modelId: z.string(),
  catalogName: z.string(),
  analysis: z.boolean(),
  warnings: z.array(z.string()),
});
const tableListSchema = z.object({
  tables: z.array(z.object({ schema: optionalString, name: z.string(), type: z.string(), qualifiedName: z.string() })),
  truncated: z.boolean(),
});
const stagingSettingsSchema = z.object({ connection: optionalString, schema: optionalString });
const stagingStateSchema = stagingSettingsSchema.extend({
  saved: stagingSettingsSchema,
  defaults: stagingSettingsSchema,
  moved: z.number().nullish().transform((v) => v ?? undefined),
});
const stagingMoveItemSchema = z.object({
  id: z.string(),
  name: optionalString,
  connection: optionalString,
  table: optionalString,
  rows: z.number().nullish().transform((v) => v ?? undefined),
  appended: z.number().default(0),
  reloadable: z.boolean().nullish().transform((v) => v ?? undefined),
  published: z.boolean().default(false),
  canMove: z.boolean().default(false),
  reason: optionalString,
  state: z.enum(['READY', 'MOVED', 'SKIPPED', 'FAILED']).nullish().transform((v) => v ?? undefined),
  movedTo: optionalString,
  error: optionalString,
  warning: optionalString,
});
const stagingMoveSchema = z.object({
  to: z.string(),
  schema: optionalString,
  state: z.enum(['DRY_RUN', 'RUNNING', 'DONE']),
  by: optionalString,
  started: optionalString,
  finished: optionalString,
  moved: z.number().default(0),
  failed: z.number().default(0),
  left: z.number().default(0),
  datasets: z.array(stagingMoveItemSchema).default([]),
  wizardModels: z.array(z.string()).default([]),
});
const apiConnectionMoveSchema = z.object({
  state: z.enum(['PLAN', 'CHECKING', 'MOVING', 'DONE']),
  by: optionalString,
  started: optionalString,
  finished: optionalString,
  restInstalled: z.boolean().default(false),
  calls: z.number().default(0),
  stoppedEarly: z.boolean().default(false),
  pending: z.number().default(0),
  finishRemoves: z.array(z.string()).default([]),
  moved: z.number().default(0),
  connections: z.array(z.object({
    name: z.string(),
    moveTo: optionalString,
    signIn: z.enum(['NONE', 'TOKEN', 'PASSWORD', 'API_KEY']).nullish().transform((v) => v ?? undefined),
    headers: z.array(z.string()).default([]),
    canMove: z.boolean().default(false),
    reason: optionalString,
    readersBefore: optionalString,
    readersAfter: z.array(z.string()).default([]),
    datasets: z.number().default(0),
    created: z.boolean().default(false),
  })).default([]),
  datasets: z.array(z.object({
    id: z.string(),
    name: optionalString,
    owner: optionalString,
    connection: optionalString,
    path: optionalString,
    query: z.array(z.string()).default([]),
    resource: optionalString,
    result: z.enum(['NOT_CHECKED', 'SAME', 'DIFFERS', 'CANT_MAP', 'FAILS']),
    detail: optionalString,
    moved: z.enum(['NO', 'MOVED', 'SKIPPED', 'FAILED']).default('NO'),
  })).default([]),
});
const countSchema = z.object({ datasets: z.number() });
const stagingMoveOutcomesSchema = z.array(z.object({
  id: z.string(),
  name: optionalString,
  state: z.enum(['MOVED', 'SKIPPED', 'FAILED']),
  reason: optionalString,
  warning: optionalString,
}));
const pulledSchema = z.object({
  file: z.object({ name: z.string(), modified: z.string().optional(), size: z.number().optional(), fetchedAt: z.string().optional() }),
  unchanged: z.boolean(),
});
const fileConnectionsSchema = z.object({ connections: z.array(z.object({ name: z.string(), type: z.string().nullish().transform((v) => v ?? undefined) })) });
const remoteFilesSchema = z.object({ files: z.array(z.object({ name: z.string(), modified: z.string(), size: z.number() })) });
const formerCloudConnectionsSchema = z.object({
  present: z.boolean(),
  changed: z.number().nullable(),
  connections: z.array(z.object({ name: z.string(), type: z.string(), stillThere: z.boolean() })),
  versions: z.number(),
  removable: z.boolean(),
  refusal: z.string().nullable(),
});
const fileConnectionAccessSchema = z.array(z.object({ name: z.string(), type: z.string(), allowed: z.boolean(), root: z.string().optional() }));
const transformationSettingsSchema = z.object({ folder: z.string(), allowCodeSteps: z.boolean() });
const vfsConnectionSchema = z.object({
  id: z.string(),
  name: z.string(),
  type: z.string(),
  settings: z.record(z.string(), z.string()).default({}),
  secrets: z.record(z.string(), z.boolean()).default({}),
  container: z.string(),
  prefix: z.string().nullish().transform((v) => v ?? undefined),
  shares: z
    .array(z.object({ kind: z.enum(['role', 'user']), name: z.string(), access: z.array(z.enum(['READ', 'WRITE', 'SCHEDULED_OUTPUT'])) }))
    .default([]),
  createdBy: z.string().optional(),
  created: z.string().optional(),
  changedBy: z.string().optional(),
  changed: z.string().optional(),
  warnings: z.array(z.string()).nullish().transform((v) => v ?? undefined),
});
const principalsSchema = z.object({ names: z.array(z.string()), more: z.boolean() });
const serverFoldersSchema = z.object({
  allowed: z.array(z.string()),
  chosen: z.array(z.string()),
  network: z.array(z.string()),
});

const vfsTypesSchema = z.array(
  z.object({
    key: z.string(),
    label: z.string(),
    auth: z.array(z.string()),
    fields: z.array(
      z.object({
        name: z.string(),
        secret: z.boolean(),
        auth: z.array(z.string()).nullish().transform((v) => v ?? undefined),
        required: z.boolean(),
        choices: z.array(z.string()).nullish().transform((v) => v ?? undefined),
      }),
    ),
    presets: z
      .array(
        z.object({
          key: z.string(),
          label: z.string(),
          endpoint: z.string(),
          region: z.string().nullish().transform((v) => v ?? undefined),
          pathStyle: z.boolean(),
          hint: z.string().nullish().transform((v) => v ?? undefined),
        }),
      )
      .nullish()
      .transform((v) => v ?? undefined),
  }),
);
const apiConnectionsSchema = z.array(z.object({ name: z.string(), baseUrl: z.string(), headers: z.array(z.string()).optional() }));
const lineageReportSchema = z.object({
  path: z.string(),
  title: z.string(),
  type: z.string(),
  via: z.string().optional(),
  references: z
    .array(z.object({ kind: z.enum(['DOMAIN', 'CATALOG']), name: z.string(), model: z.string().optional(), fields: z.array(z.string()).optional() }))
    .optional(),
});
const lineageSchema = z.object({
  upstream: z.object({
    type: z.enum(['FILE', 'SQL', 'TABLES']).optional(),
    connection: z.string().optional(),
    tables: z.array(z.string()).optional(),
    sql: z.string().optional(),
    file: z.string().optional(),
    stagingTable: z.string().optional(),
    schedule: z.string().optional(),
    upgradedFrom: z.string().optional(),
  }),
  published: z.boolean(),
  domainId: z.string().optional(),
  catalogName: z.string().optional(),
  domainDetached: detachedSchema.optional(),
  catalogDetached: detachedSchema.optional(),
  downstream: z.array(lineageReportSchema).default([]),
  hidden: z.number().default(0),
  scannedAt: z.string().optional(),
});
const impactSchema = z.object({
  removed: z.array(z.string()).default([]),
  affected: z
    .array(z.object({ path: z.string(), title: z.string(), type: z.string(), via: z.string().optional(), missing: z.array(z.string()).default([]) }))
    .default([]),
  hidden: z.number().default(0),
});
const assistantProviderSchema = z.enum(['NONE', 'CLAUDE', 'OPENAI', 'AZURE_OPENAI', 'GEMINI', 'BEDROCK', 'ON_PREM']);
const assistantSettingsSchema = z.object({
  enabled: z.boolean(),
  provider: assistantProviderSchema,
  providerLabel: z.string().nullish().transform((v) => v ?? undefined),
  model: z.string().nullish().transform((v) => v ?? undefined),
  apiKeySet: z.boolean().default(false),
  sendsData: z.boolean().default(false),
});
const aiProviderIdSchema = z.enum(['claude', 'openai', 'azure-openai', 'gemini', 'bedrock', 'openai-compatible']);
const aiProvidersSchema = z.object({
  provider: aiProviderIdSchema.nullable().default(null),
  model: z.string().default(''),
  endpoint: z.string().default(''),
  deployment: z.string().default(''),
  apiVersion: z.string().default(''),
  keySaved: z.boolean().default(false),
  region: z.string().default(''),
  accessKeyId: z.string().default(''),
  sessionTokenSaved: z.boolean().default(false),
  ready: z.boolean().default(false),
  missing: z.array(z.string()).default([]),
  updatedBy: z.string().nullish(),
  updatedAt: z.number().optional(),
  problem: z.string().optional(),
  providers: z
    .array(
      z.object({
        id: aiProviderIdSchema,
        label: z.string(),
        usesModel: z.boolean(),
        usesEndpoint: z.boolean(),
        usesDeployment: z.boolean(),
        needsKey: z.boolean(),
        usesAws: z.boolean(),
      }),
    )
    .default([]),
});
const draftTableSchema = z.object({
  ready: z.boolean(),
  loaded: z.boolean(),
  rows: z.number(),
  capped: z.boolean(),
  cap: z.number(),
  warnings: z.array(z.string()),
  reason: z.string().optional().nullable().transform((r) => r ?? undefined),
});

const suggestionsSchema = z.object({
  provider: assistantProviderSchema,
  sentData: z.boolean(),
  explanation: z.string().optional(),
  suggestions: z.array(
    z.object({
      id: z.string(),
      kind: z.enum(['TYPE', 'MEASURE', 'HIERARCHY', 'DESCRIPTION', 'JOIN']),
      source: z.enum(['RULES', 'MODEL']),
      title: z.string(),
      reason: z.string().optional(),
      change: z.record(z.string(), z.unknown()),
    }),
  ),
  warnings: z.array(z.string()).default([]),
});
const loadJobSchema = z.object({
  id: z.string(),
  state: z.enum(['RUNNING', 'SUCCEEDED', 'FAILED', 'CANCELLED']),
  rowsRead: z.number(),
  rowsLoaded: z.number(),
  table: stagedSchema.optional(),
  version: z.string().optional(),
  error: z.object({ code: z.string(), message: z.string(), path: z.string().optional() }).optional(),
});
const refreshSchema = z.object({
  id: z.string(),
  mode: z.enum(['LOAD', 'REPLACE', 'APPEND', 'WRITE']),
  trigger: z.enum(['USER', 'SCHEDULE']),
  user: optionalString,
  file: optionalString,
  started: z.string(),
  finished: optionalString,
  state: z.enum(['SUCCEEDED', 'FAILED']),
  rows: z.number().nullish().transform((v) => v ?? undefined),
  error: optionalString,
  warnings: z.array(z.string()).optional().default([]),
  republished: z.boolean().nullish().transform((v) => v ?? undefined),
  runLog: optionalString,
});
const scheduleSchema = z.object({
  cron: z.string(),
  timeZone: optionalString,
  jobId: optionalString,
  state: optionalString,
  owner: optionalString,
  nextRun: optionalString,
  lastRun: optionalString,
});
const errorSchema = z.object({
  code: z.string(),
  message: z.string(),
  path: z.string().optional(),
  problems: z.array(z.object({ path: z.string(), message: z.string() })).optional(),
});

const enc = encodeURIComponent;
/** POST .../settings/staging/move: a dry run, or the move itself (CWBA-413). */
const stagingMoveUrl = (to: string, schema: string | undefined, dryRun: boolean) => {
  const query = new URLSearchParams({ to, dryRun: String(dryRun) });
  if (schema) query.set('schema', schema);
  return `${PLUGIN_ROOT}/data-access/api/v2/settings/staging/move?${query.toString()}`;
};

/** `"3"` or `W/"3"` -> `3`. */
const versionOf = (response: Response) => (response.headers.get('ETag') ?? '').replace(/^W\//, '').replace(/^"|"$/g, '');
const ifMatch = (version: string) => `"${version}"`;

/** The response's JSON, or a DatasetError built from its error body. */
async function read<T>(response: Response, schema: z.ZodType<T>): Promise<T> {
  const type = response.headers.get('Content-Type') ?? '';
  const body: unknown = type.includes('json') ? await response.json().catch(() => null) : null;
  if (!response.ok) {
    const error = errorSchema.safeParse(body);
    if (error.success) {
      throw new DatasetError(response.status, error.data.code, error.data.message, error.data.path, error.data.problems ?? []);
    }
    throw new ApiError(response.status, response.url, `${response.status} ${response.statusText}`.trim());
  }
  return schema.parse(body);
}


export const httpDatasetSource: DatasetSource = {
  async list(signal) {
    const body = await getJson(BASE, listSchema, signal);
    return { datasets: body.datasets, canCertify: body.canCertify ?? false };
  },
  async certify(id, note) {
    const response = await send('PUT', `${BASE}/${enc(id)}/certification`, {
      body: JSON.stringify(note?.trim() ? { note: note.trim() } : {}),
      contentType: 'application/json',
      accept: 'application/json',
    });
    return { definition: await read(response, definitionSchema), version: versionOf(response) };
  },
  async uncertify(id) {
    const response = await send('DELETE', `${BASE}/${enc(id)}/certification`, { accept: 'application/json' });
    return { definition: await read(response, definitionSchema), version: versionOf(response) };
  },
  async get(id, signal) {
    const response = await getResponse(`${BASE}/${enc(id)}`, signal);
    return { definition: await read(response, definitionSchema), version: versionOf(response) };
  },
  async create(definition) {
    const response = await send('POST', BASE, { body: JSON.stringify(definition), contentType: 'application/json', accept: 'application/json' });
    return { definition: await read(response, definitionSchema), version: versionOf(response) };
  },
  async update(id, definition, version) {
    const response = await send('PUT', `${BASE}/${enc(id)}`, {
      body: JSON.stringify(definition),
      contentType: 'application/json',
      accept: 'application/json',
      headers: { 'If-Match': ifMatch(version) },
    });
    return { definition: await read(response, definitionSchema), version: versionOf(response) };
  },
  async remove(id, version, confirm) {
    const response = await send('DELETE', `${BASE}/${enc(id)}${confirm ? '?confirm=true' : ''}`, { accept: 'application/json', headers: { 'If-Match': ifMatch(version) } });
    if (!response.ok) await read(response, z.unknown());
  },
  async previewModel(id, request, signal) {
    // Aborted when a newer preview replaces it; the server also stops the caller's previous preview query.
    const response = await send('POST', `${BASE}/${enc(id)}/preview`, {
      body: JSON.stringify(request),
      contentType: 'application/json',
      accept: 'application/json',
      signal,
    });
    return read(response, previewSchema);
  },
  async sample(id, limit = 100, table) {
    const response = await send('POST', `${BASE}/${enc(id)}/sample?limit=${limit}${table ? `&table=${enc(table)}` : ''}`, { accept: 'application/json' });
    return read(response, sampleSchema);
  },
  async profile(id, table) {
    const response = await send('POST', `${BASE}/${enc(id)}/profile${table ? `?table=${enc(table)}` : ''}`, { accept: 'application/json' });
    return read(response, profileSchema);
  },
  async prepareDraftTable(id, signal) {
    const response = await send('POST', `${BASE}/${enc(id)}/draft-table`, { accept: 'application/json', signal });
    return read(response, draftTableSchema);
  },
  async dropDraftTable(id) {
    const response = await send('DELETE', `${BASE}/${enc(id)}/draft-table`, { accept: 'application/json' });
    if (!response.ok) await read(response, z.unknown());
  },
  async stage(id, version) {
    const response = await send('POST', `${BASE}/${enc(id)}/stage`, { accept: 'application/json', headers: { 'If-Match': ifMatch(version) } });
    return { table: await read(response, stagedSchema), version: versionOf(response) };
  },
  async startLoad(id, version) {
    const response = await send('POST', `${BASE}/${enc(id)}/stage?async=true`, { accept: 'application/json', headers: { 'If-Match': ifMatch(version) } });
    return read(response, loadJobSchema);
  },
  async loadStatus(id) {
    return read(await getResponse(`${BASE}/${enc(id)}/stage`), loadJobSchema);
  },
  async cancelLoad(id) {
    return read(await send('DELETE', `${BASE}/${enc(id)}/stage`, { accept: 'application/json' }), loadJobSchema);
  },
  async uploadFile(id, version, file) {
    const response = await send('PUT', `${BASE}/${enc(id)}/file?name=${enc(file.name)}`, {
      body: file,
      contentType: file.type || 'text/csv',
      accept: 'application/json',
      headers: { 'If-Match': ifMatch(version) },
    });
    return { definition: await read(response, definitionSchema), version: versionOf(response) };
  },
  async publish(id, version, note) {
    const response = await send('POST', `${BASE}/${enc(id)}/publish`, {
      accept: 'application/json',
      headers: { 'If-Match': ifMatch(version) },
      ...(note?.trim() ? { body: JSON.stringify({ note: note.trim() }), contentType: 'application/json' } : {}),
    });
    return { published: await read(response, publishedSchema), version: versionOf(response) };
  },
  async reattach(id, version, artifact) {
    const response = await send('POST', `${BASE}/${enc(id)}/reattach`, {
      body: JSON.stringify({ artifact }),
      contentType: 'application/json',
      accept: 'application/json',
      headers: { 'If-Match': ifMatch(version) },
    });
    return { definition: await read(response, definitionSchema), version: versionOf(response) };
  },
  async exportPackage(id) {
    const response = await getResponse(`${BASE}/${enc(id)}/export`, undefined, 'application/zip');
    if (!response.ok) await read(response, z.unknown());
    return response.blob();
  },
  async importPackage(file, { apply, publish }) {
    const response = await send('POST', `${BASE}/import?apply=${apply}&publish=${publish}`, {
      body: file,
      contentType: file.type === 'application/json' ? 'application/json' : 'application/zip',
      accept: 'application/json',
    });
    return read(response, importSchema);
  },
  async versions(id, signal) {
    return (await read(await getResponse(`${BASE}/${enc(id)}/versions`, signal), versionsSchema)).versions;
  },
  async diffVersions(id, from, to, signal) {
    const path = `${BASE}/${enc(id)}/versions/${from}/diff${to ? `?to=${to}` : ''}`;
    return (await read(await getResponse(path, signal), changesSchema)).changes;
  },
  async restoreVersion(id, number, version, note) {
    const response = await send('POST', `${BASE}/${enc(id)}/versions/${number}/restore`, {
      accept: 'application/json',
      headers: { 'If-Match': ifMatch(version) },
      ...(note?.trim() ? { body: JSON.stringify({ note: note.trim() }), contentType: 'application/json' } : {}),
    });
    return { published: await read(response, publishedSchema), version: versionOf(response) };
  },
  async refreshWithFile(id, version, file, mode) {
    const response = await send('POST', `${BASE}/${enc(id)}/files?mode=${mode.toLowerCase()}&name=${enc(file.name)}`, {
      body: file,
      contentType: file.type || 'application/octet-stream',
      accept: 'application/json',
      headers: { 'If-Match': ifMatch(version) },
    });
    return read(response, loadJobSchema);
  },
  async refreshes(id, signal) {
    return (await read(await getResponse(`${BASE}/${enc(id)}/refreshes`, signal), z.object({ refreshes: z.array(refreshSchema) }))).refreshes;
  },
  async schedule(id, signal) {
    const response = await getResponse(`${BASE}/${enc(id)}/schedule`, signal);
    if (response.status === 404) {
      // 404 also means "no such dataset": tell them apart by the message the server sends.
      const body: unknown = await response.clone().json().catch(() => null);
      const parsed = errorSchema.safeParse(body);
      if (parsed.success && /isn't scheduled/.test(parsed.data.message)) return null;
    }
    return read(response, scheduleSchema);
  },
  async setSchedule(id, schedule) {
    const response = await send('PUT', `${BASE}/${enc(id)}/schedule`, { body: JSON.stringify(schedule), contentType: 'application/json', accept: 'application/json' });
    return read(response, scheduleSchema);
  },
  async removeSchedule(id) {
    const response = await send('DELETE', `${BASE}/${enc(id)}/schedule`, { accept: 'application/json' });
    if (!response.ok) await read(response, z.unknown());
  },
  async sharing(id, signal) {
    const response = await getResponse(`${BASE}/${enc(id)}/acl`, signal);
    return { sharing: await read(response, sharingSchema), version: versionOf(response) };
  },
  async setSharing(id, sharing, version) {
    const response = await send('PUT', `${BASE}/${enc(id)}/acl`, {
      body: JSON.stringify(sharing),
      contentType: 'application/json',
      accept: 'application/json',
      headers: { 'If-Match': ifMatch(version) },
    });
    return { sharing: await read(response, sharingSchema), version: versionOf(response) };
  },
  async wizardSources(signal) {
    try {
      return (await read(await getResponse(`${BASE}/wizard-sources`, signal), wizardSourcesSchema)).sources;
    } catch (e) {
      // Before CWBA-64 the path reads as a dataset id: "No dataset with id wizard-sources".
      if (!((e instanceof DatasetError || e instanceof ApiError) && e.status === 404)) throw e;
    }
    // A server without upgrades (before CWBA-64) can only list them.
    const body = await getJson(`${PLUGIN_ROOT}/data-access/api/datasource/dsw/ids`, z.object({ Item: z.union([z.string(), z.array(z.string())]).optional() }), signal);
    const ids = body.Item === undefined ? [] : Array.isArray(body.Item) ? body.Item : [body.Item];
    return ids.map((domainId) => ({ domainId, name: domainId.replace(/\.xmi$/, ''), status: 'LISTED' as const }));
  },
  async suggestJoins(id, signal) {
    const schema = z.object({
      suggestions: z.array(
        z.object({ fromTable: z.string(), fromColumn: z.string(), toTable: z.string(), toColumn: z.string(), reason: z.enum(['FOREIGN_KEY', 'NAME']) }),
      ),
    });
    return (await read(await getResponse(`${BASE}/${enc(id)}/relationships/suggestions`, signal), schema)).suggestions;
  },
  async wizardSource(domainId, signal) {
    return read(await getResponse(`${BASE}/wizard-sources/${enc(domainId)}`, signal), wizardPreviewSchema);
  },
  async upgradeWizardSource(domainId) {
    const response = await send('POST', `${BASE}/wizard-sources/${enc(domainId)}/upgrade`, { accept: 'application/json' });
    return { definition: await read(response, definitionSchema), version: versionOf(response), created: response.status === 201 };
  },
  wizardOriginalUrl(id) {
    return `${BASE}/${enc(id)}/wizard-original`;
  },
  async connections(signal) {
    const items = z.object({
      Item: z
        .union([z.string(), z.array(z.string())])
        .nullish()
        .transform((v) => (v == null ? [] : Array.isArray(v) ? v : [v])),
    });
    return (await getJson(`${PLUGIN_ROOT}/data-access/api/datasource/jdbc/connection`, items, signal)).Item.sort((a, b) => a.localeCompare(b));
  },
  async writeToConnector(id) {
    return read(await send('POST', `${BASE}/${enc(id)}/connector-output`, { accept: 'application/json' }), refreshSchema);
  },
  async pull(id, version, onlyNew) {
    const response = await send('POST', `${BASE}/${enc(id)}/pull${onlyNew ? '?onlyNew=true' : ''}`, {
      accept: 'application/json',
      headers: { 'If-Match': ifMatch(version) },
    });
    const body = await read(response, pulledSchema);
    return { ...body, version: versionOf(response) };
  },
  async describeTransformation(path, signal) {
    const schema = z.object({ steps: z.array(z.string()), parameters: z.record(z.string(), z.string().nullable()).default({}) });
    return read(await getResponse(`${PLUGIN_ROOT}/data-access/api/v2/connections/transformation?path=${enc(path)}`, signal), schema);
  },
  runLogUrl(id, logId) {
    return `${BASE}/${enc(id)}/runlogs/${enc(logId)}`;
  },
  async fileConnections(signal) {
    return (await read(await getResponse(`${PLUGIN_ROOT}/data-access/api/v2/connections/files`, signal), fileConnectionsSchema)).connections;
  },
  async remoteFiles(connection, folder, pattern, signal) {
    const query = `folder=${enc(folder)}${pattern ? `&pattern=${enc(pattern)}` : ''}`;
    return (await read(await getResponse(`${PLUGIN_ROOT}/data-access/api/v2/connections/files/${enc(connection)}?${query}`, signal), remoteFilesSchema)).files;
  },
  async remoteFolders(connection, folder, signal) {
    const schema = z.object({ folders: z.array(z.string()) });
    return (await read(await getResponse(`${PLUGIN_ROOT}/data-access/api/v2/connections/files/${enc(connection)}/folders?folder=${enc(folder)}`, signal), schema))
      .folders;
  },
  async sharedCloudConnections(signal) {
    const schema = z.array(z.object({ id: z.string(), name: z.string(), type: z.string(), access: z.array(z.enum(['READ', 'WRITE', 'SCHEDULED_OUTPUT'])) }));
    try {
      return read(await getResponse(`${PLUGIN_ROOT}/helix-cloud-storage/api/v1/shared`, signal), schema);
    } catch (e) {
      // no cloud storage plugin, or one older than this list
      if ((e instanceof DatasetError || e instanceof ApiError) && e.status === 404) return [];
      throw e;
    }
  },
  async apiConnectionNames(signal) {
    const schema = z.object({ connections: z.array(z.object({ name: z.string() })) });
    try {
      return (await read(await getResponse(`${PLUGIN_ROOT}/data-access/api/v2/connections/apis`, signal), schema)).connections.map((c) => c.name);
    } catch (e) {
      if ((e instanceof DatasetError || e instanceof ApiError) && e.status === 404) return [];
      throw e;
    }
  },
  async vfsConnections(signal) {
    return read(await getResponse(VFS, signal), z.array(vfsConnectionSchema));
  },
  async vfsConnectionTypes(signal) {
    return read(await getResponse(`${VFS}/types`, signal), vfsTypesSchema);
  },
  async createVfsConnection(change) {
    const response = await send('POST', VFS, { body: JSON.stringify(change), contentType: 'application/json', accept: 'application/json' });
    return read(response, vfsConnectionSchema);
  },
  async updateVfsConnection(id, change) {
    const response = await send('PUT', `${VFS}/${enc(id)}`, { body: JSON.stringify(change), contentType: 'application/json', accept: 'application/json' });
    return read(response, vfsConnectionSchema);
  },
  async serverFolders(signal) {
    return read(await getResponse(`${VFS}/server-folders`, signal), serverFoldersSchema);
  },
  async chooseServerFolders(folders) {
    const response = await send('PUT', `${VFS}/server-folders`, { body: JSON.stringify({ folders }), contentType: 'application/json', accept: 'application/json' });
    return read(response, serverFoldersSchema);
  },
  async deleteVfsConnection(id, confirm) {
    // CWBA-1004: send() hands back 4xx answers; a refusal (a dataset uses it: 409 in-use) must reach the caller
    const response = await send('DELETE', `${VFS}/${enc(id)}${confirm ? '?confirm=true' : ''}`, { accept: 'application/json' });
    if (!response.ok) await read(response, z.unknown());
  },
  async vfsPrincipals(kind, q, signal) {
    return read(await getResponse(`${VFS}/principals?kind=${kind}&q=${enc(q)}&limit=50`, signal), principalsSchema);
  },
  async testVfsConnection(change, id) {
    const response = await send('POST', `${VFS}/test${id ? `?id=${enc(id)}` : ''}`, {
      body: change ? JSON.stringify(change) : '',
      contentType: 'application/json',
      accept: 'application/json',
    });
    return read(response, z.object({ ok: z.boolean(), error: z.string().optional() }));
  },
  async apiConnections(signal) {
    return read(await getResponse(`${PLUGIN_ROOT}/data-access/api/v2/settings/api-connections`, signal), apiConnectionsSchema);
  },
  async setApiConnections(connections) {
    const response = await send('PUT', `${PLUGIN_ROOT}/data-access/api/v2/settings/api-connections`, {
      body: JSON.stringify(connections),
      contentType: 'application/json',
      accept: 'application/json',
    });
    return read(response, apiConnectionsSchema);
  },
  async fileConnectionAccess(signal) {
    return read(await getResponse(`${PLUGIN_ROOT}/data-access/api/v2/settings/file-connections`, signal), fileConnectionAccessSchema);
  },
  async setFileConnectionAccess(allowed) {
    const response = await send('PUT', `${PLUGIN_ROOT}/data-access/api/v2/settings/file-connections`, {
      body: JSON.stringify(allowed),
      contentType: 'application/json',
      accept: 'application/json',
    });
    return read(response, fileConnectionAccessSchema);
  },
  async formerCloudConnections(signal) {
    return read(await getResponse(`${PLUGIN_ROOT}/data-access/api/v2/settings/former-cloud-connections`, signal), formerCloudConnectionsSchema);
  },
  async removeFormerCloudConnections() {
    const response = await send('DELETE', `${PLUGIN_ROOT}/data-access/api/v2/settings/former-cloud-connections`, { accept: 'application/json' });
    return read(response, formerCloudConnectionsSchema);
  },
  async transformationSettings(signal) {
    return read(await getResponse(`${PLUGIN_ROOT}/data-access/api/v2/settings/transformations`, signal), transformationSettingsSchema);
  },
  async setTransformationSettings(settings) {
    const response = await send('PUT', `${PLUGIN_ROOT}/data-access/api/v2/settings/transformations`, {
      body: JSON.stringify(settings),
      contentType: 'application/json',
      accept: 'application/json',
    });
    return read(response, transformationSettingsSchema);
  },
  async lineage(id, refresh, signal) {
    return read(await getResponse(`${BASE}/${enc(id)}/lineage${refresh ? '?refresh=true' : ''}`, signal), lineageSchema);
  },
  async impact(id, definition) {
    const response = await send('POST', `${BASE}/${enc(id)}/impact`, { body: JSON.stringify({ definition }), contentType: 'application/json', accept: 'application/json' });
    return read(response, impactSchema);
  },
  async suggestions(id, definition, signal) {
    const response = await send('POST', `${BASE}/${enc(id)}/suggestions`, {
      body: JSON.stringify(definition ? { definition } : {}),
      contentType: 'application/json',
      accept: 'application/json',
      signal,
    });
    return read(response, suggestionsSchema);
  },
  async assistant(signal) {
    return read(await getResponse(`${PLUGIN_ROOT}/data-access/api/v2/settings/assistant`, signal), assistantSettingsSchema);
  },
  async setAssistant(settings) {
    const response = await send('PUT', `${PLUGIN_ROOT}/data-access/api/v2/settings/assistant`, {
      body: JSON.stringify(settings),
      contentType: 'application/json',
      accept: 'application/json',
    });
    return read(response, assistantSettingsSchema);
  },
  async aiProviders(signal) {
    return read(await getResponse(`${PLUGIN_ROOT}/data-access/api/v2/settings/ai-providers`, signal), aiProvidersSchema);
  },
  async setAiProviders(change) {
    const response = await send('PUT', `${PLUGIN_ROOT}/data-access/api/v2/settings/ai-providers`, {
      body: JSON.stringify(change),
      contentType: 'application/json',
      accept: 'application/json',
    });
    return read(response, aiProvidersSchema);
  },
  async testAiProviders(change) {
    const response = await send('POST', `${PLUGIN_ROOT}/data-access/api/v2/settings/ai-providers/test`, {
      body: JSON.stringify(change),
      contentType: 'application/json',
      accept: 'application/json',
    });
    return read(response, z.object({ ok: z.boolean(), error: z.string().nullish().transform((v) => v ?? undefined) }));
  },
  async staging(signal) {
    return read(await getResponse(`${PLUGIN_ROOT}/data-access/api/v2/settings/staging`, signal), stagingStateSchema);
  },
  async setStaging(settings) {
    const response = await send('PUT', `${PLUGIN_ROOT}/data-access/api/v2/settings/staging`, {
      body: JSON.stringify(settings),
      contentType: 'application/json',
      accept: 'application/json',
    });
    return read(response, stagingStateSchema);
  },
  async planStagingMove(to, schema) {
    return read(await send('POST', stagingMoveUrl(to, schema, true), { accept: 'application/json' }), stagingMoveSchema);
  },
  async startStagingMove(to, schema) {
    return read(await send('POST', stagingMoveUrl(to, schema, false), { accept: 'application/json' }), stagingMoveSchema);
  },
  async stagingMove(signal) {
    try {
      return read(await getResponse(`${PLUGIN_ROOT}/data-access/api/v2/settings/staging/move`, signal), stagingMoveSchema);
    } catch (e) {
      if ((e instanceof DatasetError || e instanceof ApiError) && e.status === 404) return undefined;
      throw e;
    }
  },
  async undoStagingMove() {
    return read(await send('POST', `${PLUGIN_ROOT}/data-access/api/v2/settings/staging/move/undo`, { accept: 'application/json' }), stagingMoveOutcomesSchema);
  },
  async finishStagingMove() {
    return read(await send('POST', `${PLUGIN_ROOT}/data-access/api/v2/settings/staging/move/finish`, { accept: 'application/json' }), stagingMoveOutcomesSchema);
  },
  async planApiConnectionMove(signal) {
    return read(await getResponse(`${PLUGIN_ROOT}/data-access/api/v2/settings/api-connections/move/plan`, signal), apiConnectionMoveSchema);
  },
  async startApiConnectionMove(dryRun) {
    return read(
      await send('POST', `${PLUGIN_ROOT}/data-access/api/v2/settings/api-connections/move?dryRun=${String(dryRun)}`, { accept: 'application/json' }),
      apiConnectionMoveSchema,
    );
  },
  async apiConnectionMove(signal) {
    try {
      return read(await getResponse(`${PLUGIN_ROOT}/data-access/api/v2/settings/api-connections/move`, signal), apiConnectionMoveSchema);
    } catch (e) {
      if ((e instanceof DatasetError || e instanceof ApiError) && e.status === 404) return undefined;
      throw e;
    }
  },
  async undoApiConnectionMove() {
    return (await read(await send('POST', `${PLUGIN_ROOT}/data-access/api/v2/settings/api-connections/move/undo`, { accept: 'application/json' }), countSchema)).datasets;
  },
  async finishApiConnectionMove() {
    return (await read(await send('POST', `${PLUGIN_ROOT}/data-access/api/v2/settings/api-connections/move/finish`, { accept: 'application/json' }), countSchema)).datasets;
  },
  async tables(connection, signal) {
    return read(await getResponse(`${PLUGIN_ROOT}/data-access/api/v2/connections/${enc(connection)}/tables`, signal), tableListSchema);
  },
};
