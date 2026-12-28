/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { z } from 'zod/mini';
import { API_ROOT, ApiError, getJson, send } from './http';

/**
 * The audit trail (CWBA-1020): who signed in, changed sharing, users, roles or permissions, published or deleted what.
 * Administer Security only (403 for anyone else); 503 while the trail isn't running. Loaded with the Audit page only.
 */
export const AUDIT = '/audit';

export const AUDIT_TYPES = ['sign-in', 'sign-out', 'permission', 'security', 'publish', 'delete'] as const;
export const AUDIT_OUTCOMES = ['ok', 'refused', 'failed'] as const;
export const AUDIT_PAGE = 100;

const eventSchema = z.object({
  at: z.number(),
  type: z.string(),
  outcome: z.string(),
  actor: z.optional(z.nullable(z.string())),
  target: z.optional(z.nullable(z.string())),
  detail: z.optional(z.nullable(z.string())),
  clientIp: z.optional(z.nullable(z.string())),
});
export type AuditEvent = z.infer<typeof eventSchema>;

const pageSchema = z.object({
  events: z.array(eventSchema),
  total: z.number(),
  totalCapped: z.boolean(),
  offset: z.number(),
  limit: z.number(),
});
export type AuditPage = z.infer<typeof pageSchema>;

const settingsSchema = z.object({ retentionDays: z.number() });

/** What the list is narrowed to. Dates are yyyy-mm-dd, in the browser's time zone, both days included. */
export interface AuditFilter {
  from?: string;
  to?: string;
  user?: string;
  type?: string;
  outcome?: string;
}

const dayStart = (day: string) => {
  const [y = 1970, m = 1, d = 1] = day.split('-').map(Number);
  return new Date(y, m - 1, d).getTime();
};

/** The query string for a filter (no offset or limit), e.g. `from=…&type=sign-in`. */
export function auditQuery(f: AuditFilter): string {
  const q = new URLSearchParams();
  if (f.from) q.set('from', String(dayStart(f.from)));
  // to the end of that day
  if (f.to) q.set('to', String(dayStart(f.to) + 24 * 60 * 60 * 1000 - 1));
  if (f.user?.trim()) q.set('user', f.user.trim());
  if (f.type) q.set('type', f.type);
  if (f.outcome) q.set('outcome', f.outcome);
  return q.toString();
}

export function fetchAudit(f: AuditFilter, offset: number, signal?: AbortSignal): Promise<AuditPage> {
  const q = auditQuery(f);
  return getJson(`${AUDIT}?${q ? `${q}&` : ''}offset=${offset}&limit=${AUDIT_PAGE}`, pageSchema, signal);
}

/** The address of the CSV download of everything the filter matches (at most 100,000 rows). */
export function auditCsvUrl(f: AuditFilter): string {
  const q = auditQuery(f);
  return `${API_ROOT}${AUDIT}/export.csv${q ? `?${q}` : ''}`;
}

export const fetchAuditRetention = (signal?: AbortSignal) =>
  getJson(`${AUDIT}/settings`, settingsSchema, signal).then((s) => s.retentionDays);

export async function saveAuditRetention(days: number): Promise<number> {
  const response = await send('PUT', `${AUDIT}/settings`, {
    body: JSON.stringify({ retentionDays: days }),
    contentType: 'application/json',
    accept: 'application/json',
  });
  if (!response.ok) throw new ApiError(response.status, response.url || AUDIT, (await response.text()) || `${response.status}`);
  return settingsSchema.parse(await response.json()).retentionDays;
}
