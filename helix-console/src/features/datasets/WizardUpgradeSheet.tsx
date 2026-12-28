/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useMutation, useQueryClient } from '@tanstack/react-query';
import { AlertTriangle, CheckCircle2, Info } from 'lucide-react';
import { Button, Dialog, toast } from '@helix/ui';
import { datasetKeys, describeError, useDatasetSource, useWizardPreview, type Definition, type WizardSource } from '../../api/datasets';
import { QueryError } from '../files/QueryError';
import { t } from '../../i18n';

/**
 * A Data Source Wizard source opened read-only (CWBA-64): the dataset upgrading it would make, what isn't carried over,
 * and what publishing that dataset would change for saved reports. Upgrading stores the dataset (owned by the caller)
 * and leaves the source as it is, so reports keep running on it until the dataset is published.
 */
export function WizardUpgradeSheet({ source, onClose, onUpgraded }: { source: WizardSource | null; onClose: () => void; onUpgraded: (datasetId: string) => void }) {
  const api = useDatasetSource();
  const queryClient = useQueryClient();
  const preview = useWizardPreview(source?.domainId ?? null);
  const name = source?.name ?? source?.domainId.replace(/\.xmi$/, '') ?? '';

  const upgrade = useMutation({
    mutationFn: () => api.upgradeWizardSource(source!.domainId),
    onSuccess: (stored) => {
      toast(stored.created ? t('datasets.wizard.upgraded', { name }) : t('datasets.wizard.alreadyUpgraded', { name }));
      void queryClient.invalidateQueries({ queryKey: datasetKeys.all });
      onUpgraded(stored.definition.id!);
    },
    onError: (e: Error) => toast(t('datasets.wizard.upgradeFailed', { message: describeError(e) }), { tone: 'danger' }),
  });

  const p = preview.data;
  const canUpgrade = !!p?.definition && !p.datasetId;
  return (
    <Dialog
      variant="sheet"
      open={source !== null}
      dismissible={!upgrade.isPending}
      onClose={() => !upgrade.isPending && onClose()}
      title={t('datasets.wizard.reviewTitle', { name })}
      description={source?.kind ? t(`datasets.wizard.kind.${source.kind}`) : undefined}
      actions={
        <>
          <Button size="sm" disabled={upgrade.isPending} onClick={onClose}>
            {canUpgrade ? t('common.cancel') : t('common.close')}
          </Button>
          {p?.datasetId ? (
            <Button size="sm" variant="primary" onClick={() => onUpgraded(p.datasetId!)}>
              {t('datasets.wizard.openDataset')}
            </Button>
          ) : (
            canUpgrade && (
              <Button size="sm" variant="primary" disabled={upgrade.isPending} onClick={() => upgrade.mutate()}>
                {upgrade.isPending ? t('datasets.wizard.upgrading') : t('datasets.wizard.upgrade')}
              </Button>
            )
          )}
        </>
      }
    >
      {preview.isPending ? (
        <p className="m-0 text-fg-muted">{t('datasets.wizard.reading')}</p>
      ) : preview.isError || !p ? (
        <QueryError error={preview.error} onRetry={() => void preview.refetch()} />
      ) : p.unreadable ? (
        <Notice tone="danger" title={t('datasets.wizard.unreadableTitle')}>
          {t('datasets.wizard.unreadableBody', { reason: p.unreadable })}
        </Notice>
      ) : (
        <div className="flex flex-col gap-5">
          <p className="m-0 text-[13px] text-fg-soft">{p.datasetId ? t('datasets.wizard.upgradedIntro') : t('datasets.wizard.reviewIntro')}</p>
          {p.definition && <Becomes definition={p.definition} />}
          <section aria-labelledby="wizard-notes" className="flex flex-col gap-2">
            <h3 id="wizard-notes" className="m-0 text-[13.5px] font-bold">
              {t('datasets.wizard.notesTitle')}
            </h3>
            {p.notes.length === 0 ? (
              <p className="m-0 text-[13px] text-fg-muted">{t('datasets.wizard.notesNone')}</p>
            ) : (
              <ul aria-label={t('datasets.wizard.notesTitle')} className="m-0 flex list-disc flex-col gap-1 pl-5 text-[13px]">
                {p.notes.map((n) => (
                  <li key={n}>{n}</li>
                ))}
              </ul>
            )}
          </section>
          <section aria-labelledby="wizard-publish" className="flex flex-col gap-2">
            <h3 id="wizard-publish" className="m-0 text-[13.5px] font-bold">
              {t('datasets.wizard.publishTitle')}
            </h3>
            {p.publish?.unpublishable ? (
              <Notice tone="warning" title={t('datasets.wizard.unpublishableTitle')}>
                {t('datasets.wizard.unpublishableBody', { reason: p.publish.unpublishable })}
              </Notice>
            ) : p.publish && p.publish.differences.length > 0 ? (
              <Notice tone="warning" title={t('datasets.wizard.differencesTitle')}>
                <ul aria-label={t('datasets.wizard.differencesTitle')} className="m-0 mt-1 flex list-disc flex-col gap-1 pl-5">
                  {p.publish.differences.map((d) => (
                    <li key={d}>{d}</li>
                  ))}
                </ul>
              </Notice>
            ) : (
              <Notice tone="success" title={t('datasets.wizard.keepsWorkingTitle')}>
                {t('datasets.wizard.keepsWorkingBody')}
              </Notice>
            )}
          </section>
        </div>
      )}
    </Dialog>
  );
}

