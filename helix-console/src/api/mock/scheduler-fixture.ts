/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { ApiError } from '../http';
import { type SchedulerSource, type SchedulerStatus, type CloudOutputTarget } from '../scheduler';
import { parseJobsResponse } from '../scheduler-http';
import { parseClusterHealth, parseFailedOnce, parseJobHistory } from '../scheduler-cluster';

/*
 * Sample schedules in the live 11.1 /getJobs shape (strings for numbers and dates, jobParams as
 * name/value pairs), so the fixture exercises the real parser.
 */

export interface FixtureJob {
  id: string;
  name: string;
  owner: string;
  state: 'NORMAL' | 'PAUSED' | 'COMPLETE' | 'ERROR';
  input: string;
  trigger: Record<string, string>;
  nextRun?: string;
  lastRun?: string;
  output?: string;
  extra?: Array<{ name: string; value: string | string[] }>;
  /** CWBA-608, as the cluster's getJobs sends it: {kind, at (epoch ms)}. */
  lastSkipped?: { kind: string; at: number } | null;
  /** CWBA-504, as getJobs sends it: {at (epoch ms), reason}. */
  lastFailure?: { at: number; reason?: string | null; reasonCode?: string | null } | null;
}

export const SAMPLE_JOBS: FixtureJob[] = [
  {
    id: 'admin\tInventory daily\t1',
    name: 'Inventory daily',
    owner: 'admin',
    state: 'NORMAL',
    input: '/public/Steel Wheels/Reports/Inventory List.prpt',
    trigger: { '@type': 'simpleJobTrigger', uiPassParam: 'DAILY', repeatInterval: '86400', repeatCount: '-1', startTime: '2026-11-26T06:00:00.000-05:00' },
    nextRun: '2026-11-26T06:00:00.000-05:00',
    lastRun: '2026-11-25T06:00:00.000-05:00',
  },
  {
    id: 'suzy\tTop customers weekly\t2',
    name: 'Top customers weekly',
    owner: 'suzy',
    state: 'PAUSED',
    input: '/public/Steel Wheels/Reports/Top Customers.prpt',
    trigger: { '@type': 'complexJobTrigger', uiPassParam: 'WEEKLY', cronDescription: 'at 07:00 on Monday', startTime: '2026-11-24T07:00:00.000-05:00' },
    nextRun: '2026-11-30T07:00:00.000-05:00',
  },
  {
    id: 'pat\tOrders refresh\t3',
    name: 'Orders refresh',
    owner: 'pat',
    state: 'NORMAL',
    input: '/public/Steel Wheels/Data Integration/Load orders.ktr',
    trigger: { '@type': 'simpleJobTrigger', uiPassParam: 'HOURS', repeatInterval: '7200', repeatCount: '-1', startTime: '2026-11-25T00:00:00.000-05:00' },
    nextRun: '2026-11-25T20:00:00.000-05:00',
    lastRun: '2026-11-25T18:00:00.000-05:00',
  },
];

export interface SchedulerFixtureOptions {
  jobs?: FixtureJob[];
  status?: SchedulerStatus;
  /** Whether a mail server is configured (default true). */
  emailConfigured?: boolean;
  /** Blockout times, in the same shape (trigger.duration in milliseconds). */
  blockouts?: FixtureJob[];
  /** What blockStatus answers (for users who can't list blockouts). */
  totallyBlocked?: boolean;
  /** false: listing blockouts fails, as it does for non-administrators. */
  canListBlockouts?: boolean;
  /** Users who can't write to any schedule's output folder: an owner change to them is refused. */
  ownersWhoCantWrite?: string[];
  /** Cloud connections allowed for output (CWBA-377): `users` they're shared with (all when absent), their folders. */
  cloudTargets?: Array<CloudOutputTarget & { users?: string[]; folders?: Record<string, string[]> }>;
  /** Listing the connections fails, as on a server without that part of data-access. */
  cloudTargetsFail?: boolean;
  /**
   * CWBA-608, in the server's JSON shape: each schedule's events by job id ({events: [...]}), and the cluster health.
   * Absent: the server has no cluster API (404, so null). `clusterHealth: 'forbidden'`: not an administrator (null too).
   */
  jobEvents?: Record<string, unknown>;
  clusterHealth?: unknown;
  /** CWBA-504, in the server's JSON shape ({failures: [...]}). Absent: the server has no such endpoint (404). */
  failedOnce?: { failures: Array<Record<string, unknown>> };
}

