/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { memo, useEffect, useLayoutEffect, useMemo, useRef, useState, type KeyboardEvent, type MouseEvent, type ReactNode, type RefObject } from 'react';
import { ArrowDown, ArrowUp } from 'lucide-react';
import { cn } from '@helix/ui';
import type { RepoItem } from '../../api/repo';
import type { Column, Sort } from './sorting';
import { DRAG_TYPE, useDragged } from './drag';
import { t } from '../../i18n';

export interface Selection {
  selected: ReadonlySet<string>;
  anchor: string | null;
}

export interface FileTableProps {
  label: string;
  columns: readonly Column[];
  items: RepoItem[];
  sort: Sort;
  onSort: (column: Column) => void;
  selection: Selection;
  /** Called with the new selection (item ids) after a click or key press. */
  onSelectionChange: (selection: { selected: Set<string>; anchor: string | null }) => void;
  onOpen?: (item: RepoItem) => void;
  /** Delete key on a selected row. */
  onDelete?: () => void;
  /** F2 on a row (CWBA-24). */
  onRename?: (item: RepoItem) => void;
  /** Ctrl/⌘+X, C and V on a row. */
  onCut?: () => void;
  onCopy?: () => void;
  onPaste?: () => void;
  /** Right-click, Shift+F10 or the Menu key on a row: open the context menu there. */
  onContextMenu?: (item: RepoItem, at: { x: number; y: number }) => void;
  /**
   * Each row's action menu (⋮), in a last column. `tabbable`: the row that holds the table's tab
   * stop; only its button is in the tab order. (Shift+F10 and the Menu key open the context menu.)
   */
  rowMenu?: (item: RepoItem, tabbable: boolean) => ReactNode;
  /** A row being renamed: its name cell shows `editor` instead. */
  renaming?: { id: string; editor: ReactNode };
  /** FIL-03: rows can be dragged onto a folder in the tree (the selection, or the row dragged). */
  draggable?: boolean;
}

/** From this many rows on, only the rows in view (and a few around them) are drawn. */
export const WINDOW_FROM = 300;
/** Rows drawn above and below the ones in view, so a fast scroll doesn't show blank space first. */
const OVERSCAN = 12;
/** A row's height until one is measured: 30 px icon, 2 × 10 px padding, 1 px border. */
const ROW_GUESS = 51;

/**
 * The element that scrolls the table: the nearest ancestor that scrolls vertically, else the page. It must be
 * taller inside than out: `overflow-x: auto` (a wide table's wrapper) makes `overflow-y` compute to auto too.
 */
function scrollParent(el: HTMLElement | null): HTMLElement {
  for (let p = el?.parentElement; p; p = p.parentElement) {
    if (/(auto|scroll)/.test(getComputedStyle(p).overflowY) && p.scrollHeight > p.clientHeight + 1) return p;
  }
  return document.scrollingElement as HTMLElement;
}

/**
 * Which rows to draw (CWBA-705): all of them for a short list, else a window around the rows in view. The rows
 * have one height, measured from the first one drawn, so the window follows from the scroll position alone;
 * spacers above and below keep the scroll height of the whole list. The window follows every scroll, but only
 * the rows that come into view are drawn (RowSlot), a few a frame.
 */
