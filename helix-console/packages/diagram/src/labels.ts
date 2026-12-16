import type { DiagramNode, HopKind, RunState } from './types';

/** Every text the diagram shows or reads out. The package has no translation library of its own. */
export interface DiagramLabels {
  hop: Record<HopKind, string>;
  hopDisabled: string;
  pluginMissing: string;
  copies: (n: number) => string;
  badge: (state: RunState, written: number) => string;
  mark: (type: 'error' | 'warning', text: string) => string;
  open: (node: DiagramNode) => string;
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
  badge: (state, written) =>
    `${{ running: 'Running', done: 'Finished', stopped: 'Stopped', error: 'Failed' }[state]}, ${written.toLocaleString('en')} ${written === 1 ? 'row' : 'rows'} written`,
  mark: (type, text) => `${type === 'error' ? 'Error' : 'Warning'}: ${text}`,
  open: (node) => `Open ${node.name}`,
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
  badge: (state, written) =>
    `${{ running: 'Läuft', done: 'Beendet', stopped: 'Gestoppt', error: 'Fehlgeschlagen' }[state]}, ${written.toLocaleString('de')} ${written === 1 ? 'Zeile' : 'Zeilen'} geschrieben`,
  mark: (type, text) => `${type === 'error' ? 'Fehler' : 'Warnung'}: ${text}`,
  open: (node) => `${node.name} öffnen`,
  zoomIn: 'Vergrößern',
  zoomOut: 'Verkleinern',
  fit: 'Alles zeigen',
  controls: 'Ansicht',
  showCompact: 'Schritte kompakt zeigen',
  showCards: 'Schritte als Karten zeigen',
};
