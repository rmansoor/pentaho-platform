/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import type { ReactNode } from 'react';

export type RunState = 'running' | 'paused' | 'done' | 'stopped' | 'error';
/** What a step or entry is doing in the run shown. */
export interface DiagramBadge {
  state: RunState;
  /** Rows written. Leave it out for what writes none, such as a job's entry. */
  written?: number;
  /** How long it took, or has been running, as shown: "28 s". Shown instead of the rows. */
  took?: string;
}
/** What a check said about a step: its worst remark. */
export interface DiagramMark {
  type: 'error' | 'warning';
  text: string;
}

export interface DiagramNode {
  /** Unique in the diagram. Not the name: a job can hold the same entry more than once. */
  key: string;
  name: string;
  /** Kettle's type id, e.g. TableInput. */
  type: string;
  /** The category as shown, e.g. "Input". */
  category?: string;
  x: number;
  y: number;
  copies?: number;
  /** An image address or an element. Without one, a generic icon by category is drawn. */
  icon?: string | ReactNode;
  /** The plugin for this type isn't installed where the run was read. */
  pluginMissing?: boolean;
  badge?: DiagramBadge;
  mark?: DiagramMark;
  tooltip?: string;
  /** False: not a button, though the diagram has `onOpen`. */
  opens?: boolean;
}

export type HopKind = 'normal' | 'error' | 'success' | 'failure' | 'unconditional';
export interface DiagramHop {
  key: string;
  /** Keys of the two nodes. */
  from: string;
  to: string;
  kind: HopKind;
  enabled: boolean;
}

export interface DiagramNote {
  key: string;
  text: string;
  x: number;
  y: number;
  width?: number;
  height?: number;
}
