/* SPDX-FileCopyrightText: 2027 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it } from 'vitest';
import { DEFAULT_SECTIONS, homeLayout, safeLink } from './homeLayout';

/*
 * CWBA-1497 (BR-19): the home page's layout from the brand (the bootstrap's brand.layout, already resolved for the
 * user by the server). Everything is checked again here: only plain text, only links to https sites or this server,
 * and no layout at all is today's home page.
 */
describe('homeLayout', () => {
  it('is today’s home page without a brand layout', () => {
    for (const layout of [undefined, {}, { home: null, homeBanner: null }, { home: 'x', homeBanner: 7 }]) {
      expect(homeLayout(layout)).toEqual({ banner: null, sections: DEFAULT_SECTIONS, links: [], linksTitle: null });
    }
    expect(DEFAULT_SECTIONS).toEqual(['create', 'quickActions', 'favorites', 'recent', 'output', 'links']);
  });

  it('takes the banner, with its link only when both parts are good', () => {
    expect(homeLayout({ homeBanner: { text: ' New: Q4 is in. ', linkText: 'Open', linkUrl: '/pentaho/helix/#/browse' } }).banner)
      .toEqual({ text: 'New: Q4 is in.', link: { text: 'Open', url: '/pentaho/helix/#/browse', external: false } });
    expect(homeLayout({ homeBanner: { text: 'Hi', linkText: 'Open', linkUrl: 'javascript:alert(1)' } }).banner).toEqual({ text: 'Hi', link: null });
    expect(homeLayout({ homeBanner: { text: 'Hi', linkUrl: 'https://acme.example' } }).banner).toEqual({ text: 'Hi', link: null });
    expect(homeLayout({ homeBanner: { text: '  ' } }).banner).toBeNull();
    expect(homeLayout({ homeBanner: { text: 'x'.repeat(201) } }).banner).toBeNull();
  });

  it('keeps the listed sections in their order, without unknown ids or repeats', () => {
    expect(homeLayout({ home: { sections: ['recent', 'links', 'bogus', 'recent', 'favorites'] } }).sections).toEqual(['recent', 'links', 'favorites']);
    expect(homeLayout({ home: { sections: [] } }).sections).toEqual([]);
    expect(homeLayout({ home: { sections: 'recent' } }).sections).toEqual(DEFAULT_SECTIONS);
    expect(homeLayout({ home: {} }).sections).toEqual(DEFAULT_SECTIONS);
  });

  it('keeps good links (at most 8) and drops bad ones with their labels', () => {
    const links = [
      { id: 'help', label: 'Help desk', url: 'https://help.acme.example/desk' },
      { id: 'q4', label: 'Q4 reports', url: '/pentaho/helix/#/browse?path=%2Fpublic%2FQ4' },
      { id: 'bad', label: 'Bad', url: 'javascript:alert(1)' },
      { id: 'help', label: 'Again', url: 'https://x.example' },
      { id: 'long', label: 'x'.repeat(41), url: 'https://x.example' },
      { id: 'nolabel', url: 'https://x.example' },
      ...Array.from({ length: 10 }, (_, i) => ({ id: `n${i}`, label: `Link ${i}`, url: `https://n${i}.example` })),
    ];
    const got = homeLayout({ home: { links, linksTitle: ' Useful links ' } });
    expect(got.links.slice(0, 2)).toEqual([
      { id: 'help', label: 'Help desk', url: 'https://help.acme.example/desk', external: true },
      { id: 'q4', label: 'Q4 reports', url: '/pentaho/helix/#/browse?path=%2Fpublic%2FQ4', external: false },
    ]);
    expect(got.links).toHaveLength(8);
    expect(got.links.map((l) => l.id)).not.toContain('bad');
    expect(got.linksTitle).toBe('Useful links');
    expect(homeLayout({ home: { links: 'x', linksTitle: 'x'.repeat(41) } })).toMatchObject({ links: [], linksTitle: null });
  });
});

describe('safeLink', () => {
  it('allows https sites and paths on this server', () => {
    expect(safeLink('https://acme.example/a?b=c#d')).toEqual({ url: 'https://acme.example/a?b=c#d', external: true });
    expect(safeLink('/pentaho/helix/#/schedules')).toEqual({ url: '/pentaho/helix/#/schedules', external: false });
  });

  it.each([
    'javascript:alert(1)', 'JAVASCRIPT:alert(1)', 'data:text/html,x', 'http://acme.example', '//evil.example', '/\\evil.example',
    '\\\\evil.example', 'https://user@evil.example', 'https://a:b@evil.example', 'https://', 'acme.example/x', '/%2F%2Fevil.example',
    '/%5cevil.example', '/a\nb', '/a\tb', '/a b', '/a\u202eb', 'https://acme.example/\u0000', '', 7, null, undefined, {},
  ])('refuses %j', (url) => {
    expect(safeLink(url)).toBeNull();
  });
});
