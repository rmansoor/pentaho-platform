import { lazySheet } from '../../shell/lazy-sheet';

/** The connection sheet for New › Database connection, loaded when it first opens. */
export const LazyConnectionSheet = lazySheet(() => import('./ConnectionSheet').then((m) => m.ConnectionSheet));
