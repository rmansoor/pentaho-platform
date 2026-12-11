import { ExternalLink } from 'lucide-react';
import type { TrayWorker } from '../api/tray';
import { t } from '../i18n';
import { carteStatusUrl } from './format';

/**
 * A worker's address, linking to Carte's own status page in a new tab (CWDI-193): what is running, what ran, and
 * each run's log. The page is served by Carte, so it asks for Carte's login and needs the browser to reach the
 * worker. Addresses that aren't http(s) stay plain text.
 */
export function CarteLink({ worker }: { worker: Pick<TrayWorker, 'name' | 'advertisedUrl'> }) {
  const href = carteStatusUrl(worker.advertisedUrl);
  if (!href) return <>{worker.advertisedUrl}</>;
  return (
    <a
      href={href}
      target="_blank"
      rel="noopener noreferrer"
      aria-label={t('tray.carte.open', { name: worker.name })}
      title={t('tray.carte.title', { url: href })}
      className="inline-flex max-w-full items-center gap-1 text-accent hover:underline"
    >
      <span className="truncate">{worker.advertisedUrl}</span>
      <ExternalLink aria-hidden="true" className="size-3 shrink-0" />
    </a>
  );
}
