/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { render, screen, within } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { workerSchema, type TrayWorker } from '../api/tray';
import { WorkerPlugins } from './WorkerPlugins';

const base = {
  workerId: 'w1', name: 'w1', advertisedUrl: 'https://w1', state: 'ONLINE', legacy: false, slots: 4, labels: {},
  registeredAt: '2026-12-08T09:00:00Z',
};
const worker = (extra: Record<string, unknown>): TrayWorker => workerSchema.parse({ ...base, ...extra });

describe("a worker's plugins (CWDI-364)", () => {
  it('lists each plugin with its version, source and what it provides', () => {
    render(
      <WorkerPlugins
        worker={worker({
          plugins: [
            { id: 'cdc-plugin', version: '1.2.0', source: 'plugin-manager', folder: 'plugins/cdc', steps: ['CdcInput', 'CdcOutput'], jobEntries: [] },
            { id: 'mail-job-plugins', source: 'folder', folder: 'plugins/mail-job-plugins', steps: [], jobEntries: ['MAIL'] },
            { id: 'secrets-manager', version: '0.3.0', source: 'plugin-manager' },
          ],
        })}
      />,
    );
    const rows = within(screen.getByRole('table', { name: 'Plugins' })).getAllByRole('row');
    expect(rows).toHaveLength(4);
    expect(rows[1]).toHaveTextContent('cdc-plugin');
    expect(rows[1]).toHaveTextContent('1.2.0');
    expect(rows[1]).toHaveTextContent('Plugin Manager');
    expect(rows[1]).toHaveTextContent('Steps: CdcInput, CdcOutput');
    expect(rows[2]).toHaveTextContent('Plugin folder');
    expect(rows[2]).toHaveTextContent('—');
    expect(rows[2]).toHaveTextContent('Job entries: MAIL');
    expect(rows[3]).toHaveTextContent('secrets-manager');
  });

  it('says when the worker reported none', () => {
    render(<WorkerPlugins worker={worker({})} />);
    expect(screen.getByText(/Not reported/)).toBeInTheDocument();
    expect(screen.queryByRole('table')).toBeNull();
  });

  it('says when the worker has no plugins of its own', () => {
    render(<WorkerPlugins worker={worker({ plugins: [] })} />);
    expect(screen.getByText(/No plugins installed/)).toBeInTheDocument();
  });
});
