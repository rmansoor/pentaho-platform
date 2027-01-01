/* SPDX-FileCopyrightText: 2027 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import type { BrandJson } from '../../../api/brand-admin';

/*
 * The Branding form edits brand.json in place: each field is a path ("signin.claim"). An empty value removes the
 * field, and a group left empty goes too, so the pack falls back to the default there (the schema refuses empty
 * texts). Fields the page doesn't show (texts per language, the client kit) are kept as they are.
 */

type Node = Record<string, unknown>;

/** The value at a path, or undefined. */
export function getPath(brand: BrandJson, path: string): unknown {
  let node: unknown = brand;
  for (const part of path.split('.')) node = node && typeof node === 'object' ? (node as Node)[part] : undefined;
  return node;
}

/** A copy of the brand with the value at a path set; '' , null and undefined remove it, and empty groups with it. */
export function setPath(brand: BrandJson, path: string, value: unknown): BrandJson {
  const parts = path.split('.');
  const set = (node: Node | undefined, i: number): Node | undefined => {
    const out: Node = { ...(node ?? {}) };
    const key = parts[i]!;
    if (i === parts.length - 1) {
      if (value === '' || value === null || value === undefined) delete out[key];
      else out[key] = value;
    } else {
      const child = set(out[key] as Node | undefined, i + 1);
      if (child && Object.keys(child).length > 0) out[key] = child;
      else delete out[key];
    }
    return out;
  };
  return { ...(set(brand, 0) as BrandJson), schema: 1 };
}

/** The logo slots, in the order the page shows them, with the brand.json path each sets. */
export const LOGO_SLOTS = ['mark', 'wordmarkLight', 'wordmarkDark', 'favicon', 'appleTouch', 'email', 'pdf', 'panel'] as const;
export type LogoSlot = (typeof LOGO_SLOTS)[number];

export const slotPath = (slot: LogoSlot) => (slot === 'panel' ? 'signin.panel' : `logos.${slot}`);

/** The pack path an upload for a slot goes to: logos/wordmark-light.png, signin/panel.jpg. */
export function packPath(slot: LogoSlot, file: { type: string; name: string }): string {
  const ext = /jpe?g$/i.test(file.type) || /\.jpe?g$/i.test(file.name) ? 'jpg' : 'png';
  return slot === 'panel' ? `signin/panel.${ext}` : `logos/${slot.replace(/[A-Z]/g, (c) => `-${c.toLowerCase()}`)}.${ext}`;
}

export const COLOR_NAMES = ['accent', 'rail', 'bg', 'surface', 'fg', 'border', 'highlight'] as const;
export type ColorName = (typeof COLOR_NAMES)[number];

/** The console tokens each base colour sets directly, for the preview before the server works out the rest. */
export const COLOR_TOKENS: Record<ColorName, string[]> = {
  accent: ['--hx-accent', '--hx-focus', '--hx-rail-active-bg'],
  rail: ['--hx-rail-bg'],
  bg: ['--hx-bg'],
  surface: ['--hx-surface'],
  fg: ['--hx-fg'],
  border: ['--hx-border'],
  highlight: ['--hx-highlight'],
};

export const isHex = (v: unknown): v is string => typeof v === 'string' && /^#[0-9a-f]{6}$/i.test(v);

/** The pairs the server checks (token-map-v1.json "contrast"): text at least 4.5:1, the rest 3:1. */
export const CONTRAST_PAIRS = [
  { id: 'text', fg: '--hx-fg', bg: '--hx-bg', required: 4.5 },
  { id: 'textCards', fg: '--hx-fg', bg: '--hx-surface', required: 4.5 },
  { id: 'muted', fg: '--hx-fg-muted', bg: '--hx-surface', required: 4.5 },
  { id: 'buttonText', fg: '--hx-accent-ink', bg: '--hx-accent', required: 4.5 },
  { id: 'menuText', fg: '--hx-rail-fg', bg: '--hx-rail-bg', required: 4.5 },
  {
    id: 'menuCurrent',
    fg: '--hx-rail-fg-strong',
    bg: '--hx-rail-active-bg',
    required: 4.5,
  },
  { id: 'focusCards', fg: '--hx-focus', bg: '--hx-surface', required: 3 },
  { id: 'focusPage', fg: '--hx-focus', bg: '--hx-bg', required: 3 },
  { id: 'accentCards', fg: '--hx-accent', bg: '--hx-surface', required: 3 },
] as const;

export const FONTS = ['Plus Jakarta Sans', 'system-ui', 'Arial', 'Helvetica', 'Verdana', 'Georgia', 'Times New Roman'] as const;

/** A #rrggbb colour's WCAG relative luminance, or null for anything else. */
export function luminance(hex: string | null | undefined): number | null {
  const m = /^#([0-9a-f]{2})([0-9a-f]{2})([0-9a-f]{2})$/i.exec(hex ?? '');
  if (!m) return null;
  const [r, g, b] = m.slice(1).map((h) => {
    const c = parseInt(h, 16) / 255;
    return c <= 0.03928 ? c / 12.92 : ((c + 0.055) / 1.055) ** 2.4;
  }) as [number, number, number];
  return 0.2126 * r + 0.7152 * g + 0.0722 * b;
}

/** The WCAG contrast ratio of two #rrggbb colours (1 to 21), or null when either is not one. */
export function contrastRatio(a: string | null | undefined, b: string | null | undefined): number | null {
  const x = luminance(a);
  const y = luminance(b);
  return x === null || y === null ? null : (Math.max(x, y) + 0.05) / (Math.min(x, y) + 0.05);
}

/** Whether a #rrggbb colour is light (relative luminance over 0.4), as the console decides for its rail. */
export const isLight = (hex: string | null | undefined): boolean => (luminance(hex) ?? 0) > 0.4;
