/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { Link } from '@tanstack/react-router';
import { Cog } from 'lucide-react';
import { Card } from '@helix/ui';
import { usePluginNewItems } from '../../api/plugin-menu';
import { t } from '../../i18n';

/**
 * Where the pipeline settings are (CWBA-785, AD6): execution policy, Folders for browsing and the assistant settings
 * live on the Pipelines start page, so Pipeline runs points there instead of keeping a second copy. Shown only
 * when Studio Pipelines is installed; its start page is the address its New entry opens, without the query.
 */
export function PipelineSettingsCard() {
  const items = usePluginNewItems();
  const entry = items.data?.find((i) => i.url.includes('/studio-pipelines/'));
  if (!entry) return null;
  const home = entry.url.split('?')[0]!;
  return (
    <Card className="flex flex-wrap items-center gap-3 px-[18px] py-3.5">
      <span aria-hidden="true" className="grid size-[30px] shrink-0 place-items-center rounded-[9px] bg-accent-soft text-accent">
        <Cog size={16} />
      </span>
      <span className="flex min-w-0 flex-1 flex-col">
        <h2 className="m-0 text-[15px] font-bold">{t('admin.pipelineSettings.title')}</h2>
        <span className="text-[13px] text-fg-muted">{t('admin.pipelineSettings.text')}</span>
      </span>
      <Link
        to="/content"
        search={{ url: home, title: entry.label }}
        className="inline-flex h-8 items-center gap-1.5 rounded-control border border-border bg-surface px-3 text-[13px] font-semibold text-fg no-underline hover:bg-accent-soft"
      >
        {t('admin.pipelineSettings.open')}
      </Link>
    </Card>
  );
}
