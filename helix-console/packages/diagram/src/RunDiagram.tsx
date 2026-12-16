import {
  Background,
  BaseEdge,
  Controls,
  EdgeLabelRenderer,
  Handle,
  Position,
  ReactFlow,
  ReactFlowProvider,
  getBezierPath,
  useReactFlow,
  type Edge,
  type EdgeProps,
  type Node,
  type NodeProps,
} from '@xyflow/react';
import '@xyflow/react/dist/style.css';
import { ArrowDownToLine, ArrowUpFromLine, Box, Boxes, Code, Database, GitBranch, GitMerge, Search, Shuffle, type LucideIcon } from 'lucide-react';
import { createContext, memo, useContext, useEffect, useId, useMemo } from 'react';
import { HOP_COLOR, HOP_OFF } from './hops';
import { DIAGRAM_LABELS_EN, type DiagramLabels } from './labels';
import type { DiagramBadge, DiagramHop, DiagramNode, DiagramNote, HopKind } from './types';

const WIDTH = 176;
const HEIGHT = 54;
const NOTE = { width: 160, height: 60 };

/** Kettle's categories, by their English names. Its own step artwork is under its own licence and not in this package. */
const CATEGORY_ICON: Record<string, LucideIcon> = {
  input: ArrowDownToLine,
  output: ArrowUpFromLine,
  transform: Shuffle,
  flow: GitBranch,
  conditions: GitBranch,
  joins: GitMerge,
  lookup: Search,
  scripting: Code,
  'big data': Database,
  'bulk loading': Database,
};

interface Shared {
  labels: DiagramLabels;
  onOpen?: (node: DiagramNode) => void;
  arrows: string;
}
const SharedContext = createContext<Shared>({ labels: DIAGRAM_LABELS_EN, arrows: '' });

type StepNodeType = Node<{ node: DiagramNode; focused: boolean }, 'step'>;
type NoteNodeType = Node<{ text: string }, 'note'>;
type HopEdgeType = Edge<{ kind: HopKind; enabled: boolean }, 'hop'>;

function badgeText({ state, written }: DiagramBadge): string {
  if (state === 'error') return '!';
  if (state === 'done' && written === 0) return '✓';
  if (written > 999_999) return `${Math.floor(written / 1_000_000)}M`;
  return written > 999 ? `${Math.floor(written / 1000)}k` : String(written);
}

function StepIcon({ node }: { node: DiagramNode }) {
  if (node.pluginMissing) return <Boxes className="hxd-icon" aria-hidden="true" />;
  if (typeof node.icon === 'string') return <img className="hxd-icon" src={node.icon} alt="" />;
  if (node.icon) return <span className="hxd-icon">{node.icon}</span>;
  const Icon = CATEGORY_ICON[node.category?.toLowerCase() ?? ''] ?? Box;
  return <Icon className="hxd-icon" aria-hidden="true" />;
}

const StepNode = memo(function StepNode({ data: { node, focused } }: NodeProps<StepNodeType>) {
  const { labels, onOpen } = useContext(SharedContext);
  const { badge, mark, copies = 1 } = node;
  const category = node.pluginMissing ? labels.pluginMissing : node.category;
  // One sentence for a screen reader, instead of "!" and "12k" read on their own.
  const spoken = [node.name, category, copies > 1 && labels.copies(copies), badge && labels.badge(badge.state, badge.written), mark && labels.mark(mark.type, mark.text)]
    .filter(Boolean)
    .join(', ');
  const look = {
    className: 'hxd-node',
    title: node.tooltip ?? `${node.name} (${node.type})`,
    'data-tone': badge?.state === 'error' ? 'error' : mark?.type,
    'data-missing': node.pluginMissing || undefined,
    'data-focus': focused || undefined,
  };
  const inside = (
    <>
      <StepIcon node={node} />
      <span className="hxd-texts">
        <span className="hxd-name" style={{ display: 'block' }}>
          {node.name}
        </span>
        {category && (
          <span className="hxd-category" style={{ display: 'block' }}>
            {category}
          </span>
        )}
      </span>
      {copies > 1 && (
        <span className="hxd-copies" title={labels.copies(copies)}>
          ×{copies}
        </span>
      )}
      {mark && (
        <span className="hxd-mark" data-type={mark.type} title={mark.text}>
          {mark.type === 'error' ? '×' : '!'}
        </span>
      )}
      {badge && (
        <span className="hxd-badge" data-state={badge.state} title={labels.badge(badge.state, badge.written)}>
          {badgeText(badge)}
        </span>
      )}
    </>
  );
  return (
    <>
      <Handle type="target" position={Position.Left} isConnectable={false} />
      {onOpen ? (
        <button type="button" {...look} aria-label={`${labels.open(node)}: ${spoken}`} onClick={() => onOpen(node)}>
          {inside}
        </button>
      ) : (
        <div role="img" {...look} aria-label={spoken}>
          {inside}
        </div>
      )}
      <Handle type="source" position={Position.Right} isConnectable={false} />
    </>
  );
});

const NoteNode = memo(function NoteNode({ data }: NodeProps<NoteNodeType>) {
  return <div className="hxd-note">{data.text}</div>;
});

function HopEdge(p: EdgeProps<HopEdgeType>) {
  const { labels, arrows } = useContext(SharedContext);
  const [path, x, y] = getBezierPath(p);
  const { kind, enabled } = p.data!;
  const color = enabled ? HOP_COLOR[kind] : HOP_OFF;
  const text = enabled ? labels.hop[kind] : labels.hopDisabled;
  return (
    <>
      <BaseEdge
        id={p.id}
        path={path}
        markerEnd={`url(#${arrows}-${enabled ? kind : 'off'})`}
        style={{ stroke: color, strokeWidth: 2, strokeDasharray: !enabled || kind === 'error' ? '6 4' : undefined }}
      />
      {text && (
        <EdgeLabelRenderer>
          <div className="hxd-hop-label" style={{ transform: `translate(-50%, -50%) translate(${x}px, ${y}px)`, color: enabled ? color : 'var(--hxd-muted)' }}>
            {text}
          </div>
        </EdgeLabelRenderer>
      )}
    </>
  );
}

