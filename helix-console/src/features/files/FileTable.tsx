import { useRef, type KeyboardEvent, type MouseEvent, type ReactNode } from 'react';
import { ArrowDown, ArrowUp } from 'lucide-react';
import { cn } from '@helix/ui';
import type { RepoItem } from '../../api/repo';
import type { Column, Sort } from './sorting';
import { DRAG_TYPE, useDragged } from './use-file-actions';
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
    const rows = bodyRef.current?.querySelectorAll<HTMLElement>('[role="row"]');
    rows?.item(Math.max(0, Math.min(index, rows.length - 1)))?.focus();
  }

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

  // One tab stop: the anchor row, else the first.
  const tabStop = items.some((i) => i.id === anchor) ? anchor : items[0]?.id;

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
        {items.map((item, index) => {
          const isSelected = selected.has(item.id);
          return (
            <div
              key={item.id}
              role="row"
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
        })}
      </div>
    </div>
  );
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
