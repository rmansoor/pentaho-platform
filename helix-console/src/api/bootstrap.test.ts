/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { afterEach, describe, expect, it, vi } from 'vitest';
import { BOOTSTRAP_CONTRACT, legacySession, sessionFromBootstrap } from './bootstrap';
import { httpRepoSource } from './repo';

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

  // CWBA-1497: the brand's layout for this user (home page; nav for CWBA-1499), loosely typed and checked where used
  it('keeps the brand’s layout block as the server gives it', () => {
    const layout = {
      navPosition: 'top',
      railCollapsed: false,
      homeBanner: { text: 'New: Q4', linkText: 'Open', linkUrl: '/pentaho/helix/#/browse' },
      home: { sections: ['recent', 'links'], links: [{ id: 'help', label: 'Help', url: 'https://help.example' }], linksTitle: 'Links' },
      nav: { startPage: '/files' },
    };
    const session = sessionFromBootstrap(bootstrapJson({ brand: { name: 'Acme', layout } }));
    expect(session.brandLayout).toEqual(layout);
  });

  it('reads a bootstrap without a brand, or with a broken one, as no layout', () => {
    expect(sessionFromBootstrap(bootstrapJson()).brandLayout).toBeUndefined();
    for (const brand of ['x', 7, null, { layout: 'x' }, { layout: null }]) {
      const session = sessionFromBootstrap(bootstrapJson({ brand }));
      expect(session.userName).toBe('suzy');
      expect(session.brandLayout).toBeUndefined();
    }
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
