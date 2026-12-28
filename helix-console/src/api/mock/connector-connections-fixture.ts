/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { DatasetError } from '../datasets';
import type { ConnectorConnection, ConnectorConnectionChange, ConnectorConnectionsApi, ConnectorTable } from '../connector-connections';
import type { Connector } from '../datasources';

/** A native test connector (CWBA-717): a shop API with a host and a secret token. */
export const SHOP_CONNECTOR: Connector = {
  id: 'shop',
  name: 'Shop API (test connector)',
  description: 'Orders and customers from a web shop.',
  category: 'saas',
  kind: 'native',
  type: null,
  icon: null,
  capabilities: ['read', 'write', 'browse', 'test'],
  properties: [
    { name: 'host', label: 'Host', type: 'string', required: true, secret: false, default: null, values: null, group: 'basic', showWhen: null, help: null },
    { name: 'region', label: 'Region', type: 'enum', required: false, secret: false, default: 'eu', values: ['eu', 'us'], group: 'basic', showWhen: null, help: null },
    { name: 'token', label: 'API token', type: 'string', required: true, secret: true, default: null, values: null, group: 'auth', showWhen: null, help: null },
  ],
};

const TABLES: ConnectorTable[] = [
  { namespace: ['shop'], name: 'orders' },
  { namespace: ['shop'], name: 'customers' },
];

/**
 * Connector connections in memory. "Shop" (host shop.example.com) connects; any other host fails. Secrets are kept
 * here only to check what was sent: a read never returns one.
 */
export function createFixtureConnectorConnections(): ConnectorConnectionsApi & { sent: ConnectorConnectionChange[] } {
  const secrets = new Map<string, Record<string, string>>([['c-1', { token: 'fixture-token' }]]);
  const items: ConnectorConnection[] = [
    {
      id: 'c-1',
      name: 'Shop',
      connector: 'shop',
      installed: true,
      settings: { host: 'shop.example.com', region: 'eu' },
      secrets: { token: true },
      shares: [{ kind: 'role', name: 'Business Analyst', access: ['READ'] }],
      createdBy: 'admin',
    },
  ];
  const sent: ConnectorConnectionChange[] = [];
  const view = (c: ConnectorConnection): ConnectorConnection => structuredClone({ ...c, secrets: Object.fromEntries(Object.keys(secrets.get(c.id) ?? {}).map((k) => [k, true])) });
  const apply = (id: string, change: ConnectorConnectionChange, old?: ConnectorConnection): ConnectorConnection => {
    if (!change.name.trim()) throw new DatasetError(422, 'validation-failed', 'Enter a name', 'name');
    if (items.some((c) => c.id !== id && c.name.toLowerCase() === change.name.trim().toLowerCase())) {
      throw new DatasetError(409, 'already-exists', `A connection named "${change.name}" already exists`, 'name');
    }
    const kept = { ...(secrets.get(id) ?? {}) };
    const settingsChanged = old && JSON.stringify(old.settings) !== JSON.stringify(change.settings);
    for (const [k, v] of Object.entries(change.secrets)) if (v === '') delete kept[k];
    if (settingsChanged) for (const k of Object.keys(kept)) if (change.secrets[k] === undefined) {
      throw new DatasetError(422, 'validation-failed', 'Enter the API token again: the settings changed', `secrets.${k}`);
    }
    for (const [k, v] of Object.entries(change.secrets)) if (v) kept[k] = v;
    if (!kept.token) throw new DatasetError(422, 'validation-failed', 'Enter the API token', 'secrets.token');
    secrets.set(id, kept);
    return { id, name: change.name.trim(), connector: change.connector, installed: true, settings: { ...change.settings }, secrets: {}, shares: structuredClone(change.shares), usableByWorkers: change.usableByWorkers };
  };
  return {
    sent,
    async list() {
      return items.map(view);
    },
    async create(change) {
      sent.push(structuredClone(change));
      const c = apply(`c-${items.length + 1}`, change);
      items.push(c);
      return view(c);
    },
    async update(id, change) {
      sent.push(structuredClone(change));
      const i = items.findIndex((c) => c.id === id);
      if (i < 0) throw new DatasetError(404, 'not-found', 'No such connection');
      items[i] = apply(id, change, items[i]);
      return view(items[i]!);
    },
    async remove(id, confirm) {
      const c = items.find((x) => x.id === id);
      if (c?.name === 'Shop' && !confirm) {
        throw new DatasetError(409, 'in-use', 'Datasets read from this connection', undefined, [{ path: 'orders', message: 'Shop orders' }]);
      }
      items.splice(items.indexOf(c!), 1);
      secrets.delete(id);
    },
    async test(change, id) {
      const host = change?.settings.host ?? items.find((c) => c.id === id)?.settings.host;
      return host === 'shop.example.com' ? { ok: true } : { ok: false, error: `Couldn't reach ${host ?? 'the host'}` };
    },
    async shared(access) {
      return items
        .map((c) => ({ id: c.id, name: c.name, connector: c.connector, access: ['READ', 'WRITE'] as Array<'READ' | 'WRITE'> }))
        .filter((c) => !access || c.access.includes(access));
    },
    async tables() {
      return structuredClone(TABLES);
    },
    async columns() {
      return [
        { name: 'id', type: 'INTEGER', nullable: false },
        { name: 'customer', type: 'STRING', nullable: true },
        { name: 'amount', type: 'DECIMAL', nullable: true },
        { name: 'day', type: 'DATE', nullable: true },
      ];
    },
    async preview() {
      return {
        columns: [
          { name: 'id', type: 'INTEGER', nullable: false },
          { name: 'customer', type: 'STRING', nullable: true },
        ],
        rows: [
          [1, 'Ann'],
          [2, 'Bo'],
        ],
        truncated: false,
      };
    },
  };
}
