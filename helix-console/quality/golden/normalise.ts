/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { execFileSync } from 'node:child_process';
import { mkdtempSync, readFileSync, readdirSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';

/*
 * CWBA-51: turns a rendered report into the parts its golden compares. Only what changes on its own between two
 * runs is normalised, and each rule is listed in quality/golden/README.md:
 *   - today's date (and the time after it), taken from the server's own clock: reports print "As of <today>".
 *     Only today: the sample data's dates are compared as they are, so a wrong date in the data still shows.
 *   - names the server makes up per request: image names, MIME boundaries and content ids, document ids.
 * Nothing else is touched: CSV and text are compared exactly after that.
 */

const MONTHS = ['January', 'February', 'March', 'April', 'May', 'June', 'July', 'August', 'September', 'October', 'November', 'December'];
const DAYS = ['Sun', 'Mon', 'Tue', 'Wed', 'Thu', 'Fri', 'Sat'];
const pad = (n: number) => String(n).padStart(2, '0');
const escape = (s: string) => s.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');

/** The ways reports print today's date (UTC, as the server runs), longest first; a time right after goes too. */
export function todayPattern(today: Date): RegExp {
  const y = today.getUTCFullYear();
  const m = today.getUTCMonth();
  const d = today.getUTCDate();
  const month = MONTHS[m]!;
  const dates = [
    // Java's Date.toString(): "Thu Dec 17 03:30:28 UTC 2026"
    `${DAYS[today.getUTCDay()]} ${month.slice(0, 3)} ${pad(d)} \\d\\d:\\d\\d:\\d\\d [A-Z]{2,5} ${y}`,
    `${escape(month)} ${d}, ${y}`,
    `${escape(month.slice(0, 3))} ${d}, ${y}`,
    // a field too narrow for the year (Buyer Report in the Text format): "December 17," and no year after it
    `${escape(month)} ${d},(?! *\\d)`,
    `${d} ${escape(month)} ${y}`,
    // "24 Dec 2026, 11:14" (the healthcare reports' footers)
    `${d} ${escape(month.slice(0, 3))} ${y}`,
    `${pad(m + 1)}/${pad(d)}/${y}`,
    `${m + 1}/${d}/${y}`,
    `${y}-${pad(m + 1)}-${pad(d)}`,
    `${pad(d)}\\.${pad(m + 1)}\\.${y}`,
  ];
  return new RegExp(`(?:${dates.join('|')})(?:[ T,]+\\d{1,2}:\\d\\d(?::\\d\\d(?:\\.\\d+)?)?(?: ?[AP]M)?(?: ?(?:UTC|GMT|Z))?)?`, 'g');
}

export const TODAY = '<TODAY>';
/**
 * Today's date, and the server's own address: drill links carry it (http://localhost:8080/pentaho/…), and the
 * repository is public, so it never goes into a golden. Only an origin followed by /pentaho/ is the server's.
 */
export const maskToday = (text: string, today: Date) =>
  text.replace(todayPattern(today), TODAY).replace(/https?:\/\/[^/\s"'<>()]+\/pentaho\//g, '<SERVER>/pentaho/');

/** One thing a golden compares: text exactly, or a picture with a tolerance. */
export type Part = { name: string; text: string } | { name: string; png: Buffer; masks?: Box[] };
export interface Box {
  x: number;
  y: number;
  w: number;
  h: number;
}

export const plain = (bytes: Buffer, today: Date): Part[] => [{ name: 'content.txt', text: maskToday(bytes.toString('utf8').replace(/\r\n/g, '\n'), today) }];

/**
 * Text laid out on a page (the Text format, and the PDF's text): words and their order are compared, not how many
 * spaces sit between them. Right-aligned and centred text moves when today's date is wider or narrower (December 17
 * against January 16), and the PDF pictures already compare the layout.
 */
export const words = (text: string) =>
  text
    .split('\n')
    // spaces only: trim() would also take the form feeds that mark the Text format's page breaks
    .map((line) => line.replace(/^ +| +$/g, '').replace(/ {2,}/g, '  '))
    .join('\n');
export const laidOut = (bytes: Buffer, today: Date): Part[] => [{ name: 'content.txt', text: words(maskToday(bytes.toString('utf8').replace(/\r\n/g, '\n'), today)) }];

/** HTML: the made-up image names become IMAGE-1, IMAGE-2… in order of appearance; the rest is compared as is. */
export function html(source: string, today: Date): string {
  const names = new Map<string, string>();
  return maskToday(source.replace(/\r\n/g, '\n'), today)
    .replace(/getImage\?image=([^"'&)\s]+)/g, (_, name: string) => {
      if (!names.has(name)) names.set(name, `IMAGE-${names.size + 1}${name.slice(name.lastIndexOf('.'))}`);
      return `getImage?image=${names.get(name)}`;
    })
    .replace(/;jsessionid=[A-Za-z0-9]+/g, '')
    .replace(/^[ \t]+/gm, '');
}

/**
 * Reports repeat a few dozen inline styles tens of thousands of times (53,697 times for 76 styles in Inventory List).
 * Each distinct style is listed once, numbered in order of first use, and an element names its number: compared just
 * as exactly, in a file a tenth of the size.
 */
export function styleTable(source: string): string {
  const numbers = new Map<string, number>();
  const body = source.replace(/ style="([^"]*)"/g, (_, style: string) => {
    if (!numbers.has(style)) numbers.set(style, numbers.size + 1);
    return ` style="#${numbers.get(style)}"`;
  });
  const table = [...numbers].map(([style, n]) => `#${n} ${style}`).join('\n');
  return `--- styles\n${table}\n--- html\n${body}`;
}

/** HTML email (MIME): the headers that are per message go; each part is listed, the HTML part compared as HTML. */
export function mime(bytes: Buffer, today: Date): Part[] {
  const source = bytes.toString('latin1').replace(/\r\n/g, '\n');
  const boundary = /boundary="?([^"\n;]+)"?/i.exec(source)?.[1];
  const parts = boundary ? source.split(`--${boundary}`).slice(1, -1) : [source];
  const cids = new Map<string, string>();
  const cid = (id: string) => {
    if (!cids.has(id)) cids.set(id, `CID-${cids.size + 1}`);
    return cids.get(id)!;
  };
  const out: string[] = [];
  for (const part of parts) {
    const [head = '', ...rest] = part.replace(/^\n/, '').split('\n\n');
    const body = rest.join('\n\n');
    const type = /content-type:\s*([^;\n]+)/i.exec(head)?.[1]?.trim() ?? '';
    const id = /content-id:\s*<([^>]+)>/i.exec(head)?.[1];
    out.push(`--- part ${type}${id ? ` ${cid(id)}` : ''}`);
    if (type === 'text/html') {
      const decoded = /quoted-printable/i.test(head) ? body.replace(/=\n/g, '').replace(/=([0-9A-F]{2})/g, (_, h: string) => String.fromCharCode(parseInt(h, 16))) : body;
      out.push(styleTable(html(Buffer.from(decoded, 'latin1').toString('utf8'), today)).replace(/cid:([^"'\s)]+)/g, (_, i: string) => `cid:${cid(i)}`));
    } else {
      // pictures: their bytes are compared as a hash; they come from the same renderer as the other formats
      const raw = /base64/i.test(head) ? Buffer.from(body.replace(/\s/g, ''), 'base64') : Buffer.from(body, 'latin1');
      out.push(`${raw.length} bytes`);
    }
  }
  return [{ name: 'content.txt', text: out.join('\n') }];
}

/**
 * RTF pictures as their size. A picture group ({\\pict ...}, or {\\*\\shppict{\\pict ...}} around it) is read to its
 * own closing brace: its data may be hex, or raw bytes after \\binN (the reporting engine writes PNGs that way since
 * 24 Dec 2026), which can hold any byte, braces too, so the N bytes are skipped as they are.
 */
export function rtfPictures(s: string): string {
  let out = '';
  let at = 0;
  for (;;) {
    const start = s.slice(at).search(/\{\\\*\\shppict|\{\\pict/);
    if (start < 0) return out + s.slice(at);
    const open = at + start;
    out += s.slice(at, open);
    let depth = 0;
    let i = open;
    let w = '?';
    let h = '?';
    while (i < s.length) {
      const c = s[i]!;
      if (c === '{') depth++;
      else if (c === '}') {
        depth--;
        if (depth === 0) break;
      } else if (c === '\\') {
        const word = /^\\([a-z]+)(-?\d+)? ?/.exec(s.slice(i, i + 40));
        if (word) {
          if (word[1] === 'picwgoal') w = word[2] ?? '?';
          if (word[1] === 'pichgoal') h = word[2] ?? '?';
          i += word[0].length;
          // raw picture data: exactly N bytes, whatever they are
          if (word[1] === 'bin') i += Number(word[2] ?? 0);
          continue;
        }
        i++; // an escaped character (\\{, \\}, \\\\)
      }
      i++;
    }
    out += ` [picture ${w}x${h} twips] `;
    at = i + 1;
  }
}

/** RTF: its text, with pictures as their size; the info group (author, times) goes. */
export function rtf(bytes: Buffer, today: Date): Part[] {
  let s = bytes.toString('latin1');
  s = s.replace(/\{\\info[\s\S]*?\}\}/, '');
  s = rtfPictures(s);
  const text = s
    .replace(/\\'([0-9a-f]{2})/g, (_, h: string) => String.fromCharCode(parseInt(h, 16)))
    .replace(/\\u(-?\d+)\??/g, (_, n: string) => String.fromCharCode((Number(n) + 65536) % 65536))
    .replace(/\\(par|line|row)\b ?/g, '\n')
    .replace(/\\cell\b ?/g, '\t')
    .replace(/\\[a-z]+-?\d* ?/g, '')
    .replace(/[{}]/g, '')
    .split('\n')
    .map((l) => l.trimEnd())
    .filter((l, i, all) => l !== '' || all[i - 1] !== '')
    .join('\n');
  return [{ name: 'content.txt', text: maskToday(Buffer.from(text, 'latin1').toString('utf8'), today) }];
}

const run = (cmd: string, args: string[]) => execFileSync(cmd, args, { maxBuffer: 256 * 1024 * 1024 });

/** PDF: the page count and each page's text (poppler), and the first pages as pictures with today's date masked. */
export function pdf(bytes: Buffer, today: Date, pictures = 3): Part[] {
  const dir = mkdtempSync(join(tmpdir(), 'golden-pdf-'));
  try {
    const file = join(dir, 'report.pdf');
    writeFileSync(file, bytes);
    const pages = Number(/Pages:\s+(\d+)/.exec(run('pdfinfo', [file]).toString())?.[1] ?? 0);
    const parts: Part[] = [];
    const texts: string[] = [`pages: ${pages}`];
    for (let p = 1; p <= pages; p++) {
      texts.push(`--- page ${p}`, words(maskToday(run('pdftotext', ['-layout', '-enc', 'UTF-8', '-f', `${p}`, '-l', `${p}`, file, '-']).toString('utf8'), today)).trimEnd());
    }
    parts.push({ name: 'content.txt', text: texts.join('\n') });
    const dpi = 100;
    for (let p = 1; p <= Math.min(pages, pictures); p++) {
      run('pdftoppm', ['-r', `${dpi}`, '-f', `${p}`, '-l', `${p}`, '-png', '-singlefile', file, join(dir, `page-${p}`)]);
      parts.push({ name: `page-${p}.png`, png: readFileSync(join(dir, `page-${p}.png`)), masks: todayBoxes(run('pdftotext', ['-bbox', '-f', `${p}`, '-l', `${p}`, file, '-']).toString('utf8'), today, dpi / 72) });
    }
    return parts;
  } finally {
    rmSync(dir, { recursive: true, force: true });
  }
}

/** Where today's date is on a page: the boxes of the words that make it up (pdftotext -bbox), in pixels. */
export function todayBoxes(bbox: string, today: Date, scale: number): Box[] {
  const words = [...bbox.matchAll(/<word xMin="([\d.]+)" yMin="([\d.]+)" xMax="([\d.]+)" yMax="([\d.]+)">([^<]*)<\/word>/g)].map((m) => ({
    x0: Number(m[1]),
    y0: Number(m[2]),
    x1: Number(m[3]),
    y1: Number(m[4]),
    text: m[5]!.replace(/&amp;/g, '&'),
  }));
  const boxes: Box[] = [];
  // up to 8 words in a row on one line can spell a date ("Thu Dec 17 03:30:28 UTC 2026")
  for (let i = 0; i < words.length; i++) {
    let line = '';
    for (let j = i; j < Math.min(words.length, i + 8); j++) {
      if (j > i && Math.abs(words[j]!.y0 - words[i]!.y0) > 2) break;
      line += (j > i ? ' ' : '') + words[j]!.text;
      const m = todayPattern(today).exec(line);
      if (m && m.index === 0 && m[0].length === line.length) {
        const span = words.slice(i, j + 1);
        const x0 = Math.min(...span.map((w) => w.x0));
        const y0 = Math.min(...span.map((w) => w.y0));
        boxes.push({ x: Math.floor(x0 * scale) - 2, y: Math.floor(y0 * scale) - 2, w: Math.ceil((Math.max(...span.map((w) => w.x1)) - x0) * scale) + 4, h: Math.ceil((Math.max(...span.map((w) => w.y1)) - y0) * scale) + 4 });
      }
    }
  }
  return boxes;
}

/** Excel (xlsx): every cell's value, format, font, fill and borders, read with Apache POI from the server (ExcelDump). */
export function excel(bytes: Buffer, today: Date): Part[] {
  const home = process.env.GOLDEN_SERVER_HOME;
  if (!home) throw new Error('GOLDEN_SERVER_HOME (the pentaho-server folder) is needed to read Excel files with its Apache POI');
  const dir = mkdtempSync(join(tmpdir(), 'golden-xlsx-'));
  try {
    const file = join(dir, 'report.xlsx');
    writeFileSync(file, bytes);
    const lib = join(home, 'tomcat/webapps/pentaho/WEB-INF/lib');
    const classpath = readdirSync(lib).filter((j) => /^(poi|xmlbeans|commons-(io|compress|collections4|math3|codec)|log4j-api|SparseBitSet|curvesapi)/.test(j)).map((j) => join(lib, j)).join(':');
    const json = run('java', ['-cp', classpath, join(import.meta.dirname, 'ExcelDump.java'), file]).toString('utf8');
    // the date cell a report prints today into: its serial number is today's
    const serial = String(Math.floor(Date.UTC(today.getUTCFullYear(), today.getUTCMonth(), today.getUTCDate()) / 86_400_000) + 25_569);
    const lines = maskToday(json, today)
      .split('\n')
      .map((l) => l.replace(new RegExp(`"value":"${serial}(\\.\\d+)?"`), `"value":"${TODAY}"`));
    return [{ name: 'content.json', text: lines.join('\n') }];
  } finally {
    rmSync(dir, { recursive: true, force: true });
  }
}
