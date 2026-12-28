/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useState } from 'react';
import { describe, expect, it } from 'vitest';
import { render, screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import type { RepoItem } from '../../api/repo';
import { FileTable, WINDOW_FROM, type Selection } from './FileTable';
import { DEFAULT_SORT, type Column } from './sorting';

// Plain columns: the real ones read view settings from the app's providers.
const COLUMNS: Column[] = [
  { key: 'name', label: 'Name', track: 'minmax(0,1fr)', render: (i) => i.title, compare: (a, b) => a.title.localeCompare(b.title) },
  { key: 'size', label: 'Size', track: '80px', align: 'end', render: (i) => String(i.size), compare: (a, b) => (a.size ?? 0) - (b.size ?? 0) },
];

function items(n: number): RepoItem[] {
  return Array.from({ length: n }, (_, i) => {
    const name = `Report ${String(i).padStart(5, '0')}.prpt`;
    return {
      id: `id:${i}`,
      path: `/public/Big/${name}`,
      name,
      title: name.replace(/\.prpt$/, ''),
      folder: false,
      hidden: false,
      kind: 'report',
      size: 1000 + i,
      created: null,
      modified: null,
    } as RepoItem;
  });
}

function Table({ list }: { list: RepoItem[] }) {
  const [selection, setSelection] = useState<Selection>({ selected: new Set(), anchor: null });
  return (
    <FileTable
      label="Files in Big"
      columns={COLUMNS}
      items={list}
      sort={DEFAULT_SORT}
      onSort={() => {}}
      selection={selection}
      onSelectionChange={setSelection}
    />
  );
}

const bodyRows = () => within(screen.getByRole('grid')).getAllByRole('row').slice(1);

describe('FileTable row window (CWBA-705)', () => {
  it('draws every row of a short list', () => {
    render(<Table list={items(WINDOW_FROM - 1)} />);
    expect(bodyRows()).toHaveLength(WINDOW_FROM - 1);
  });

  it('draws only the rows in view of a long list, and still counts them all', () => {
    render(<Table list={items(10_000)} />);
    const grid = screen.getByRole('grid');
    expect(grid).toHaveAttribute('aria-rowcount', '10001');
    const rows = bodyRows();
    expect(rows.length).toBeLessThan(100);
    expect(rows[0]).toHaveAttribute('aria-rowindex', '2');
  });

  it('End, Home and the arrows reach rows that were not drawn, and focus them', async () => {
    const user = userEvent.setup();
    render(<Table list={items(10_000)} />);
    bodyRows()[0]!.focus();

    await user.keyboard('{End}');
    expect(document.activeElement).toHaveAttribute('aria-rowindex', '10001');
    expect(document.activeElement).toHaveAttribute('aria-selected', 'true');
    expect(document.activeElement).toHaveTextContent('Report 09999');

    await user.keyboard('{ArrowUp}');
    expect(document.activeElement).toHaveAttribute('aria-rowindex', '10000');

    await user.keyboard('{Home}');
    expect(document.activeElement).toHaveAttribute('aria-rowindex', '2');
  });

  it('keeps one tab stop among the rows drawn', async () => {
    const user = userEvent.setup();
    render(<Table list={items(10_000)} />);
    bodyRows()[0]!.focus();
    await user.keyboard('{End}');
    const tabbable = bodyRows().filter((r) => r.tabIndex === 0);
    expect(tabbable).toHaveLength(1);
    expect(tabbable[0]).toHaveAttribute('aria-rowindex', '10001');
  });

  it('Ctrl+A selects every item, drawn or not', async () => {
    const user = userEvent.setup();
    let last: Set<string> | undefined;
    function Spy() {
      const [selection, setSelection] = useState<Selection>({ selected: new Set(), anchor: null });
      return (
        <FileTable
          label="Files in Big"
          columns={COLUMNS}
          items={items(1_000)}
          sort={DEFAULT_SORT}
          onSort={() => {}}
          selection={selection}
          onSelectionChange={(s) => {
            last = s.selected;
            setSelection(s);
          }}
        />
      );
    }
    render(<Spy />);
    bodyRows()[0]!.focus();
    await user.keyboard('{Control>}a{/Control}');
    expect(last?.size).toBe(1_000);
  });
});
