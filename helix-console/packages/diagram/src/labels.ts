/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import type { DiagramBadge, DiagramNode, HopKind } from './types';

/** Every text the diagram shows or reads out. The package has no translation library of its own. */
export interface DiagramLabels {
  hop: Record<HopKind, string>;
  hopDisabled: string;
  pluginMissing: string;
  copies: (n: number) => string;
  badge: (badge: DiagramBadge) => string;
  mark: (type: 'error' | 'warning', text: string) => string;
  open: (node: DiagramNode) => string;
  /** A node that doesn't open, as a button that chooses it. */
  select: (node: DiagramNode) => string;
  zoomIn: string;
  zoomOut: string;
  fit: string;
  controls: string;
  /** The button that changes how big steps are drawn. */
  showCompact: string;
  showCards: string;
}

export const DIAGRAM_LABELS_EN: DiagramLabels = {
  hop: { normal: '', error: 'Error', success: 'On success', failure: 'On failure', unconditional: 'Always' },
  hopDisabled: 'Disabled',
  pluginMissing: 'Missing plugin',
  copies: (n) => `${n} copies run in parallel`,
  badge: ({ state, written, took }) =>
    [
      { running: 'Running', paused: 'Paused', done: 'Finished', stopped: 'Stopped', error: 'Failed' }[state],
      took ?? (written !== undefined && `${written.toLocaleString('en')} ${written === 1 ? 'row' : 'rows'} written`),
    ]
      .filter(Boolean)
      .join(', '),
  mark: (type, text) => `${type === 'error' ? 'Error' : 'Warning'}: ${text}`,
  open: (node) => `Open ${node.name}`,
  select: (node) => `Choose ${node.name}`,
  zoomIn: 'Zoom in',
  zoomOut: 'Zoom out',
  fit: 'Show everything',
  controls: 'View',
  showCompact: 'Show steps compact',
  showCards: 'Show steps as cards',
};

export const DIAGRAM_LABELS_DE: DiagramLabels = {
  hop: { normal: '', error: 'Fehler', success: 'Bei Erfolg', failure: 'Bei Fehler', unconditional: 'Immer' },
  hopDisabled: 'Deaktiviert',
  pluginMissing: 'Plugin fehlt',
  copies: (n) => `${n} Kopien laufen parallel`,
  badge: ({ state, written, took }) =>
    [
      { running: 'Läuft', paused: 'Pausiert', done: 'Beendet', stopped: 'Gestoppt', error: 'Fehlgeschlagen' }[state],
      took ?? (written !== undefined && `${written.toLocaleString('de')} ${written === 1 ? 'Zeile' : 'Zeilen'} geschrieben`),
    ]
      .filter(Boolean)
      .join(', '),
  mark: (type, text) => `${type === 'error' ? 'Fehler' : 'Warnung'}: ${text}`,
  open: (node) => `${node.name} öffnen`,
  select: (node) => `${node.name} auswählen`,
  zoomIn: 'Vergrößern',
  zoomOut: 'Verkleinern',
  fit: 'Alles zeigen',
  controls: 'Ansicht',
  showCompact: 'Schritte kompakt zeigen',
  showCards: 'Schritte als Karten zeigen',
};
