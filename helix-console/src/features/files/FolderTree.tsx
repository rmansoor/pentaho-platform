/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useEffect, useRef, useState, type DragEvent, type HTMLAttributes, type KeyboardEvent, type ReactNode } from 'react';
import { ChevronRight, LoaderCircle, Trash2 } from 'lucide-react';
import { cn } from '@helix/ui';
import { useSubfolders } from '../../api/repo-context';
import { ancestorsOf, ROOT_FOLDERS } from './paths';
import { t } from '../../i18n';
import { sortByName } from './sorting';
import { DRAG_TYPE } from './drag';

/** Tree id of the Trash entry; not a repository path. */
export const TRASH_NODE = 'trash:';

export interface FolderTreeProps {
  /** The folder shown in the table, or TRASH_NODE. */
  currentPath: string;
  onSelect: (path: string) => void;
  /** Without it there is no Trash node: the tree is a folder picker (Save as). */
  onOpenTrash?: () => void;
  /** FIL-03: rows from the file table dropped on a folder; `copy` with Ctrl/Alt (Option on a Mac). */
  onDropItems?: (dest: string, copy: boolean) => void;
  /** More roots after the repository's, made of TreeItems (CWBA-519: folders of VFS connections). */
  moreRoots?: (tree: TreeState) => ReactNode;
}

/** What a tree item needs to know of the tree it is in. */
export interface TreeState {
  currentPath: string;
  focusPath: string;
  expanded: Set<string>;
  setOpen: (path: string, open: boolean) => void;
  onSelect: (path: string) => void;
  onFocusPath: (path: string) => void;
}

/** The items above a path and itself; those of "cloud:c1/a" are "cloud:", "cloud:c1" and "cloud:c1/a". */
function branchOf(path: string): string[] {
  const root = /^[^/]+:/.exec(path)?.[0];
  if (!root) return ancestorsOf(path);
  const parts = path.slice(root.length).split('/').filter(Boolean);
  return [root, ...parts.map((_, i) => root + parts.slice(0, i + 1).join('/'))];
}

/**
 * Lazy folder tree following the ARIA tree pattern: one tab stop, arrow keys move between
 * visible items, Right/Left expand and collapse, Enter or Space opens the folder.
 * Children load when a node is first expanded and share the cache with the file table.
 */
export function FolderTree({ currentPath, onSelect, onOpenTrash, onDropItems, moreRoots }: FolderTreeProps) {
  const [expanded, setExpanded] = useState<Set<string>>(() => new Set(branchOf(currentPath)));
  const [focusPath, setFocusPath] = useState(currentPath);
  const treeRef = useRef<HTMLUListElement>(null);

  // Opening a folder (from the tree, table or breadcrumb) reveals it and its subfolders.
  useEffect(() => {
    setExpanded((prev) => {
      const missing = branchOf(currentPath).filter((p) => !prev.has(p));
      return missing.length ? new Set([...prev, ...missing]) : prev;
    });
    setFocusPath(currentPath);
  }, [currentPath]);

  const setOpen = (path: string, open: boolean) =>
    setExpanded((prev) => {
      if (prev.has(path) === open) return prev;
      const next = new Set(prev);
      if (open) next.add(path);
      else next.delete(path);
      return next;
    });

  function visibleItems(): HTMLElement[] {
    return Array.from(treeRef.current?.querySelectorAll<HTMLElement>('[role="treeitem"]') ?? []);
  }

  function focusItem(el: HTMLElement | undefined) {
    if (!el) return;
    setFocusPath(el.dataset.path ?? '');
    el.focus();
  }

  function onKeyDown(e: KeyboardEvent<HTMLUListElement>) {
    const target = e.target as HTMLElement;
    if (target.getAttribute('role') !== 'treeitem') return;
    const path = target.dataset.path ?? '';
    const items = visibleItems();
    const index = items.indexOf(target);
    const isOpen = target.getAttribute('aria-expanded') === 'true';
    const isBranch = target.hasAttribute('aria-expanded');

    switch (e.key) {
      case 'ArrowDown':
        focusItem(items[index + 1]);
        break;
      case 'ArrowUp':
        focusItem(items[index - 1]);
        break;
      case 'Home':
        focusItem(items[0]);
        break;
      case 'End':
        focusItem(items.at(-1));
        break;
      case 'ArrowRight':
        if (isBranch && !isOpen) setOpen(path, true);
        else if (isOpen) focusItem(items[index + 1]);
        break;
      case 'ArrowLeft':
        if (isOpen) setOpen(path, false);
        else focusItem(items.find((el) => el.dataset.path === target.dataset.parent));
        break;
      case 'Enter':
      case ' ':
        if (path === TRASH_NODE) onOpenTrash?.();
        else if (target.dataset.group) setOpen(path, !isOpen);
        else onSelect(path);
        break;
      default:
        return;
    }
    e.preventDefault();
  }

  const tree: TreeState = { currentPath, focusPath, expanded, setOpen, onSelect, onFocusPath: setFocusPath };

  return (
    <ul ref={treeRef} role="tree" aria-label={t('files.folders')} className="m-0 flex list-none flex-col gap-0.5 p-0" onKeyDown={onKeyDown}>
      {ROOT_FOLDERS.map((root) => (
        <TreeNode
          key={root.path}
          path={root.path}
          label={root.label}
          level={1}
          {...tree}
          onDropItems={onDropItems}
        />
      ))}
      {moreRoots?.(tree)}
      {onOpenTrash && (<li
        role="treeitem"
        aria-level={1}
        aria-selected={currentPath === TRASH_NODE}
        data-path={TRASH_NODE}
        tabIndex={focusPath === TRASH_NODE ? 0 : -1}
        onFocus={(e) => {
          if (e.target === e.currentTarget) setFocusPath(TRASH_NODE);
        }}
        className="group/item mt-1 border-t border-divider pt-1 outline-none"
      >
        <div
          onClick={onOpenTrash}
          className={cn(
            'flex h-9 cursor-pointer items-center gap-1 rounded-[8px] pr-2.5 pl-1',
            'group-focus-visible/item:outline-2 group-focus-visible/item:outline-focus',
            currentPath === TRASH_NODE ? 'bg-accent-soft font-bold text-accent' : 'text-fg-soft hover:bg-bg',
          )}
        >
          <span aria-hidden="true" className="grid size-6 shrink-0 place-items-center">
            <Trash2 size={14} />
          </span>
          <span>{t('files.trash')}</span>
        </div>
      </li>)}
    </ul>
  );
}

