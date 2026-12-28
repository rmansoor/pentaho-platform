/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { Button } from '@helix/ui';
import { ApiError, CONTEXT_ROOT } from '../api/http';
import { t } from '../i18n';

/** Error state for a failed load: signed out, unreachable, forbidden, or anything else (as in the console). */
export function QueryError({ error, onRetry }: { error: Error; onRetry: () => void }) {
  const api = error instanceof ApiError ? error : undefined;
  const [heading, detail] = api?.signedOut
    ? [t('common.errors.signedOut'), t('common.errors.signedOutHint')]
    : api?.unreachable
      ? [t('common.errors.unreachable'), t('common.errors.unreachableHint')]
      : api?.status === 403
        ? [t('common.errors.forbidden'), t('common.errors.forbiddenHint')]
        : [t('common.errors.generic'), error.message];

  return (
    <div role="alert" className="flex flex-col items-center gap-3 px-[18px] py-12 text-center">
      <p className="m-0 font-bold">{heading}</p>
      <p className="m-0 max-w-[48ch] text-fg-muted">{detail}</p>
      <div className="flex gap-2">
        {api?.signedOut ? (
          // The top window, so the console comes back after signing in.
          <a
            href={`${CONTEXT_ROOT}/Login`}
            target="_top"
            className="inline-flex h-9 items-center rounded-control bg-accent px-3.5 text-[13px] font-bold text-accent-ink no-underline hover:bg-accent-hover"
          >
            {t('common.signIn')}
          </a>
        ) : null}
        <Button size="sm" variant={api?.signedOut ? 'secondary' : 'primary'} onClick={onRetry}>
          {t('common.retry')}
        </Button>
      </div>
    </div>
  );
}
