import { useEffect, useId, useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Button, Card, Checkbox, toast } from '@helix/ui';
import { datasetKeys, describeError, useDatasetSource, type AssistantProvider, type AssistantSettingsChange, type AssistantTest } from '../../api/datasets';
import { QueryError } from '../files/QueryError';
import { t } from '../../i18n';

const inputClass = 'h-10 rounded-control border border-border-strong bg-surface px-3 text-fg';
/** "Other OpenAI-compatible endpoint" (ON_PREM, its name from before CWBA-751) last, after the named providers. */
const PROVIDERS: AssistantProvider[] = ['NONE', 'CLAUDE', 'OPENAI', 'AZURE_OPENAI', 'GEMINI', 'ON_PREM'];
/** What each provider needs besides the switch (CWBA-751); an OpenAI-compatible endpoint's key is optional. */
const NEEDS: Record<AssistantProvider, Array<'key' | 'model' | 'endpoint' | 'deployment' | 'apiVersion'>> = {
  NONE: [],
  CLAUDE: ['key'],
  OPENAI: ['key', 'model'],
  AZURE_OPENAI: ['endpoint', 'deployment', 'apiVersion', 'key'],
  GEMINI: ['key', 'model'],
  ON_PREM: ['endpoint'],
};
const MODEL_EXAMPLE: Partial<Record<AssistantProvider, string>> = {
  CLAUDE: 'claude-opus-5-5',
  OPENAI: 'gpt-4.1-mini',
  GEMINI: 'gemini-2.5-flash',
  ON_PREM: 'llama3.1',
};
const NEEDS_TEXT = {
  key: 'datasets.assistantSettings.needsKey',
  model: 'datasets.assistantSettings.needsModel',
  endpoint: 'datasets.assistantSettings.needsEndpoint',
  deployment: 'datasets.assistantSettings.needsDeployment',
  apiVersion: 'datasets.assistantSettings.needsApiVersion',
} as const;

/**
 * Administration: the datasets modeling assistant (CWBA-79, CWBA-751). On or off; with no language model (rules on
 * the server, nothing sent anywhere), Claude, OpenAI, Azure OpenAI, Google Gemini or another OpenAI-compatible
 * endpoint. Keys are write-only: the server says only whether one is saved. Test makes one small call as the form
 * stands and shows the provider's own error.
 */
