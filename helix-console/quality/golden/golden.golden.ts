/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { expect, test, type Page } from '@playwright/test';
import { FORMATS, REPORTS } from './reports';
import { excel, html, laidOut, mime, pdf, plain, rtf, TODAY, todayPattern, type Part, styleTable } from './normalise';

/*
 * CWBA-51: each report in each format, compared with its golden (quality/golden/README.md).
 *
 * Text parts are compared exactly. Pictures (PDF pages, the paginated HTML on screen) only on the workflow's pinned
 * image (GOLDEN_CI): fonts and anti-aliasing differ on other systems, so a local run compares text only.
 */
const pictures = !!process.env.GOLDEN_CI;

test.beforeAll(({}, testInfo) => {
  // Goldens are made on the workflow's image only; a local run may compare, never rewrite.
  if (!process.env.GOLDEN_CI && testInfo.config.updateSnapshots !== 'none') {
    throw new Error('Goldens are only written by the report-goldens workflow (GOLDEN_CI). Run without --update-snapshots.');
  }
});

const pathId = (path: string) => encodeURIComponent(path.replace(/\//g, ':'));
const reportUrl = (path: string, values: Record<string, string[]>, target: string) => {
  const q = new URLSearchParams();
  for (const [name, list] of Object.entries(values)) for (const v of list) q.append(name, v);
  q.set('output-target', target);
  q.set('accepted-page', '0');
  q.set('renderMode', 'REPORT');
  q.set('htmlProportionalWidth', 'false');
  return `/pentaho/api/repos/${pathId(path)}/report?${q}`;
};

/** A PNG with the boxes painted white, drawn in the browser so no image library is needed. */
async function masked(page: Page, png: Buffer, boxes: { x: number; y: number; w: number; h: number }[]): Promise<Buffer> {
  if (!boxes.length) return png;
  const data = await page.evaluate(
    async ([src, list]) => {
      const img = new Image();
      img.src = src;
      await img.decode();
      const canvas = document.createElement('canvas');
      canvas.width = img.naturalWidth;
      canvas.height = img.naturalHeight;
      const ctx = canvas.getContext('2d')!;
      ctx.drawImage(img, 0, 0);
      ctx.fillStyle = '#fff';
      for (const b of list) ctx.fillRect(b.x, b.y, b.w, b.h);
      return canvas.toDataURL('image/png').split(',')[1]!;
    },
    [`data:image/png;base64,${png.toString('base64')}`, boxes] as const,
  );
  return Buffer.from(data, 'base64');
}

for (const report of REPORTS) {
  test.describe(report.id, () => {
    for (const format of FORMATS) {
      test(format.id, async ({ request, page }) => {
        const url = reportUrl(report.path, report.values, format.target);
        const response = await request.get(url, { timeout: 170_000 });
        expect(response.status(), `${report.path} as ${format.id}`).toBe(200);
        const bytes = await response.body();
        // the server's own day: what "As of <today>" prints
        const today = new Date(response.headers()['date'] ?? Date.now());

        let parts: Part[];
        if (format.kind === 'text') parts = plain(bytes, today);
        else if (format.kind === 'page') parts = laidOut(bytes, today);
        else if (format.kind === 'html') parts = [{ name: 'content.html', text: styleTable(html(bytes.toString('utf8'), today)) }];
        else if (format.kind === 'mime') parts = mime(bytes, today);
        else if (format.kind === 'rtf') parts = rtf(bytes, today);
        else if (format.kind === 'pdf') parts = pdf(bytes, today);
        else parts = excel(bytes, today);

        // the paginated HTML as a person sees it, with today's date replaced in the page
        if (pictures && format.id === 'html-page') {
          // The stylesheet and pictures are temporary files on the server, named per user; another render by the same user
          // can clear them first (seen once in a month-ahead run). Never compare a page that didn't load: reload, then fail.
          let broken: string[] = [];
          for (let attempt = 1; attempt <= 3; attempt++) {
            await page.goto(url);
            await page.waitForLoadState('networkidle');
            broken = await page.evaluate(() => [
              ...[...document.querySelectorAll<HTMLLinkElement>('link[rel=stylesheet]')].filter((l) => !l.sheet).map((l) => l.href),
              ...[...document.images].filter((i) => !i.complete || i.naturalWidth === 0).map((i) => i.src),
            ]);
            if (!broken.length) break;
          }
          expect(broken, `${report.id}: the page's stylesheet and pictures load`).toEqual([]);
          await page.evaluate(
            ([source, flags, token]) => {
              const re = new RegExp(source, flags);
              const walk = document.createTreeWalker(document.body, NodeFilter.SHOW_TEXT);
              for (let n = walk.nextNode(); n; n = walk.nextNode()) n.nodeValue = (n.nodeValue ?? '').replace(re, token);
            },
            [todayPattern(today).source, 'g', TODAY] as const,
          );
          parts.push({ name: 'screen.png', png: await page.screenshot({ fullPage: true }) });
        }

        for (const part of parts) {
          const name = `${report.id}/${format.id}/${part.name}`;
          if ('text' in part) expect(part.text, name).toMatchSnapshot(name);
          else if (pictures) expect(await masked(page, part.png, part.masks ?? []), name).toMatchSnapshot(name);
        }
      });
    }
  });
}
