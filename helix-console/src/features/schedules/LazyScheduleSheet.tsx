import { lazy, Suspense, useState } from 'react';
import type { ScheduleSheetProps } from './ScheduleSheet';

const ScheduleSheet = lazy(() => import('./ScheduleSheet').then((m) => ({ default: m.ScheduleSheet })));

/**
 * The schedule sheet, downloaded the first time it opens. Files, the viewer and the plugin bridge
 * show it rarely, so it stays out of the console's first download. Once loaded it stays mounted,
 * so closing it animates as usual.
 */
export function LazyScheduleSheet(props: ScheduleSheetProps) {
  const [opened, setOpened] = useState(false);
  if (props.target !== null && !opened) setOpened(true);
  if (!opened) return null;
  return (
    <Suspense fallback={null}>
      <ScheduleSheet {...props} />
    </Suspense>
  );
}
