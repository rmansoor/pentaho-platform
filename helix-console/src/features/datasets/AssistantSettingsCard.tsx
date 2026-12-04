import { useEffect, useId, useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Button, Card, Checkbox, toast } from '@helix/ui';
import { datasetKeys, describeError, useDatasetSource, type AssistantProvider, type AssistantSettingsChange } from '../../api/datasets';
import { QueryError } from '../files/QueryError';
import { t } from '../../i18n';

const inputClass = 'h-10 rounded-control border border-border-strong bg-surface px-3 text-fg';
const PROVIDERS: AssistantProvider[] = ['NONE', 'CLAUDE', 'ON_PREM'];

/**
 * Administration: the datasets modeling assistant (CWBA-79). On or off; with no language model (rules on the server,
 * nothing sent anywhere), Claude (an API key; data leaves the server) or a model on the customer's own network.
 */
export function AssistantSettingsCard() {
  const api = useDatasetSource();
  const queryClient = useQueryClient();
  // Not the editor's query, which reads a server it can't ask as "off": here an error is shown.
  const state = useQuery({ queryKey: [...datasetKeys.assistant, 'admin'], queryFn: ({ signal }) => api.assistant(signal) });
  const ids = { provider: useId(), model: useId(), endpoint: useId(), key: useId() };
  const [enabled, setEnabled] = useState(true);
  const [provider, setProvider] = useState<AssistantProvider>('NONE');
  const [model, setModel] = useState('');
  const [endpoint, setEndpoint] = useState('');
  const [apiKey, setApiKey] = useState('');
  const [removeKey, setRemoveKey] = useState(false);

  useEffect(() => {
    if (state.data) {
      setEnabled(state.data.enabled);
      setProvider(state.data.provider);
      setModel(state.data.model ?? '');
      setEndpoint(state.data.endpoint ?? '');
      setApiKey('');
      setRemoveKey(false);
    }
  }, [state.data]);

  const save = useMutation({
    mutationFn: () => {
      const change: AssistantSettingsChange = {
        enabled,
        provider,
        ...(model.trim() ? { model: model.trim() } : {}),
        ...(provider === 'ON_PREM' && endpoint.trim() ? { endpoint: endpoint.trim() } : {}),
        ...(apiKey.trim() ? { apiKey: apiKey.trim() } : removeKey ? { apiKey: '' } : {}),
      };
      return api.setAssistant(change);
    },
    onSuccess: (next) => {
      queryClient.setQueryData([...datasetKeys.assistant, 'admin'], next);
      void queryClient.invalidateQueries({ queryKey: datasetKeys.assistant, exact: true });
      toast(t(next.enabled ? 'datasets.assistantSettings.saved' : 'datasets.assistantSettings.savedOff'));
    },
    onError: (e: Error) => toast(t('datasets.assistantSettings.saveFailed', { message: describeError(e) }), { tone: 'danger' }),
  });

  const keySet = state.data?.apiKeySet && !removeKey;
  const missing = enabled && ((provider === 'CLAUDE' && !keySet && !apiKey.trim()) || (provider === 'ON_PREM' && !endpoint.trim()));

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
                <select id={ids.provider} value={provider} onChange={(e) => setProvider(e.target.value as AssistantProvider)} className={`${inputClass} min-w-[240px]`}>
                  {PROVIDERS.map((p) => (
                    <option key={p} value={p}>
                      {t(`datasets.assistantSettings.providers.${p}`)}
                    </option>
                  ))}
                </select>
              </label>
              {provider !== 'NONE' && (
                <label htmlFor={ids.model} className="flex flex-col gap-1.5">
                  <span className="text-[13px] font-semibold text-fg-soft">{t('datasets.assistantSettings.model')}</span>
                  <input
                    id={ids.model}
                    value={model}
                    placeholder={provider === 'CLAUDE' ? 'claude-opus-5-5' : 'llama3.1'}
                    onChange={(e) => setModel(e.target.value)}
                    className={`${inputClass} w-52 font-mono text-[13px]`}
                  />
                </label>
              )}
              {provider === 'ON_PREM' && (
                <label htmlFor={ids.endpoint} className="flex flex-col gap-1.5">
                  <span className="text-[13px] font-semibold text-fg-soft">{t('datasets.assistantSettings.endpoint')}</span>
                  <input
                    id={ids.endpoint}
                    value={endpoint}
                    placeholder="http://llm.internal:11434/v1"
                    onChange={(e) => setEndpoint(e.target.value)}
                    className={`${inputClass} w-72 font-mono text-[13px]`}
                  />
                </label>
              )}
              {provider !== 'NONE' && (
                <label htmlFor={ids.key} className="flex flex-col gap-1.5">
                  <span className="text-[13px] font-semibold text-fg-soft">
                    {t(provider === 'CLAUDE' ? 'datasets.assistantSettings.apiKey' : 'datasets.assistantSettings.apiKeyOptional')}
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
              {provider !== 'NONE' && state.data.apiKeySet && !removeKey && (
                <Button size="sm" variant="ghost" onClick={() => setRemoveKey(true)}>
                  {t('datasets.assistantSettings.removeKey')}
                </Button>
              )}
            </div>
          )}
          <p className={`m-0 text-[12.5px] ${enabled && provider === 'CLAUDE' ? 'text-warning-fg' : 'text-fg-muted'}`}>
            {!enabled
              ? t('datasets.assistantSettings.offNote')
              : t(`datasets.assistantSettings.notes.${provider}`)}
          </p>
          <div>
            <Button size="sm" variant="primary" aria-disabled={save.isPending || missing} onClick={() => !save.isPending && !missing && save.mutate()}>
              {save.isPending ? t('datasets.assistantSettings.saving') : t('common.save')}
            </Button>
            {missing && (
              <span className="ml-3 text-[12.5px] text-danger-fg">
                {t(provider === 'CLAUDE' ? 'datasets.assistantSettings.needsKey' : 'datasets.assistantSettings.needsEndpoint')}
              </span>
            )}
          </div>
        </>
      )}
    </Card>
  );
}
