/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useEffect, useId, useState, type FormEvent, type ReactNode } from 'react';
import { CheckCircle2, XCircle } from 'lucide-react';
import { Button, Checkbox, Input, toast } from '@helix/ui';
import { useSaveTraySettings, useTestTraySettings, useTraySettings, type TraySettings, type TraySettingsTest } from '../api/tray';
import { QueryError } from '../ui/QueryError';
import { t } from '../i18n';

function Field({ label, hint, children }: { label: string; hint?: ReactNode; children: (id: string, hintId?: string) => ReactNode }) {
  const id = useId();
  const hintId = `${id}-hint`;
  return (
    <div className="flex flex-col gap-1.5">
      <label htmlFor={id} className="text-[13px] font-semibold text-fg-soft">
        {label}
      </label>
      {children(id, hint ? hintId : undefined)}
      {hint && (
        <p id={hintId} className="m-0 text-[12.5px] text-fg-muted">
          {hint}
        </p>
      )}
    </div>
  );
}

/** What the server says is wrong, and with which field. */
interface Outcome extends TraySettingsTest {
  kind: 'test' | 'save';
}

/**
 * CWBA-901: Tray's address and admin key, as the Mail server page sets its server. The saved key is never shown: the
 * field says one is saved, typing replaces it, and a new address needs it typed again. Test tries the address and key
 * without saving. Saved changes apply at once.
 */
export function TraySettingsForm({ onSaved }: { onSaved?: (s: TraySettings) => void }) {
  const settings = useTraySettings();
  if (settings.isPending) return <p className="m-0 text-fg-muted">{t('tray.settings.loading')}</p>;
  if (settings.isError) return <QueryError error={settings.error} onRetry={() => void settings.refetch()} />;
  return <Form saved={settings.data} onSaved={onSaved} />;
}

function Form({ saved, onSaved }: { saved: TraySettings; onSaved?: (s: TraySettings) => void }) {
  const [enabled, setEnabled] = useState(saved.enabled || !saved.url);
  const [url, setUrl] = useState(saved.url);
  const [key, setKey] = useState('');
  const [removeKey, setRemoveKey] = useState(false);
  const [outcome, setOutcome] = useState<Outcome | null>(null);
  const test = useTestTraySettings();
  const save = useSaveTraySettings();
  const formId = useId();

  useEffect(() => {
    setOutcome(null);
  }, [url, key, enabled]);

  const trimmed = url.trim().replace(/\/+$/, '');
  const moved = saved.tokenSet && trimmed !== saved.url.replace(/\/+$/, '');
  const keyKept = saved.tokenSet && !removeKey && !moved && key === '';
  const keyHint = removeKey ? t('tray.settings.keyRemoved') : moved && key === '' ? t('tray.settings.keyMoved') : keyKept ? t('tray.settings.keySaved') : t('tray.settings.keyHint');
  const problem = enabled && trimmed === '' ? t('tray.settings.needsUrl') : null;
  const busy = test.isPending || save.isPending;

  const runTest = () => {
    if (busy || trimmed === '') return;
    test.mutate(
      { url: trimmed, ...(key ? { adminToken: key } : {}) },
      {
        onSuccess: (r) => setOutcome({ ...r, kind: 'test' }),
        onError: (e) => setOutcome({ ok: false, message: t('tray.settings.testFailed', { message: e.message }), kind: 'test' }),
      },
    );
  };

  const submit = (e: FormEvent) => {
    e.preventDefault();
    if (busy || problem) return;
    save.mutate(
      { enabled, url: trimmed, ...(key ? { adminToken: key } : {}), ...(removeKey && !key ? { removeToken: true } : {}) },
      {
        onSuccess: (s) => {
          setKey('');
          setRemoveKey(false);
          setOutcome(null);
          toast(t('tray.settings.saved'));
          onSaved?.(s);
        },
        onError: (err) => setOutcome({ ok: false, message: t('tray.settings.saveFailed', { message: err.message }), kind: 'save' }),
      },
    );
  };

  const urlInvalid = outcome && !outcome.ok && outcome.field === 'url';
  const keyInvalid = outcome && !outcome.ok && outcome.field === 'adminToken';
  return (
    <form id={formId} aria-label={t('tray.settings.title')} onSubmit={submit} className="flex flex-col gap-4" noValidate>
      <Checkbox label={t('tray.settings.enabled')} checked={enabled} onChange={setEnabled} />
      <Field label={t('tray.settings.url')} hint={t('tray.settings.urlHint')}>
        {(id, hintId) => (
          <Input id={id} aria-describedby={hintId} value={url} invalid={!!urlInvalid} inputMode="url" autoComplete="off" spellCheck={false} placeholder="https://tray.internal:8443" onChange={(e) => setUrl(e.target.value)} />
        )}
      </Field>
      <Field label={t('tray.settings.key')} hint={keyHint}>
        {(id, hintId) => (
          <div className="flex items-center gap-2">
            <Input
              id={id}
              aria-describedby={hintId}
              type="password"
              value={key}
              invalid={!!keyInvalid}
              autoComplete="new-password"
              placeholder={keyKept ? t('tray.settings.keyPlaceholder') : undefined}
              onChange={(e) => {
                setKey(e.target.value);
                if (e.target.value) setRemoveKey(false);
              }}
            />
            {saved.tokenSet && !removeKey && key === '' && !moved && (
              <Button size="sm" variant="ghost" onClick={() => setRemoveKey(true)}>
                {t('tray.settings.removeKey')}
              </Button>
            )}
          </div>
        )}
      </Field>

      <div role="status" aria-live="polite">
        {outcome && (
          <p className={`m-0 flex items-start gap-2 rounded-[10px] px-3 py-2.5 text-[14px] ${outcome.ok ? 'bg-accent-soft' : 'bg-danger-bg text-danger-fg'}`}>
            {outcome.ok ? <CheckCircle2 size={16} aria-hidden="true" className="mt-0.5 shrink-0" /> : <XCircle size={16} aria-hidden="true" className="mt-0.5 shrink-0" />}
            <span>{outcome.message}</span>
          </p>
        )}
      </div>

      <div className="flex flex-wrap items-center justify-end gap-2 border-t border-divider pt-4">
        <span className="mr-auto text-[13px] text-fg-muted">{problem ?? ''}</span>
        <Button size="sm" aria-disabled={busy || trimmed === ''} onClick={runTest}>
          {test.isPending ? t('tray.settings.testing') : t('tray.settings.test')}
        </Button>
        <Button size="sm" variant="primary" type="submit" aria-disabled={busy || !!problem}>
          {save.isPending ? t('tray.settings.saving') : t('tray.settings.save')}
        </Button>
      </div>
    </form>
  );
}
