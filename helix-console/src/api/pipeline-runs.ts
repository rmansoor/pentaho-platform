/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { z } from 'zod';
import { ApiError, getJson, getResponse, send } from './http';

/*
 * Runs of saved transformations and jobs on workers: GET/POST /api/pipeline-runs (CWDI-326, PipelineRunsResource.java).
 * People see their own runs, administrators all.
 */
const ROOT = '/pipeline-runs';
export const LOG_LINES = 500;

const RUN_STATES = ['WAITING', 'PREPARING', 'RUNNING', 'PAUSED', 'STOPPING', 'FINISHED', 'FAILED', 'STOPPED', 'LOST', 'EXPIRED'] as const;
export type RunState = (typeof RUN_STATES)[number];

const time = z
  .string()
  .nullish()
  .transform((v) => (v ? new Date(v) : null));

const runSchema = z.object({
  id: z.string(),
  user: z.string(),
  state: z.enum(RUN_STATES),
  ended: z.boolean(),
  reasonCode: z.string().nullish(),
  reason: z.string().nullish(),
  submittedAt: time,
  startedAt: time,
  endedAt: time,
  /** For administrators. */
  worker: z.string().nullish(),
});
export type PipelineRun = z.infer<typeof runSchema>;

const statusSchema = z.object({ enabled: z.boolean(), ready: z.boolean(), reasonCode: z.string().nullish(), reason: z.string().nullish() });
export type RunsStatus = z.infer<typeof statusSchema>;

/** The server refused: its code (PipelineRunRefused.Kind and a few more) and its sentence. */
export class RunRefused extends Error {
  constructor(
    readonly code: string,
    message: string,
  ) {
    super(message);
    this.name = 'RunRefused';
  }
}

async function runFrom(response: Response): Promise<PipelineRun> {
  const body: unknown = await response.json().catch(() => null);
  if (response.ok) return runSchema.parse(body);
  const { code, message } = (body ?? {}) as { code?: unknown; message?: unknown };
  throw new RunRefused(typeof code === 'string' ? code : '', typeof message === 'string' ? message : '');
}

const at = (id: string) => `${ROOT}/${encodeURIComponent(id)}`;

/** An object, so that tests can replace its calls. */
export const pipelineRuns = {
  /** Whether files run on workers here. A server without the address runs them itself, as one that is switched off. */
  async status(signal?: AbortSignal): Promise<RunsStatus> {
    try {
      return await getJson(`${ROOT}/status`, statusSchema, signal);
    } catch (e) {
      if (e instanceof ApiError && e.status === 404) return { enabled: false, ready: false };
      throw e;
    }
  },

  /** `requestId`: the same one again gives the same run, so a repeated click or call starts only one. */
  async start(path: string, parameters: Record<string, string>, requestId: string): Promise<PipelineRun> {
    try {
      return await runFrom(
        await send('POST', ROOT, {
          body: JSON.stringify({ path, parameters, requestId }),
          contentType: 'application/json',
          accept: 'application/json',
          headers: { 'X-Helix-Origin': 'console' },
        }),
      );
    } catch (e) {
      // `send` gives no body for a 503; the status says why
      if (!(e instanceof ApiError) || e.status !== 503) throw e;
      const now = await pipelineRuns.status();
      throw new RunRefused(now.ready ? 'UNREACHABLE' : (now.reasonCode ?? 'UNREACHABLE'), now.reason ?? '');
    }
  },

  get(id: string, signal?: AbortSignal): Promise<PipelineRun> {
    return getJson(at(id), runSchema, signal);
  },

  async stop(id: string): Promise<PipelineRun> {
    return runFrom(await send('POST', `${at(id)}/stop`, { body: '{}', contentType: 'application/json', accept: 'application/json' }));
  },

  /** The server records each read, so ask only when somebody wants to see it. */
  async log(id: string, signal?: AbortSignal): Promise<string> {
    const response = await getResponse(`${at(id)}/log?lines=${LOG_LINES}`, signal, 'text/plain');
    if (!response.ok) throw new ApiError(response.status, response.url, `${response.status} ${response.statusText}`.trim());
    return response.text();
  },
};
