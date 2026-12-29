/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { beforeAll, describe, expect, it } from 'vitest';
import { render, screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import type { ReactNode } from 'react';
import { DatasetSourceProvider, type Sample } from '../../api/datasets';
import { createFixtureDatasetSource } from '../../api/mock/dataset-fixture';
import { JoinsEditor } from './JoinsEditor';
import type { JoinRow } from './dataset-form';
import { loadTexts } from '../../i18n';

// The area's route loads these.
beforeAll(() => loadTexts('datasets'));

const sample: Sample = {
  columns: [
    { name: 'CUSTOMERNUMBER', type: 'INTEGER', table: 'ORDERS' },
    { name: 'CUSTOMERNUMBER', type: 'INTEGER', table: 'CUSTOMERS' },
    { name: 'SALESREPEMPLOYEENUMBER', type: 'INTEGER', table: 'CUSTOMERS' },
    { name: 'EMPLOYEENUMBER', type: 'INTEGER', table: 'EMPLOYEES' },
  ],
  rows: [],
  truncated: false,
};
const row = (from: string, to: string, column: string): JoinRow => ({ fromTable: from, fromColumn: column, toTable: to, toColumn: column, outer: false });

function setUp(datasetId?: string) {
  const datasets = createFixtureDatasetSource([
    {
      schemaVersion: 1,
      id: 'reps',
      name: 'Reps',
      source: { type: 'TABLES', connection: 'SampleData', tables: ['ORDERS', 'CUSTOMERS', 'EMPLOYEES'] },
      columns: [],
    },
  ]);
  const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  const wrap = (node: ReactNode) => (
    <QueryClientProvider client={queryClient}>
      <DatasetSourceProvider source={datasets}>{node}</DatasetSourceProvider>
    </QueryClientProvider>
  );
  const editor = (tables: string[], joins: JoinRow[]) =>
    wrap(<JoinsEditor datasetId={datasetId} tables={tables} sample={sample} joins={joins} onChange={() => {}} problems={{}} checked={false} />);
  return { editor, render: (tables: string[], joins: JoinRow[]) => render(editor(tables, joins)) };
}

describe('Joins editor', () => {
  it('drops suggestions once the tables change (CWBA-195)', async () => {
    const user = userEvent.setup();
    const { editor, render: show } = setUp('reps');
    const three = ['ORDERS', 'CUSTOMERS', 'EMPLOYEES'];
    const view = show(three, [row('ORDERS', 'CUSTOMERS', 'CUSTOMERNUMBER'), row('ORDERS', 'EMPLOYEES', 'EMPLOYEENUMBER')]);
    await user.click(screen.getByRole('button', { name: 'Suggest joins' }));
    const list = await screen.findByRole('list', { name: 'Suggested joins' });
    expect(within(list).getByRole('button', { name: 'Use the join of EMPLOYEES' })).toBeInTheDocument();

    // Employees left out: what was suggested for them no longer applies.
    view.rerender(editor(['ORDERS', 'CUSTOMERS'], [row('ORDERS', 'CUSTOMERS', 'CUSTOMERNUMBER')]));
    expect(screen.queryByRole('list', { name: 'Suggested joins' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Use the join of EMPLOYEES' })).not.toBeInTheDocument();
  });

  it('says why there are no suggestions for a dataset not saved yet (CWBA-195)', () => {
    setUp(undefined).render(['ORDERS', 'CUSTOMERS'], [row('ORDERS', 'CUSTOMERS', 'CUSTOMERNUMBER')]);
    expect(screen.queryByRole('button', { name: 'Suggest joins' })).not.toBeInTheDocument();
    expect(screen.getByText("Save the dataset to get suggestions from the database's keys.")).toBeInTheDocument();
  });
});
