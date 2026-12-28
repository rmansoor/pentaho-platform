/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useSession } from '../../api/repo-context';
import { Blockable } from '../../shell/Blockable';
import { usePluginAreas } from '../../api/plugin-menu';
import { ContentFrame } from '../viewer/ContentFrame';
import { t } from '../../i18n';

/** A plugin perspective as an area of the console (CWBA-41, PLG-01): its page, in the content frame. */
export function PluginAreaPage({ id }: { id: string }) {
  const session = useSession();
  const areas = usePluginAreas(session.data?.perspectives);
  const area = areas.data?.find((a) => a.id === id);
  const loading = session.isPending || (areas.isPending && !!session.data?.perspectives.length);
  return (
    <div className="-mx-4 -mb-6 flex h-[calc(100dvh-var(--hx-topbar-h)-var(--hx-tabs-h,0px))] flex-col md:-mx-8">
      <Blockable><header className="px-4 pb-3 md:px-8">
        <h1 className="m-0 truncate text-[22px] font-extrabold tracking-[-0.02em]">{area?.label ?? (loading ? '' : t('shell.plugins.notFoundTitle'))}</h1>
      </header></Blockable>
      <div className="min-h-0 flex-1 border-t border-divider bg-surface">
        {area ? (
          <ContentFrame key={area.url} src={area.url} title={area.label} />
        ) : loading ? (
          <p className="m-0 p-8 text-fg-muted">{t('common.loading')}</p>
        ) : (
          <p role="alert" className="m-0 p-8 text-fg-muted">
            {t('shell.plugins.notFound', { id })}
          </p>
        )}
      </div>
    </div>
  );
}
