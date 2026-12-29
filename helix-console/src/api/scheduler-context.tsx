/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { createContext, useContext, type ReactNode } from 'react';
import { useQuery } from '@tanstack/react-query';
import { loadTexts } from '../i18n';
import { httpSchedulerSource, type SchedulerSource } from './scheduler';

const SchedulerSourceContext = createContext<SchedulerSource>(httpSchedulerSource);

export function SchedulerSourceProvider({ source, children }: { source: SchedulerSource; children: ReactNode }) {
  return <SchedulerSourceContext.Provider value={source}>{children}</SchedulerSourceContext.Provider>;
}

export const schedulerKeys = {
  all: ['scheduler'] as const,
  jobs: ['scheduler', 'jobs'] as const,
  status: ['scheduler', 'status'] as const,
  blockouts: ['scheduler', 'blockouts'] as const,
};

export function useSchedulerSource(): SchedulerSource {
  return useContext(SchedulerSourceContext);
}

/** `enabled`: false to not ask at all (e.g. for a user who can't schedule). */
export function useJobs(enabled = true) {
  const source = useSchedulerSource();
  // Next-run times move as jobs fire, so keep the list fresh while it is on screen.
  return useQuery({ queryKey: schedulerKeys.jobs, queryFn: async ({ signal }) => (await loadTexts('schedules'), source.listJobs(signal)), refetchInterval: 60_000, enabled });
}

export function useSchedulerStatus() {
  const source = useSchedulerSource();
  return useQuery({ queryKey: schedulerKeys.status, queryFn: ({ signal }) => source.status(signal) });
}

/** Blockout times. Only administrators may list them; for anyone else the query errors (no retry). */
export function useBlockouts(enabled = true) {
  const source = useSchedulerSource();
  return useQuery({ queryKey: schedulerKeys.blockouts, queryFn: async ({ signal }) => (await loadTexts('schedules'), source.listBlockouts(signal)), enabled, retry: false, staleTime: 30_000 });
}
