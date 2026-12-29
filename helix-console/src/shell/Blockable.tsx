/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import type { ReactNode } from 'react';
import { cn } from '@helix/ui';
import { useConsoleBlocked } from '../compat/plugin-modal';

/**
 * Console chrome that a plugin's open dialog blocks (CWBA-829): dimmed like a dialog's backdrop and
 * inert, so neither the pointer nor the keyboard reaches it. Clicking the dimmed part does nothing;
 * the plugin's dialog closes only from the dialog, as with the classic console's glass pane.
 */
export function Blockable({ children, className }: { children: ReactNode; className?: string }) {
  const blocked = useConsoleBlocked();
  return (
    <div className={cn('relative', className)} inert={blocked} data-blocked={blocked || undefined}>
      {children}
      {blocked && <div aria-hidden="true" data-testid="console-dim" className="absolute inset-0 z-30 bg-[rgb(15_18_48/0.45)]" />}
    </div>
  );
}
