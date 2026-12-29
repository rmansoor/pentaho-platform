/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useId, useState, type FormEvent } from 'react';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { Copy, Download } from 'lucide-react';
import { Button, Card, toast } from '@helix/ui';
import { ApiError } from '../../api/http';
import {
  LICENSE_KEY,
  LICENSE_PENDING_KEY,
  LicenseRefusal,
  cancelPendingRequest,
  checkForUpdate,
  compact,
  installActivation,
  isActivationCode,
  requestActivation,
  usePendingRequest,
  type LicenseStatus,
  type LicenseUpdate,
} from '../../api/license';
import { t } from '../../i18n';

const field = 'rounded-control border border-border-strong bg-surface px-3 py-2 font-mono text-[13px] text-fg';

/** What to tell the administrator when a key or code wasn't taken. Never shows what they pasted. */
export function installErrorText(e: unknown): string {
  if (e instanceof LicenseRefusal) {
    switch (e.error) {
      case 'not_a_key':
        return t('admin.license.install.errors.notAKey');
      case 'is_license_key':
        return t('admin.license.install.errors.isLicenseKey');
      case 'is_request_code':
        return t('admin.license.install.errors.isRequestCode');
      case 'not_an_activation_code':
        return t('admin.license.install.errors.notAnActivationCode');
      case 'refused':
        return e.detail ? t('admin.license.install.errors.refused', { reason: e.detail }) : t('admin.license.install.errors.failed');
      default:
        return t('admin.license.install.errors.failed');
    }
  }
  if (e instanceof ApiError && e.status === 403) return t('admin.license.install.errors.forbidden');
  if (e instanceof ApiError && e.status === 503) return t('admin.license.install.errors.noLibrary');
  return t('admin.license.install.errors.failed');
}

/** What a check for an update did, for the administrator (CWDI-536). */
export function updateText(u: LicenseUpdate): { text: string; tone?: 'danger' } {
  switch (u.outcome) {
    case 'INSTALLED':
      return { text: t('admin.license.update.installed', { revision: u.newRevision ?? '' }) };
    case 'UP_TO_DATE':
      return { text: t('admin.license.update.upToDate') };
    case 'NOT_LINKED':
      return { text: t('admin.license.update.notLinked') };
    case 'NO_ACTIVATION':
      return { text: t('admin.license.update.noActivation') };
    case 'REFUSED':
      return { text: t('admin.license.update.refused'), tone: 'danger' };
    case 'INSTALL_REFUSED':
      return { text: t('admin.license.update.installRefused'), tone: 'danger' };
    default:
      return { text: t('admin.license.update.unreachable'), tone: 'danger' };
  }
}

/**
 * Administration > License, below the status (CWBA-575): install or renew the license. Step 1 takes the license key
 * and shows this server's request code to send to CrossWalk Data; step 2 takes the activation code that comes back.
 * A renewal is an activation code alone. The server reads the license again at once: no restart.
 */
