/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { z } from 'zod';
import { ApiError, PLUGIN_ROOT, getResponse, send } from './http';
import { DatasetError } from './datasets';
import type { ConnectorConnectionsApi, ConnectorTable } from './connector-connections';

/* The HTTP implementation of ConnectorConnectionsApi; the API is described in ./connector-connections.ts. */

const ROOT = `${PLUGIN_ROOT}/data-access/api/v2/connector-connections`;
const enc = encodeURIComponent;
const access = z.array(z.enum(['READ', 'WRITE']).catch('READ'));
const share = z.object({ kind: z.enum(['role', 'user']), name: z.string(), access });
const connection = z.object({
  id: z.string(),
  name: z.string(),
  connector: z.string(),
  installed: z.boolean().optional().default(true),
  settings: z.record(z.string(), z.string().nullable().transform((v) => v ?? '')).optional().default({}),
  secrets: z.record(z.string(), z.boolean()).optional().default({}),
  shares: z.array(share).optional().default([]),
  createdBy: z.string().nullish().transform((v) => v ?? undefined),
  created: z.string().nullish().transform((v) => v ?? undefined),
  changedBy: z.string().nullish().transform((v) => v ?? undefined),
  changed: z.string().nullish().transform((v) => v ?? undefined),
});
const column = z.object({ name: z.string(), type: z.string(), nullable: z.boolean().optional().default(true) });
const errorSchema = z.object({
  code: z.string(),
  message: z.string(),
  path: z.string().optional(),
  problems: z.array(z.object({ path: z.string(), message: z.string() })).optional(),
});

/** The response's JSON, or a DatasetError built from its error body. */
async function read<T>(response: Response, schema: z.ZodType<T>): Promise<T> {
  const type = response.headers.get('Content-Type') ?? '';
  const body: unknown = type.includes('json') ? await response.json().catch(() => null) : null;
  if (!response.ok) {
    const error = errorSchema.safeParse(body);
    if (error.success) throw new DatasetError(response.status, error.data.code, error.data.message, error.data.path, error.data.problems ?? []);
    throw new ApiError(response.status, response.url, `${response.status} ${response.statusText}`.trim());
  }
  return schema.parse(body);
}

const json = (body: unknown) => ({ body: JSON.stringify(body), contentType: 'application/json', accept: 'application/json' });
const tableBody = (t: ConnectorTable) => ({ namespace: t.namespace, name: t.name });

export const connectorConnectionsHttp: ConnectorConnectionsApi = {
  async list(signal) {
    return read(await getResponse(ROOT, signal), z.array(connection));
  },
  async create(change) {
    return read(await send('POST', ROOT, json(change)), connection);
  },
  async update(id, change) {
    return read(await send('PUT', `${ROOT}/${enc(id)}`, json(change)), connection);
  },
  async remove(id, confirm) {
    const response = await send('DELETE', `${ROOT}/${enc(id)}${confirm ? '?confirm=true' : ''}`, { accept: 'application/json' });
    if (!response.ok) await read(response, z.unknown());
  },
  async test(change, id) {
    const response = await send('POST', `${ROOT}/test${id ? `?id=${enc(id)}` : ''}`, change ? json(change) : { body: '', contentType: 'application/json', accept: 'application/json' });
    return read(response, z.object({ ok: z.boolean(), error: z.string().optional() }));
  },
  async shared(want, signal) {
    return read(await getResponse(`${ROOT}/shared${want ? `?access=${want}` : ''}`, signal), z.array(z.object({ id: z.string(), name: z.string(), connector: z.string(), access })));
  },
  async tables(name, signal) {
    return read(await getResponse(`${ROOT}/shared/${enc(name)}/tables`, signal), z.array(z.object({ namespace: z.array(z.string()).optional().default([]), name: z.string() })));
  },
  async columns(name, table) {
    return read(await send('POST', `${ROOT}/shared/${enc(name)}/columns`, json(tableBody(table))), z.array(column));
  },
  async preview(name, table, limit = 20) {
    return read(
      await send('POST', `${ROOT}/shared/${enc(name)}/preview?limit=${limit}`, json(tableBody(table))),
      z.object({ columns: z.array(column), rows: z.array(z.array(z.unknown())), truncated: z.boolean() }),
    );
  },
};