export function AssistantSettingsCard() {
  const api = useDatasetSource();
  const queryClient = useQueryClient();
  // Not the editor's query, which reads a server it can't ask as "off": here an error is shown.
  const state = useQuery({ queryKey: [...datasetKeys.assistant, 'admin'], queryFn: ({ signal }) => api.assistant(signal) });
  const ids = { provider: useId(), model: useId(), endpoint: useId(), deployment: useId(), apiVersion: useId(), key: useId(), hint: useId() };
  const [enabled, setEnabled] = useState(true);
  const [provider, setProvider] = useState<AssistantProvider>('NONE');
  const [model, setModel] = useState('');
  const [endpoint, setEndpoint] = useState('');
  const [deployment, setDeployment] = useState('');
  const [apiVersion, setApiVersion] = useState('');
  const [apiKey, setApiKey] = useState('');
  const [removeKey, setRemoveKey] = useState(false);
  const [tested, setTested] = useState<AssistantTest | null>(null);

  useEffect(() => {
    if (state.data) {
      setEnabled(state.data.enabled);
      setProvider(state.data.provider);
      setModel(state.data.model ?? '');
      setEndpoint(state.data.endpoint ?? '');
      setDeployment(state.data.deployment ?? '');
      setApiVersion(state.data.apiVersion ?? '');
      setApiKey('');
      setRemoveKey(false);
    }
  }, [state.data]);

  const needs = NEEDS[provider];
  const change = (): AssistantSettingsChange => ({
    enabled,
    provider,
    ...(model.trim() && provider !== 'AZURE_OPENAI' ? { model: model.trim() } : {}),
    ...(needs.includes('endpoint') && endpoint.trim() ? { endpoint: endpoint.trim() } : {}),
    ...(provider === 'AZURE_OPENAI' && deployment.trim() ? { deployment: deployment.trim() } : {}),
    ...(provider === 'AZURE_OPENAI' && apiVersion.trim() ? { apiVersion: apiVersion.trim() } : {}),
    ...(apiKey.trim() ? { apiKey: apiKey.trim() } : removeKey ? { apiKey: '' } : {}),
  });

  const save = useMutation({
    mutationFn: () => api.setAssistant(change()),
    onSuccess: (next) => {
      queryClient.setQueryData([...datasetKeys.assistant, 'admin'], next);
      void queryClient.invalidateQueries({ queryKey: datasetKeys.assistant, exact: true });
      toast(t(next.enabled ? 'datasets.assistantSettings.saved' : 'datasets.assistantSettings.savedOff'));
    },
    onError: (e: Error) => toast(t('datasets.assistantSettings.saveFailed', { message: describeError(e) }), { tone: 'danger' }),
  });
  const test = useMutation({
    mutationFn: () => api.testAssistant(change()),
    onMutate: () => setTested(null),
    onSuccess: setTested,
    onError: (e: Error) => setTested({ ok: false, error: describeError(e) }),
  });

  // The server keeps a saved key only for the provider it was saved with.
  const keySet = !!state.data?.apiKeySet && state.data.provider === provider && !removeKey;
  const values = { key: keySet || !!apiKey.trim(), model: !!model.trim(), endpoint: !!endpoint.trim(), deployment: !!deployment.trim(), apiVersion: !!apiVersion.trim() };
  const firstMissing = enabled ? needs.find((n) => !values[n]) : undefined;
  const missing = firstMissing !== undefined;
  const field = (id: string, label: string, value: string, set: (v: string) => void, placeholder: string, width: string) => (
    <label htmlFor={id} className="flex flex-col gap-1.5">
      <span className="text-[13px] font-semibold text-fg-soft">{label}</span>
      <input id={id} value={value} placeholder={placeholder} onChange={(e) => set(e.target.value)} className={`${inputClass} ${width} font-mono text-[13px]`} />
    </label>
  );

  return (
    <Card className="flex flex-col gap-4 p-6">
      <div>
        <h2 className="m-0 text-[17px] font-extrabold">{t('datasets.assistantSettings.title')}</h2>
        <p className="m-0 mt-1 text-fg-muted">{t('datasets.assistantSettings.intro')}</p>
      </div>
      {state.isPending ? (
        <p className="m-0 text-fg-muted">{t('datasets.assistantSettings.loading')}</p>
      ) : state.isError ? (
        <QueryError error={state.error} onRetry={() => void state.refetch()} />
      ) : (
        <>
          <Checkbox label={t('datasets.assistantSettings.enabled')} checked={enabled} onChange={setEnabled} />
          {enabled && (
            <div className="flex flex-wrap items-end gap-3">
              <label htmlFor={ids.provider} className="flex flex-col gap-1.5">
                <span className="text-[13px] font-semibold text-fg-soft">{t('datasets.assistantSettings.provider')}</span>
                <select
                  id={ids.provider}
                  value={provider}
                  aria-describedby={provider === 'ON_PREM' ? ids.hint : undefined}
                  onChange={(e) => {
                    setProvider(e.target.value as AssistantProvider);
                    setTested(null);
                  }}
                  className={`${inputClass} min-w-[240px]`}
                >
                  {PROVIDERS.map((p) => (
                    <option key={p} value={p}>
                      {t(`datasets.assistantSettings.providers.${p}`)}
                    </option>
                  ))}
                </select>
              </label>
              {needs.includes('endpoint') &&
                field(
                  ids.endpoint,
                  t(provider === 'AZURE_OPENAI' ? 'datasets.assistantSettings.azureEndpoint' : 'datasets.assistantSettings.endpoint'),
                  endpoint,
                  setEndpoint,
                  provider === 'AZURE_OPENAI' ? 'https://NAME.openai.azure.com' : 'http://llm.internal:11434/v1',
                  'w-72',
                )}
              {provider === 'AZURE_OPENAI' && field(ids.deployment, t('datasets.assistantSettings.deployment'), deployment, setDeployment, 'gpt-4o-mini', 'w-44')}
              {provider === 'AZURE_OPENAI' && field(ids.apiVersion, t('datasets.assistantSettings.apiVersion'), apiVersion, setApiVersion, '2024-10-21', 'w-36')}
              {provider !== 'NONE' && provider !== 'AZURE_OPENAI' && field(ids.model, t('datasets.assistantSettings.model'), model, setModel, MODEL_EXAMPLE[provider] ?? '', 'w-52')}
              {provider !== 'NONE' && (
                <label htmlFor={ids.key} className="flex flex-col gap-1.5">
                  <span className="text-[13px] font-semibold text-fg-soft">
                    {t(needs.includes('key') ? 'datasets.assistantSettings.apiKey' : 'datasets.assistantSettings.apiKeyOptional')}
                  </span>
                  <input
                    id={ids.key}
                    type="password"
                    autoComplete="off"
                    value={apiKey}
                    placeholder={keySet ? t('datasets.assistantSettings.keySaved') : ''}
                    onChange={(e) => setApiKey(e.target.value)}
                    className={`${inputClass} w-64`}
                  />
                </label>
              )}
              {keySet && provider !== 'NONE' && (
                <Button size="sm" variant="ghost" onClick={() => setRemoveKey(true)}>
                  {t('datasets.assistantSettings.removeKey')}
                </Button>
              )}
            </div>
          )}
          {enabled && provider === 'ON_PREM' && (
            <p id={ids.hint} className="m-0 text-[12.5px] text-fg-muted">
              {t('datasets.assistantSettings.otherHint')}
            </p>
          )}
          <p className={`m-0 text-[12.5px] ${enabled && provider !== 'NONE' && provider !== 'ON_PREM' ? 'text-warning-fg' : 'text-fg-muted'}`}>
            {!enabled
              ? t('datasets.assistantSettings.offNote')
              : provider === 'NONE'
                ? t('datasets.assistantSettings.notes.NONE')
                : t('datasets.assistantSettings.notes.sent', { who: t(`datasets.assistantSettings.who.${provider}`) }) +
                  (provider === 'ON_PREM' ? ` ${t('datasets.assistantSettings.notes.hosted')}` : '')}
          </p>
          <div className="flex flex-wrap items-center gap-3">
            <Button size="sm" variant="primary" aria-disabled={save.isPending || missing} onClick={() => !save.isPending && !missing && save.mutate()}>
              {save.isPending ? t('datasets.assistantSettings.saving') : t('common.save')}
            </Button>
            {enabled && provider !== 'NONE' && (
              <Button size="sm" variant="secondary" aria-disabled={test.isPending || missing} onClick={() => !test.isPending && !missing && test.mutate()}>
                {test.isPending ? t('datasets.assistantSettings.testing') : t('datasets.assistantSettings.test')}
              </Button>
            )}
            {firstMissing && <span className="text-[12.5px] text-danger-fg">{t(NEEDS_TEXT[firstMissing])}</span>}
          </div>
          {enabled && provider !== 'NONE' && (
            <div role="status" className="flex flex-col gap-1">
              {tested && (
                <p className={`m-0 text-[13px] ${tested.ok ? 'text-success-fg' : 'text-danger-fg'}`}>
                  {tested.ok ? t('datasets.assistantSettings.testOk') : t('datasets.assistantSettings.testFailed', { message: tested.error ?? '' })}
                </p>
              )}
              {!tested && <p className="m-0 text-[12px] text-fg-muted">{t('datasets.assistantSettings.testNote')}</p>}
            </div>
          )}
        </>
      )}
    </Card>
  );
}
