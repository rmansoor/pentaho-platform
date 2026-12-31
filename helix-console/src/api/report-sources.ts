/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { z } from 'zod/mini';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { ApiError, getResponse, PLUGIN_ROOT, send } from './http';

/*
 * The connections report authors may write queries on (CWBA-1281): Studio Reporting's approved data sources, the same
 * list as its Report Designer dialog "Approved data sources…", so both places always agree.
 *
 *   GET /plugin/studio-reporting/api/sources -> {approved: {sql, olap}, admin, candidates?: {sql, olap}}
 *   PUT /plugin/studio-reporting/api/sources    {sql, olap} -> the saved list   (administrators only, else 403)
 *
 * A PUT replaces the list; the server keeps its JDBC policy when the request has none. Without Studio Reporting the
 * GET answers 404, and there is no list.
 *
 * CWBA-1283: the GET's ETag is the list's version. A PUT with If-Match saves only when the list is still that version;
 * otherwise 409 {error, code: "changed", approved: the list now} with the current ETag, and nothing is saved.
 */
export const REPORT_SOURCES_PATH = `${PLUGIN_ROOT}/studio-reporting/api/sources`;

// extra keys are kept and sent back as they came, such as the id of the connection an entry was approved for (CWBA-1295)
const entry = z.looseObject({ name: z.string(), label: z.optional(z.string()) });
export type ReportSource = z.infer<typeof entry>;
const list = z.object({ sql: z.array(entry), olap: z.array(entry) });
export type ReportSourceList = z.infer<typeof list>;
const info = z.object({
  approved: list,
  admin: z.boolean(),
});
export type ReportSourcesInfo = z.infer<typeof info> & {
  /** The list's version (the server's ETag), to save from (CWBA-1283; a save needs it, CWBA-1391). */
  version?: string;
};

/**
 * CWBA-1283: someone else saved the list since it was read (409), or the save named no version (CWBA-1391: 428); holds
 * the list as it is now and its version.
 */
export class ReportSourcesChanged extends ApiError {
  readonly approved: ReportSourceList;
  readonly version?: string;
  constructor(message: string, approved: ReportSourceList, version?: string, status = 409) {
    super(status, REPORT_SOURCES_PATH, message);
    this.approved = approved;
    this.version = version;
  }
}

export const reportSourceKeys = { all: ['report-sources'] as const };

/** The list, or null when Studio Reporting isn't installed (or answers nothing this user may read). */
export async function fetchReportSources(signal?: AbortSignal): Promise<ReportSourcesInfo | null> {
  const response = await getResponse(REPORT_SOURCES_PATH, signal);
  if (response.status === 404 || response.status === 403) return null;
  if (!response.ok) throw new ApiError(response.status, REPORT_SOURCES_PATH, `${response.status} ${response.statusText}`.trim());
  const parsed: ReportSourcesInfo = info.parse(await response.json());
  const version = response.headers.get('ETag');
  return version ? { ...parsed, version } : parsed;
}

/** The list with one connection allowed or not; every other entry, and the cubes' list, as they were. */
export function withConnection(approved: ReportSourceList, name: string, allowed: boolean): ReportSourceList {
  const others = approved.sql.filter((s) => s.name !== name);
  const kept = approved.sql.find((s) => s.name === name);
  return { sql: allowed ? [...others, kept ?? { name, label: name }] : others, olap: approved.olap };
}

/**
 * Saves the list; the server's own message when it refuses. Only when the list is still `version` (CWBA-1283; the
 * server requires it, CWBA-1391), else ReportSourcesChanged with the list as it is now and its version.
 */
export async function saveReportSources(next: ReportSourceList, version: string | undefined): Promise<ReportSourceList> {
  const response = await send('PUT', REPORT_SOURCES_PATH, {
    body: JSON.stringify(next),
    contentType: 'application/json',
    accept: 'application/json',
    headers: version ? { 'If-Match': version } : undefined,
  });
  const body: unknown = await response.json().catch(() => null);
  if ((response.status === 409 || response.status === 428) && body && typeof body === 'object' && 'approved' in body) {
    const message = 'error' in body && typeof body.error === 'string' ? body.error : 'The list was changed by someone else.';
    throw new ReportSourcesChanged(message, list.parse(body.approved), response.headers.get('ETag') ?? undefined, response.status);
  }
  if (!response.ok) {
    const message = body && typeof body === 'object' && 'error' in body && typeof body.error === 'string' ? body.error : `${response.status} ${response.statusText}`.trim();
    throw new ApiError(response.status, REPORT_SOURCES_PATH, message);
  }
  return list.parse(body);
}

export function useReportSources(enabled: boolean) {
  return useQuery({ queryKey: reportSourceKeys.all, queryFn: ({ signal }) => fetchReportSources(signal), enabled, retry: false });
}

/**
 * Allows a connection in reports or not. Reads the list first and saves from its version, so a change made meanwhile
 * elsewhere (such as in the Report Designer's dialog) is kept. When someone saves between the read and the save
 * (CWBA-1283), this one change is made again, once, on their list; if the list changed again, ReportSourcesChanged.
 */
export function useAllowInReports() {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: async ({ name, allowed }: { name: string; allowed: boolean }) => {
      const now = await fetchReportSources();
      if (!now) throw new ApiError(404, REPORT_SOURCES_PATH, 'Studio Reporting is not installed.');
      try {
        return await saveReportSources(withConnection(now.approved, name, allowed), now.version);
      } catch (e) {
        if (!(e instanceof ReportSourcesChanged)) throw e;
        return saveReportSources(withConnection(e.approved, name, allowed), e.version);
      }
    },
    onSettled: () => queryClient.invalidateQueries({ queryKey: reportSourceKeys.all }),
  });
}
