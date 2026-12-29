/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { z } from 'zod/mini';
import { ApiError, getJson, send } from './http';

/** Customer-supplied connector drivers (CWBA-623): /api/connectors/v1/drivers, for those who may manage plugins. */
const fileSchema = z.object({
  file: z.string(),
  accepted: z.boolean(),
  version: z.optional(z.nullable(z.string())),
  reason: z.optional(z.nullable(z.string())),
  /** Who installed it, when and how (upload, cli, folder or server); none for a file from before the record (CWBA-772). */
  installedBy: z.optional(z.nullable(z.string())),
  installedAt: z.optional(z.nullable(z.string())),
  source: z.optional(z.nullable(z.string())),
});

const connectorSchema = z.object({
  id: z.string(),
  name: z.string(),
  status: z.enum(['loaded', 'waiting']),
  files: z.array(z.string()),
  acceptedVersions: z.optional(z.nullable(z.string())),
  acceptedChecksums: z.optional(z.number()),
  downloadUrl: z.optional(z.nullable(z.string())),
  found: z.array(fileSchema),
  missing: z.array(z.string()),
  restartToLoad: z.boolean(),
  /** The driver's name, class and licence, as the connector states them (CWBA-772). */
  driver: z.optional(z.nullable(z.string())),
  className: z.optional(z.nullable(z.string())),
  licence: z.optional(z.nullable(z.string())),
  licenceUrl: z.optional(z.nullable(z.string())),
  /** A replacement waiting for the next start, and what a roll back would put back. */
  staged: z.optional(z.array(z.string())),
  previous: z.optional(z.array(z.string())),
});

export type DriverConnector = z.infer<typeof connectorSchema>;

/** The server's customer-supplied connector drivers (CWBA-623); swapped out in tests. */
export interface DriversApi {
  list(signal?: AbortSignal): Promise<DriverConnector[]>;
  /** Resolves with the server's verdict: kept, or refused with a reason. */
  upload(id: string, file: File): Promise<{ accepted: boolean; reason?: string }>;
  remove(id: string, file: string): Promise<void>;
  /** Stages a newer driver for the next start; the old one is kept for one roll back (CWBA-772). */
  replace(id: string, file: File): Promise<{ accepted: boolean; reason?: string }>;
  /** Stages the driver the last replacement took out. */
  rollback(id: string): Promise<void>;
}

const BASE = '/connectors/v1/drivers';
const enc = encodeURIComponent;

export const httpDriversApi: DriversApi = {
  async list(signal) {
    return (await getJson(BASE, z.object({ connectors: z.array(connectorSchema) }), signal)).connectors;
  },
  async upload(id, file) {
    return verdict(await send('PUT', `${BASE}/${enc(id)}/${enc(file.name)}`, { body: file, contentType: 'application/octet-stream', accept: 'application/json' }));
  },
  async replace(id, file) {
    return verdict(await send('PUT', `${BASE}/${enc(id)}/replace/${enc(file.name)}`, { body: file, contentType: 'application/octet-stream', accept: 'application/json' }));
  },
  async rollback(id) {
    const r = await send('POST', `${BASE}/${enc(id)}/rollback`, { accept: 'application/json' });
    if (!r.ok) {
      const body = (await r.json().catch(() => ({}))) as { reason?: string };
      throw new Error(body.reason ?? `${r.status} ${r.statusText}`.trim());
    }
  },
  async remove(id, file) {
    const r = await send('DELETE', `${BASE}/${enc(id)}/${enc(file)}`, { accept: 'application/json' });
    if (!r.ok) {
      const body = (await r.json().catch(() => ({}))) as { reason?: string };
      throw new Error(body.reason ?? `${r.status} ${r.statusText}`.trim());
    }
  },
};


async function verdict(r: Response): Promise<{ accepted: boolean; reason?: string }> {
  if (r.ok) return { accepted: true };
  if (r.status === 422 || r.status === 409) {
    const body = (await r.json().catch(() => ({}))) as { reason?: string };
    return { accepted: false, reason: body.reason ?? r.statusText };
  }
  throw new ApiError(r.status, r.url, `${r.status} ${r.statusText}`.trim());
}