function useRowWindow(count: number, bodyRef: RefObject<HTMLDivElement | null>) {
  const on = count >= WINDOW_FROM;
  const [win, setWin] = useState({ first: 0, last: 2 * OVERSCAN + 20 });
  const rowHeight = useRef(ROW_GUESS);
  const viewHeight = useRef(800);
  const scroller = useRef<HTMLElement | null>(null);

  useLayoutEffect(() => {
    if (!on) return;
    const body = bodyRef.current;
    const el = scrollParent(body);
    scroller.current = el;
    const page = el === document.scrollingElement;
    let frame = 0;
    const measure = () => {
      frame = 0;
      if (!body) return;
      const row = body.querySelector<HTMLElement>('[role="row"]');
      if (row && row.offsetHeight > 0) rowHeight.current = row.offsetHeight;
      const h = rowHeight.current;
      viewHeight.current = page ? window.innerHeight : el.clientHeight;
      // where the view starts, counted from the first row
      const top = (page ? 0 : el.getBoundingClientRect().top) - body.getBoundingClientRect().top;
      const from = Math.max(0, Math.floor(top / h));
      const to = Math.ceil((top + viewHeight.current) / h);
      const first = Math.max(0, from - OVERSCAN);
      const last = to + OVERSCAN;
      setWin((w) => (w.first === first && w.last === last ? w : { first, last }));
    };
    const later = () => {
      if (!frame) frame = requestAnimationFrame(measure);
    };
    measure();
    const target = page ? window : el;
    target.addEventListener('scroll', later, { passive: true });
    window.addEventListener('resize', later);
    return () => {
      target.removeEventListener('scroll', later);
      window.removeEventListener('resize', later);
      if (frame) cancelAnimationFrame(frame);
    };
  }, [on, bodyRef, count]);

  /** Draws the window around row `index` now, rather than after the scroll event that follows. */
  const showRow = (index: number) => {
    const half = Math.ceil(viewHeight.current / rowHeight.current / 2);
    setWin({ first: Math.max(0, index - half - OVERSCAN), last: index + half + OVERSCAN });
  };
  const height = rowHeight.current;
  if (!on) return { first: 0, last: count, rowHeight: height, scroller, showRow };
  const first = Math.min(win.first, Math.max(0, count - 1));
  return { first, last: Math.max(first + 1, Math.min(count, win.last)), rowHeight: height, scroller, showRow };
}

/** Keeps keys and clicks inside a row's menu or name editor from reaching the row's own handlers. */
const stop = (e: { stopPropagation: () => void }) => e.stopPropagation();

/**
 * Sortable item grid. Click selects; Ctrl/Cmd+click toggles; Shift+click selects a range.
 * Arrow keys move, Space toggles, Enter or double-click opens, Delete removes.
 */
