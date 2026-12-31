/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { Link } from '@tanstack/react-router';
import { Eye } from 'lucide-react';
import { t } from '../../i18n';
import { useEngines } from '../../api/engines';
import { StagingSettingsCard } from '../datasets/StagingSettingsCard';
import { AssistantSettingsCard } from '../datasets/AssistantSettingsCard';
import { AiProvidersCard } from './AiProvidersCard';
import { ApiConnectionsCard } from '../datasets/ApiConnectionsCard';
import { VfsConnectionsCard } from '../datasets/VfsConnectionsCard';
import { FileConnectionAccessCard } from '../datasets/FileConnectionAccessCard';
import { FormerCloudConnectionsCard } from '../datasets/FormerCloudConnectionsCard';
import { ServerFoldersCard } from '../datasets/ServerFoldersCard';
import { ConnectorDataFoldersCard } from './ConnectorDataFoldersCard';
import { TransformationSettingsCard } from '../datasets/TransformationSettingsCard';
import { GuardedCard } from './NeedsPermission';

/*
 * The data settings that were all on Settings (CWBA-786): one job per page. Each card keeps its own Save.
 */

/** Connections: file storage (VFS), REST APIs, and which file connections datasets may read. */
export function ConnectionsPage() {
  return (
    <div className="flex max-w-[720px] flex-col gap-5">
      {/* what users see of these, on Connections and models (CWBA-785, C2) */}
      <Link
        to="/connections"
        search={{ tab: 'cloud' }}
        className="inline-flex h-8 items-center gap-1.5 self-start rounded-control border border-border bg-surface px-3 text-[13px] font-semibold text-fg no-underline hover:bg-accent-soft"
      >
        <Eye size={15} aria-hidden="true" />
        {t('datasources.shared.seeAsUsers')}
      </Link>
      <ServerFoldersCard />
      <ConnectorDataFoldersCard />
      <VfsConnectionsCard />
      <FormerCloudConnectionsCard />
      <GuardedCard card="api-connections" title={t('datasets.apiConnections.title')}>
        <ApiConnectionsCard />
      </GuardedCard>
      <FileConnectionAccessCard />
    </div>
  );
}

/** Data storage: where uploaded files are loaded, and how transformations behind datasets run. */
export function StoragePage() {
  // CWBA-1034: transformation datasets need the Pipelines engine
  const pipelines = useEngines().state('pipelines').runtime;
  return (
    <div className="flex max-w-[720px] flex-col gap-5">
      <GuardedCard card="staging" title={t('datasets.staging.title')}>
        <StagingSettingsCard />
      </GuardedCard>
      {pipelines && <TransformationSettingsCard />}
    </div>
  );
}

/** AI providers (CWBA-969): the provider of all assistants, then whether Datasets offers its modeling assistant. */
export function AiProvidersPage() {
  return (
    <div className="flex max-w-[860px] flex-col gap-5">
      <AiProvidersCard />
      <AssistantSettingsCard />
    </div>
  );
}
