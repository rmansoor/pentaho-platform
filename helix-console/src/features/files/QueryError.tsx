/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { Button } from '@helix/ui';
import { ApiError, signInUrl } from '../../api/http';
import { t } from '../../i18n';
import { useSession } from '../../api/repo-context';
import { EngineMissing } from './EngineMissing';

/** Error state for a failed load: signed out, unreachable, missing/forbidden, or anything else. */
export function QueryError({
  error,
  onRetry,
  secondary,
}: {
  error: Error;
  onRetry: () => void;
  secondary?: { label: string; onClick: () => void };
}) {
  const api = error instanceof ApiError ? error : undefined;
  // CWBA-1032: the server said an engine plugin isn't installed: say which, never "couldn't load"
  if (api?.engine) return <EngineFailure engine={api.engine} />;
  const [heading, detail] = api?.signedOut
    ? [t('common.errors.signedOut'), t('common.errors.signedOutHint')]
    : api?.unreachable
      ? [t('common.errors.unreachable'), t('common.errors.unreachableHint')]
      : api && (api.status === 403 || api.status === 404)
        ? [t('common.errors.unavailable'), t('common.errors.unavailableHint')]
        : [t('common.errors.generic'), error.message];

  return (
    <div role="alert" className="flex flex-col items-center gap-3 px-[18px] py-12 text-center">
      <p className="m-0 font-bold">{heading}</p>
      <p className="m-0 max-w-[48ch] text-fg-muted">{detail}</p>
      <div className="flex gap-2">
        {api?.signedOut ? (
          <a
            href={signInUrl()}
            className="inline-flex h-9 items-center rounded-control bg-accent px-3.5 text-[13px] font-bold text-accent-ink no-underline hover:bg-accent-hover"
          >
            {t('common.signIn')}
          </a>
        ) : null}
        <Button size="sm" variant={api?.signedOut ? 'secondary' : 'primary'} onClick={onRetry}>
          {t('common.retry')}
        </Button>
        {secondary && !api?.signedOut && (
          <Button size="sm" onClick={secondary.onClick}>
            {secondary.label}
          </Button>
        )}
      </div>
    </div>
  );
}

function EngineFailure({ engine }: { engine: NonNullable<ApiError['engine']> }) {
  const isAdministrator = !!useSession().data?.isAdministrator;
  return <EngineMissing engine={engine.engine} designer={engine.part === 'designer'} isAdministrator={isAdministrator} />;
}
