/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { expect, it } from 'vitest';
import { DEV_ONLY_PATHS, router } from '../src/app/router';
import { REDIRECTS, SCREENS } from './screens';

it('every console route is covered by the browser gates (quality/screens.ts)', () => {
  const routes = Object.values(router.routesById)
    .filter((r) => r.id !== '__root__')
    // development-only pages (the component catalogue) aren't in a build, so the gates never see them
    .filter((r) => !DEV_ONLY_PATHS.includes(r.fullPath as string))
    .map((r) => r.fullPath as string);
  const covered = new Set([...SCREENS.map((s) => s.route), ...REDIRECTS]);
  expect(routes.length).toBeGreaterThan(0);
  expect(routes.filter((r) => !covered.has(r))).toEqual([]);
});
