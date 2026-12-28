/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { CONNECTOR_TYPE_PREFIX, type DatabaseType } from '../../api/datasources';

/**
 * CWBA-1037: one entry per database in the type list. A built-in (Kettle) database type and an installed JDBC connector
 * with the same display name are one database: the list offers the connector under the database's name, and a
 * "Use the server's built-in driver" checkbox switches to the built-in type (JNDI, or a driver in the server's library).
 * Pairing is by display name, not by the connector's Kettle dialect: AlloyDB and CockroachDB reuse the PostgreSQL dialect
 * but are other databases and stay separate.
 */
export interface Twin {
  connector: string;
  builtIn: string;
}

const key = (name: string) => name.trim().toLocaleLowerCase('en');
export const isConnectorType = (shortName: string) => shortName.startsWith(CONNECTOR_TYPE_PREFIX);

/** Each built-in type's connector twin, by the built-in type's short name. */
export function twins(types: DatabaseType[]): Map<string, Twin> {
  const builtIns = new Map<string, string>();
  for (const ty of types) if (!isConnectorType(ty.shortName) && !builtIns.has(key(ty.name))) builtIns.set(key(ty.name), ty.shortName);
  const out = new Map<string, Twin>();
  for (const ty of types) {
    if (!isConnectorType(ty.shortName)) continue;
    const builtIn = builtIns.get(key(ty.name));
    if (builtIn && !out.has(builtIn)) out.set(builtIn, { connector: ty.shortName, builtIn });
  }
  return out;
}

/** The twin a type belongs to, either side, or undefined. */
export function twinOf(types: DatabaseType[], shortName: string): Twin | undefined {
  for (const tw of twins(types).values()) if (tw.connector === shortName || tw.builtIn === shortName) return tw;
  return undefined;
}

export interface TypeOption {
  value: string;
  label: string;
}

/**
 * The type list: built-in types, with a paired one offered as its connector (or as itself, labelled, when that is the
 * selected type); then, for the "Connector plugins" group, the connectors with no built-in twin.
 */
export function typeOptions(types: DatabaseType[], selected: string, builtInLabel: (name: string) => string): { main: TypeOption[]; connectors: TypeOption[] } {
  const pairs = twins(types);
  const paired = new Set([...pairs.values()].map((p) => p.connector));
  const main = types
    .filter((ty) => !isConnectorType(ty.shortName))
    .map((ty) => {
      const twin = pairs.get(ty.shortName);
      if (!twin) return { value: ty.shortName, label: ty.name };
      return selected === ty.shortName ? { value: ty.shortName, label: builtInLabel(ty.name) } : { value: twin.connector, label: ty.name };
    });
  const connectors = types.filter((ty) => isConnectorType(ty.shortName) && !paired.has(ty.shortName)).map((ty) => ({ value: ty.shortName, label: ty.name }));
  return { main, connectors };
}

/** Whether a built-in type of this name exists: a connector still waiting for its driver is then named as the connector. */
export const hasBuiltInNamed = (types: DatabaseType[], name: string) =>
  types.some((ty) => !isConnectorType(ty.shortName) && key(ty.name) === key(name));