interface TreeNodeProps extends TreeState {
  path: string;
  label: string;
  level: number;
  parent?: string;
  onDropItems?: (dest: string, copy: boolean) => void;
}

function TreeNode(props: TreeNodeProps) {
  const { path, label, level, parent, onDropItems } = props;
  const [dropping, setDropping] = useState(false);
  const accepts = (e: DragEvent) => !!onDropItems && Array.from(e.dataTransfer.types).includes(DRAG_TYPE);
  const isOpen = props.expanded.has(path);
  const { data, isPending, isError } = useSubfolders(path, isOpen);
  const subfolders = data ? sortByName(data.children.filter((c) => c.folder)) : [];

  return (
    <TreeItem
      tree={props}
      path={path}
      label={label}
      level={level}
      parent={parent}
      // Until loaded we don't know whether a folder has subfolders, so it stays expandable.
      isLeaf={data !== undefined && subfolders.length === 0}
      isPending={isPending}
      dropping={dropping}
      message={isError && <span className="text-danger-fg">{t('files.foldersFailed')}</span>}
      row={{
        onDragOver: (e) => {
          if (!accepts(e)) return;
          e.preventDefault();
          e.dataTransfer.dropEffect = e.ctrlKey || e.altKey ? 'copy' : 'move';
          setDropping(true);
        },
        onDragLeave: () => setDropping(false),
        onDrop: (e) => {
          setDropping(false);
          if (!accepts(e)) return;
          e.preventDefault();
          onDropItems!(path, e.ctrlKey || e.altKey);
        },
      }}
    >
      {subfolders.map((child) => (
        <TreeNode key={child.path} {...props} path={child.path} label={child.title} level={level + 1} parent={path} />
      ))}
    </TreeItem>
  );
}

/** One item of the tree and, while it is open, the items under it. */
export function TreeItem({
  tree,
  path,
  label,
  level,
  parent,
  isLeaf = false,
  isPending = false,
  group = false,
  dropping = false,
  message,
  row,
  children,
}: {
  tree: TreeState;
  path: string;
  label: string;
  level: number;
  parent?: string;
  isLeaf?: boolean;
  isPending?: boolean;
  /** A heading: it opens and closes, and can't be chosen. */
  group?: boolean;
  dropping?: boolean;
  /** Said under the open item, in place of what it holds. */
  message?: ReactNode;
  row?: HTMLAttributes<HTMLDivElement>;
  children?: ReactNode[];
}) {
  const isOpen = tree.expanded.has(path);
  const selected = path === tree.currentPath;
  const toggle = () => tree.setOpen(path, !isOpen);
  return (
    <li
      role="treeitem"
      aria-level={level}
      aria-selected={group ? undefined : selected}
      aria-expanded={isLeaf ? undefined : isOpen}
      aria-busy={isOpen && isPending ? true : undefined}
      data-path={path}
      data-parent={parent}
      data-group={group || undefined}
      tabIndex={path === tree.focusPath ? 0 : -1}
      onFocus={(e) => {
        if (e.target === e.currentTarget) tree.onFocusPath(path);
      }}
      className="group/item outline-none"
    >
      <div
        onClick={() => (group ? toggle() : tree.onSelect(path))}
        {...row}
        data-drop-target={dropping || undefined}
        style={{ paddingLeft: 4 + (level - 1) * 16 }}
        className={cn(
          'flex h-9 cursor-pointer items-center gap-1 rounded-[8px] pr-2.5',
          'group-focus-visible/item:outline-2 group-focus-visible/item:outline-focus',
          dropping ? 'bg-accent-soft ring-2 ring-accent' : selected ? 'bg-accent-soft font-bold text-accent' : 'hover:bg-bg',
        )}
      >
        <span
          aria-hidden="true"
          onClick={(e) => {
            if (isLeaf) return;
            e.stopPropagation();
            toggle();
          }}
          className={cn('grid size-6 shrink-0 place-items-center rounded-[6px]', !isLeaf && 'hover:bg-divider')}
        >
          {isOpen && isPending ? (
            <LoaderCircle size={14} className="animate-spin motion-reduce:animate-none" />
          ) : isLeaf ? null : (
            <ChevronRight size={14} className={cn('transition-transform motion-reduce:transition-none', isOpen && 'rotate-90')} />
          )}
        </span>
        <span className="truncate">{label}</span>
      </div>

      {isOpen && !!children?.length && (
        <ul role="group" className="m-0 flex list-none flex-col gap-0.5 p-0">
          {children}
        </ul>
      )}
      {isOpen && message && (
        <div style={{ paddingLeft: 32 + (level - 1) * 16 }} className="py-1 text-[12.5px]">
          {message}
        </div>
      )}
    </li>
  );
}