export function LicenseInstallPanel() {
  const ids = { title: useId(), key: useId(), keyHint: useId(), request: useId(), code: useId() };
  const queryClient = useQueryClient();
  const pending = usePendingRequest();
  const [key, setKey] = useState('');
  const [code, setCode] = useState('');
  const [error, setError] = useState<string | null>(null);

  const failed = (e: unknown) => setError(installErrorText(e));
  const install = useMutation({
    mutationFn: installActivation,
    onSuccess: (status: LicenseStatus) => {
      queryClient.setQueryData(LICENSE_KEY, status);
      queryClient.setQueryData(LICENSE_PENDING_KEY, { request: null });
      void queryClient.invalidateQueries({ queryKey: LICENSE_KEY });
      setKey('');
      setCode('');
      setError(null);
      toast(t('admin.license.install.installed'));
    },
    onError: failed,
  });
  const request = useMutation({
    mutationFn: requestActivation,
    onSuccess: (r: string) => {
      queryClient.setQueryData(LICENSE_PENDING_KEY, { request: r });
      setKey('');
      setError(null);
    },
    onError: failed,
  });
  const cancel = useMutation({
    mutationFn: cancelPendingRequest,
    onSuccess: () => {
      queryClient.setQueryData(LICENSE_PENDING_KEY, { request: null });
      setCode('');
      setError(null);
    },
    onError: failed,
  });
  const busy = install.isPending || request.isPending || cancel.isPending;

  const start = (e: FormEvent) => {
    e.preventDefault();
    if (busy) return;
    if (!compact(key)) {
      setError(t('admin.license.install.errors.enterKey'));
      return;
    }
    if (isActivationCode(key)) install.mutate(key);
    else request.mutate(key);
  };
  const finish = (e: FormEvent) => {
    e.preventDefault();
    if (busy) return;
    if (!compact(code)) {
      setError(t('admin.license.install.errors.enterCode'));
      return;
    }
    install.mutate(code);
  };
  const copy = async (text: string) => {
    try {
      await navigator.clipboard.writeText(text);
      toast(t('admin.license.install.copied'));
    } catch {
      toast(t('admin.license.install.copyFailed'), { tone: 'danger' });
    }
  };

  /** Saves the request code as a file, made in the browser: nothing more goes to the server. */
  const download = (text: string) => {
    const url = URL.createObjectURL(new Blob([text + '\n'], { type: 'text/plain' }));
    const a = document.createElement('a');
    a.href = url;
    a.download = 'activation-request.txt';
    a.click();
    URL.revokeObjectURL(url);
  };

  const update = useMutation({
    mutationFn: checkForUpdate,
    onSuccess: (u: LicenseUpdate) => {
      if (u.license) queryClient.setQueryData(LICENSE_KEY, u.license);
      void queryClient.invalidateQueries({ queryKey: LICENSE_KEY });
      const { text, tone } = updateText(u);
      toast(text, tone ? { tone } : undefined);
    },
    onError: failed,
  });

  const requestCode = pending.data?.request ?? null;
  const unavailable = pending.isError ? installErrorText(pending.error) : null;

  return (
    <Card className="flex flex-col gap-4 p-5" aria-labelledby={ids.title}>
      <div>
        <h2 id={ids.title} className="m-0 text-[15px] font-bold">
          {t('admin.license.install.title')}
        </h2>
        <p className="m-0 mt-1 max-w-[80ch] text-[13.5px] text-fg-muted">{t('admin.license.install.intro')}</p>
      </div>

      {pending.isPending ? (
        <p role="status" className="m-0 text-fg-muted">
          {t('common.loading')}
        </p>
      ) : unavailable ? (
        <p role="alert" className="m-0 text-[13px] text-danger-fg">
          {unavailable}
        </p>
      ) : requestCode ? (
        <div className="flex flex-col gap-4">
          <div className="flex flex-col gap-1.5">
            <label htmlFor={ids.request} className="text-[13px] font-semibold text-fg-soft">
              {t('admin.license.install.sendRequest')}
            </label>
            <p className="m-0 text-[13px] text-fg-muted">{t('admin.license.install.sendRequestHint')}</p>
            <div className="flex items-start gap-2">
              <textarea
                id={ids.request}
                readOnly
                rows={3}
                value={requestCode}
                onFocus={(e) => e.currentTarget.select()}
                className={`${field} min-w-0 flex-1 resize-none break-all`}
              />
              <div className="flex flex-col gap-2">
                <Button size="sm" variant="secondary" icon={<Copy size={15} aria-hidden="true" />} onClick={() => void copy(requestCode)}>
                  {t('admin.license.install.copy')}
                </Button>
                <Button size="sm" variant="secondary" icon={<Download size={15} aria-hidden="true" />} onClick={() => download(requestCode)}>
                  {t('admin.license.install.download')}
                </Button>
              </div>
            </div>
          </div>
          <form onSubmit={finish} className="flex flex-col gap-1.5">
            <label htmlFor={ids.code} className="text-[13px] font-semibold text-fg-soft">
              {t('admin.license.install.pasteActivation')}
            </label>
            <textarea
              id={ids.code}
              rows={3}
              value={code}
              autoComplete="off"
              spellCheck={false}
              onChange={(e) => setCode(e.target.value)}
              className={`${field} resize-y break-all`}
            />
            <div className="mt-1.5 flex flex-wrap gap-2">
              <Button size="sm" variant="primary" type="submit" aria-disabled={busy}>
                {t('admin.license.install.install')}
              </Button>
              <Button size="sm" variant="secondary" aria-disabled={busy} onClick={() => !busy && cancel.mutate()}>
                {t('admin.license.install.startOver')}
              </Button>
            </div>
          </form>
        </div>
      ) : (
        <form onSubmit={start} className="flex flex-col gap-1.5">
          <label htmlFor={ids.key} className="text-[13px] font-semibold text-fg-soft">
            {t('admin.license.install.keyLabel')}
          </label>
          <p id={ids.keyHint} className="m-0 text-[13px] text-fg-muted">
            {t('admin.license.install.keyHint')}
          </p>
          <textarea
            id={ids.key}
            rows={3}
            value={key}
            autoComplete="off"
            spellCheck={false}
            aria-describedby={ids.keyHint}
            onChange={(e) => setKey(e.target.value)}
            className={`${field} resize-y break-all`}
          />
          <div className="mt-1.5">
            <Button size="sm" variant="primary" type="submit" aria-disabled={busy}>
              {t('admin.license.install.continue')}
            </Button>
          </div>
        </form>
      )}

      {error && (
        <p role="alert" className="m-0 text-[13px] text-danger-fg">
          {error}
        </p>
      )}
      <p className="m-0 text-[13px] text-fg-muted">{t('admin.license.install.commandLine')}</p>
      <div className="flex flex-wrap items-center gap-3 border-t border-border pt-4">
        <Button size="sm" variant="secondary" aria-disabled={update.isPending} onClick={() => !update.isPending && update.mutate()}>
          {update.isPending ? t('admin.license.update.checking') : t('admin.license.update.check')}
        </Button>
        <p className="m-0 max-w-[70ch] text-[13px] text-fg-muted">{t('admin.license.update.hint')}</p>
      </div>
    </Card>
  );
}