export function FileTable({
  label,
  columns,
  items,
  sort,
  onSort,
  selection,
  onSelectionChange,
  onOpen,
  onDelete,
  onRename,
  onCut,
  onCopy,
  onPaste,
  onContextMenu,
  rowMenu,
  renaming,
  draggable,
}: FileTableProps) {
  const bodyRef = useRef<HTMLDivElement>(null);
  const { selected, anchor } = selection;
  const rows = useRowWindow(items.length, bodyRef);
  // a row to focus once it is drawn (the arrow keys can move past the rows in view)
  const [pendingFocus, setPendingFocus] = useState<number | null>(null);
  const template = { gridTemplateColumns: [...columns.map((c) => c.track), ...(rowMenu ? ['36px'] : [])].join(' ') };
  const select = (ids: Iterable<string>, nextAnchor: string | null) =>
    onSelectionChange({ selected: new Set(ids), anchor: nextAnchor });

  function range(toId: string): string[] {
    const from = anchor ? items.findIndex((i) => i.id === anchor) : -1;
    const to = items.findIndex((i) => i.id === toId);
    if (from < 0) return [toId];
    const [lo, hi] = from < to ? [from, to] : [to, from];
    return items.slice(lo, hi + 1).map((i) => i.id);
  }

  function toggle(id: string) {
    const next = new Set(selected);
    if (next.has(id)) next.delete(id);
    else next.add(id);
    select(next, id);
  }

  function onRowClick(e: MouseEvent, item: RepoItem) {
    if (e.shiftKey) select(range(item.id), anchor ?? item.id);
    else if (e.metaKey || e.ctrlKey) toggle(item.id);
    else select([item.id], item.id);
  }

  function focusRow(index: number) {
    const target = Math.max(0, Math.min(index, items.length - 1));
    const row = bodyRef.current?.querySelector<HTMLElement>(`[data-index="${target}"]`);
    if (row) {
      row.focus();
      return;
    }
    // not drawn: scroll it into view, and focus it once it is
    const el = rows.scroller.current;
    const body = bodyRef.current;
    if (el && body) {
      const page = el === document.scrollingElement;
      const bodyTop = body.getBoundingClientRect().top - (page ? 0 : el.getBoundingClientRect().top) + el.scrollTop;
      const viewHeight = page ? window.innerHeight : el.clientHeight;
      el.scrollTop = Math.max(0, bodyTop + target * rows.rowHeight - viewHeight / 2);
    }
    rows.showRow(target);
    setPendingFocus(target);
  }

  useEffect(() => {
    if (pendingFocus === null) return;
    const row = bodyRef.current?.querySelector<HTMLElement>(`[data-index="${pendingFocus}"]`);
    if (row) {
      row.focus();
      setPendingFocus(null);
    }
  });

  function onRowKeyDown(e: KeyboardEvent, item: RepoItem, index: number) {
    switch (e.key) {
      case 'ArrowDown':
      case 'ArrowUp':
      case 'Home':
      case 'End': {
        const nextIndex =
          e.key === 'Home' ? 0 : e.key === 'End' ? items.length - 1 : index + (e.key === 'ArrowDown' ? 1 : -1);
        const next = items[nextIndex];
        if (!next) return;
        if (e.shiftKey) select(range(next.id), anchor ?? item.id);
        else select([next.id], next.id);
        focusRow(nextIndex);
        break;
      }
      case ' ':
        toggle(item.id);
        break;
      case 'Enter':
        onOpen?.(item);
        break;
      case 'Delete':
      case 'Backspace':
        if (!onDelete) return;
        if (!selected.has(item.id)) select([item.id], item.id);
        onDelete();
        break;
      case 'F2':
        if (!onRename) return;
        select([item.id], item.id);
        onRename(item);
        break;
      case 'x':
      case 'c':
      case 'v': {
        if (!(e.metaKey || e.ctrlKey) || e.altKey || e.shiftKey) return;
        if (e.key !== 'v' && !selected.has(item.id)) select([item.id], item.id);
        const run = e.key === 'x' ? onCut : e.key === 'c' ? onCopy : onPaste;
        if (!run) return;
        run();
        break;
      }
      case 'ContextMenu':
        openMenu(item, e.currentTarget as HTMLElement);
        break;
      case 'F10':
        if (!e.shiftKey) return;
        openMenu(item, e.currentTarget as HTMLElement);
        break;
      case 'a':
        if (!(e.metaKey || e.ctrlKey)) return;
        select(
          items.map((i) => i.id),
          anchor,
        );
        break;
      case 'Escape':
        select([], null);
        break;
      default:
        return;
    }
    e.preventDefault();
  }

  function openMenu(item: RepoItem, row: HTMLElement, at?: { x: number; y: number }) {
    if (!onContextMenu) return;
    // Right-click on an unselected row acts on that row, as file managers do.
    if (!selected.has(item.id)) select([item.id], item.id);
    const box = row.getBoundingClientRect();
    onContextMenu(item, at ?? { x: box.left + 24, y: box.top + box.height });
  }

  // One tab stop: the anchor row, else the first; when that row isn't drawn, the first row that is.
  const shown = items.slice(rows.first, rows.last);
  // A new object whenever a prop changes, so every row redraws then; a scroll alone keeps it.
  const version = useMemo(
    () => ({}),
    [label, columns, items, sort, onSort, selection, onSelectionChange, onOpen, onDelete, onRename, onCut, onCopy, onPaste, onContextMenu, rowMenu, renaming, draggable],
  );
  const wanted = items.some((i) => i.id === anchor) ? anchor : items[0]?.id;
  const tabStop = shown.some((i) => i.id === wanted) ? wanted : shown[0]?.id;

  return (
    <div role="grid" aria-label={label} aria-multiselectable="true" aria-rowcount={items.length + 1} className="min-w-[560px]">
      <div role="rowgroup">
        <div role="row" aria-rowindex={1} className="grid gap-3 px-[18px] py-2.5" style={template}>
          {columns.map((col) => {
            const active = sort.key === col.key;
            return (
              <div
                key={col.key}
                role="columnheader"
                aria-sort={active ? (sort.dir === 'asc' ? 'ascending' : 'descending') : 'none'}
                className={cn(col.align === 'end' && 'text-right')}
              >
                <button
                  type="button"
                  onClick={() => onSort(col)}
                  className={cn(
                    '-mx-1 inline-flex items-center gap-1 rounded-[6px] px-1 py-0.5 text-[12.5px] font-semibold',
                    active ? 'text-fg' : 'text-fg-muted hover:text-fg',
                  )}
                >
                  {col.label}
                  {active &&
                    (sort.dir === 'asc' ? <ArrowUp size={13} aria-hidden="true" /> : <ArrowDown size={13} aria-hidden="true" />)}
                </button>
              </div>
            );
          })}
          {rowMenu && (
            <div role="columnheader">
              <span className="sr-only">{t('files.menu.actionsColumn')}</span>
            </div>
          )}
        </div>
      </div>

      <div role="rowgroup" ref={bodyRef}>
        {rows.first > 0 && <div aria-hidden="true" style={{ height: rows.first * rows.rowHeight }} />}
        {shown.map((item, i) => (
          <RowSlot key={item.id} item={item} index={rows.first + i} tabStop={item.id === tabStop} version={version} draw={drawRow} />
        ))}
        {rows.last < items.length && <div aria-hidden="true" style={{ height: (items.length - rows.last) * rows.rowHeight }} />}
      </div>
    </div>
  );

  function drawRow(item: RepoItem, index: number) {
    const isSelected = selected.has(item.id);
    return (
      <div
        role="row"
        data-index={index}
        aria-rowindex={index + 2}
        aria-selected={isSelected}
        tabIndex={item.id === tabStop ? 0 : -1}
        onClick={(e) => onRowClick(e, item)}
        onDoubleClick={() => onOpen?.(item)}
        draggable={draggable || undefined}
        onDragStart={(e) => {
          if (!draggable) return;
          const dragged = selected.has(item.id) ? items.filter((i) => selected.has(i.id)) : [item];
          useDragged.setState({ items: dragged });
          e.dataTransfer.setData(DRAG_TYPE, dragged.map((i) => i.path).join('\n'));
          e.dataTransfer.effectAllowed = 'copyMove';
        }}
        onDragEnd={() => useDragged.setState({ items: [] })}
        onContextMenu={(e) => {
          if (!onContextMenu) return;
          e.preventDefault();
          openMenu(item, e.currentTarget, { x: e.clientX, y: e.clientY });
        }}
        onKeyDown={(e) => onRowKeyDown(e, item, index)}
        style={template}
        className={cn(
          'group/row grid cursor-default items-center gap-3 border-t border-divider px-[18px] py-2.5 select-none',
          'focus-visible:-outline-offset-2',
          isSelected ? 'bg-accent-soft' : 'hover:bg-bg',
        )}
      >
        {columns.map((col, c) => (
          <div key={col.key} role="gridcell" className={cn('flex min-w-0', col.align === 'end' && 'justify-end')}>
            {c === 0 && renaming?.id === item.id ? (
              <div className="flex min-w-0 flex-1" onKeyDown={stop} onClick={stop} onDoubleClick={stop}>
                {renaming.editor}
              </div>
            ) : (
              col.render(item)
            )}
          </div>
        ))}
        {rowMenu && (
          <div role="gridcell" data-row-menu="" className="flex justify-end" onKeyDown={stop} onClick={stop} onDoubleClick={stop}>
            {rowMenu(item, item.id === tabStop)}
          </div>
        )}
      </div>
    );
  }
}

