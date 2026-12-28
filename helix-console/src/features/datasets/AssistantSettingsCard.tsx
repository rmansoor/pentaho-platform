/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useEffect, useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Button, Card, Checkbox, toast } from '@helix/ui';
import { datasetKeys, describeError, useDatasetSource } from '../../api/datasets';
import { QueryError } from '../files/QueryError';
import { t } from '../../i18n';

/**
 * Administration, AI providers: whether the datasets modeling assistant is offered (CWBA-79). Since CWBA-968 its
 * provider and model are the ones shared by all assistants, set in the card above; this card only turns it on or off
 * and says where its descriptions come from.
 */
export function AssistantSettingsCard() {
  const api = useDatasetSource();
  const queryClient = useQueryClient();
  // Not the editor's query, which reads a server it can't ask as "off": here an error is shown.
  const state = useQuery({ queryKey: [...datasetKeys.assistant, 'admin'], queryFn: ({ signal }) => api.assistant(signal) });
  const [enabled, setEnabled] = useState(true);

  useEffect(() => {
    if (state.data) setEnabled(state.data.enabled);
  }, [state.data]);

  const save = useMutation({
    mutationFn: () => api.setAssistant({ enabled }),
    onSuccess: (next) => {
      queryClient.setQueryData([...datasetKeys.assistant, 'admin'], next);
      void queryClient.invalidateQueries({ queryKey: datasetKeys.assistant, exact: true });
      toast(t(next.enabled ? 'datasets.assistantSettings.saved' : 'datasets.assistantSettings.savedOff'));
    },
    onError: (e: Error) => toast(t('datasets.assistantSettings.saveFailed', { message: describeError(e) }), { tone: 'danger' }),
  });

  const provider = state.data?.provider ?? 'NONE';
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
          <p className={`m-0 text-[12.5px] ${enabled && state.data.sendsData ? 'text-warning-fg' : 'text-fg-muted'}`}>
            {!enabled
              ? t('datasets.assistantSettings.offNote')
              : provider === 'NONE'
                ? t('datasets.assistantSettings.notes.NONE')
                : t('datasets.assistantSettings.notes.sent', { who: t(`datasets.assistantSettings.who.${provider}`) }) +
                  (provider === 'ON_PREM' ? ` ${t('datasets.assistantSettings.notes.hosted')}` : '')}
          </p>
          <div>
            <Button size="sm" variant="primary" aria-disabled={save.isPending} onClick={() => !save.isPending && save.mutate()}>
              {save.isPending ? t('datasets.assistantSettings.saving') : t('common.save')}
            </Button>
          </div>
        </>
      )}
    </Card>
  );
}
