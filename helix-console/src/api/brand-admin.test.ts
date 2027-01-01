/* SPDX-FileCopyrightText: 2027 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { afterEach, describe, expect, it, vi } from 'vitest';
import { httpBrandAdminSource } from './brand-admin';

const json = (body: unknown) => new Response(JSON.stringify(body), { headers: { 'Content-Type': 'application/json' } });

afterEach(() => vi.unstubAllGlobals());

describe('the brand admin client (CWBA-1489)', () => {
  it('sends a draft file path with its slashes: Tomcat refuses %2F (brand-v1.openapi.yaml)', async () => {
    const urls: string[] = [];
    vi.stubGlobal(
      'fetch',
      vi.fn(async (input: RequestInfo | URL) => {
        const url = String(input instanceof Request ? input.url : input);
        urls.push(url);
        return url.includes('csrf') ? new Response('', { headers: { 'X-CSRF-TOKEN': 't', 'X-CSRF-HEADER': 'X-CSRF-TOKEN' } }) : json({});
      }),
    );
    await httpBrandAdminSource.putFile('logos/mark.png', new Blob([new Uint8Array([137, 80])], { type: 'image/png' }));
    await httpBrandAdminSource.deleteFile('signin/panel image.jpg');
    const files = urls.filter((u) => u.includes('/draft/files/'));
    expect(files).toEqual(['/pentaho/api/helix/brand/draft/files/logos/mark.png', '/pentaho/api/helix/brand/draft/files/signin/panel%20image.jpg']);
    expect(files.join()).not.toContain('%2F');
  });
});
