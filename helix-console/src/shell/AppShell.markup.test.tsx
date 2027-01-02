/* SPDX-FileCopyrightText: 2027 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it } from 'vitest';
import { screen } from '@testing-library/react';
import { renderApp } from '../test/render-app';

/**
 * CWBA-1499: with the Helix brand (side rail) the shell's markup is what it was before the top bar existed. The
 * snapshot was taken from the code before the change; it must not move, so the side layout stays as it is.
 */
describe('the side layout is unchanged (CWBA-1499)', () => {
  it('keeps the rail and the top bar as they were', async () => {
    await renderApp('/home');
    const rail = screen.getAllByRole('navigation', { name: 'Areas' })[0]!;
    const layout = rail.closest('div.flex.h-dvh')!;
    const top = layout.querySelector('header')!;
    const shape = (el: Element) =>
      el.outerHTML
        // the sample data's names and dates change; the structure and classes are what is compared
        .replace(/ id="[^"]*"/g, '')
        .replace(/ aria-controls="[^"]*"/g, '')
        .replace(/ aria-labelledby="[^"]*"/g, '')
        .replace(/ data-position="side"/g, '');
    expect(shape(rail)).toMatchSnapshot('rail');
    expect(shape(top)).toMatchSnapshot('top bar');
  });
});
