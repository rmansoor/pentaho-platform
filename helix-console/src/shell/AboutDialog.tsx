/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useQuery } from '@tanstack/react-query';
import { Button, Dialog } from '@helix/ui';
import { getText } from '../api/http';
import { useSession } from '../api/repo-context';
import { t } from '../i18n';
import { useBrand } from './brand';

/**
 * About (ACC-02, CWBA-363): the version and build the server runs, from the bootstrap or, on a
 * server without it, GET /api/version/show, and where the licence and third-party notices are.
 * Under a brand (CWBA-1487) the title has the brand's name; "Built on Helix" and the licence can't be changed.
 */
export function AboutDialog({ open, onClose }: { open: boolean; onClose: () => void }) {
  const session = useSession();
  const fromBootstrap = session.data?.productVersion ?? '';
  const version = useQuery({
    queryKey: ['version'],
    queryFn: ({ signal }) => getText('/version/show', signal, 'text/plain').then((v) => v.trim()),
    enabled: open && !fromBootstrap && !session.isPending,
    staleTime: Infinity,
  });
  const shown = fromBootstrap || version.data || '';
  const branded = !useBrand((b) => b.isDefault);
  return (
    <Dialog
      open={open}
      onClose={onClose}
      title={t('shell.about.title')}
      actions={
        <Button size="sm" variant="primary" onClick={onClose}>
          {t('common.close')}
        </Button>
      }
    >
      <dl className="m-0 grid grid-cols-[auto_1fr] gap-x-4 gap-y-2">
        <dt className="font-semibold text-fg-soft">{t('shell.about.version')}</dt>
        <dd className="m-0 font-mono text-[13px]">{shown || (version.isFetching || session.isPending ? t('common.loading') : t('shell.about.unknown'))}</dd>
      </dl>
      {branded && <p className="m-0 mt-4">{t('shell.about.builtOn')}</p>}
      <p className="m-0 mt-4 text-[13px] text-fg-muted">{t('shell.about.licence')}</p>
    </Dialog>
  );
}

/** The documentation link, when it is an http(s) address; null otherwise (nothing configured, or anything else). */
export function documentationLink(url: string | undefined): string | null {
  const value = url?.trim();
  if (!value) return null;
  try {
    const parsed = new URL(value, window.location.origin);
    return parsed.protocol === 'https:' || parsed.protocol === 'http:' ? parsed.href : null;
  } catch {
    return null;
  }
}
