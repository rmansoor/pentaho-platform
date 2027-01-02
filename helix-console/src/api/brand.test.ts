/* SPDX-FileCopyrightText: 2027 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { afterEach, describe, expect, it, vi } from 'vitest';
import { DEFAULT_BRAND, httpBrandSource, loadBrand, parseBrand } from './brand';

/** GET /api/helix/brand for the Acme Analytics sample (CWBA-1479, docs/brand/mock/acme-analytics.brand.json). */
const ACME = {
  schema: 1,
  tenant: 'default',
  id: 'acme-analytics',
  revision: 3,
  hash: 'a1b2c3d4e5f60718',
  isDefault: false,
  name: 'Acme Analytics',
  shortName: 'Acme',
  tagline: 'Numbers you can trust',
  language: 'en',
  logos: {
    mark: '/pentaho/api/helix/brand/assets/0d4c7a9b1e2f30415263748596a7b8c9.png',
    wordmarkLight: '/pentaho/api/helix/brand/assets/1e5d8b0c2f3041526374859607b8c9da.png',
    wordmarkDark: '/pentaho/api/helix/brand/assets/2f6e9c1d304152637485960718c9daeb.png',
    favicon: '/pentaho/api/helix/brand/assets/307fad2e41526374859607182930a1bc.png',
    appleTouch: '/pentaho/api/helix/brand/assets/418abe3f5263748596071829304a5b6c.png',
  },
  css: '/pentaho/api/helix/brand.css?v=a1b2c3d4e5f60718',
  colors: {
    light: { accent: '#0b6e4f', rail: '#0d2b24', bg: '#f6f8f7' },
    dark: { accent: '#4fc79b', rail: '#07140f' },
    chart: ['#0b6e4f'],
  },
  font: 'Plus Jakarta Sans',
  links: { help: 'https://docs.acme.example/analytics', support: null },
  legal: { footer: '© 2027 Acme Corp.' },
};

/** The Helix default (docs/brand/mock/default.brand.json). */
const HELIX = {
  schema: 1,
  tenant: 'default',
  id: null,
  revision: 0,
  hash: '0000000000000000',
  isDefault: true,
  name: 'Helix',
  shortName: 'Helix',
  logos: { mark: null, wordmarkLight: null, wordmarkDark: null, favicon: null, appleTouch: null },
  css: '/pentaho/api/helix/brand.css?v=0000000000000000',
  colors: null,
};

const json = (body: unknown, status = 200) => new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } });

afterEach(() => {
  vi.unstubAllGlobals();
  vi.useRealTimers();
});

describe('the brand from the server (CWBA-1487)', () => {
  it('reads the names, logos and rail colours, and ignores what the console does not use', () => {
    expect(parseBrand(ACME)).toEqual({
      hash: 'a1b2c3d4e5f60718',
      isDefault: false,
      name: 'Acme Analytics',
      shortName: 'Acme',
      logos: ACME.logos,
      rail: { light: '#0d2b24', dark: '#07140f' },
      layout: { navPosition: 'side', railCollapsed: false },
    });
  });

  it('reads the Helix default as the default', () => {
    expect(parseBrand(HELIX)).toEqual({ ...DEFAULT_BRAND, hash: '0000000000000000' });
  });

  it('fills in what a minimal pack leaves out', () => {
    const brand = parseBrand({ hash: 'b7c8', isDefault: false, name: '  Lakeside Health Insights ', logos: { mark: '/pentaho/api/helix/brand/assets/m.png' }, colors: { light: { rail: '#ffffff' } } });
    expect(brand.name).toBe('Lakeside Health Insights');
    expect(brand.shortName).toBe('Lakeside Health Insights');
    expect(brand.logos).toEqual({ ...DEFAULT_BRAND.logos, mark: '/pentaho/api/helix/brand/assets/m.png' });
    // dark is worked out from light, as on the server
    expect(brand.rail).toEqual({ light: '#ffffff', dark: '#ffffff' });
  });

  it('takes images only from this server', () => {
    for (const mark of ['https://evil.example/x.png', '//evil.example/x.png', 'javascript:alert(1)', 'data:image/svg+xml,<svg/>', '/a b.png', 42]) {
      const brand = parseBrand({ ...ACME, logos: { ...ACME.logos, mark } });
      expect(brand.logos.mark, String(mark)).toBeNull();
      expect(brand.logos.favicon).toBe(ACME.logos.favicon);
    }
    expect(parseBrand('not json')).toEqual(DEFAULT_BRAND);
    expect(parseBrand(null)).toEqual(DEFAULT_BRAND);
    expect(parseBrand({ ...ACME, name: '' }).name).toBe('Helix');
    expect(parseBrand({ ...ACME, name: 7 }).name).toBe('Helix');
  });

  it('asks GET /api/helix/brand', async () => {
    const fetch = vi.fn(async () => json(ACME));
    vi.stubGlobal('fetch', fetch);
    expect((await loadBrand(httpBrandSource)).name).toBe('Acme Analytics');
    expect(String((fetch.mock.calls[0] as unknown[])[0])).toMatch(/\/pentaho\/api\/helix\/brand$/);
  });

  it('is Helix on a server without brands, offline, or when the server is slow', async () => {
    vi.stubGlobal('fetch', vi.fn(async () => json({ message: 'Not found' }, 404)));
    expect(await loadBrand(httpBrandSource)).toEqual(DEFAULT_BRAND);
    vi.stubGlobal('fetch', vi.fn(async () => Promise.reject(new TypeError('Failed to fetch'))));
    expect(await loadBrand(httpBrandSource)).toEqual(DEFAULT_BRAND);

    vi.useFakeTimers();
    const slow = { getBrand: (signal?: AbortSignal) => new Promise<never>((_, reject) => signal?.addEventListener('abort', () => reject(new Error('aborted')))) };
    const loading = loadBrand(slow, 3000);
    await vi.advanceTimersByTimeAsync(3000);
    expect(await loading).toEqual(DEFAULT_BRAND);
  });
});

describe('navigation position and menu default from the brand (CWBA-1499)', () => {
  const layout = (l: unknown) => parseBrand({ ...ACME, layout: l }).layout;

  it('is the side rail, expanded, when the pack says nothing', () => {
    expect(parseBrand(ACME).layout).toEqual({ navPosition: 'side', railCollapsed: false });
    expect(DEFAULT_BRAND.layout).toEqual({ navPosition: 'side', railCollapsed: false });
    expect(layout({})).toEqual({ navPosition: 'side', railCollapsed: false });
  });

  it('reads the top bar and the collapsed menu', () => {
    expect(layout({ navPosition: 'top' })).toEqual({ navPosition: 'top', railCollapsed: false });
    expect(layout({ navPosition: 'side', railCollapsed: true })).toEqual({ navPosition: 'side', railCollapsed: true });
    expect(layout({ navPosition: 'top', railCollapsed: true })).toEqual({ navPosition: 'top', railCollapsed: true });
  });

  it('falls back to the side rail and an open menu on anything else', () => {
    for (const bad of ['bottom', 'TOP', 'Top', '', 7, true, null, ['top'], { a: 1 }]) {
      expect(layout({ navPosition: bad }).navPosition, JSON.stringify(bad)).toBe('side');
    }
    for (const bad of ['true', 'yes', 1, 0, null, [], {}, '']) {
      expect(layout({ railCollapsed: bad }).railCollapsed, JSON.stringify(bad)).toBe(false);
    }
    for (const notABlock of ['top', 7, null, ['top'], true]) expect(layout(notABlock)).toEqual({ navPosition: 'side', railCollapsed: false });
  });
});
