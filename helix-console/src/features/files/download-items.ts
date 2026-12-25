import { toast } from '@helix/ui';
import { downloadItemsUrl, startDownload, type DownloadItemsCheck, type RepoSource } from '../../api/repo';
import { t } from '../../i18n';
import { formatSize } from './format';

/**
 * CWBA-480: downloads several items of one folder as one zip. Asks the server first, so a refusal or the size is
 * shown here; then the browser saves the zip.
 */
export async function downloadItems(source: RepoSource, folder: string, names: string[]): Promise<void> {
  let check: DownloadItemsCheck;
  try {
    check = await source.checkDownloadItems(folder, names);
  } catch {
    check = { ok: false, reason: 'failed' };
  }
  if (check.ok) {
    startDownload(downloadItemsUrl(folder, names));
    toast(t('files.downloadStarted', { name: folder.slice(folder.lastIndexOf('/') + 1) || 'files' }));
  } else if (check.reason === 'tooLarge') {
    toast(t('files.downloadTooLarge', { size: formatSize(check.size), limit: formatSize(check.limit) }), { tone: 'danger' });
  } else {
    toast(t(`files.downloadItemsFailed.${check.reason}`), { tone: 'danger' });
  }
}

