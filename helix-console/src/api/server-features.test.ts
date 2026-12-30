/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { afterEach, describe, expect, it } from 'vitest';
import { resetServerFeaturesForTests, serverHas, setFeatureLoader, setServerFeatures } from './server-features';

afterEach(resetServerFeaturesForTests);

describe('server features (CWBA-1379)', () => {
  it('counts every feature as served when the server sends no list', async () => {
    expect(await serverHas('connectors')).toBe(true);
    setServerFeatures(null);
    expect(await serverHas('sign-in-locks')).toBe(true);
  });

  it('serves only what the list names', async () => {
    setServerFeatures(['sso']);
    expect(await serverHas('sso')).toBe(true);
    expect(await serverHas('connectors')).toBe(false);
    setServerFeatures([]);
    expect(await serverHas('sso')).toBe(false);
  });

  it('waits for the session before it answers', async () => {
    let asked = 0;
    setFeatureLoader(async () => {
      asked += 1;
      setServerFeatures(['sso']);
    });
    expect(await serverHas('connectors')).toBe(false);
    expect(await serverHas('sso')).toBe(true);
    expect(asked).toBe(1);
  });

  it('answers yes when the session cannot be loaded', async () => {
    setFeatureLoader(() => Promise.reject(new Error('down')));
    expect(await serverHas('connectors')).toBe(true);
  });
});
