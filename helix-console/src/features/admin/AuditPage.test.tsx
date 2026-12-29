/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { afterEach, beforeAll, describe, expect, it, vi } from 'vitest';
import { render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import AuditPage from './AuditPage';
import { auditCsvUrl, auditQuery } from '../../api/audit';
import { loadTexts } from '../../i18n';

const json = (body: unknown, status = 200) => new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } });

const event = (i: number, over: Record<string, unknown> = {}) => ({
  at: Date.UTC(2026, 11, 26, 9, 0, i),
  type: 'sign-in',
  outcome: 'ok',
  actor: 'pat',
  target: null,
  detail: 'password',
  clientIp: '10.0.0.1',
  ...over,
});

/** The server: pages of 100 out of `total`, the retention setting, the CSRF token. Records what was asked. */
function server(total = 250, capped = false) {
  const asked: URL[] = [];
  const puts: unknown[] = [];
  let retention = 180;
  vi.spyOn(globalThis, 'fetch').mockImplementation(async (input, init) => {
    const url = new URL(String(input), 'http://localhost');
    if (url.pathname.endsWith('/csrf/token')) return new Response(null, { status: 204 });
    if (url.pathname.endsWith('/audit/settings')) {
      if (init?.method === 'PUT') {
        const body = JSON.parse(String(init.body)) as { retentionDays: number };
        puts.push(body);
        retention = body.retentionDays;
      }
      return json({ retentionDays: retention });
    }
    if (url.pathname.endsWith('/audit')) {
      asked.push(url);
      const offset = Number(url.searchParams.get('offset'));
      const refusedOnly = url.searchParams.get('outcome') === 'refused';
      const count = refusedOnly ? 1 : Math.max(0, Math.min(100, total - offset));
      const events = refusedOnly
        ? [event(0, { outcome: 'refused', actor: 'unknown user', detail: 'wrong name or password' })]
        : Array.from({ length: count }, (_, i) => event(offset + i, i === 0 ? { type: 'permission', target: '/public/Sales.prpt', detail: 'added Sales (read)' } : {}));
      return json({ events, total: refusedOnly ? 1 : total, totalCapped: capped, offset, limit: 100 });
    }
    return new Response('{}', { status: 404 });
  });
  return { asked, puts };
}

function renderPage() {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  return render(
    <QueryClientProvider client={client}>
      <AuditPage />
    </QueryClientProvider>,
  );
}

beforeAll(() => loadTexts('admin'));

afterEach(() => vi.restoreAllMocks());

describe('Audit page (CWBA-1020)', () => {
  it('lists entries 100 a page and pages through them', async () => {
    const { asked } = server(250);
    const user = userEvent.setup();
    renderPage();
    expect(await screen.findByText('1–100 of 250')).toBeInTheDocument();
    const rows = within(screen.getByRole('table')).getAllByRole('row');
    expect(rows).toHaveLength(101);
    expect(within(rows[1]!).getByText('Sharing')).toBeInTheDocument();
    expect(within(rows[1]!).getByText('/public/Sales.prpt')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Previous' })).toBeDisabled();

    await user.click(screen.getByRole('button', { name: 'Next' }));
    expect(await screen.findByText('101–200 of 250')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Next' }));
    expect(await screen.findByText('201–250 of 250')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Next' })).toBeDisabled();
    expect(asked.map((u) => u.searchParams.get('offset'))).toEqual(['0', '100', '200']);
    expect(asked.every((u) => u.searchParams.get('limit') === '100')).toBe(true);
  });

  it('says when there are more than it counted', async () => {
    server(10000, true);
    renderPage();
    expect(await screen.findByText('1–100 of more than 10000')).toBeInTheDocument();
  });

  it('filters by outcome and shows refused sign-ins in words, starting again from the first page', async () => {
    const { asked } = server(250);
    const user = userEvent.setup();
    renderPage();
    await screen.findByText('1–100 of 250');
    await user.click(screen.getByRole('button', { name: 'Next' }));
    await screen.findByText('101–200 of 250');
    await user.selectOptions(screen.getByLabelText('Outcome'), 'refused');
    const row = (await screen.findByRole('cell', { name: 'Refused' })).closest('tr')!;
    expect(within(row).getByText('unknown user')).toBeInTheDocument();
    expect(within(row).getByText('wrong name or password')).toBeInTheDocument();
    const last = asked.at(-1)!;
    expect(last.searchParams.get('outcome')).toBe('refused');
    expect(last.searchParams.get('offset')).toBe('0');
    expect(screen.getByRole('link', { name: 'Download CSV' }).getAttribute('href')).toContain('outcome=refused');
  });

  it('filters by an exact user name once typed', async () => {
    const { asked } = server(5);
    const user = userEvent.setup();
    renderPage();
    await screen.findByText('1–5 of 5');
    await user.type(screen.getByLabelText('User'), 'pat{Enter}');
    await waitFor(() => expect(asked.at(-1)!.searchParams.get('user')).toBe('pat'));
    await user.click(screen.getByRole('button', { name: 'Clear filters' }));
    await waitFor(() => expect(asked.at(-1)!.searchParams.has('user')).toBe(false));
    expect(screen.getByLabelText('User')).toHaveValue('');
  });

  it('says when nothing matches', async () => {
    server(0);
    renderPage();
    expect(await screen.findByText('Nothing recorded yet.')).toBeInTheDocument();
  });

  it('changes how long entries are kept, within 1 to 3650 days', async () => {
    const { puts } = server(5);
    const user = userEvent.setup();
    renderPage();
    const days = await screen.findByLabelText('Days (1 to 3650)');
    await waitFor(() => expect(days).toHaveValue(180));
    const save = screen.getByRole('button', { name: 'Save' });
    expect(save).toBeDisabled();
    await user.clear(days);
    await user.type(days, '5000');
    expect(screen.getByRole('alert')).toHaveTextContent('from 1 to 3650');
    expect(save).toBeDisabled();
    await user.clear(days);
    await user.type(days, '365');
    await user.click(save);
    await waitFor(() => expect(puts).toEqual([{ retentionDays: 365 }]));
  });
});

describe('audit query', () => {
  it('turns days into the whole of each day, in local time', () => {
    const q = new URLSearchParams(auditQuery({ from: '2026-12-01', to: '2026-12-02', user: ' pat ', type: 'publish' }));
    expect(Number(q.get('from'))).toBe(new Date(2026, 11, 1).getTime());
    expect(Number(q.get('to'))).toBe(new Date(2026, 11, 3).getTime() - 1);
    expect(q.get('user')).toBe('pat');
    expect(q.get('type')).toBe('publish');
    expect(auditQuery({ user: '  ' })).toBe('');
    expect(auditCsvUrl({})).toMatch(/\/audit\/export\.csv$/);
  });
});
