/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it } from 'vitest';
import type { DatabaseType } from '../../api/datasources';
import { hasBuiltInNamed, twinOf, twins, typeOptions } from './typeChoices';

const ty = (name: string, shortName: string): DatabaseType => ({ name, shortName, accessTypes: ['NATIVE'] });
const TYPES = [
  ty('Hypersonic', 'HYPERSONIC'),
  ty('PostgreSQL', 'POSTGRESQL'),
  ty('Snowflake', 'SNOWFLAKEHV'),
  ty('Greenplum', 'GREENPLUM'),
  ty('PostgreSQL', 'CONNECTOR_POSTGRESQL'),
  ty('Snowflake', 'CONNECTOR_SNOWFLAKE'),
  // reuse the PostgreSQL dialect, but are other databases
  ty('AlloyDB for PostgreSQL', 'CONNECTOR_ALLOYDB'),
  ty('CockroachDB', 'CONNECTOR_COCKROACHDB'),
];
const label = (name: string) => `${name} (built-in driver)`;

describe('one entry per database (CWBA-1037)', () => {
  it('pairs a built-in type with the connector of the same name', () => {
    expect([...twins(TYPES).values()]).toEqual([
      { connector: 'CONNECTOR_POSTGRESQL', builtIn: 'POSTGRESQL' },
      { connector: 'CONNECTOR_SNOWFLAKE', builtIn: 'SNOWFLAKEHV' },
    ]);
  });

  it('lists PostgreSQL and Snowflake once, as their connector', () => {
    const { main, connectors } = typeOptions(TYPES, '', label);
    const labels = [...main, ...connectors].map((o) => o.label);
    expect(labels.filter((l) => l === 'PostgreSQL')).toHaveLength(1);
    expect(labels.filter((l) => l === 'Snowflake')).toHaveLength(1);
    expect(main.find((o) => o.label === 'PostgreSQL')?.value).toBe('CONNECTOR_POSTGRESQL');
    expect(main.find((o) => o.label === 'Snowflake')?.value).toBe('CONNECTOR_SNOWFLAKE');
  });

  it('keeps AlloyDB and CockroachDB separate, in the connector group', () => {
    const { connectors } = typeOptions(TYPES, '', label);
    expect(connectors.map((o) => o.value)).toEqual(['CONNECTOR_ALLOYDB', 'CONNECTOR_COCKROACHDB']);
    expect(twinOf(TYPES, 'CONNECTOR_ALLOYDB')).toBeUndefined();
    expect(twinOf(TYPES, 'CONNECTOR_COCKROACHDB')).toBeUndefined();
  });

  it('shows the built-in type, labelled, when it is the selected one', () => {
    const { main } = typeOptions(TYPES, 'POSTGRESQL', label);
    expect(main.find((o) => o.value === 'POSTGRESQL')?.label).toBe('PostgreSQL (built-in driver)');
    expect(main.some((o) => o.value === 'CONNECTOR_POSTGRESQL')).toBe(false);
    expect(twinOf(TYPES, 'POSTGRESQL')).toEqual({ connector: 'CONNECTOR_POSTGRESQL', builtIn: 'POSTGRESQL' });
  });

  it('leaves the built-in type alone when no connector shares its name', () => {
    const only = TYPES.filter((t) => !t.shortName.startsWith('CONNECTOR_'));
    expect(typeOptions(only, '', label).main.map((o) => o.value)).toEqual(['HYPERSONIC', 'POSTGRESQL', 'SNOWFLAKEHV', 'GREENPLUM']);
    expect(twins(only).size).toBe(0);
  });

  it('matches names whatever their case and spacing', () => {
    expect(twins([ty('MySQL', 'MYSQL'), ty(' mysql ', 'CONNECTOR_MYSQL')]).get('MYSQL')?.connector).toBe('CONNECTOR_MYSQL');
    expect(hasBuiltInNamed(TYPES, 'snowflake')).toBe(true);
    expect(hasBuiltInNamed(TYPES, 'ClickHouse')).toBe(false);
  });
});
