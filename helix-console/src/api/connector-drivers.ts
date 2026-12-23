import { z } from 'zod/mini';
import { ApiError, getJson, send } from './http';

/** Customer-supplied connector drivers (CWBA-623): /api/connectors/v1/drivers, for those who may manage plugins. */
const fileSchema = z.object({
  file: z.string(),
  accepted: z.boolean(),
  version: z.optional(z.nullable(z.string())),
  reason: z.optional(z.nullable(z.string())),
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
});

export type DriverConnector = z.infer<typeof connectorSchema>;

/** The server's customer-supplied connector drivers (CWBA-623); swapped out in tests. */
export interface DriversApi {
  list(signal?: AbortSignal): Promise<DriverConnector[]>;
  /** Resolves with the server's verdict: kept, or refused with a reason. */
  upload(id: string, file: File): Promise<{ accepted: boolean; reason?: string }>;
  remove(id: string, file: string): Promise<void>;
}

const BASE = '/connectors/v1/drivers';
const enc = encodeURIComponent;

export const httpDriversApi: DriversApi = {
  async list(signal) {
    return (await getJson(BASE, z.object({ connectors: z.array(connectorSchema) }), signal)).connectors;
  },
  async upload(id, file) {
    const r = await send('PUT', `${BASE}/${enc(id)}/${enc(file.name)}`, { body: file, contentType: 'application/octet-stream', accept: 'application/json' });
    if (r.ok) return { accepted: true };
    if (r.status === 422 || r.status === 409) {
      const body = (await r.json().catch(() => ({}))) as { reason?: string };
      return { accepted: false, reason: body.reason ?? r.statusText };
    }
    throw new ApiError(r.status, r.url, `${r.status} ${r.statusText}`.trim());
  },
  async remove(id, file) {
    const r = await send('DELETE', `${BASE}/${enc(id)}/${enc(file)}`, { accept: 'application/json' });
    if (!r.ok) {
      const body = (await r.json().catch(() => ({}))) as { reason?: string };
      throw new Error(body.reason ?? `${r.status} ${r.statusText}`.trim());
    }
  },
};

