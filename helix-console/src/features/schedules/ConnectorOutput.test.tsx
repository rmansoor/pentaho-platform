/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { beforeAll, describe, expect, it, vi } from 'vitest';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderApp } from '../../test/render-app';
import { createFixtureRepoSource } from '../../api/mock/repo-fixture';
import { createFixtureSchedulerSource } from '../../api/mock/scheduler-fixture';
import { createFixtureDataSourceSource } from '../../api/mock/datasource-fixture';
import { loadTexts } from '../../i18n';
import { connectorOutput, connectorTargetProblem, describeConnectorOutput, parseConnectorOutput } from './ConnectorOutput';

vi.mock('../../i18n/server', () => ({ saveServerLocale: async () => {}, fetchServerLocale: async () => null }));

/* CWBA-729: a scheduled report's rows written to a connector table. */

const REPORTS = '/public/Steel Wheels/Reports';
const jobParameters = (request: Record<string, unknown>) => request.jobParameters as Array<{ name: string; type: string; stringValue: string[] }>;

async function openSchedule(fileName: string, folder = REPORTS, dataSources = createFixtureDataSourceSource()) {
  const user = userEvent.setup();
  const scheduler = createFixtureSchedulerSource({ jobs: [] });
  await renderApp(`/files?path=${folder}`, createFixtureRepoSource(), scheduler, dataSources);
  const grid = await screen.findByRole('grid', { name: /^Files in / });
  await user.click(within(grid).getByText(fileName).closest('[role="row"]')!);
  const button = screen.getByRole('button', { name: 'Schedule' });
  await waitFor(() => expect(button).toHaveAttribute('aria-disabled', 'false'));
  await user.click(button);
  const sheet = await screen.findByRole('dialog', { name: 'New schedule' });
  return { user, sheet, scheduler };
}

beforeAll(() => loadTexts('schedules'));

