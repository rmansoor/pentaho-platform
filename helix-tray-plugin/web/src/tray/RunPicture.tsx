import { useMemo } from 'react';
import { DIAGRAM_LABELS_DE, DIAGRAM_LABELS_EN, RunDiagram, type DiagramBadge, type DiagramNode } from '@helix/diagram';
import '@helix/diagram/diagram.css';
import type { RunDetails, RunPart, RunState } from '../api/tray';
import { currentLanguage, t } from '../i18n';
import { span } from './format';

const keyOf = (p: RunPart) => `${p.copy}:${p.name}`;
/** What hasn't started has no badge. */
const BADGE: Record<RunState, DiagramBadge['state'] | null> = { waiting: null, running: 'running', paused: 'paused', finished: 'done', failed: 'error', stopped: 'stopped' };

interface RunPictureProps {
  name: string;
  details: RunDetails;
  now: number;
  onOpen: (part: RunPart) => void;
}

/** A run as its author drew it, with what each step or entry is doing. Loaded on its own (React Flow is large): see RunDetails. */
export default function RunPicture({ name, details, now, onOpen }: RunPictureProps) {
  const { layout, steps, entries } = details;
  const nodes = useMemo<DiagramNode[]>(() => {
    const byStep = new Map(steps?.map((s) => [s.name, s]));
    const byEntry = new Map(entries?.map((e) => [keyOf(e), e]));
    return (layout?.nodes ?? []).map((n) => {
      const step = byStep.get(n.name);
      const entry = byEntry.get(keyOf(n));
      const state = BADGE[(step ?? entry)?.state ?? 'waiting'];
      const badge: DiagramBadge | undefined = state
        ? { state, ...(step ? { written: step.written } : { took: span(entry!.ms ?? now - Date.parse(entry!.started)) }) }
        : undefined;
      return { key: keyOf(n), name: n.name, type: n.type ?? '', category: n.category, x: n.x, y: n.y, copies: n.copies, pluginMissing: n.missing, badge, opens: !!entry?.opens };
    });
  }, [layout, steps, entries, now]);
  const hops = useMemo(
    () =>
      (layout?.hops ?? []).map((h, i) => ({
        key: String(i),
        from: keyOf({ name: h.from, copy: h.fromCopy }),
        to: keyOf({ name: h.to, copy: h.toCopy }),
        kind: h.kind,
        enabled: h.enabled,
      })),
    [layout],
  );
  const notes = useMemo(() => (layout?.notes ?? []).map((n, i) => ({ key: String(i), ...n, width: Math.max(n.width, 40), height: Math.max(n.height, 24) })), [layout]);

  const own = currentLanguage() === 'de' ? DIAGRAM_LABELS_DE : DIAGRAM_LABELS_EN;
  // Kettle doesn't say whether an entry went through or was cut short when its job was stopped.
  const labels = details.kind === 'job' && details.state === 'stopped'
    ? { ...own, badge: (b: DiagramBadge) => (b.state === 'stopped' ? [t('tray.details.endedByStop'), b.took].filter(Boolean).join(', ') : own.badge(b)) }
    : own;

  return (
    <RunDiagram
      nodes={nodes}
      hops={hops}
      notes={notes}
      label={t('tray.details.diagramOf', { name })}
      labels={labels}
      onOpen={(node) => {
        const at = node.key.indexOf(':');
        onOpen({ copy: Number(node.key.slice(0, at)), name: node.key.slice(at + 1) });
      }}
    />
  );
}
