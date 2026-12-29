/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { lazy, Suspense, useState, type ComponentType } from 'react';

/**
 * A sheet or dialog that is downloaded the first time it opens (its `target` isn't null), so it stays
 * out of the console's first download. Once loaded it stays mounted, so closing it animates as usual.
 */
export function lazySheet<P extends { target: unknown }>(load: () => Promise<ComponentType<P>>): ComponentType<P> {
  const Sheet = lazy(() => load().then((component) => ({ default: component as ComponentType<any> })));
  return function LazySheet(props: P) {
    const [opened, setOpened] = useState(false);
    if (props.target !== null && !opened) setOpened(true);
    if (!opened) return null;
    return (
      <Suspense fallback={null}>
        <Sheet {...props} />
      </Suspense>
    );
  };
}

/** Like lazySheet, for a dialog with an `open` prop: downloaded the first time it opens, then kept mounted. */
export function lazyDialog<P extends { open: boolean }>(load: () => Promise<ComponentType<P>>): ComponentType<P> {
  const Dialog = lazy(() => load().then((component) => ({ default: component as ComponentType<any> })));
  return function LazyDialog(props: P) {
    const [opened, setOpened] = useState(false);
    if (props.open && !opened) setOpened(true);
    if (!opened) return null;
    return (
      <Suspense fallback={null}>
        <Dialog {...props} />
      </Suspense>
    );
  };
}

/**
 * Like lazySheet, for anything with its own way of saying it is open (CWBA-1058): downloaded the first time `isOpen`
 * says so, then kept mounted.
 */
export function lazyOn<P extends object>(load: () => Promise<ComponentType<P>>, isOpen: (props: P) => boolean): ComponentType<P> {
  const Component = lazy(() => load().then((component) => ({ default: component as ComponentType<any> })));
  return function LazyOn(props: P) {
    const [opened, setOpened] = useState(false);
    if (isOpen(props) && !opened) setOpened(true);
    if (!opened) return null;
    return (
      <Suspense fallback={null}>
        <Component {...props} />
      </Suspense>
    );
  };
}

