/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useEffect, useId, useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Button, Card, toast } from '@helix/ui';
import { datasetKeys, describeError, useDatasetSource, type AiProviderId, type AiProvidersChange, type AiProvidersSetting, type AssistantTest } from '../../api/datasets';
import { QueryError } from '../files/QueryError';
import { t } from '../../i18n';

const inputClass = 'h-10 rounded-control border border-border-strong bg-surface px-3 text-fg';

/** The fields a provider can need, by the server's names, in the order they are asked for. */
type Field = 'endpoint' | 'deployment' | 'apiVersion' | 'model' | 'region' | 'accessKeyId' | 'secretAccessKey' | 'apiKey';

/** A model to start from, or an example of one. */
const MODEL_DEFAULT: Partial<Record<AiProviderId, string>> = { claude: 'claude-opus-5-5' };
const MODEL_EXAMPLE: Partial<Record<AiProviderId, string>> = {
  claude: 'claude-opus-5-5',
  openai: 'gpt-4.1-mini',
  gemini: 'gemini-2.5-flash',
  bedrock: 'us.anthropic.claude-opus-5-5',
  'openai-compatible': 'llama3.1',
};

/**
 * Administration, AI providers (CWBA-969): the one provider and model the assistants use, in Datasets, Studio
 * Pipelines and Studio Dashboards. Claude, OpenAI, Azure OpenAI, Google Gemini, AWS Bedrock or another
 * OpenAI-compatible endpoint, each with its own fields. Keys, secret access keys and session tokens are write-only:
 * the server says only whether one is saved. Test makes one small call as the form stands and saves nothing.
 */
