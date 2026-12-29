/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useNavigate } from '@tanstack/react-router';
import { Button } from '@helix/ui';
import type { EngineId } from '../../api/engines';
import { t } from '../../i18n';

/**
 * Content whose engine plugin isn't installed (CWBA-1032): says which plugin it needs. An administrator gets Install
 * it, which opens the plugin catalog; anyone else is asked to tell their administrator. Never an error.
 */
export function EngineMissing({
  engine,
  designer = false,
  isAdministrator,
  compact = false,
  message: given,
  children,
}: {
  engine: EngineId;
  /** Only the designer is missing: viewing works, editing doesn't. */
  designer?: boolean;
  isAdministrator: boolean;
  /** One line, for a banner or a sheet, instead of a whole page's message. */
  compact?: boolean;
  /** Instead of "This needs the … plugin." */
  message?: string;
  children?: React.ReactNode;
}) {
  const navigate = useNavigate();
  const name = t(`common.engines.names.${engine}`);
  const message = given ?? (designer ? t('common.engines.needsDesigner', { engine: name }) : t('common.engines.needs', { engine: name }));
  const install = isAdministrator ? (
    <Button size="sm" onClick={() => void navigate({ to: '/admin', search: { tab: 'catalog' } })}>
      {t('common.engines.install')}
    </Button>
  ) : null;
  if (compact) {
    return (
      <div role="status" className="flex flex-wrap items-center gap-2 rounded-control border border-divider bg-surface-muted px-3 py-2 text-[13px]">
        <span className="font-semibold">{message}</span>
        {isAdministrator ? install : <span className="text-fg-muted">{t('common.engines.askAdmin')}</span>}
        {children}
      </div>
    );
  }
  return (
    <div role="status" className="flex flex-col items-center gap-3 px-[18px] py-12 text-center">
      <p className="m-0 font-bold">{message}</p>
      {!isAdministrator && <p className="m-0 max-w-[48ch] text-fg-muted">{t('common.engines.askAdmin')}</p>}
      <div className="flex gap-2">
        {install}
        {children}
      </div>
    </div>
  );
}
