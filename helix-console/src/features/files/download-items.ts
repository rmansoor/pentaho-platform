/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { toast } from '@helix/ui';
import { downloadItemsUrl, startDownload, type DownloadItemsCheck, type RepoSource } from '../../api/repo';
import { t } from '../../i18n';
import { formatSize } from './format';

/**
 * CWBA-480: downloads several items of one folder as one zip. Asks the server first, so a refusal or the size is
 * shown here; then the browser saves the zip.
 */
export async function downloadItems(source: RepoSource, folder: string, names: string[]): Promise<void> {
  const check: DownloadItemsCheck = await source.checkDownloadItems(folder, names).catch(() => ({ status: 0 }));
  if (check.status === 204) {
    startDownload(downloadItemsUrl(folder, names));
    toast(t('files.downloadStarted', { name: folder.slice(folder.lastIndexOf('/') + 1) || 'files' }));
    return;
  }
  toast(
    check.status === 413
      ? t('files.downloadTooLarge', { size: formatSize(check.size), limit: formatSize(check.limit) })
      : check.status === 403
        ? t('files.reasons.download')
        : check.status === 404
          ? t('files.downloadItemsGone')
          : t('files.downloadItemsFailed', { status: check.status }),
    { tone: 'danger' },
  );
}
