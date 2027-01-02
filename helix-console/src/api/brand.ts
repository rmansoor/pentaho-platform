/* SPDX-FileCopyrightText: 2027 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { getJson } from './http';

/*
 * The brand (CWBA-1487, white label; contract CWBA-1479: docs/brand/brand-pack.md). GET /api/helix/brand is public and
 * answers the published brand's public fields, or the Helix default. The console reads only what it shows: names,
 * logos and the rail colours (to pick the word mark). Colours reach the page through brand.css,
 * which index.html links after the bundle (vite.config.ts), so they apply before the first paint.
 */

type Logo = 'mark' | 'wordmarkLight' | 'wordmarkDark' | 'favicon' | 'appleTouch';

export interface Brand {
  /** Changes with every Publish; '' for the Helix default. */
  hash: string;
  isDefault: boolean;
  name: string;
  shortName: string;
  /** null: keep the built-in Helix image. */
  logos: Record<Logo, string | null>;
  /** The rail's background per theme (#rrggbb), when the brand sets it. */
  rail: { light: string | null; dark: string | null };
  /** Where the areas are and how the menu starts (CWBA-1499); the same for everyone. */
  layout: { navPosition: NavPosition; railCollapsed: boolean };
}

/** `side` is the rail on the left, as before; `top` puts the areas in the top bar. */
export type NavPosition = 'side' | 'top';

export const DEFAULT_BRAND: Brand = {
  hash: '',
  isDefault: true,
  name: 'Helix',
  shortName: 'Helix',
  logos: { mark: null, wordmarkLight: null, wordmarkDark: null, favicon: null, appleTouch: null },
  rail: { light: null, dark: null },
  layout: { navPosition: 'side', railCollapsed: false },
};

type Json = Record<string, unknown> | null | undefined;
const obj = (v: unknown): Json => (v && typeof v === 'object' ? (v as Record<string, unknown>) : null);
const str = (v: unknown): string | null => (typeof v === 'string' && v.trim() ? v.trim() : null);
/** A file on this server: an absolute path, never another site or a script address. */
const file = (v: unknown): string | null => (typeof v === 'string' && /^\/(?!\/)[^\s\\]*$/.test(v) ? v : null);
const LOGOS: Logo[] = ['mark', 'wordmarkLight', 'wordmarkDark', 'favicon', 'appleTouch'];

/** The brand from the server's answer; anything missing or not usable is Helix's. */
export function parseBrand(json: unknown): Brand {
  const b = obj(json);
  if (!b) return DEFAULT_BRAND;
  const name = str(b.name) ?? DEFAULT_BRAND.name;
  const logos = obj(b.logos);
  const colors = obj(b.colors);
  const light = str(obj(colors?.light)?.rail);
  return {
    hash: str(b.hash) ?? '',
    isDefault: typeof b.isDefault === 'boolean' ? b.isDefault : !str(b.hash),
    name,
    shortName: str(b.shortName) ?? name,
    logos: Object.fromEntries(LOGOS.map((key) => [key, file(logos?.[key])])) as Brand['logos'],
    // dark is worked out from light when the pack gives only light, as on the server
    rail: { light, dark: str(obj(colors?.dark)?.rail) ?? light },
    // anything but exactly "top" is the side rail, and anything but true is an open menu
    layout: { navPosition: obj(b.layout)?.navPosition === 'top' ? 'top' : 'side', railCollapsed: obj(b.layout)?.railCollapsed === true },
  };
}

/** Where the brand comes from: the server, or sample data (`npm run dev:mock`). */
export interface BrandSource {
  getBrand(signal?: AbortSignal): Promise<Brand>;
  /** brand.css text for sample data, which has no server to link; the server's is linked instead. */
  css?: string;
}

export const httpBrandSource: BrandSource = {
  getBrand: (signal) => getJson('/helix/brand', { parse: parseBrand }, signal),
};

/** The brand, or the Helix default when the server has none (older server, offline) or is slow: it never blocks the page. */
export async function loadBrand(source: BrandSource, waitMs = 3000): Promise<Brand> {
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), waitMs);
  try {
    return await source.getBrand(controller.signal);
  } catch {
    return DEFAULT_BRAND;
  } finally {
    clearTimeout(timer);
  }
}