/**
 * One row, redrawn only when its item, place or tab stop changes, or when any of the table's props do
 * (`version`). Moving the row window then draws just the rows that come into view.
 */
const RowSlot = memo(
  function RowSlot({ item, index, draw }: RowSlotProps) {
    return draw(item, index);
  },
  (a, b) => a.item === b.item && a.index === b.index && a.tabStop === b.tabStop && a.version === b.version,
);

interface RowSlotProps {
  item: RepoItem;
  index: number;
  tabStop: boolean;
  version: object;
  draw: (item: RepoItem, index: number) => ReactNode;
}

/** Placeholder rows while a folder loads. */
export function FileTableSkeleton() {
  return (
    <div aria-hidden="true" className="min-w-[560px]">
      <div className="h-[42px]" />
      {Array.from({ length: 8 }, (_, i) => (
        <div
          key={i}
          className="grid grid-cols-[minmax(0,2.6fr)_minmax(0,1fr)_minmax(0,1fr)_minmax(0,0.6fr)] items-center gap-3 border-t border-divider px-[18px] py-2.5"
        >
          <div className="flex items-center gap-3">
            <span className="size-[30px] rounded-[9px] bg-divider" />
            <span className="h-3 rounded bg-divider" style={{ width: `${55 + ((i * 17) % 35)}%` }} />
          </div>
          <span className="h-3 w-3/5 rounded bg-divider" />
          <span className="h-3 w-3/5 rounded bg-divider" />
          <span />
        </div>
      ))}
    </div>
  );
}
