/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { z } from 'zod/mini';
import { ApiError, getResponse, send } from './http';

/**
 * The data files in a connection's files folder (CWBA-1370), for connectors with the `files` capability (DuckDB):
 *   GET    /connectors/v1/connections/{name}/files              -> {files, truncated, maxUploadBytes, types}
 *   PUT    /connectors/v1/connections/{name}/files/{path}?replace=  the file as the body (409 EXISTS without replace,
 *                                                                    413 too large, 415 another type)
 *   DELETE /connectors/v1/connections/{name}/files/{path}
 * Refusals are {code, message}; 409 NO_FILES or NO_FILES_FOLDER when the connection takes no uploads.
 */
const listSchema = z.object({
  files: z.array(z.object({ path: z.string(), size: z.number(), modified: z.optional(z.nullable(z.string())) })),
  truncated: z.boolean(),
  maxUploadBytes: z.number(),
  types: z.array(z.string()),
});

export type ConnectionFilesList = z.infer<typeof listSchema>;

/** The server's refusal, with its code (EXISTS, TOO_LARGE, FILE_TYPE, NO_FILES_FOLDER, …). */
export class FilesRefused extends Error {
  constructor(
    readonly status: number,
    readonly code: string,
    message: string,
  ) {
    super(message);
  }
}

export interface ConnectionFilesApi {
  list(connection: string, signal?: AbortSignal): Promise<ConnectionFilesList>;
  upload(connection: string, file: File, replace: boolean): Promise<void>;
  remove(connection: string, path: string): Promise<void>;
}

const base = (connection: string) => `/connectors/v1/connections/${encodeURIComponent(connection)}/files`;
/** Each part on its own, so a file in a sub-folder keeps its slashes. */
const pathOf = (path: string) => path.split('/').map(encodeURIComponent).join('/');

async function refused(r: Response): Promise<never> {
  const body = (await r.json().catch(() => ({}))) as { code?: string; message?: string };
  throw new FilesRefused(r.status, body.code ?? String(r.status), body.message ?? `${r.status} ${r.statusText}`.trim());
}

export const httpConnectionFilesApi: ConnectionFilesApi = {
  async list(connection, signal) {
    const r = await getResponse(base(connection), signal);
    if (!r.ok) await refused(r);
    const parsed = listSchema.safeParse(await r.json());
    if (!parsed.success) throw new ApiError(r.status, r.url, 'Unexpected answer from the server.');
    return parsed.data;
  },
  async upload(connection, file, replace) {
    const r = await send('PUT', `${base(connection)}/${pathOf(file.name)}${replace ? '?replace=true' : ''}`, {
      body: file,
      contentType: 'application/octet-stream',
      accept: 'application/json',
    });
    if (!r.ok) await refused(r);
  },
  async remove(connection, path) {
    const r = await send('DELETE', `${base(connection)}/${pathOf(path)}`, { accept: 'application/json' });
    if (!r.ok) await refused(r);
  },
};
