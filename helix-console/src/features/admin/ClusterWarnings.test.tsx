/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it } from 'vitest';
import { screen, within } from '@testing-library/react';
import { adminPageLink, renderApp } from '../../test/render-app';
import { createFixtureRepoSource } from '../../api/mock/repo-fixture';
import { createFixtureSchedulerSource } from '../../api/mock/scheduler-fixture';
import { createFixtureDataSourceSource } from '../../api/mock/datasource-fixture';
import { createFixtureAdminSource } from '../../api/mock/admin-fixture';
import { parseClusterHealth } from '../../api/scheduler-cluster';
import { applyLanguage } from '../../i18n';
import { clusterWarnings, formatOffset } from './cluster-warnings';

/* CWBA-608: the scheduler cluster's warnings on the Admin page. */

const HEALTHY = {
  clustered: true,
  checkedAt: Date.parse('2026-12-22T10:00:00Z'),
  pausedForAll: false,
  pausedBy: null,
  pausedSince: null,
  thisServer: { name: 'node-a', clockOffsetMs: 120, clockWarnMs: 2000, clockStopMs: 10000, clockState: 'OK', pickingUpRuns: true, holdReasons: [] as string[], version: '1.1.0' },
  servers: [{ name: 'node-b', version: '1.1.0', sameVersion: true }],
};

// CWBA-786: the warnings show on Pipeline runs (and Maintenance), not above every page
const open = (clusterHealth: unknown) =>
  renderApp('/admin?tab=pdi', createFixtureRepoSource(), createFixtureSchedulerSource({ clusterHealth }), createFixtureDataSourceSource(), createFixtureAdminSource());

describe('scheduler cluster warnings (CWBA-608)', () => {
  it('warns about a stopped clock, the server that stopped, and another version', async () => {
    await open({
      ...HEALTHY,
      thisServer: { ...HEALTHY.thisServer, clockOffsetMs: -12500, clockState: 'STOPPED', pickingUpRuns: false, holdReasons: ['CLOCK', 'VERSION'] },
      servers: [{ name: 'node-b', version: '1.2.0', sameVersion: false }],
    });
    const box = await screen.findByRole('region', { name: 'Scheduler cluster' });
    expect(within(box).getByText(/is 12.5 s behind the database's, more than 10 s, so it no longer picks up schedule runs/)).toBeInTheDocument();
    expect(within(box).getByText(/This server \(node-a\) has stopped picking up schedule runs: its clock is off, another server runs a newer scheduler\./)).toBeInTheDocument();
    expect(within(box).getByText(/Server node-b \(1.2.0\) runs a different scheduler version from this server \(1.1.0\)/)).toBeInTheDocument();
    expect(within(box).getAllByRole('alert')).toHaveLength(2);
    // a stopped clock is serious: Pipeline runs is marked in the side list
    expect(within(await adminPageLink(/^Pipeline runs/)).getByRole('img', { name: 'needs attention' })).toBeInTheDocument();
    expect(within(await adminPageLink('Users')).queryByRole('img')).not.toBeInTheDocument();
  });

  it('shows nothing when all is well, without a cluster, or for a server without the API', async () => {
    expect(clusterWarnings(parseClusterHealth(HEALTHY))).toEqual([]);
    expect(clusterWarnings(parseClusterHealth({ clustered: false }))).toEqual([]);
    expect(clusterWarnings(null)).toEqual([]);
    await open(undefined);
    await screen.findByRole('heading', { name: 'Administration' });
    expect(screen.queryByRole('region', { name: 'Scheduler cluster' })).toBeNull();
  });

  it('a clock warning, and a pause for all servers with who and since', () => {
    const texts = clusterWarnings(
      parseClusterHealth({
        ...HEALTHY,
        pausedForAll: true,
        pausedBy: 'admin',
        pausedSince: Date.parse('2026-12-22T09:00:00Z'),
        thisServer: { ...HEALTHY.thisServer, clockOffsetMs: 2500, clockState: 'WARN' },
      }),
    ).map((w) => [w.id, w.tone, w.text]);
    expect(texts[0]).toEqual(['paused', 'warning', expect.stringMatching(/^The scheduler is paused for all servers by admin since /)]);
    expect(texts[1]).toEqual(['clock', 'warning', expect.stringContaining('is 2.5 s ahead of the database')]);
    expect(texts).toHaveLength(2);
  });

  it('reads offsets and ignores reason codes it does not know', () => {
    expect([formatOffset(450), formatOffset(-2500), formatOffset(180000)]).toEqual(['450 ms', '2.5 s', '3 min']);
    const h = parseClusterHealth({ ...HEALTHY, thisServer: { ...HEALTHY.thisServer, holdReasons: ['CLOCK', 'NEW_THING'], clockState: 'ODD' } });
    expect(h.thisServer?.holdReasons).toEqual(['CLOCK']);
    expect(h.thisServer?.clockState).toBe('UNKNOWN');
  });

  // CWBA-603: a server set not to run schedules is told plainly, not warned that it stopped
  it.each([
    ['en', 'This server (node-a) is set not to run schedules. Schedules made here are kept for all servers, and the servers that run schedules run them.'],
    ['de', 'Dieser Server (node-a) ist so eingestellt, dass er keine Zeitpläne ausführt. Hier angelegte Zeitpläne gelten für alle Server; die Server, die Zeitpläne ausführen, führen sie aus.'],
  ] as const)('says when this server runs no schedules (%s)', async (language, text) => {
    await applyLanguage(language);
    try {
      const w = clusterWarnings(parseClusterHealth({ ...HEALTHY, thisServer: { ...HEALTHY.thisServer, pickingUpRuns: false, runsSchedules: false } }));
      expect(w.map((x) => [x.id, x.tone, x.text])).toEqual([['runsNoSchedules', 'info', text]]);
    } finally {
      await applyLanguage('en');
    }
  });

  it('treats an older plugin that does not say as running schedules', () => {
    const h = parseClusterHealth(HEALTHY);
    expect(h.thisServer?.runsSchedules).toBe(true);
    expect(clusterWarnings(h)).toEqual([]);
  });

  it('in German', async () => {
    await applyLanguage('de');
    try {
      const w = clusterWarnings(parseClusterHealth({ ...HEALTHY, thisServer: { ...HEALTHY.thisServer, pickingUpRuns: false, holdReasons: ['PAUSED_FOR_ALL'] } }));
      expect(w[0]!.text).toBe('Dieser Server (node-a) übernimmt keine Zeitplan-Läufe mehr: der Scheduler ist für alle Server angehalten.');
    } finally {
      await applyLanguage('en');
    }
  });
});
