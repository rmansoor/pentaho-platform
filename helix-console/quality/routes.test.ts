import { expect, it } from 'vitest';
import { router } from '../src/app/router';
import { REDIRECTS, SCREENS } from './screens';

it('every console route is covered by the browser gates (quality/screens.ts)', () => {
  const routes = Object.values(router.routesById)
    .filter((r) => r.id !== '__root__')
    .map((r) => r.fullPath as string);
  const covered = new Set([...SCREENS.map((s) => s.route), ...REDIRECTS]);
  expect(routes.length).toBeGreaterThan(0);
  expect(routes.filter((r) => !covered.has(r))).toEqual([]);
});
