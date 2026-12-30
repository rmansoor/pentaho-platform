/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { afterEach, describe, expect, it, vi } from 'vitest';
import { BOOTSTRAP_CONTRACT, legacySession, sessionFromBootstrap } from './bootstrap';
import { httpRepoSource } from './repo';
import { resetServerFeaturesForTests, serverHas } from './server-features';

/** A response shaped like ConsoleBootstrapResource's (see ConsoleBootstrapResourceTest#contractFields). */
function bootstrapJson(overrides: Record<string, unknown> = {}) {
  return {
    contract: BOOTSTRAP_CONTRACT,
    user: { name: 'suzy', home: '/home/suzy', roles: ['Authenticated', 'Business Analyst'] },
    permissions: {
      canRead: true,
      canCreate: true,
      canEdit: true,
      canPublish: true,
      canAdminister: false,
      canSchedule: false,
      canExecuteSchedules: true,
      hasDataAccess: false,
    },
    authentication: { provider: 'ldap', canChangePassword: false },
    locale: 'en_US',
    productVersion: '11.1.0.0-SNAPSHOT',
    executableTypes: [{ extension: 'prpt', title: 'Report', description: null, iconUrl: null, canSchedule: true, canEdit: true, operations: [] }],
    perspectives: [{ id: 'test.perspective', title: 'Test', contentUrl: 'x', layoutPriority: 500, resourceBundleUri: null }],
    overlays: [],
    userSettings: { MANTLE_SHOW_HIDDEN_FILES: 'false' },
    system: { 'documentation-url': 'https://docs.example.com/pba', 'startup-perspective': '' },
    ...overrides,
  };
}

describe('sessionFromBootstrap', () => {
  it('maps the user, permissions and password rule', () => {
    const session = sessionFromBootstrap(bootstrapJson());
    expect(session.userName).toBe('suzy');
    expect(session.isAdministrator).toBe(false);
    expect(session.permissions.canSchedule).toBe(false);
    expect(session.permissions.canCreate).toBe(true);
    expect(session.canChangePassword).toBe(false);
    expect(session.productVersion).toBe('11.1.0.0-SNAPSHOT');
    expect(session.documentationUrl).toBe('https://docs.example.com/pba');
  });

  it('rejects a response without the permission flags', () => {
    expect(() => sessionFromBootstrap(bootstrapJson({ permissions: { canRead: true } }))).toThrow();
  });
});

describe('httpRepoSource.getSession', () => {
  afterEach(() => vi.unstubAllGlobals());

  it('reads /api/helix/bootstrap once', async () => {
    const fetchMock = vi.fn(async () => new Response(JSON.stringify(bootstrapJson()), { status: 200, headers: { 'Content-Type': 'application/json' } }));
    vi.stubGlobal('fetch', fetchMock);
    const session = await httpRepoSource.getSession();
    expect(fetchMock).toHaveBeenCalledTimes(1);
    expect(String((fetchMock.mock.calls[0] as unknown[])[0])).toMatch(/\/api\/helix\/bootstrap$/);
    expect(session.userName).toBe('suzy');
  });

  it('falls back to the two old calls on a server without the endpoint', async () => {
    const fetchMock = vi.fn(async (url: string) => {
      if (url.endsWith('/helix/bootstrap')) return new Response('', { status: 404 });
      if (url.endsWith('/session/userName')) return new Response('admin', { status: 200 });
      return new Response('true', { status: 200 });
    });
    vi.stubGlobal('fetch', fetchMock);
    expect(await httpRepoSource.getSession()).toEqual(legacySession('admin', true));
  });
});

describe('bootstrap features (CWBA-1379)', () => {
  afterEach(resetServerFeaturesForTests);

  it('keeps the list the server sends', async () => {
    sessionFromBootstrap(bootstrapJson({ features: ['sso'] }));
    expect(await serverHas('sso')).toBe(true);
    expect(await serverHas('connectors')).toBe(false);
  });

  it('treats a bootstrap without the list as serving everything', async () => {
    sessionFromBootstrap(bootstrapJson());
    expect(await serverHas('connectors')).toBe(true);
  });

  it('treats the fallback session as serving everything', async () => {
    sessionFromBootstrap(bootstrapJson({ features: [] }));
    legacySession('suzy', false);
    expect(await serverHas('connectors')).toBe(true);
  });
});
