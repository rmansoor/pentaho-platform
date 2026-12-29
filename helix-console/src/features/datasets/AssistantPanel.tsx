/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useId, useState } from 'react';
import { useMutation } from '@tanstack/react-query';
import { Link } from '@tanstack/react-router';
import { Check, Sparkles, X } from 'lucide-react';
import { Button } from '@helix/ui';
import { describeError, useAssistantSettings, useDatasetSource, type Definition, type Suggestion, type Suggestions } from '../../api/datasets';
import { useSession } from '../../api/repo-context';
import { t } from '../../i18n';

/**
 * The modeling assistant (CWBA-79): asked on demand, it proposes field types, measures, time and place dimensions,
 * joins and, with a language model, business descriptions. Each is accepted or dismissed; nothing is applied by itself.
 * Not shown when an administrator turned the assistant off.
 */
export function AssistantPanel({
  datasetId,
  definition,
  onAccept,
  blocked,
  fileNotLoaded,
  firstRows,
}: {
  datasetId: string;
  /** The editor's unsaved definition: suggestions are for it, not the stored one. */
  definition: () => Definition;
  onAccept: (suggestion: Suggestion) => void;
  /** Why the assistant can't look yet (the model has problems to fix). */
  blocked?: string;
  /**
   * A file dataset whose file isn't loaded yet (CWBA-812): suggestions still come, from the uploaded file's profile,
   * but without example values, which are read from the loaded table under row security.
   */
  fileNotLoaded?: boolean;
  /** Not saved yet, but its first rows are loaded for this session (CWBA-828): example values come from those. */
  firstRows?: boolean;
}) {
  const settings = useAssistantSettings();
  const session = useSession();
  const api = useDatasetSource();
  const id = useId();
  const [result, setResult] = useState<Suggestions | null>(null);
  const [done, setDone] = useState<Set<string>>(() => new Set());

  const ask = useMutation({
    mutationFn: () => api.suggestions(datasetId, definition()),
    onSuccess: (r) => {
      setResult(r);
      setDone(new Set());
    },
  });

  if (!settings.data?.enabled) return null;
  // CWBA-1225: no AI provider, so only the built-in rules run
  const rulesOnly = !settings.data.sendsData && settings.data.provider !== 'ON_PREM';
  const open = (result?.suggestions ?? []).filter((s) => !done.has(s.id));
  const accept = (s: Suggestion) => {
    onAccept(s);
    setDone((d) => new Set(d).add(s.id));
  };

  return (
    <section aria-labelledby={`${id}-title`} className="flex flex-col gap-3 rounded-card border border-border p-3.5">
      <div className="flex flex-wrap items-start gap-3">
        <div className="min-w-0 flex-1">
          <h2 id={`${id}-title`} className="m-0 flex items-center gap-1.5 text-[15px] font-bold">
            <Sparkles size={15} aria-hidden="true" className="text-accent" />
            {t('datasets.assistant.title')}
          </h2>
          <p className="m-0 text-[12.5px] text-fg-muted">
            {settings.data.sendsData
              ? t('datasets.assistant.sendsData', {
                  provider: t(`datasets.assistantSettings.providers.${settings.data.provider}`),
                  who: settings.data.provider === 'NONE' ? '' : t(`datasets.assistantSettings.who.${settings.data.provider}`),
                })
              : settings.data.provider === 'ON_PREM'
                ? t('datasets.assistant.onPrem')
                : t('datasets.assistant.rulesOnly')}
          </p>
          {rulesOnly && <AiOff admin={session.data?.isAdministrator === true} />}
        </div>
        {/* A disabled button gets no pointer events in some browsers: its wrapper carries the reason as a tooltip. */}
        <span title={blocked}>
          <Button size="sm" disabled={ask.isPending || !!blocked} aria-describedby={blocked ? `${id}-blocked` : undefined} onClick={() => ask.mutate()}>
            {ask.isPending ? t('datasets.assistant.asking') : result ? t('datasets.assistant.again') : t('datasets.assistant.ask')}
          </Button>
        </span>
      </div>
      {blocked && (
        <p id={`${id}-blocked`} className="m-0 text-[12.5px] text-fg-muted">
          {blocked}
        </p>
      )}
      {!blocked && (firstRows || fileNotLoaded) && (
        <p className="m-0 text-[12.5px] text-fg-muted">{t(firstRows ? 'datasets.assistant.firstRows' : 'datasets.assistant.fileNotLoaded')}</p>
      )}
      {ask.isError && (
        <p role="alert" className="m-0 text-[13px] text-danger-fg">
          {t('datasets.assistant.failed', { message: describeError(ask.error) })}
        </p>
      )}
      {result && (
        <>
          {result.explanation && <p className="m-0 rounded-card bg-accent-soft/40 p-3 text-[13.5px]">{result.explanation}</p>}
          {result.warnings.map((w, i) => (
            <p key={i} className="m-0 text-[13px] text-warning-fg">
              {w}
            </p>
          ))}
          {open.length === 0 ? (
            <p className="m-0 text-[13px] text-fg-muted">
              {result.suggestions.length > 0
                ? t('datasets.assistant.allHandled')
                : rulesOnly
                  ? t('datasets.assistant.noneRules')
                  : t('datasets.assistant.none')}
            </p>
          ) : (
            <>
              <ul aria-label={t('datasets.assistant.list')} className="m-0 flex list-none flex-col gap-1.5 p-0">
                {open.map((s) => (
                  <li key={s.id} className="flex flex-wrap items-center gap-x-3 gap-y-1 rounded-card border border-border px-2.5 py-2">
                    <span className="rounded-full bg-divider px-2 py-0.5 text-[12px] font-semibold text-fg-soft">{t(`datasets.assistant.kinds.${s.kind}`)}</span>
                    <span className="min-w-0 flex-1">
                      <span className="font-semibold">{s.title}</span>
                      {s.reason && <span className="block text-[12.5px] text-fg-muted">{s.reason}</span>}
                    </span>
                    <span className="flex gap-1">
                      <Button size="sm" variant="ghost" icon={<Check size={14} aria-hidden="true" />} aria-label={t('datasets.assistant.acceptNamed', { title: s.title })} onClick={() => accept(s)}>
                        {t('datasets.assistant.accept')}
                      </Button>
                      <Button
                        size="sm"
                        variant="ghost"
                        icon={<X size={14} aria-hidden="true" />}
                        aria-label={t('datasets.assistant.dismissNamed', { title: s.title })}
                        onClick={() => setDone((d) => new Set(d).add(s.id))}
                      >
                        {t('datasets.assistant.dismiss')}
                      </Button>
                    </span>
                  </li>
                ))}
              </ul>
              <div>
                <Button size="sm" onClick={() => open.forEach(accept)}>
                  {t('datasets.assistant.acceptAll', { count: open.length })}
                </Button>
              </div>
            </>
          )}
        </>
      )}
    </section>
  );
}

/** Rules-only mode (CWBA-1225): AI descriptions are off; an administrator gets the way to turn them on. */
function AiOff({ admin }: { admin: boolean }) {
  return (
    <p className="m-0 mt-0.5 text-[12.5px] text-fg-muted">
      {t('datasets.assistant.aiOff')}{' '}
      {admin ? (
        <Link to="/admin" search={{ tab: 'ai-providers' }} className="font-semibold text-accent underline-offset-2 hover:underline">
          {t('datasets.assistant.aiOffAdmin')}
        </Link>
      ) : (
        t('datasets.assistant.aiOffOthers')
      )}
    </p>
  );
}
