/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { create } from 'zustand';

/**
 * Whether the server answers (CWBA-42, SYS-S4). The HTTP layer reports every call: no response or a
 * gateway error (502, 503, 504) marks the server unreachable; any other answer marks it back. The shell
 * shows a banner while it is unreachable.
 */
export const useServerStatus = create<{ unreachable: boolean; since: number | null }>(() => ({ unreachable: false, since: null }));

export function reportUnreachable() {
  if (!useServerStatus.getState().unreachable) useServerStatus.setState({ unreachable: true, since: Date.now() });
}

export function reportReachable() {
  if (useServerStatus.getState().unreachable) useServerStatus.setState({ unreachable: false, since: null });
}
