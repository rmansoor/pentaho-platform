/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useSyncExternalStore } from 'react';

/*
 * What is open on the page, kept in the address after the "#", so it survives a reload, can be shared, and the
 * browser's Back button works. The Helix Console mirrors it into its own address (/admin?tab=...&at=...).
 *
 *   #/workers/<worker>                 a worker
 *   #/workers/<worker>/runs/<run>      one of its runs, opened from the worker: Back returns to the worker
 *   #/runs/<worker>/<run>              a run opened from the run history
 *
 * Only ids go in: never a worker's network address.
 */
export interface Place {
  /** The worker whose panel is open, also while one of its runs is open over it. */
  workerId: string | null;
  run: { workerId: string; carteId: string } | null;
}

const NOWHERE: Place = { workerId: null, run: null };
/** The ids the server's proxy accepts. Anything else in an address opens nothing. */
const ID = /^[A-Za-z0-9][A-Za-z0-9._-]{0,127}$/;

export function parsePlace(hash: string): Place {
  const parts = hash.replace(/^#?\/?/, '').split('/');
  const ids = (...values: Array<string | undefined>) => values.every((v) => v !== undefined && ID.test(v));
  if (parts[0] === 'workers' && ids(parts[1])) {
    const workerId = parts[1]!;
    if (parts.length === 2) return { workerId, run: null };
    if (parts.length === 4 && parts[2] === 'runs' && ids(parts[3])) return { workerId, run: { workerId, carteId: parts[3]! } };
  }
  if (parts[0] === 'runs' && parts.length === 3 && ids(parts[1], parts[2])) return { workerId: null, run: { workerId: parts[1]!, carteId: parts[2]! } };
  return NOWHERE;
}

export function formatPlace({ workerId, run }: Place): string {
  if (run) return workerId ? `#/workers/${workerId}/runs/${run.carteId}` : `#/runs/${run.workerId}/${run.carteId}`;
  return workerId ? `#/workers/${workerId}` : '#/';
}

/** Opens a place, as a new step in the browser's history. */
export function goTo(place: Partial<Place>) {
  window.location.hash = formatPlace({ ...NOWHERE, ...place });
}

const subscribe = (listener: () => void) => {
  window.addEventListener('hashchange', listener);
  return () => window.removeEventListener('hashchange', listener);
};

export function usePlace(): Place {
  return parsePlace(useSyncExternalStore(subscribe, () => window.location.hash));
}
