/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import type { ReactNode } from 'react';

/** Labelled values in two columns, or more where there is room; a missing value shows as a dash. */
export function Figures({ items, wide = false }: { items: Array<[string, ReactNode | undefined]>; wide?: boolean }) {
  return (
    <dl className={wide ? 'm-0 grid grid-cols-2 gap-x-6 gap-y-3 sm:grid-cols-4' : 'm-0 grid grid-cols-2 gap-x-6 gap-y-3'}>
      {items.map(([label, value]) => (
        <div key={label} className="min-w-0">
          <dt className="text-[12.5px] font-semibold text-fg-muted">{label}</dt>
          <dd className="m-0 break-words tabular-nums">{value ?? '—'}</dd>
        </div>
      ))}
    </dl>
  );
}