export function createFixtureSchedulerSource(
  options: SchedulerFixtureOptions = {},
): SchedulerSource & { runs: string[]; requests: Record<string, unknown>[]; ownerChanges: Array<{ jobIds: string[]; owner: string }>; cloudCalls: string[] } {
  const ownerChanges: Array<{ jobIds: string[]; owner: string }> = [];
  const cloudCalls: string[] = [];
  const jobs: FixtureJob[] = structuredClone(options.jobs ?? SAMPLE_JOBS);
  const blockouts: FixtureJob[] = structuredClone(options.blockouts ?? []);
  let status: SchedulerStatus = options.status ?? 'running';
  const runs: string[] = [];
  const requests: Record<string, unknown>[] = [];
  let next = 100;
  const toFixture = (r: Record<string, unknown>, id: string): FixtureJob => {
    const simple = r.simpleJobTrigger as Record<string, unknown> | undefined;
    const cron = r.cronJobTrigger as Record<string, unknown> | undefined;
    const t = (simple ?? cron)!;
    const start =
      t.startYear === undefined
        ? new Date()
        : new Date(Number(t.startYear) + 1900, Number(t.startMonth), Number(t.startDay), Number(t.startHour), Number(t.startMin));
    const extra = ((r.jobParameters as Array<{ name: string; type?: string; stringValue: string[] }>) ?? [])
      .filter((p) => p.name !== 'ActionAdapterQuartzJob-ActionUser')
      // as the scheduler: the output's options count only typed (CWBA-374)
      .filter((p) => (p.name === 'autoCreateUniqueFilename' ? p.type === 'boolean' : p.name === 'appendDateFormat' ? p.type === 'string' : true))
      .map((p) => ({ name: p.name, value: p.stringValue.length > 1 ? p.stringValue : (p.stringValue[0] ?? '') }));
    if (r.actionClass) extra.push({ name: 'ActionAdapterQuartzJob-ActionClass', value: String(r.actionClass) });
    const trigger: Record<string, string> = simple
      ? { '@type': 'simpleJobTrigger', uiPassParam: String(simple.uiPassParam), repeatInterval: String(simple.repeatInterval), repeatCount: String(simple.repeatCount), startTime: start.toISOString() }
      : { '@type': 'complexJobTrigger', uiPassParam: 'CRON', cronString: `${String(cron!.cronString)} *`, startTime: start.toISOString() };
    if (r.timeZone) trigger.timeZone = String(r.timeZone);
    if (r.duration !== undefined) trigger.duration = String(r.duration);
    const once = simple && Number(simple.repeatCount) === 0;
    return {
      id,
      name: String(r.jobName),
      // as the scheduler: the ActionUser job parameter names who it runs as (CWBA-373)
      owner:
        ((r.jobParameters as Array<{ name: string; stringValue: string[] }>) ?? []).find((p) => p.name === 'ActionAdapterQuartzJob-ActionUser')
          ?.stringValue[0] ?? 'admin',
      state: once && r.actionClass ? 'COMPLETE' : 'NORMAL',
      input: r.inputFile ? String(r.inputFile) : '',
      trigger,
      nextRun: start.toISOString(),
      ...(r.outputFile ? { output: String(r.outputFile) } : {}),
      extra,
    };
  };
  const find = (id: string) => {
    const job = jobs.find((j) => j.id === id) ?? blockouts.find((j) => j.id === id);
    if (!job) throw new Error(`No job ${id}`);
    return job;
  };

  const serialize = (list: FixtureJob[]) =>
    parseJobsResponse({
      job: list.map((j) => ({
        jobId: j.id,
        jobName: j.name,
        userName: j.owner,
        state: j.state,
        nextRun: j.nextRun,
        lastRun: j.lastRun,
        jobTrigger: j.trigger,
        lastSkipped: j.lastSkipped,
        lastFailure: j.lastFailure,
        jobParams: {
          jobParams: [
            ...(j.input ? [{ name: 'ActionAdapterQuartzJob-StreamProvider-InputFile', value: j.input }] : []),
            ...(j.extra ?? []),
            { name: 'ActionAdapterQuartzJob-ActionUser', value: j.owner },
            ...(j.output ? [{ name: 'ActionAdapterQuartzJob-StreamProvider', value: `input file = ${j.input}:outputFile = ${j.output}/${j.name}.*` }] : []),
          ],
        },
      })),
    });

  return {
    runs,
    requests,
    ownerChanges,
    cloudCalls,
    async emailConfigured() {
      return options.emailConfigured ?? true;
    },
    // Reports prompt for parameters; nothing else does.
    async hasParameters(file) {
      return file.endsWith('.prpt');
    },
    async createJob(request) {
      const r = request as Record<string, unknown>;
      requests.push(r);
      const id = `admin\t${String(r.jobName)}\t${next++}`;
      // Run in background: one run, now, with no trigger; it isn't kept as a schedule.
      if (r.runInBackground === true) {
        runs.push(id);
        return id;
      }
      jobs.push(toFixture(r, id));
      return id;
    },
    async updateJob(request) {
      const r = request as Record<string, unknown>;
      requests.push(r);
      const index = jobs.findIndex((j) => j.id === r.jobId);
      if (index < 0) throw new Error(`No job ${String(r.jobId)}`);
      // as the scheduler: an update keeps the schedule's owner, whatever the request says
      const owner = jobs[index]!.owner;
      const id = `${owner}\t${String(r.jobName)}\t${next++}`;
      jobs[index] = { ...toFixture(r, id), owner };
      return id;
    },
    async cloudOutputTargets(owner) {
      cloudCalls.push(`targets ${owner ?? ''}`.trim());
      if (options.cloudTargetsFail) throw new ApiError(404, '/cloud-output/targets', 'Not Found');
      return (options.cloudTargets ?? [])
        // for the owner asked about, else the signed-in user (the fixtures' admin), as the server answers
        .filter((c) => !c.users || c.users.includes(owner ?? 'admin'))
        .map(({ id, name, type, bucket, prefix }) => ({ id, name, type, bucket, ...(prefix ? { prefix } : {}) }));
    },
    async cloudOutputFolders(connectionId, folder) {
      cloudCalls.push(`folders ${connectionId} ${folder}`);
      const target = (options.cloudTargets ?? []).find((c) => c.id === connectionId);
      if (!target) throw new Error("That VFS connection doesn't exist or isn't shared with you.");
      // as the storage answers: a folder that isn't there yet is 404
      if (folder && target.folders && !(folder in target.folders)) throw new ApiError(404, '/cloud-output/folders', 'Not Found');
      return target.folders?.[folder] ?? [];
    },
    async changeOwner(jobIds, owner) {
      ownerChanges.push({ jobIds, owner });
      return jobIds.map((jobId) => {
        const job = jobs.find((j) => j.id === jobId);
        if (!job) return { jobId, ok: false as const, problem: `There is no schedule ${jobId}.` };
        if (options.ownersWhoCantWrite?.includes(owner))
          return { jobId, ok: false as const, problem: `${owner} can't save output in ${job.output ?? '/'}: choose a folder they can write to first.` };
        const newJobId = `${owner}\t${job.name}\t${next++}`;
        Object.assign(job, { id: newJobId, owner });
        return { jobId, ok: true as const, newJobId };
      });
    },
    async listJobs() {
      return serialize(jobs);
    },
    async listBlockouts() {
      if (options.canListBlockouts === false) throw new Error('Permission denied');
      return serialize(blockouts);
    },
    async createBlockout(request) {
      const r = request as Record<string, unknown>;
      requests.push(r);
      const id = `admin\tBlockoutAction\t${next++}`;
      blockouts.push({ ...toFixture(r, id), name: 'BlockoutAction' });
      return id;
    },
    async updateBlockout(old, request) {
      const r = request as Record<string, unknown>;
      requests.push(r);
      const index = blockouts.indexOf(find(old));
      const id = `admin\tBlockoutAction\t${next++}`;
      blockouts[index] = { ...toFixture(r, id), name: 'BlockoutAction' };
      return id;
    },
    async blockStatus() {
      return { totallyBlocked: options.totallyBlocked ?? false, partiallyBlocked: options.totallyBlocked ?? false };
    },
    async pauseJob(id) {
      find(id).state = 'PAUSED';
    },
    async resumeJob(id) {
      find(id).state = 'NORMAL';
    },
    async runNow(id) {
      find(id);
      runs.push(id);
    },
    async removeJob(id) {
      const job = find(id);
      const list = jobs.includes(job) ? jobs : blockouts;
      list.splice(list.indexOf(job), 1);
    },
    async status() {
      return status;
    },
    async jobEvents(jobId) {
      if (!options.jobEvents) return null;
      return parseJobHistory(options.jobEvents[jobId] ?? { events: [] });
    },
    async failedOnce() {
      return options.failedOnce ? parseFailedOnce(options.failedOnce) : [];
    },
    async dismissFailedOnce(jobId) {
      if (!options.failedOnce) throw new ApiError(404, 'failedOnce', 'Not Found');
      options.failedOnce.failures = options.failedOnce.failures.filter((f) => f.jobId !== jobId);
    },
    async clusterHealth() {
      if (options.clusterHealth === undefined || options.clusterHealth === 'forbidden') return null;
      return parseClusterHealth(options.clusterHealth);
    },
    async setStatus(running) {
      status = running ? 'running' : 'paused';
    },
  };
}
