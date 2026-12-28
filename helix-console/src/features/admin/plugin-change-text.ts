/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import type { StageResult } from '../../api/plugin-manager';
import { t } from '../../i18n';

/** The two texts for a change that waits for the next start: the Plugins page's, or the portal list's. */
export interface StagedKeys {
  install: string;
  upgrade: string;
}

const FILE_KEYS: StagedKeys = { install: 'admin.plugins.installStaged', upgrade: 'admin.plugins.upgradeStaged' };

/**
 * What happened to an install or upgrade, from the server's answer (CWBA-840, CWBA-1236). A new plugin that only brings
 * connectors is in use at once (appliedNow); anything else, upgrades included, waits for the next start. Used by
 * Install or upgrade… with a file and by "From the portal".
 */
export function stagedText(
  change: { action: 'install' | 'upgrade'; name: string; version: string },
  r: StageResult | undefined,
  keys: StagedKeys = FILE_KEYS,
): string {
  const { action, name, version } = change;
  if (r?.appliedNow) {
    return r.connectorProblems.length > 0
      ? t('admin.plugins.installedNowProblems', { name, version, problems: r.connectorProblems.join('; ') })
      : t('admin.plugins.installedNow', { name, version });
  }
  return t((action === 'install' ? keys.install : keys.upgrade) as never, { name, version });
}
