/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { afterEach, describe, expect, it, vi } from 'vitest';
import { z } from 'zod';
import { BOOTSTRAP_CONTRACT, sessionFromBootstrap } from './bootstrap';
import { hiddenHelpers, NOTHING_HIDDEN, pluginOfUrl, typeOf, type Hidden } from './hidden';
import { ApiError, getJson } from './http';

const HIDDEN: Hidden = {
  menus: [{ id: 'admin.perspective.overlay.k1131-demo', reason: 'permission', plugin: 'k1131-demo', permission: 'demo.admin', label: 'Administer the demo' }],
  newItems: [
    { id: 'k1131-demo', reason: 'permission', plugin: 'k1131-demo', permission: 'demo.design', label: 'Design for the demo' },
    { id: 'reporting', reason: 'not-installed', plugin: 'reporting', name: 'Reporting' },
  ],
  adminTabs: [{ id: 'demo', reason: 'permission', plugin: 'k1131-demo' }],
  contentTypes: {
    k1131: { view: true, run: true, edit: false, reason: 'permission', plugin: 'k1131-demo', label: 'Design for the demo' },
    prpt: { view: false, run: false, edit: false, reason: 'not-installed', plugin: 'reporting', name: 'Reporting' },
  },
};

describe('the hidden items (CWBA-1131)', () => {
  const h = hiddenHelpers(HIDDEN);

  it('hides menus and tabs by the ids the plugins declare', () => {
    expect(h.menu('admin.perspective.overlay.k1131-demo')).toBe(true);
    expect(h.menu('admin.perspective.overlay.other')).toBe(false);
    expect(h.adminTab('demo')).toBe(true);
    expect(h.adminTab('users')).toBe(false);
  });

  it('answers by file type and action; a type nothing hides is open', () => {
    expect(h.canView('/public/a.k1131')).toBe(true);
    expect(h.canRun('/public/a.k1131')).toBe(true);
    expect(h.canEdit('/public/a.k1131')).toBe(false);
    expect(h.canRun('b.PRPT')).toBe(false);
    expect(h.type('prpt')?.reason).toBe('not-installed');
    expect(h.canEdit('/public/a.ktr')).toBe(true);
    expect(h.type('a.ktr')).toBeNull();
  });

  it("hides a New item by its plugin's address; an item of a plugin that guards nothing stays", () => {
    expect(h.newItem('/pentaho/plugin/k1131-demo/api/new')).toMatchObject({ permission: 'demo.design' });
    expect(h.newItem('content/reporting/reportviewer/new.html')?.reason).toBe('not-installed');
    expect(h.newItem('/pentaho/plugin/k1131-open/new')).toBeNull();
    expect(h.newItem('/pentaho/api/repos/x/new')).toBeNull();
  });

  it('reads api/repos/<plugin or type>/… New items too', () => {
    // a plugin's content generator
    expect(h.newItem('api/repos/k1131-demo/studio.new?type=x')?.reason).toBe('permission');
    expect(h.newItem('api/repos/reporting/new')?.reason).toBe('not-installed');
    // a file type: creating one needs its edit permission
    expect(h.newItem('api/repos/k1131/new')?.reason).toBe('permission');
    expect(h.newItem('api/repos/PRPT/new')?.reason).toBe('not-installed');
    // a type or plugin nothing hides, and a file's own address (api/repos/:public:a.wcdf/…)
    expect(h.newItem('api/repos/wcdf/new')).toBeNull();
    expect(h.newItem('api/repos/:public:a.k1131/edit')).toBeNull();
  });

  it('reads the plugin and the type from addresses and names', () => {
    expect(pluginOfUrl('/pentaho/content/helix-tray/resources/web/index.html')).toBe('helix-tray');
    expect(pluginOfUrl('plugin/studio%20x/api')).toBe('studio x');
    expect(pluginOfUrl('/pentaho/api/repos')).toBeNull();
    expect(typeOf('/public/Sales.Report.PRPT')).toBe('prpt');
    expect(typeOf('ktr')).toBe('ktr');
  });

  it('hides nothing when the server says nothing', () => {
    const none = hiddenHelpers(NOTHING_HIDDEN);
    expect(none.menu('x')).toBe(false);
    expect(none.canEdit('a.prpt')).toBe(true);
    expect(none.newItem('/pentaho/plugin/x/new')).toBeNull();
  });
});

describe('the bootstrap carries the hidden block', () => {
  const json = (extra: Record<string, unknown> = {}) => ({
    contract: BOOTSTRAP_CONTRACT,
    user: { name: 'suzy', home: '/home/suzy', roles: [] },
    permissions: { canRead: true, canCreate: true, canEdit: true, canPublish: false, canAdminister: false, canSchedule: true, canExecuteSchedules: true, hasDataAccess: false },
    authentication: { provider: 'jackrabbit', canChangePassword: true },
    locale: 'en',
    productVersion: '11.1',
    executableTypes: [],
    perspectives: [],
    userSettings: {},
    ...extra,
  });

  it('as the server sends it', () => {
    expect(sessionFromBootstrap(json({ hidden: HIDDEN })).hidden?.contentTypes.k1131?.edit).toBe(false);
  });

  it('with missing lists read as empty', () => {
    expect(sessionFromBootstrap(json({ hidden: { menus: [] } })).hidden).toEqual(NOTHING_HIDDEN);
  });

  it('absent from an older server: nothing is hidden', () => {
    expect(sessionFromBootstrap(json()).hidden).toBeUndefined();
  });
});

describe("the server's permission-required answer", () => {
  afterEach(() => vi.unstubAllGlobals());
  const answer = (status: number, body: unknown, type = 'application/json') =>
    vi.stubGlobal('fetch', vi.fn(async () => new Response(JSON.stringify(body), { status, headers: { 'Content-Type': type } })));

  it("becomes an ApiError that names the permission's label", async () => {
    answer(403, { code: 'permission-required', plugin: 'helix-tray', permission: 'tray.admin', label: 'Administer Tray', message: 'x' });
    const error = (await getJson('/x', z.object({})).catch((e: unknown) => e)) as ApiError;
    expect(error).toBeInstanceOf(ApiError);
    expect(error.status).toBe(403);
    expect(error.permission).toEqual({ id: 'tray.admin', label: 'Administer Tray', plugin: 'helix-tray' });
    expect(error.message).toBe('You need the Administer Tray permission.');
  });

  it('leaves any other 403 alone', async () => {
    answer(403, { code: 'csrf' });
    const error = (await getJson('/x', z.object({})).catch((e: unknown) => e)) as ApiError;
    expect(error.permission).toBeUndefined();
    expect(error.message).toMatch(/^403/);
  });
});
