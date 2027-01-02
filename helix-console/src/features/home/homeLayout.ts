/* SPDX-FileCopyrightText: 2027 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import type { BrandLayout } from '../../api/bootstrap';

/*
 * CWBA-1497 (BR-19): the home page's layout from the brand pack (docs/brand/brand-pack.md, layout.homeBanner and
 * layout.home), as the bootstrap gives it for the signed-in user: the server has already picked the role rule that
 * applies. Everything is checked again here, so a hand-written brand.json or an older server can't put markup or a
 * script address on the page:
 * - texts are plain, trimmed, and within the pack's lengths; the page shows them as text, never as HTML;
 * - links go to an https site (no user name or password in it) or to a path on this server;
 * - without a layout the home page is today's (no banner, no links card, the usual sections and order).
 * Which sections show is for comfort only: the page still leaves out what the user may not use.
 */

export const HOME_SECTIONS = ['create', 'quickActions', 'favorites', 'recent', 'output', 'links'] as const;
export type HomeSection = (typeof HOME_SECTIONS)[number];
/** Today's order; the links card (only shown when the brand has links) comes last. */
export const DEFAULT_SECTIONS: HomeSection[] = [...HOME_SECTIONS];

const MAX_LINKS = 8;
const BANNER_MAX = 200;
const LABEL_MAX = 40;

export interface SafeLink {
  url: string;
  /** Another site: opened in a new tab, without an opener or referrer. */
  external: boolean;
}
export interface HomeLink extends SafeLink {
  id: string;
  label: string;
}
export interface HomeLayout {
  banner: { text: string; link: (SafeLink & { text: string }) | null } | null;
  sections: HomeSection[];
  links: HomeLink[];
  /** The links card's title; null: the console's own ("Links"). */
  linksTitle: string | null;
}

type Obj = Record<string, unknown>;
const obj = (v: unknown): Obj | null => (v && typeof v === 'object' && !Array.isArray(v) ? (v as Obj) : null);

/** A plain text of at most `max` characters, trimmed; null when it is missing, empty or too long. */
function text(v: unknown, max: number): string | null {
  if (typeof v !== 'string') return null;
  const s = v.trim();
  return s && s.length <= max ? s : null;
}

// Control characters, bidirectional overrides and any white space: never in a link
// eslint-disable-next-line no-control-regex
const UNSAFE = /[\u0000-\u0020\u007f-\u009f\u200e\u200f\u202a-\u202e\u2066-\u2069\\]/;

/** The link when it goes to an https site or a path on this server; null for anything else. */
export function safeLink(v: unknown): SafeLink | null {
  if (typeof v !== 'string' || !v || UNSAFE.test(v)) return null;
  if (v.startsWith('/')) {
    // a path here: never //host, nor a slash or backslash escaped right after the first one
    return v.startsWith('//') || /^\/%(2f|5c)/i.test(v) ? null : { url: v, external: false };
  }
  if (!/^https:\/\//i.test(v)) return null;
  try {
    const u = new URL(v);
    return u.protocol === 'https:' && u.hostname && !u.username && !u.password ? { url: v, external: true } : null;
  } catch {
    return null;
  }
}

/** The home page's layout for this user; today's home page without one. */
export function homeLayout(layout: BrandLayout | undefined): HomeLayout {
  const b = obj(layout?.homeBanner);
  const bannerText = text(b?.text, BANNER_MAX);
  const linkText = text(b?.linkText, LABEL_MAX);
  const linkUrl = safeLink(b?.linkUrl);
  const banner = bannerText ? { text: bannerText, link: linkText && linkUrl ? { ...linkUrl, text: linkText } : null } : null;

  const home = obj(layout?.home);
  const sections = Array.isArray(home?.sections)
    ? [...new Set(home.sections.filter((s): s is HomeSection => (HOME_SECTIONS as readonly unknown[]).includes(s)))]
    : DEFAULT_SECTIONS;

  const links: HomeLink[] = [];
  if (Array.isArray(home?.links)) {
    for (const raw of home.links) {
      const l = obj(raw);
      const id = text(l?.id, 64);
      const label = text(l?.label, LABEL_MAX);
      const link = safeLink(l?.url);
      if (!id || !label || !link || links.some((x) => x.id === id)) continue;
      links.push({ id, label, ...link });
      if (links.length === MAX_LINKS) break;
    }
  }
  return { banner, sections, links, linksTitle: text(home?.linksTitle, LABEL_MAX) };
}
