/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { z } from 'zod/mini';
import { ApiError, getResponse, send } from './http';

/**
 * The server folders of connectors that keep their connections' files on the server, DuckDB and SQLite (CWBA-1371),
 * for administrators:
 *   GET    /connectors/v1/data-folders          -> {connectors: [entry]}  (403 for others)
 *   PUT    /connectors/v1/data-folders/{id}     {folder} -> entry + previous (400 {code, message} when refused)
 *   DELETE /connectors/v1/data-folders/{id}     -> entry + previous (back to the default)
 * `source` is where the folder in use comes from; the first one set wins: property, environment, administration,
 * default.
 */
const entrySchema = z.object({
  id: z.string(),
  name: z.string(),
  folder: z.nullable(z.string()),
  source: z.nullable(z.enum(['property', 'environment', 'administration', 'default'])),
  chosen: z.nullable(z.string()),
  property: z.optional(z.nullable(z.string())),
  environment: z.optional(z.nullable(z.string())),
  error: z.optional(z.nullable(z.string())),
});

export type DataFolderEntry = z.infer<typeof entrySchema>;

export class DataFolderRefused extends Error {
  constructor(
    readonly status: number,
    readonly code: string,
    message: string,
  ) {
    super(message);
  }
}

export interface DataFoldersApi {
  /** null when this user may not see them (not an administrator). */
  list(signal?: AbortSignal): Promise<DataFolderEntry[] | null>;
  choose(id: string, folder: string): Promise<DataFolderEntry>;
  clear(id: string): Promise<DataFolderEntry>;
}

const BASE = '/connectors/v1/data-folders';

async function entry(r: Response): Promise<DataFolderEntry> {
  const body = (await r.json().catch(() => ({}))) as { code?: string; message?: string };
  if (!r.ok) throw new DataFolderRefused(r.status, body.code ?? String(r.status), body.message ?? `${r.status} ${r.statusText}`.trim());
  const parsed = entrySchema.safeParse(body);
  if (!parsed.success) throw new ApiError(r.status, r.url, 'Unexpected answer from the server.');
  return parsed.data;
}

export const httpDataFoldersApi: DataFoldersApi = {
  async list(signal) {
    const r = await getResponse(BASE, signal);
    if (r.status === 403 || r.status === 404) return null;
    if (!r.ok) throw new ApiError(r.status, r.url, `${r.status} ${r.statusText}`.trim());
    const parsed = z.object({ connectors: z.array(entrySchema) }).safeParse(await r.json());
    if (!parsed.success) throw new ApiError(r.status, r.url, 'Unexpected answer from the server.');
    return parsed.data.connectors;
  },
  async choose(id, folder) {
    return entry(await send('PUT', `${BASE}/${encodeURIComponent(id)}`, { body: JSON.stringify({ folder }), contentType: 'application/json', accept: 'application/json' }));
  },
  async clear(id) {
    return entry(await send('DELETE', `${BASE}/${encodeURIComponent(id)}`, { accept: 'application/json' }));
  },
};
