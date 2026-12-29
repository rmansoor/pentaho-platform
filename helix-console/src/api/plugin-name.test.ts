/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it } from 'vitest';
import { installedPluginsSchema, readableName } from './plugin-manager';

describe('plugin names (CWBA-785)', () => {
  it('names a plugin whose title is an unresolved message key from its id', () => {
    expect(readableName('${title-data-access}', 'data-access')).toBe('Data access');
    expect(readableName('', 'pentaho-pdi-platform-plugin')).toBe('Pentaho pdi platform plugin');
    expect(readableName('Studio Reporting', 'studio-reporting')).toBe('Studio Reporting');
  });

  it('applies it to the installed list', () => {
    const parsed = installedPluginsSchema.parse({
      restartNeeded: false,
      plugins: [{ id: 'data-access', name: '${title-data-access}', builtIn: true, status: 'running' }],
    });
    expect(parsed.plugins[0]?.name).toBe('Data access');
  });
});
