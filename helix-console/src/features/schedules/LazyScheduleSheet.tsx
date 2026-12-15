import { lazySheet } from '../../shell/lazy-sheet';

/** The schedule sheet. Files, the viewer and the plugin bridge show it rarely, so it loads when it first opens. */
export const LazyScheduleSheet = lazySheet(() => import('./ScheduleSheet').then((m) => m.ScheduleSheet));
