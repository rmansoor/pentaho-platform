/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { Button, Card, cn } from '@helix/ui';
import { useEngines, type EngineId } from '../../api/engines';
import { t } from '../../i18n';

const ENGINES: EngineId[] = ['reporting', 'pipelines', 'analysis'];

/**
 * CWBA-1032: the optional engines at the top of Administration > Plugins: Reporting, Pipelines and Analysis, each
 * installed or not, with Install for the ones that aren't. Nothing shows for a server that doesn't say.
 */
export function EnginesCard({ onOpenCatalog }: { onOpenCatalog?: () => void }) {
  const engines = useEngines();
  if (!engines.engines) return null;
  return (
    <Card className="px-[18px] py-3.5">
      <h2 className="m-0 mb-2 text-[15px] font-bold">{t('admin.plugins.engines.title')}</h2>
      <ul className="m-0 grid list-none gap-2 p-0 sm:grid-cols-3">
        {ENGINES.map((id) => {
          const s = engines.state(id);
          const status = !s.runtime ? 'missing' : !s.designer ? 'noDesigner' : 'installed';
          return (
            <li key={id} className="flex items-center gap-2 rounded-control border border-divider px-3 py-2">
              <span className="font-semibold">{t(`common.engines.names.${id}`)}</span>
              <span className={cn('text-[12.5px]', status === 'installed' ? 'text-fg-muted' : 'font-semibold text-warning-fg')}>
                {t(`admin.plugins.engines.${status}`)}
              </span>
              <span className="flex-1" />
              {status !== 'installed' && onOpenCatalog && (
                <Button size="sm" onClick={onOpenCatalog}>
                  {t('common.engines.install')}
                </Button>
              )}
            </li>
          );
        })}
      </ul>
    </Card>
  );
}
