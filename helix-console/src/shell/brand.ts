/* SPDX-FileCopyrightText: 2027 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { create } from 'zustand';
import { DEFAULT_BRAND, type Brand } from '../api/brand';
import { setProductName } from '../i18n';
import { useLayoutStore } from './layout-store';

/** The brand the console shows (CWBA-1487). Set once before the first render (main.tsx). */
export const useBrand = create<Brand>(() => DEFAULT_BRAND);

/** The id of brand.css's <link>, which index.html has after the bundle's styles (vite.config.ts). */
export const BRAND_CSS_ID = 'helix-brand-css';

function setLink(doc: Document, rel: string, href: string | null, type?: string) {
  const link = doc.head.querySelector<HTMLLinkElement>(`link[rel="${rel}"]`);
  if (!href) return;
  if (link) {
    link.href = href;
    if (type) link.type = type;
    else link.removeAttribute('type');
    return;
  }
  const added = doc.createElement('link');
  added.rel = rel;
  added.href = href;
  doc.head.append(added);
}

/**
 * Applies a brand: its name in every message ({product}) and the page title, and its favicon. Its colours come from
 * brand.css, which index.html links after the bundle (vite.config.ts), so they are in place before the first paint;
 * like the brand itself it is cached for a minute, so a Publish shows on the next load after that. `css` is brand.css
 * text for sample data, which has no server.
 */
export function applyBrand(brand: Brand, doc: Document = document, css?: string) {
  useBrand.setState(brand, true);
  setProductName(brand.name);
  // "menu collapsed at first" (CWBA-1499): what the side rail starts as for someone who has not chosen
  useLayoutStore.getState().setRailDefault(brand.layout.railCollapsed);
  doc.title = brand.name;
  setLink(doc, 'icon', brand.logos.favicon, 'image/png');
  setLink(doc, 'apple-touch-icon', brand.logos.appleTouch);
  const sheet = doc.getElementById(BRAND_CSS_ID);
  if (css !== undefined) {
    sheet?.remove();
    const style = doc.createElement('style');
    style.id = BRAND_CSS_ID;
    style.textContent = css;
    doc.head.append(style);
  } else if (sheet && import.meta.env.DEV) {
    // the dev server adds the bundle's styles by script, after the link: the brand's must stay last
    doc.head.append(sheet);
  }
}

/** The page title: "Files · Acme Analytics", or the name alone. */
export function pageTitle(page: string | null | undefined, brand: Brand = useBrand.getState()): string {
  return page ? `${page} · ${brand.name}` : brand.name;
}

/** Whether a #rrggbb colour is light, so a dark word mark goes on it (WCAG relative luminance over 0.4). */
export function isLight(hex: string | null | undefined): boolean {
  const m = /^#([0-9a-f]{2})([0-9a-f]{2})([0-9a-f]{2})$/i.exec(hex ?? '');
  if (!m) return false;
  const [r, g, b] = m.slice(1).map((h) => {
    const c = parseInt(h, 16) / 255;
    return c <= 0.03928 ? c / 12.92 : ((c + 0.055) / 1.055) ** 2.4;
  }) as [number, number, number];
  return 0.2126 * r + 0.7152 * g + 0.0722 * b > 0.4;
}

/** The word mark for the rail: the one made for its background (the Helix rail is dark in both themes). */
export function railWordmark(brand: Brand, dark: boolean): string | null {
  const light = isLight(dark ? brand.rail.dark : brand.rail.light);
  return light ? brand.logos.wordmarkLight : brand.logos.wordmarkDark;
}
