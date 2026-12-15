import { lazySheet } from '../../shell/lazy-sheet';

/** The Run in background sheet, loaded when it first opens, as LazyScheduleSheet is. */
export const LazyRunInBackgroundDialog = lazySheet(() => import('./RunInBackgroundDialog').then((m) => m.RunInBackgroundDialog));
