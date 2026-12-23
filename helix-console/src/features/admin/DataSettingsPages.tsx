import { StagingSettingsCard } from '../datasets/StagingSettingsCard';
import { AssistantSettingsCard } from '../datasets/AssistantSettingsCard';
import { ApiConnectionsCard } from '../datasets/ApiConnectionsCard';
import { VfsConnectionsCard } from '../datasets/VfsConnectionsCard';
import { FileConnectionAccessCard } from '../datasets/FileConnectionAccessCard';
import { TransformationSettingsCard } from '../datasets/TransformationSettingsCard';

/*
 * The data settings that were all on Settings (CWBA-786): one job per page. Each card keeps its own Save.
 */

/** Connections: file storage (VFS), REST APIs, and which file connections datasets may read. */
export function ConnectionsPage() {
  return (
    <div className="flex max-w-[720px] flex-col gap-5">
      <VfsConnectionsCard />
      <ApiConnectionsCard />
      <FileConnectionAccessCard />
    </div>
  );
}

/** Data storage: where uploaded files are loaded, and how transformations behind datasets run. */
export function StoragePage() {
  return (
    <div className="flex max-w-[720px] flex-col gap-5">
      <StagingSettingsCard />
      <TransformationSettingsCard />
    </div>
  );
}

/** Modeling assistant. */
export function AssistantPage() {
  return (
    <div className="flex max-w-[720px] flex-col gap-5">
      <AssistantSettingsCard />
    </div>
  );
}