describe('Connector table output (CWBA-729)', () => {
  it('reads and writes the output location the server takes', () => {
    const output = connectorOutput({ connection: 'Shop & co', table: 'shop.orders', mode: 'REPLACE' });
    expect(output).toBe('connector:Shop%20%26%20co/shop.orders?mode=REPLACE');
    expect(parseConnectorOutput(output)).toEqual({ connection: 'Shop & co', table: 'shop.orders', mode: 'REPLACE' });
    expect(parseConnectorOutput('connector:Shop/orders')).toEqual({ connection: 'Shop', table: 'orders', mode: 'APPEND' });
    expect(parseConnectorOutput('cloud:c1/daily')).toBeNull();
    expect(describeConnectorOutput('connector:Shop/shop.orders?mode=APPEND')).toBe('Shop / shop.orders (add)');
  });

  it('says what is missing before asking the server', () => {
    const writable = [{ id: 'c-1', name: 'Shop', connector: 'shop', access: ['READ', 'WRITE'] as Array<'READ' | 'WRITE'> }];
    expect(connectorTargetProblem('connector:', writable, undefined)).toBe('Choose a connector connection');
    expect(connectorTargetProblem('connector:Other/x?mode=APPEND', writable, undefined)).toMatch(/isn’t shared with you for Write any more/);
    expect(connectorTargetProblem('connector:Shop/?mode=APPEND', writable, undefined)).toBe('Choose a table');
    expect(connectorTargetProblem('connector:Shop/shop.orders?mode=REPLACE', writable, false)).toMatch(/can't replace/);
    expect(connectorTargetProblem('connector:Shop/shop.orders?mode=APPEND', writable, false)).toBeNull();
  });

  it("writes a report's rows to a table: a writable connection, a listed table, APPEND only when REPLACE isn't safe", async () => {
    const { user, sheet, scheduler } = await openSchedule('Inventory List');
    // stand in for the report prompt's getParams() (jsdom can't run it)
    const frame = (await within(sheet).findByTitle('Report parameters')) as HTMLIFrameElement;
    (frame.contentWindow as unknown as { getParams: () => object }).getParams = () => ({ LINE: 'Ships' });

    await user.click(within(sheet).getByRole('radio', { name: 'Database table' }));
    // no file is made: no file name options, no email
    expect(within(sheet).queryByRole('checkbox', { name: 'Overwrite files with the same name' })).not.toBeInTheDocument();
    expect(within(sheet).queryByRole('switch', { name: /Email the output/ })).not.toBeInTheDocument();
    const create = within(sheet).getByRole('button', { name: 'Create schedule' });
    expect(create).toHaveAttribute('aria-disabled', 'true');

    const connection = within(sheet).getByLabelText('Connector connection');
    await waitFor(() => expect(within(connection).getAllByRole('option').map((o) => o.textContent)).toEqual(['Choose a connector connection', 'Shop']));
    await user.selectOptions(connection, 'Shop');
    const table = within(sheet).getByLabelText('Table');
    await waitFor(() => expect(within(table).getAllByRole('option').map((o) => o.textContent)).toEqual(['Choose a table', 'shop.orders', 'shop.customers']));
    await user.selectOptions(table, 'shop.orders');
    // the shop connector can't replace in one transaction
    await waitFor(() => expect(within(sheet).getByRole('radio', { name: /Replaces the table’s rows/ })).toBeDisabled());
    expect(within(sheet).getByRole('radio', { name: /Adds its rows/ })).toBeChecked();

    expect(create).toHaveAttribute('aria-disabled', 'false');
    await user.click(create);
    await screen.findByText(/Scheduled "Inventory List"/);
    const request = scheduler.requests.at(-1)!;
    expect(request.outputFile).toBe('connector:Shop/shop.orders?mode=APPEND');
    const names = jobParameters(request).map((p) => p.name);
    expect(names).toContain('LINE');
    expect(names).not.toContain('autoCreateUniqueFilename');
    expect(names.some((n) => n.startsWith('_SCH_EMAIL'))).toBe(false);
  });

  it("leaves REPLACE to the server when the owner can't see the connector's capabilities, and takes a typed table", async () => {
    const dataSources = createFixtureDataSourceSource();
    // a schedule owner who doesn't manage data sources: no connector list, no table list
    dataSources.connectors = async () => [];
    dataSources.connectorConnections!.tables = async () => {
      throw new Error("You don't have permission to create or change datasets");
    };
    const { user, sheet, scheduler } = await openSchedule('Inventory List', REPORTS, dataSources);
    const frame = (await within(sheet).findByTitle('Report parameters')) as HTMLIFrameElement;
    (frame.contentWindow as unknown as { getParams: () => object }).getParams = () => ({});
    await user.click(within(sheet).getByRole('radio', { name: 'Database table' }));
    const connection = within(sheet).getByLabelText('Connector connection');
    await waitFor(() => expect(within(connection).getAllByRole('option')).toHaveLength(2));
    await user.selectOptions(connection, 'Shop');
    const table = await within(sheet).findByRole('textbox', { name: 'Table' });
    await user.type(table, 'shop.orders');
    const replace = within(sheet).getByRole('radio', { name: /Replaces the table’s rows/ });
    expect(replace).toBeEnabled();
    await user.click(replace);
    await user.click(within(sheet).getByRole('button', { name: 'Create schedule' }));
    await screen.findByText(/Scheduled "Inventory List"/);
    expect(scheduler.requests.at(-1)!.outputFile).toBe('connector:Shop/shop.orders?mode=REPLACE');
  });

  it('is offered only for reports', async () => {
    const { sheet } = await openSchedule('Load orders', '/public/Steel Wheels/Data Integration');
    expect(within(sheet).getByRole('radio', { name: 'Cloud storage' })).toBeInTheDocument();
    expect(within(sheet).queryByRole('radio', { name: 'Database table' })).not.toBeInTheDocument();
  });

  it('going back to the repository keeps the folder that was chosen there', async () => {
    const { user, sheet } = await openSchedule('Inventory List');
    await waitFor(() => expect(within(sheet).getByLabelText('Folder')).toHaveValue('Home / admin'));
    await user.click(within(sheet).getByRole('radio', { name: 'Database table' }));
    await user.click(within(sheet).getByRole('radio', { name: 'Helix folder' }));
    expect(within(sheet).getByLabelText('Folder')).toHaveValue('Home / admin');
  });
});
