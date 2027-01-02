/* SPDX-FileCopyrightText: 2027 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { lazyRouteComponent } from '@tanstack/react-router';

/*
 * CWBA-1520: the Files page and the content page are downloaded when first needed, not with the console's first
 * screen (quality/budgets.json holds the size). The Files page is fetched in the browser's idle time once Home has
 * been drawn, and when a link to it is hovered (the router's `defaultPreload: 'intent'`), so the first click on Files
 * finds it loaded on a normal connection.
 */
export const loadFilesPage = () => import('../features/files/FilesPage');
export const loadContentPage = () => import('../features/viewer/ContentPage');

export const FilesPage = lazyRouteComponent(loadFilesPage, 'FilesPage');
export const ContentPage = lazyRouteComponent(loadContentPage, 'ContentPage');

/** Runs `run` when the browser is idle; a timer stands in where there is no requestIdleCallback (Safari). */
function whenIdle(run: () => void) {
  if (typeof requestIdleCallback === 'function') requestIdleCallback(run);
  else setTimeout(run, 2000);
}

/**
 * Starts the downloads when the browser is idle. One that fails is ignored: the page is fetched again when it is
 * opened, and the router shows its own error then.
 */
export function prefetchWhenIdle(loaders: ReadonlyArray<() => Promise<unknown>> = [loadFilesPage], schedule: (run: () => void) => void = whenIdle) {
  schedule(() => {
    for (const load of loaders) load().catch(() => {});
  });
}
