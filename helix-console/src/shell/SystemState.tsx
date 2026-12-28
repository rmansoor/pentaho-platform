/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import type { ReactNode } from 'react';
import type { LucideIcon } from 'lucide-react';

/**
 * A whole-area message (CWBA-42): not found, no permission, an area that failed. One look for all of them,
 * with what to do next.
 */
export function SystemState({ icon: Icon, title, children, actions }: { icon: LucideIcon; title: string; children?: ReactNode; actions?: ReactNode }) {
  return (
    <section aria-labelledby="system-state-title" className="mx-auto flex max-w-[560px] flex-col items-center gap-4 px-6 py-16 text-center">
      <span aria-hidden="true" className="grid size-14 place-items-center rounded-full bg-accent-soft text-accent">
        <Icon size={26} />
      </span>
      <h1 id="system-state-title" className="m-0 text-[22px] font-extrabold tracking-[-0.02em]">
        {title}
      </h1>
      {children && <div className="m-0 text-fg-muted">{children}</div>}
      {actions && <div className="flex flex-wrap justify-center gap-2">{actions}</div>}
    </section>
  );
}
