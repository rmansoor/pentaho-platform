/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { Suspense, useState } from 'react';
import { describe, expect, it } from 'vitest';
import { act, render } from '@testing-library/react';
import { Dialog } from './Dialog';

/*
 * CWBA-398: a modal <dialog> makes the rest of the page inert. It must never stay open where it can't
 * be seen, or the page ignores every click until it is reloaded.
 */

function pending() {
  let resolve: () => void = () => {};
  const promise = new Promise<void>((r) => {
    resolve = r;
  });
  return { promise, resolve };
}

let waitFor: Promise<void> | null = null;
function MaySuspend({ children }: { children?: string }) {
  if (waitFor) throw waitFor;
  return <p>{children ?? 'content'}</p>;
}

let show: (next: boolean) => void = () => {};

/** A dialog inside a Suspense boundary that something next to it makes suspend. */
function BoundarySuspends() {
  const [late, setLate] = useState(false);
  show = setLate;
  return (
    <Suspense fallback={null}>
      <Dialog open onClose={() => {}} title="Schedule" actions={<button type="button">Save</button>}>
        <p>sheet</p>
      </Dialog>
      {late && <MaySuspend>beside</MaySuspend>}
    </Suspense>
  );
}

describe('Dialog never stays modal while it is hidden (CWBA-398)', () => {
  it('a boundary above it that hides it closes it, and it opens again when shown', async () => {
    waitFor = null;
    render(<BoundarySuspends />);
    const dialog = document.querySelector('dialog')!;
    expect(dialog.open).toBe(true);

    const load = pending();
    waitFor = load.promise;
    await act(async () => show(true));
    // Hidden by React (display: none): it must not stay modal and make the page inert.
    expect(dialog.style.display).toBe('none');
    expect(dialog.open).toBe(false);

    waitFor = null;
    await act(async () => load.resolve());
    expect(dialog.style.display).not.toBe('none');
    expect(dialog.open).toBe(true);
  });

  it('closes the native dialog when it is removed while open', () => {
    waitFor = null;
    const { unmount } = render(
      <Dialog open onClose={() => {}} title="Schedule" actions={null}>
        <p>x</p>
      </Dialog>,
    );
    const dialog = document.querySelector('dialog')!;
    expect(dialog.open).toBe(true);
    unmount();
    expect(dialog.open).toBe(false);
  });

  it('opens and closes with `open`', () => {
    const { rerender } = render(
      <Dialog open={false} onClose={() => {}} title="Schedule" actions={null}>
        <p>x</p>
      </Dialog>,
    );
    const dialog = document.querySelector('dialog')!;
    expect(dialog.open).toBe(false);
    rerender(
      <Dialog open onClose={() => {}} title="Schedule" actions={null}>
        <p>x</p>
      </Dialog>,
    );
    expect(dialog.open).toBe(true);
    rerender(
      <Dialog open={false} onClose={() => {}} title="Schedule" actions={null}>
        <p>x</p>
      </Dialog>,
    );
    expect(dialog.open).toBe(false);
  });
});