const nodeTypes = { step: StepNode, note: NoteNode };
const edgeTypes = { hop: HopEdge };

/** Arrowheads of our own: each takes its colour from the stylesheet, so it follows light and dark. */
function Arrows({ id }: { id: string }) {
  return (
    <svg className="hxd-arrows" aria-hidden="true">
      <defs>
        {Object.entries({ ...HOP_COLOR, off: HOP_OFF }).map(([kind, color]) => (
          <marker key={kind} id={`${id}-${kind}`} viewBox="0 0 10 10" refX="9" refY="5" markerWidth="12" markerHeight="12" markerUnits="userSpaceOnUse" orient="auto">
            <path d="M0 0 10 5 0 10z" style={{ fill: color }} />
          </marker>
        ))}
      </defs>
    </svg>
  );
}

/** Brings one step into view; a new `at` repeats the request. */
function Focus({ target }: { target?: { x: number; y: number; at: number } }) {
  const flow = useReactFlow();
  useEffect(() => {
    if (target) void flow.setCenter(target.x + WIDTH / 2, target.y + HEIGHT / 2, { zoom: Math.max(flow.getZoom(), 1) });
    // Only a new request moves the picture, not each new set of figures.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [target?.x, target?.y, target?.at]);
  return null;
}

export interface RunDiagramProps {
  nodes: DiagramNode[];
  hops: DiagramHop[];
  notes?: DiagramNote[];
  /** Says what the picture shows, e.g. "Diagram of load_dw". */
  label: string;
  labels?: DiagramLabels;
  /** Centres one node and outlines it; `at` makes a repeat request a new one. */
  focus?: { key: string; at: number };
  /** Makes every node a button. */
  onOpen?: (node: DiagramNode) => void;
}

/**
 * A transformation or job as a picture: nothing in it can be moved, joined or changed, and it asks no server anything.
 * It fills its parent, which needs a height. Give it a new `key` for another file, so the picture is fitted again.
 */
export function RunDiagram({ nodes, hops, notes = [], label, labels = DIAGRAM_LABELS_EN, focus, onOpen }: RunDiagramProps) {
  const arrows = `hxd${useId().replace(/[^a-zA-Z0-9_-]/g, '')}`;
  const shared = useMemo(() => ({ labels, onOpen, arrows }), [labels, onOpen, arrows]);
  const flowNodes = useMemo<(StepNodeType | NoteNodeType)[]>(
    () => [
      ...notes.map((n): NoteNodeType => ({
        id: `note:${n.key}`,
        type: 'note',
        position: { x: n.x, y: n.y },
        width: n.width ?? NOTE.width,
        height: n.height ?? NOTE.height,
        zIndex: -1,
        data: { text: n.text },
      })),
      ...nodes.map((node): StepNodeType => ({
        id: node.key,
        type: 'step',
        position: { x: node.x, y: node.y },
        // Known before the browser has measured them, so hops are there at once.
        initialWidth: WIDTH,
        initialHeight: HEIGHT,
        handles: [
          { type: 'target', position: Position.Left, x: 0, y: HEIGHT / 2, width: 1, height: 1 },
          { type: 'source', position: Position.Right, x: WIDTH, y: HEIGHT / 2, width: 1, height: 1 },
        ],
        data: { node, focused: focus?.key === node.key },
      })),
    ],
    [nodes, notes, focus?.key],
  );
  const edges = useMemo<HopEdgeType[]>(() => {
    const known = new Set(nodes.map((n) => n.key));
    return hops
      .filter((h) => known.has(h.from) && known.has(h.to))
      .map((h) => ({ id: h.key, source: h.from, target: h.to, type: 'hop', data: { kind: h.kind, enabled: h.enabled } }));
  }, [hops, nodes]);
  const target = focus && nodes.find((n) => n.key === focus.key);

  return (
    <SharedContext value={shared}>
      <div role="group" aria-label={label} className="hxd">
        <Arrows id={arrows} />
        <ReactFlowProvider>
          <ReactFlow
            nodes={flowNodes}
            edges={edges}
            nodeTypes={nodeTypes}
            edgeTypes={edgeTypes}
            fitView
            fitViewOptions={{ padding: 0.15, maxZoom: 1.2 }}
            minZoom={0.1}
            maxZoom={2.5}
            nodesDraggable={false}
            nodesConnectable={false}
            nodesFocusable={false}
            edgesFocusable={false}
            elementsSelectable={false}
            deleteKeyCode={null}
            // The wheel scrolls the page around the picture; the buttons zoom.
            zoomOnScroll={false}
            preventScrolling={false}
            zoomOnDoubleClick={false}
            proOptions={{ hideAttribution: true }}
            ariaLabelConfig={{
              'controls.ariaLabel': labels.controls,
              'controls.zoomIn.ariaLabel': labels.zoomIn,
              'controls.zoomOut.ariaLabel': labels.zoomOut,
              'controls.fitView.ariaLabel': labels.fit,
            }}
          >
            <Background gap={16} size={1} />
            <Controls showInteractive={false} position="bottom-left" />
            <Focus target={target && { x: target.x, y: target.y, at: focus!.at }} />
          </ReactFlow>
        </ReactFlowProvider>
      </div>
    </SharedContext>
  );
}