export function AiProvidersCard() {
  const api = useDatasetSource();
  const queryClient = useQueryClient();
  const state = useQuery({ queryKey: datasetKeys.aiProviders, queryFn: ({ signal }) => api.aiProviders(signal) });
  const ids = {
    provider: useId(),
    model: useId(),
    endpoint: useId(),
    deployment: useId(),
    apiVersion: useId(),
    region: useId(),
    accessKeyId: useId(),
    key: useId(),
    sessionToken: useId(),
    hint: useId(),
  };
  const [provider, setProvider] = useState<AiProviderId | ''>('');
  const [model, setModel] = useState('');
  const [endpoint, setEndpoint] = useState('');
  const [deployment, setDeployment] = useState('');
  const [apiVersion, setApiVersion] = useState('');
  const [region, setRegion] = useState('');
  const [accessKeyId, setAccessKeyId] = useState('');
  const [key, setKey] = useState('');
  const [sessionToken, setSessionToken] = useState('');
  const [removeKey, setRemoveKey] = useState(false);
  const [removeToken, setRemoveToken] = useState(false);
  const [tested, setTested] = useState<AssistantTest | null>(null);

  const load = (s: AiProvidersSetting) => {
    setProvider(s.provider ?? '');
    setModel(s.model);
    setEndpoint(s.endpoint);
    setDeployment(s.deployment);
    setApiVersion(s.apiVersion);
    setRegion(s.region);
    setAccessKeyId(s.accessKeyId);
    setKey('');
    setSessionToken('');
    setRemoveKey(false);
    setRemoveToken(false);
  };
  useEffect(() => {
    if (state.data) load(state.data);
  }, [state.data]);

  const info = state.data?.providers.find((p) => p.id === provider);
  // The server keeps a saved key only for the provider it was saved with.
  const saved = state.data?.provider === provider ? state.data : undefined;
  const keySet = !!saved?.keySaved && !removeKey;
  const tokenSet = !!saved?.sessionTokenSaved && !removeKey && !removeToken;
  const asked: Field[] = !info
    ? []
    : [
        ...(info.usesEndpoint ? (['endpoint'] as const) : []),
        ...(info.usesDeployment ? (['deployment', 'apiVersion'] as const) : []),
        ...(info.usesModel ? (['model'] as const) : []),
        ...(info.usesAws ? (['region', 'accessKeyId', 'secretAccessKey'] as const) : (['apiKey'] as const)),
      ];
  const values: Record<Field, boolean> = {
    endpoint: !!endpoint.trim(),
    deployment: !!deployment.trim(),
    apiVersion: !!apiVersion.trim(),
    model: !!model.trim(),
    region: !!region.trim(),
    accessKeyId: !!accessKeyId.trim(),
    secretAccessKey: keySet || !!key.trim(),
    apiKey: keySet || !!key.trim() || !info?.needsKey,
  };
  const firstMissing = asked.find((f) => !values[f]);
  const missing = firstMissing !== undefined;

  const change = (): AiProvidersChange => {
    if (!info) return { provider: '' };
    return {
      provider: info.id,
      ...(info.usesModel ? { model: model.trim() } : {}),
      ...(info.usesEndpoint ? { endpoint: endpoint.trim() } : {}),
      ...(info.usesDeployment ? { deployment: deployment.trim(), apiVersion: apiVersion.trim() } : {}),
      ...(info.usesAws ? { region: region.trim(), accessKeyId: accessKeyId.trim() } : {}),
      ...(removeKey ? { clearApiKey: true } : {}),
      ...(key.trim() ? (info.usesAws ? { secretAccessKey: key.trim() } : { apiKey: key.trim() }) : {}),
      ...(info.usesAws && removeToken ? { clearSessionToken: true } : {}),
      ...(info.usesAws && sessionToken.trim() ? { sessionToken: sessionToken.trim() } : {}),
    };
  };

  const save = useMutation({
    mutationFn: () => api.setAiProviders(change()),
    onSuccess: (next) => {
      queryClient.setQueryData(datasetKeys.aiProviders, next);
      void queryClient.invalidateQueries({ queryKey: datasetKeys.assistant });
      toast(t(next.provider ? 'admin.ai.saved' : 'admin.ai.savedNone'));
    },
    onError: (e: Error) => toast(t('admin.ai.saveFailed', { message: describeError(e) }), { tone: 'danger' }),
  });
  const test = useMutation({
    mutationFn: () => api.testAiProviders(change()),
    onMutate: () => setTested(null),
    onSuccess: setTested,
    onError: (e: Error) => setTested({ ok: false, error: describeError(e) }),
  });

  const field = (id: string, label: string, value: string, set: (v: string) => void, placeholder: string, width: string, describedBy?: string) => (
    <label htmlFor={id} className="flex flex-col gap-1.5">
      <span className="text-[13px] font-semibold text-fg-soft">{label}</span>
      <input
        id={id}
        value={value}
        placeholder={placeholder}
        aria-describedby={describedBy}
        onChange={(e) => {
          set(e.target.value);
          setTested(null);
        }}
        className={`${inputClass} ${width} font-mono text-[13px]`}
      />
    </label>
  );
  const secret = (id: string, label: string, value: string, set: (v: string) => void, isSaved: boolean, width: string) => (
    <label htmlFor={id} className="flex flex-col gap-1.5">
      <span className="text-[13px] font-semibold text-fg-soft">{label}</span>
      <input
        id={id}
        type="password"
        autoComplete="off"
        value={value}
        placeholder={isSaved ? t('admin.ai.keySaved') : ''}
        onChange={(e) => {
          set(e.target.value);
          setTested(null);
        }}
        className={`${inputClass} ${width}`}
      />
    </label>
  );

  return (
    <Card className="flex flex-col gap-4 p-6">
      <div>
        <h2 className="m-0 text-[17px] font-extrabold">{t('admin.ai.title')}</h2>
        <p className="m-0 mt-1 text-fg-muted">{t('admin.ai.intro')}</p>
      </div>
      {state.isPending ? (
        <p className="m-0 text-fg-muted">{t('admin.ai.loading')}</p>
      ) : state.isError ? (
        <QueryError error={state.error} onRetry={() => void state.refetch()} />
      ) : (
        <>
          {state.data.problem && (
            <p role="alert" className="m-0 text-[13px] text-danger-fg">
              {state.data.problem}
            </p>
          )}
          <div className="flex flex-wrap items-end gap-3">
            <label htmlFor={ids.provider} className="flex flex-col gap-1.5">
              <span className="text-[13px] font-semibold text-fg-soft">{t('admin.ai.provider')}</span>
              <select
                id={ids.provider}
                value={provider}
                aria-describedby={provider === 'openai-compatible' || provider === 'bedrock' ? ids.hint : undefined}
                onChange={(e) => {
                  const next = e.target.value as AiProviderId | '';
                  setProvider(next);
                  // Fields don't carry over to another provider, as on the server.
                  const s = state.data.provider === next ? state.data : undefined;
                  setModel(s?.model || MODEL_DEFAULT[next as AiProviderId] || '');
                  setEndpoint(s?.endpoint ?? '');
                  setDeployment(s?.deployment ?? '');
                  setApiVersion(s?.apiVersion ?? '');
                  setRegion(s?.region ?? '');
                  setAccessKeyId(s?.accessKeyId ?? '');
                  setKey('');
                  setSessionToken('');
                  setRemoveKey(false);
                  setRemoveToken(false);
                  setTested(null);
                }}
                className={`${inputClass} min-w-[260px]`}
              >
                <option value="">{t('admin.ai.none')}</option>
                {state.data.providers.map((p) => (
                  <option key={p.id} value={p.id}>
                    {t(`admin.ai.providers.${p.id}`)}
                  </option>
                ))}
              </select>
            </label>
            {info?.usesEndpoint &&
              field(
                ids.endpoint,
                t(info.id === 'azure-openai' ? 'admin.ai.azureEndpoint' : 'admin.ai.endpoint'),
                endpoint,
                setEndpoint,
                info.id === 'azure-openai' ? 'https://NAME.openai.azure.com' : 'http://llm.internal:11434/v1',
                'w-72',
              )}
            {info?.usesDeployment && field(ids.deployment, t('admin.ai.deployment'), deployment, setDeployment, 'gpt-4o-mini', 'w-44')}
            {info?.usesDeployment && field(ids.apiVersion, t('admin.ai.apiVersion'), apiVersion, setApiVersion, '2024-10-21', 'w-36')}
            {info?.usesModel && field(ids.model, t(info.usesAws ? 'admin.ai.bedrockModel' : 'admin.ai.model'), model, setModel, MODEL_EXAMPLE[info.id] ?? '', 'w-64')}
            {info?.usesAws && field(ids.region, t('admin.ai.region'), region, setRegion, 'us-east-1', 'w-36')}
            {info?.usesAws && field(ids.accessKeyId, t('admin.ai.accessKeyId'), accessKeyId, setAccessKeyId, 'AKIA…', 'w-56')}
            {info && secret(ids.key, t(info.usesAws ? 'admin.ai.secretAccessKey' : info.needsKey ? 'admin.ai.apiKey' : 'admin.ai.apiKeyOptional'), key, setKey, keySet, 'w-64')}
            {info?.usesAws && secret(ids.sessionToken, t('admin.ai.sessionToken'), sessionToken, setSessionToken, tokenSet, 'w-64')}
          </div>
          {info && (keySet || tokenSet) && (
            <div className="flex flex-wrap gap-2">
              {keySet && (
                <Button size="sm" variant="ghost" onClick={() => setRemoveKey(true)}>
                  {t(info.usesAws ? 'admin.ai.removeKeys' : 'admin.ai.removeKey')}
                </Button>
              )}
              {info.usesAws && tokenSet && (
                <Button size="sm" variant="ghost" onClick={() => setRemoveToken(true)}>
                  {t('admin.ai.removeSessionToken')}
                </Button>
              )}
            </div>
          )}
          {(provider === 'openai-compatible' || provider === 'bedrock') && (
            <p id={ids.hint} className="m-0 text-[12.5px] text-fg-muted">
              {t(provider === 'bedrock' ? 'admin.ai.bedrockHint' : 'admin.ai.compatibleHint')}
            </p>
          )}
          <p className={`m-0 text-[12.5px] ${info ? 'text-warning-fg' : 'text-fg-muted'}`}>
            {!info
              ? t('admin.ai.notes.none')
              : t('admin.ai.notes.sent', { who: t(`admin.ai.who.${info.id}`) }) + (info.id === 'openai-compatible' ? ` ${t('admin.ai.notes.hosted')}` : '')}
          </p>
          <div>
            <Button size="sm" variant="primary" aria-disabled={save.isPending || missing} onClick={() => !save.isPending && !missing && save.mutate()}>
              {save.isPending ? t('admin.ai.saving') : t('common.save')}
            </Button>
            {info && (
              <Button size="sm" variant="secondary" className="ml-3" aria-disabled={test.isPending || missing} onClick={() => !test.isPending && !missing && test.mutate()}>
                {test.isPending ? t('admin.ai.testing') : t('admin.ai.test')}
              </Button>
            )}
            {firstMissing && <span className="ml-3 text-[12.5px] text-danger-fg">{t(`admin.ai.needs.${firstMissing}`)}</span>}
          </div>
          {info && (
            <div role="status" className="flex flex-col gap-1">
              {tested && (
                <p className={`m-0 text-[13px] ${tested.ok ? 'text-success-fg' : 'text-danger-fg'}`}>
                  {tested.ok ? t('admin.ai.testOk') : t('admin.ai.testFailed', { message: tested.error ?? '' })}
                </p>
              )}
              {!tested && <p className="m-0 text-[12px] text-fg-muted">{t('admin.ai.testNote')}</p>}
            </div>
          )}
          {state.data.updatedBy && <p className="m-0 text-[12px] text-fg-muted">{t('admin.ai.updatedBy', { user: state.data.updatedBy })}</p>}
        </>
      )}
    </Card>
  );
}
