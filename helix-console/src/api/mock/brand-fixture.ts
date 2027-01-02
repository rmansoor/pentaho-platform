/* SPDX-FileCopyrightText: 2027 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { DEFAULT_BRAND, type Brand, type BrandSource } from '../brand';
import acmeCss from './brand/acme-analytics.css?raw';
import acmeMark from './brand/acme-analytics-mark.png';
import acmeFavicon from './brand/acme-analytics-favicon.png';
import acmeWordmarkDark from './brand/acme-analytics-wordmark-dark.png';
import acmeWordmarkLight from './brand/acme-analytics-wordmark-light.png';
import lakesideCss from './brand/lakeside-health.css?raw';
import lakesideMark from './brand/lakeside-health-mark.png';
import lakesideFavicon from './brand/lakeside-health-favicon.png';

/*
 * The sample brand packs of CWBA-1479 (docs/brand/samples) as the server would answer them: GET /api/helix/brand and
 * brand.css (docs/brand/mock). Acme Analytics sets every logo and colour; Lakeside Health only a name, a mark, a
 * favicon and one accent colour.
 */
export const SAMPLE_BRANDS: Record<string, { brand: Brand; css: string }> = {
  'acme-analytics': {
    brand: {
      hash: 'a1b2c3d4e5f60718',
      isDefault: false,
      name: 'Acme Analytics',
      shortName: 'Acme',
      logos: { mark: acmeMark, wordmarkLight: acmeWordmarkLight, wordmarkDark: acmeWordmarkDark, favicon: acmeFavicon, appleTouch: null },
      rail: { light: '#0d2b24', dark: '#07140f' },
      layout: { navPosition: 'side', railCollapsed: false },
    },
    css: acmeCss,
  },
  // Acme with the areas in the top bar and the menu collapsed at first (CWBA-1499): localStorage helix.sample.brand = acme-analytics-top
  'acme-analytics-top': {
    brand: {
      hash: 'c1d2e3f4a5b60718',
      isDefault: false,
      name: 'Acme Analytics',
      shortName: 'Acme',
      logos: { mark: acmeMark, wordmarkLight: acmeWordmarkLight, wordmarkDark: acmeWordmarkDark, favicon: acmeFavicon, appleTouch: null },
      rail: { light: '#0d2b24', dark: '#07140f' },
      layout: { navPosition: 'top', railCollapsed: true },
    },
    css: acmeCss,
  },
  'helix-top': { brand: { ...DEFAULT_BRAND, hash: 'd2e3f4a5b6c70819', isDefault: false, layout: { navPosition: 'top', railCollapsed: false } }, css: '' },
  'lakeside-health': {
    brand: {
      ...DEFAULT_BRAND,
      hash: 'b7c8d9e0f1a2b3c4',
      isDefault: false,
      name: 'Lakeside Health Insights',
      shortName: 'Lakeside',
      logos: { ...DEFAULT_BRAND.logos, mark: lakesideMark, favicon: lakesideFavicon },
    },
    css: lakesideCss,
  },
};

/** Sample data's brand: one of SAMPLE_BRANDS by name, or Helix (no brand, an empty brand.css). */
export function createFixtureBrandSource(name: string | null): BrandSource {
  const sample = name ? SAMPLE_BRANDS[name] : undefined;
  return { getBrand: async () => sample?.brand ?? DEFAULT_BRAND, css: sample?.css ?? '' };
}
