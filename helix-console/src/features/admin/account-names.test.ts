/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it } from 'vitest';
import { isValidRoleName, isValidUserName } from './account-names';

// The same lists as the server's AccountNamesTest (CWBA-951), so the console and the server agree.
describe('account names', () => {
  it('takes the stock and usual user names', () => {
    for (const name of ['admin', 'suzy', 'j.smith', 'a_b-c', 'user@corp.com', 'first.last+tag@corp.example', 'josé', 'Ünal', '王伟', '1user'])
      expect(isValidUserName(name), name).toBe(true);
  });
  it('refuses markup and other symbols in user names', () => {
    for (const name of ['<img src=x onerror=alert(1)>', '<b>x</b>', "o'brien", 'a"b', 'a`b', 'a&b', 'a/b', 'a\\b', 'a;b', 'a=b', 'a%3Cb', 'a#b', 'a b', '', '.admin', '-admin', '@admin', 'a\tb'])
      expect(isValidUserName(name), name).toBe(false);
    expect(isValidUserName('a'.repeat(100))).toBe(true);
    expect(isValidUserName('a'.repeat(101))).toBe(false);
  });
  it('takes the stock and sample role names', () => {
    for (const name of ['Administrator', 'Authenticated', 'Business Analyst', 'Power User', 'Report Author', 'Schedule Power User', 'Regional Manager Midwest', 'Sales (EMEA)', 'ops-team'])
      expect(isValidRoleName(name), name).toBe(true);
  });
  it('refuses bad role names', () => {
    for (const name of ['<script>', 'R&D', 'a/b', "a'b", 'Power  User', 'Power User ', ' Power User', '', '(admins)', 'a;b'])
      expect(isValidRoleName(name), name).toBe(false);
  });
});
