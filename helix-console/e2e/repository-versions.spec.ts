/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { expect } from '@playwright/test';
import { csrfHeaders, PASSWORD, pathId, test } from './support';

/*
 * CWBA-1398: with the repository in PostgreSQL (oak.store=document), users other than the administrator could not read
 * versioned files when the database sorted text by language. The test runs on any server, and is the one that matters
 * on a server whose repository is in PostgreSQL (live check of 2026-12-31, round 2, group D2: a private server on
 * PostgreSQL 16 with collation C). The server's start checks (a language collation is refused) are checked by hand:
 * test plan Confluence 12812355, tests 1 and 3 to 5.
 */

test('a user who is not an administrator reads a file saved twice', { tag: ['@FIL-04', '@CWBA-1398'] }, async ({ page, newUser, server, playwright, baseURL }) => {
  const file = '/public/lc-D2-1398.txt';
  const target = `/pentaho/api/repo/files/${pathId(file)}`;
  await server.deleteFile(file);
  try {
    for (const text of ['one', 'two']) {
      const put = await page.request.put(target, { data: text, headers: { 'Content-Type': 'text/plain', ...(await csrfHeaders(page.request, target)) } });
      expect(put.ok(), `save ${text}: ${put.status()}`).toBe(true);
    }
    const reader = await newUser('1398-reader', ['Power User']);
    // no cookies: in Playwright Test a new request context starts from the project's storage state, the administrator's
    const other = await playwright.request.newContext({ baseURL, storageState: { cookies: [], origins: [] }, httpCredentials: { username: reader, password: PASSWORD, send: 'always' } });
    try {
      const properties = await other.get(`${target}/properties`, { headers: { Accept: 'application/json' } });
      expect(properties.status()).toBe(200);
      expect(await properties.json()).toMatchObject({ versioned: true, path: file });
      const content = await other.get(target);
      expect(content.status()).toBe(200);
      expect(await content.text()).toBe('two');
    } finally {
      await other.dispose();
    }
  } finally {
    await server.deleteFile(file);
  }
});
