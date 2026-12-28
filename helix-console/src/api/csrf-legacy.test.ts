/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it } from 'vitest';
import { sessionFromBootstrap } from './bootstrap';
import { newItemCantSendCsrf, withoutCsrfLegacyEditors } from './csrf-legacy';

// CWBA-746: while the server checks for the CSRF token, the CDE editor is hidden; viewing is untouched.
describe('editors that cannot send the CSRF token', () => {
  it("leaves out CDE's New entry only", () => {
    expect(newItemCantSendCsrf('/pentaho/api/repos/wcdf/new')).toBe(true);
    expect(newItemCantSendCsrf('/pentaho/api/repos/wcdf/new?solution=x')).toBe(true);
    expect(newItemCantSendCsrf('/pentaho/api/repos/xboard/new')).toBe(false);
    expect(newItemCantSendCsrf('/pentaho/api/repos/wcdf/newer')).toBe(false);
  });

  it("drops CDE's Edit, keeps the others", () => {
    expect(withoutCsrfLegacyEditors({ wcdf: 'wcdf.edit', xboard: 'xboard.edit', cda: 'cda.edit' })).toEqual({
      xboard: 'xboard.edit',
      cda: 'cda.edit',
    });
  });

  it('reads the setting from the bootstrap', () => {
    const base = {
      contract: 1,
      user: { name: 'suzy', home: '/home/suzy', roles: [] },
      permissions: { canRead: true, canCreate: true, canEdit: true, canPublish: false, canAdminister: false, canSchedule: false, canExecuteSchedules: false, hasDataAccess: false },
      authentication: { provider: 'jackrabbit', canChangePassword: true },
      locale: 'en',
      productVersion: '1',
      executableTypes: [],
      perspectives: [],
      userSettings: {},
    };
    expect(sessionFromBootstrap({ ...base, system: { 'csrf-enforce': 'true' } }).csrfEnforced).toBe(true);
    expect(sessionFromBootstrap({ ...base, system: { 'csrf-enforce': 'false' } }).csrfEnforced).toBe(false);
    expect(sessionFromBootstrap({ ...base, system: {} }).csrfEnforced).toBe(false);
  });
});
