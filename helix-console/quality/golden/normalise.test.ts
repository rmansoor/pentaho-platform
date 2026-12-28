/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it } from 'vitest';
import { rtf, rtfPictures } from './normalise';

/*
 * CWBA-525: RTF pictures become their size. The reporting engine writes a chart as {\*\shppict{\pict\pngblip ... \binN
 * <N raw bytes>}}, and those bytes can hold braces: a golden must never carry them.
 */
const TODAY = new Date('2026-12-25T12:00:00Z');

describe('rtf pictures', () => {
  it('skips raw \\bin data as it is, braces and all', () => {
    const data = 'a}b{c}\x89PNG';
    const s = `{\\rtf1 Before {\\*\\shppict{\\pict\\pngblip\\picw10\\pich5\\picwgoal10800\\pichgoal3000\n\\bin${data.length} ${data}}}After\\par}`;
    expect(rtfPictures(s)).toBe('{\\rtf1 Before  [picture 10800x3000 twips] After\\par}');
  });

  it('reads hex picture data, and a picture without the shppict wrapper', () => {
    const s = '{\\rtf1 {\\pict\\pngblip\\picwgoal200\\pichgoal100 89504e470d0a}Text}';
    expect(rtfPictures(s)).toBe('{\\rtf1  [picture 200x100 twips] Text}');
  });

  it('keeps every picture and the text between them', () => {
    const one = '{\\pict\\picwgoal1\\pichgoal2\\bin2 }{}';
    const s = `{\\rtf1 A${one}B${one}C}`;
    expect(rtfPictures(s)).toBe('{\\rtf1 A [picture 1x2 twips] B [picture 1x2 twips] C}');
  });

  it('leaves a document without pictures as it is', () => {
    expect(rtfPictures('{\\rtf1 \\{not a group\\} \\par}')).toBe('{\\rtf1 \\{not a group\\} \\par}');
  });

  it('the text part keeps the words after a picture, and none of its bytes', () => {
    const data = '}}}{{\xff\x00';
    const bytes = Buffer.from(`{\\rtf1 {\\*\\shppict{\\pict\\pngblip\\picwgoal10\\pichgoal20\\bin${data.length} ${data}}}Net new MRR\\par}`, 'latin1');
    const [part] = rtf(bytes, TODAY);
    expect(part).toEqual({ name: 'content.txt', text: ' [picture 10x20 twips] Net new MRR\n' });
  });
});