/** What the dataset would read and offer. */
function Becomes({ definition: d }: { definition: Definition }) {
  const columns = d.columns ?? [];
  const hidden = columns.filter((c) => c.hidden).length;
  const source = d.source;
  const reads =
    source?.type === 'SQL'
      ? t('datasets.wizard.readsSql', { connection: source.connection ?? '?' })
      : source?.type === 'TABLES'
        ? t('datasets.wizard.readsTables', { connection: source.connection ?? '?', tables: (source.tables ?? []).join(', ') })
        : source?.type === 'FILE'
          ? t('datasets.wizard.readsFile', { file: source.file?.originalName ?? source.file?.stagingTable ?? '?' })
          : t('datasets.source.none');
  const rows: Array<[string, string]> = [
    [t('datasets.wizard.reads'), reads],
    [t('datasets.wizard.fields'), hidden ? t('datasets.wizard.fieldsHidden', { count: columns.length, hidden }) : String(columns.length)],
    [
      t('datasets.wizard.analysis'),
      d.model ? t('datasets.wizard.analysisCounts', { dimensions: d.model.dimensions.length, measures: d.model.measures.length }) : t('datasets.wizard.analysisSuggested'),
    ],
    [t('datasets.wizard.names'), [d.legacy?.domainId, d.legacy?.catalogName].filter(Boolean).join(' · ')],
  ];
  return (
    <section aria-labelledby="wizard-becomes" className="flex flex-col gap-2">
      <h3 id="wizard-becomes" className="m-0 text-[13.5px] font-bold">
        {t('datasets.wizard.becomesTitle')}
      </h3>
      <dl className="m-0 grid grid-cols-[max-content_1fr] gap-x-4 gap-y-1.5 text-[13px]">
        {rows.map(([k, v]) => (
          <div key={k} className="contents">
            <dt className="text-fg-muted">{k}</dt>
            <dd className="m-0 min-w-0 break-words">{v}</dd>
          </div>
        ))}
      </dl>
      {source?.type === 'SQL' && source.sql && (
        <pre className="m-0 max-h-40 overflow-auto rounded-control bg-divider px-3 py-2 text-[12px] whitespace-pre-wrap">{source.sql}</pre>
      )}
      {columns.length > 0 && (
        <details className="text-[13px]">
          <summary className="cursor-pointer text-fg-soft">{t('datasets.wizard.showFields')}</summary>
          <ul aria-label={t('datasets.wizard.fields')} className="m-0 mt-1.5 flex list-none flex-col gap-0.5 p-0">
            {columns.map((c) => (
              <li key={`${c.table ?? ''}.${c.name}`} className="flex gap-2">
                <span className="min-w-0 flex-1 truncate">{c.label ?? c.name}</span>
                <span className="shrink-0 text-fg-muted">
                  {t(`datasets.editor.types.${c.type}`)}
                  {c.hidden ? ` · ${t('datasets.wizard.hiddenField')}` : ''}
                </span>
              </li>
            ))}
          </ul>
        </details>
      )}
    </section>
  );
}

const TONE = {
  success: { box: 'bg-success-bg text-success-fg', Icon: CheckCircle2 },
  warning: { box: 'bg-warning-bg text-warning-fg', Icon: AlertTriangle },
  danger: { box: 'bg-danger-bg text-danger-fg', Icon: Info },
} as const;

function Notice({ tone, title, children }: { tone: keyof typeof TONE; title: string; children: React.ReactNode }) {
  const { box, Icon } = TONE[tone];
  return (
    <div role={tone === 'success' ? 'status' : 'alert'} className={`flex gap-2.5 rounded-control px-3 py-2.5 text-[13px] ${box}`}>
      <Icon size={16} aria-hidden="true" className="mt-px shrink-0" />
      <div className="min-w-0">
        <p className="m-0 font-semibold">{title}</p>
        <div className="mt-0.5">{children}</div>
      </div>
    </div>
  );
}
