/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { afterEach, beforeAll, describe, expect, it, vi } from 'vitest';
import { render, screen, within } from '@testing-library/react';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { LicensePage } from './LicensePage';
import { adminPages, pageOf } from './admin-pages';
import { loadTexts } from '../../i18n';

const json = (body: unknown, status = 200) => new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } });

const none = {
  state: 'NOT_LICENSED',
  status: 'NOT_INSTALLED',
  reason: 'No license is installed (/srv/pentaho-solutions/system/helix-license/.helix-license)',
  source: 'none',
  checkedAt: '2026-12-26T21:45:00Z',
  warnings: [],
  license: null,
};

const licensed = {
  state: 'LICENSED',
  status: 'VALID',
  reason: '',
  source: 'file',
  checkedAt: '2026-12-26T21:45:00Z',
  warnings: [],
  license: {
    id: '7d9c3c38-8d1e-4f0e-9b0e-2f8c4d1e6a11',
    customer: 'Acme Corp',
    edition: 'ee',
    trial: false,
    issuedAt: '2026-01-01',
    endsAt: '2027-01-01',
    graceEndsAt: null,
    keyId: 'k0123456789abcdef',
    revision: 3,
    grants: [
      { id: 'helix.core', effectiveAt: '2026-01-01', endsAt: '2027-01-01', count: null, unit: null, active: true },
      { id: 'helix.reports', effectiveAt: '2026-01-01', endsAt: null, count: 10, unit: 'users', active: true },
    ],
    instances: null,
  },
};

function server(body: unknown, status = 200) {
  vi.spyOn(globalThis, 'fetch').mockImplementation(async (input) => {
    const url = new URL(String(input), 'http://localhost');
    if (url.pathname.endsWith('/api/license')) return json(body, status);
    return new Response('{}', { status: 404 });
  });
}

function renderPage() {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  return render(
    <QueryClientProvider client={client}>
      <LicensePage />
    </QueryClientProvider>,
  );
}

beforeAll(() => loadTexts('admin'));

afterEach(() => vi.restoreAllMocks());

describe('License page (CWBA-574)', () => {
  it('is a Server page in Administration', () => {
    const page = adminPages({ panels: [], sso: false, drivers: false, usersEditable: false }).find((p) => p.id === 'license');
    expect(page).toMatchObject({ group: 'server', label: 'License' });
    expect(pageOf('license')).toBe('license');
  });

  it('says when there is no license, and that nothing is blocked', async () => {
    server(none);
    renderPage();
    expect(await screen.findByTestId('license-state')).toHaveTextContent('Not licensed');
    expect(screen.getByText('No license is installed.')).toBeInTheDocument();
    expect(screen.getByText(/Nothing is blocked by the license yet/)).toBeInTheDocument();
  });

  it('shows the customer, the end and the grants with their counts', async () => {
    server(licensed);
    renderPage();
    expect(await screen.findByTestId('license-state')).toHaveTextContent('Licensed');
    expect(screen.getByText('Acme Corp')).toBeInTheDocument();
    expect(screen.getByText('Paid')).toBeInTheDocument();
    const rows = within(screen.getByRole('table')).getAllByRole('row');
    expect(rows).toHaveLength(3);
    expect(within(rows[1]!).getByText('helix.core')).toBeInTheDocument();
    expect(within(rows[1]!).getByText('No limit')).toBeInTheDocument();
    expect(within(rows[2]!).getByText('10 users')).toBeInTheDocument();
    // CWBA-1234: a grant with no end of its own ends with the license, not "Never"
    const licenseEnd = rows[1]!.querySelectorAll('td')[1]!.textContent;
    expect(licenseEnd).toMatch(/2027/);
    expect(rows[2]!.querySelectorAll('td')[1]!.textContent).toBe(licenseEnd);
    expect(within(screen.getByRole('table')).queryByText('Never')).toBeNull();
  });

  it("shows a grant's own end when it has one, and Never only when neither the grant nor the license ends (CWBA-1234)", async () => {
    server({
      ...licensed,
      license: {
        ...licensed.license,
        endsAt: null,
        grants: [
          { id: 'helix.core', effectiveAt: '2026-01-01', endsAt: '2026-06-30', count: null, unit: null, active: true },
          { id: 'helix.reports', effectiveAt: '2026-01-01', endsAt: null, count: 10, unit: 'users', active: true },
        ],
      },
    });
    renderPage();
    const rows = within(await screen.findByRole('table')).getAllByRole('row');
    expect(rows[1]!.querySelectorAll('td')[1]!.textContent).toMatch(/2026/);
    expect(rows[1]!.querySelectorAll('td')[1]!.textContent).not.toBe('Never');
    expect(within(rows[2]!).getByText('Never')).toBeInTheDocument();
  });

  it('warns about a clock set back and still shows the license', async () => {
    server({ ...licensed, state: 'NOT_LICENSED', status: 'CLOCK_ROLLBACK', warnings: [{ code: 'CLOCK_BACK', text: 'x' }] });
    renderPage();
    expect(await screen.findByRole('alert')).toHaveTextContent('The system clock is earlier than a time this server has already seen');
    expect(screen.getByText('Acme Corp')).toBeInTheDocument();
  });

  it('warns before the end', async () => {
    server({ ...licensed, state: 'ENDING', warnings: [{ code: 'ENDING', text: 'x' }] });
    renderPage();
    expect(await screen.findByRole('alert')).toHaveTextContent(/The license ends on .*2027/);
    expect(screen.getByTestId('license-state')).toHaveTextContent('Ending soon');
  });

  it('says so when the caller may not see it', async () => {
    server({ error: 'Administer Security is needed to see the license.' }, 403);
    renderPage();
    expect(await screen.findByRole('alert')).toBeInTheDocument();
  });
});
