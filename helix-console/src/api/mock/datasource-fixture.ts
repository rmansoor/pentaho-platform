/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { connectionFormFrom, describeTest, type DataSource, type DataSourceSource, type EditableModels } from '../datasources';
import { createFixtureConnectorConnections, SHOP_CONNECTOR } from './connector-connections-fixture';

/** The sample install's data sources (matches a fresh Pentaho Server 11.1). */
const SAMPLE: DataSource[] = [
  { kind: 'jdbc', id: 'AgileBI', detail: 'MonetDB · localhost:50006/pentaho-instaview' },
  { kind: 'jdbc', id: 'SampleData', detail: 'Hypersonic · localhost:9001/SampleData (JNDI)' },
  { kind: 'analysis', id: 'SampleData', downloadUrl: '#SampleData.mondrian.xml' },
  { kind: 'analysis', id: 'SteelWheels', downloadUrl: '#SteelWheels.mondrian.xml' },
  { kind: 'metadata', id: 'steel-wheels.xmi', downloadUrl: '#steel-wheels.xmi' },
];

/** Every analysis and metadata data source in SAMPLE may be edited, unless the test says otherwise. */
export function createFixtureDataSourceSource(
  initial: DataSource[] = SAMPLE,
  designer = true,
  editable: EditableModels = { analysis: new Set(['SampleData', 'SteelWheels']), metadata: new Set(['steel-wheels.xmi', 'Sample_CSV.xmi']) },
): DataSourceSource & { saved: Array<Record<string, unknown>> } {
  const items = structuredClone(initial);
  const connections = new Map<string, Record<string, unknown>>([
    ['Memory', { name: 'Memory', databaseType: { name: 'H2 (test connector)', shortName: 'CONNECTOR_H2' }, accessType: 'NATIVE', databaseName: 'mem1', username: 'sa', password: null, attributes: { HELIX_SECRETS_ID: 's-1', mode: 'regular', legacyToken: '', trace: 'false' } }],
    ['Gone', { name: 'Gone', databaseType: { name: 'Old connector', shortName: 'CONNECTOR_GONE' }, accessType: 'NATIVE', databaseName: 'x', password: null, attributes: {} }],
    ['Shop MySQL', { name: 'Shop MySQL', databaseType: { name: 'MySQL', shortName: 'CONNECTOR_MYSQL' }, accessType: 'NATIVE', databaseName: 'shop', password: null, attributes: {} }],
    ['SampleData', { name: 'SampleData', databaseType: { name: 'Hypersonic', shortName: 'HYPERSONIC' }, accessType: 'JNDI', databaseName: 'SampleData', password: null, attributes: { keep: 'me' } }],
  ]);
  const saved: Array<Record<string, unknown>> = [];
  return {
    saved,
    connectorConnections: createFixtureConnectorConnections(),
    async modelDesigner() {
      return designer;
    },
    async editableModels() {
      return editable;
    },
    async databaseTypes() {
      return [
        { name: 'Generic database', shortName: 'GENERIC', accessTypes: ['NATIVE', 'JNDI'] },
        { name: 'Hypersonic', shortName: 'HYPERSONIC', accessTypes: ['NATIVE', 'JNDI'], defaultPort: 9001 },
        { name: 'PostgreSQL', shortName: 'POSTGRESQL', accessTypes: ['NATIVE', 'JNDI'], defaultPort: 5432 },
        { name: 'H2 (test connector)', shortName: 'CONNECTOR_H2', accessTypes: ['NATIVE'] },
      ];
    },
    // An H2 test connector (CWBA-622): every kind of setting the form generates
    async connectors() {
      return [
        {
          id: 'h2',
          name: 'H2 (test connector)',
          description: 'An in-memory database for tests.',
          category: 'database',
          kind: 'jdbc',
          type: 'CONNECTOR_H2',
          icon: 'connectors/v1/h2/icon',
          capabilities: ['read', 'write', 'test'],
          properties: [
            { name: 'database', label: 'Database', type: 'string', required: true, secret: false, default: null, values: null, group: 'basic', showWhen: null, help: null },
            { name: 'user', label: 'User', type: 'string', required: false, secret: false, default: null, values: null, group: 'auth', showWhen: null, help: null },
            { name: 'password', label: 'Password', type: 'string', required: false, secret: true, default: null, values: null, group: 'auth', showWhen: null, help: null },
            { name: 'mode', label: 'Mode', type: 'enum', required: true, secret: false, default: 'regular', values: ['regular', 'legacy'], group: 'advanced', showWhen: null, help: 'How H2 behaves' },
            { name: 'legacyToken', label: 'Legacy token', type: 'string', required: true, secret: true, default: null, values: null, group: 'advanced', showWhen: { property: 'mode', equals: ['legacy'] }, help: null },
            { name: 'trace', label: 'Trace', type: 'bool', required: false, secret: false, default: false, values: null, group: 'advanced', showWhen: null, help: null },
          ],
        },
        SHOP_CONNECTOR,
      ];
    },
    // CWBA-772: a connector whose driver an administrator installs, not installed yet
    async driverNeeded() {
      return [
        {
          id: 'mysql',
          name: 'MySQL',
          type: 'CONNECTOR_MYSQL',
          driver: 'MySQL Connector/J',
          acceptedVersions: '>=8.0.33 <10.0.0',
          licence: 'GPL-2.0-only WITH Universal-FOSS-exception-1.0',
          downloadUrl: 'https://dev.mysql.com/downloads/connector/j/',
        },
      ];
    },
    async getConnection(name) {
      const c = connections.get(name);
      if (!c) throw new Error(`No connection ${name}`);
      return connectionFormFrom(structuredClone(c));
    },
    // Host "db.example.com" connects; anything else fails.
    async testConnection(body) {
      const c = JSON.parse(body) as Record<string, unknown>;
      return c.hostname === 'db.example.com' || c.accessType === 'JNDI'
        ? describeTest(c, 200, { connected: true })
        : describeTest(c, 200, { connected: false, reason: 'unreachable' });
    },
    async saveConnection(name, body) {
      const c = JSON.parse(body) as Record<string, unknown>;
      saved.push(c);
      connections.set(name, c);
      if (!items.some((i) => i.kind === 'jdbc' && i.id === name)) items.push({ kind: 'jdbc', id: name, detail: String((c.databaseType as { name: string }).name) });
    },
    async list() {
      return structuredClone(items);
    },
    async remove(source) {
      const index = items.findIndex((i) => i.kind === source.kind && i.id === source.id);
      if (index < 0) throw new Error('Nothing was removed');
      items.splice(index, 1);
    },
  };
}
