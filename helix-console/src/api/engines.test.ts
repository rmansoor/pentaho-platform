/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { afterEach, describe, expect, it, vi } from 'vitest';
import { engineFor, engineNotInstalled, engineState } from './engines';
import { ApiError, getJson } from './http';
import { sessionFromBootstrap } from './bootstrap';
import { parseJobsResponse } from './scheduler-http';
import { z } from 'zod';

/** CWBA-1032: which engines are installed, and the server's answer for a missing one. */

const session = {
  engines: [
    { id: 'reporting', runtime: false, designer: false, fileTypes: ['prpt', 'prpti', 'xtable'] },
    { id: 'pipelines', runtime: true, designer: false, fileTypes: ['ktr', 'kjb'] },
    { id: 'analysis', runtime: true, designer: true, fileTypes: ['xview', 'xanalyzer'] },
  ],
};

afterEach(() => vi.unstubAllGlobals());

describe('engineFor', () => {
  it('finds a file\'s engine by its extension, in any case or path', () => {
    expect(engineFor(session, '/public/a/Sales.PRPT')).toEqual({ engine: 'reporting', runtime: false, designer: false });
    expect(engineFor(session, 'kjb')).toEqual({ engine: 'pipelines', runtime: true, designer: false });
    expect(engineFor(session, 'x.xview')).toEqual({ engine: 'analysis', runtime: true, designer: true });
    expect(engineFor(session, '/public/notes.txt')).toBeNull();
    expect(engineFor(session, '/public/folder')).toBeNull();
  });

  it('counts nothing as missing on a server that doesn\'t list engines', () => {
    expect(engineFor({}, 'a.prpt')).toBeNull();
    expect(engineState(undefined, 'reporting')).toEqual({ engine: 'reporting', runtime: true, designer: true });
    expect(engineState(session, 'reporting').runtime).toBe(false);
  });
});

describe('engines in the bootstrap', () => {
  const json = (engines?: unknown) => ({
    contract: 1,
    user: { name: 'suzy', home: '/home/suzy', roles: [] },
    permissions: { canRead: true, canCreate: true, canEdit: true, canPublish: false, canAdminister: false, canSchedule: true, canExecuteSchedules: true, hasDataAccess: false },
    authentication: { provider: 'jackrabbit', canChangePassword: true },
    locale: 'en',
    productVersion: '1',
    executableTypes: [],
    perspectives: [],
    ...(engines === undefined ? {} : { engines }),
    userSettings: {},
  });

  it('keeps them, with no designer without its runtime', () => {
    const s = sessionFromBootstrap(json([{ id: 'reporting', runtime: false, designer: true, fileTypes: ['PRPT'] }]));
    expect(s.engines).toEqual([{ id: 'reporting', runtime: false, designer: false, fileTypes: ['prpt'] }]);
  });

  it('leaves them out for an older server', () => {
    expect(sessionFromBootstrap(json()).engines).toBeUndefined();
  });
});

describe('the server\'s engine-not-installed answer', () => {
  const answer = (body: unknown, type = 'application/json') =>
    vi.stubGlobal('fetch', vi.fn(async () => new Response(JSON.stringify(body), { status: 404, headers: { 'Content-Type': type } })));

  it('becomes an ApiError that names the engine, in the user\'s words', async () => {
    answer({ code: 'engine-not-installed', engine: 'pipelines', part: 'runtime', message: 'This needs the Pipelines plugin' });
    const error = await getJson('/pipeline-runs/status', z.object({})).catch((e: unknown) => e);
    expect(error).toBeInstanceOf(ApiError);
    expect((error as ApiError).status).toBe(404);
    expect(engineNotInstalled(error)).toEqual({ engine: 'pipelines', part: 'runtime' });
    expect((error as ApiError).message).toBe('This needs the Pipelines plugin.');
  });

  it('for a designer', async () => {
    answer({ code: 'engine-not-installed', engine: 'reporting', part: 'designer' });
    const error = await getJson('/x', z.object({})).catch((e: unknown) => e);
    expect((error as ApiError).message).toBe('Editing this needs the Reporting designer plugin.');
  });

  it('leaves any other 404 alone', async () => {
    answer({ code: 'something-else', engine: 'reporting' });
    const error = await getJson('/x', z.object({})).catch((e: unknown) => e);
    expect(engineNotInstalled(error)).toBeNull();
    expect((error as ApiError).message).toMatch(/^404/);
    answer({ code: 'engine-not-installed', engine: 'olap' });
    expect(engineNotInstalled(await getJson('/x', z.object({})).catch((e: unknown) => e))).toBeNull();
    answer('<html>not found</html>', 'text/html');
    expect(engineNotInstalled(await getJson('/x', z.object({})).catch((e: unknown) => e))).toBeNull();
  });
});

describe('schedules paused for an engine', () => {
  const job = (params: Array<{ name: string; value: string }>, state = 'PAUSED') => ({
    job: { jobId: 'a\tb\t1', jobName: 'b', userName: 'a', state, jobParams: { jobParams: params } },
  });

  it('read the engine and the missed runs from the job parameters', () => {
    const [paused] = parseJobsResponse(job([{ name: 'helix.pausedFor', value: 'reporting' }]));
    expect(paused!.pausedFor).toBe('reporting');
    expect(paused!.missedRuns).toBeNull();
    const [back] = parseJobsResponse(job([{ name: 'helix.missedRuns', value: '4' }], 'NORMAL'));
    expect(back!.pausedFor).toBeNull();
    expect(back!.missedRuns).toBe(4);
    const [odd] = parseJobsResponse(job([{ name: 'helix.pausedFor', value: 'olap' }, { name: 'helix.missedRuns', value: 'x' }]));
    expect(odd!.pausedFor).toBeNull();
    expect(odd!.missedRuns).toBeNull();
  });
});
