/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useEffect, useId, useState } from 'react';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { BadgeCheck } from 'lucide-react';
import { Button, Dialog, toast } from '@helix/ui';
import { datasetKeys, describeError, useDatasetSource, type DatasetSummary } from '../../api/datasets';
import { useRecipientSearch } from '../../api/repo-context';
import { formatDateTime } from '../files/format';
import { t } from '../../i18n';

const controlClass = 'h-9 rounded-control border border-border-strong bg-surface px-2.5 text-fg';
/** The longest note the server keeps. */
const MAX_NOTE = 500;

/** The two tasks this dialog does, one at a time (CWBA-785 D6): hand the dataset over, or certify it. */
export type TrustPart = 'owner' | 'certification';

/**
 * A dataset's owner, or whether it is certified as trusted. Anyone can try to hand the dataset to someone else (the
 * server lets the owner and administrators); only holders of the Certify Datasets permission certify or withdraw.
 */
export function TrustDialog({
  dataset,
  part,
  canCertify,
  onClose,
}: {
  dataset: DatasetSummary | null;
  part: TrustPart;
  canCertify: boolean;
  onClose: () => void;
}) {
  const api = useDatasetSource();
  const queryClient = useQueryClient();
  const [owner, setOwner] = useState('');
  // names as the person types (CWBA-952): only those who manage security get the whole list
  const users = useRecipientSearch(owner);
  const [note, setNote] = useState('');
  const id = useId();

  useEffect(() => {
    setOwner('');
    setNote(dataset?.certification?.note ?? '');
  }, [dataset?.id, dataset?.certification?.note]);

  const done = (message: string) => {
    toast(message);
    void queryClient.invalidateQueries({ queryKey: datasetKeys.all });
    onClose();
  };
  const failed = (e: Error) => toast(t('datasets.trust.failed', { message: describeError(e) }), { tone: 'danger' });

  const transfer = useMutation({
    mutationFn: async () => {
      const { definition, version } = await api.get(dataset!.id);
      return api.update(dataset!.id, { ...definition, owner: owner.trim() }, version);
    },
    onSuccess: () => done(t('datasets.trust.transferred', { name: dataset!.name, owner: owner.trim() })),
    onError: failed,
  });
  const certify = useMutation({
    mutationFn: () => api.certify(dataset!.id, note),
    onSuccess: () => done(t('datasets.trust.certifiedToast', { name: dataset!.name })),
    onError: failed,
  });
  const withdraw = useMutation({
    mutationFn: () => api.uncertify(dataset!.id),
    onSuccess: () => done(t('datasets.trust.withdrawn', { name: dataset!.name })),
    onError: failed,
  });
  const busy = transfer.isPending || certify.isPending || withdraw.isPending;
  const c = dataset?.certification;
  const newOwner = owner.trim();

  return (
    <Dialog
      open={dataset !== null}
      onClose={() => !busy && onClose()}
      title={t(part === 'owner' ? 'datasets.trust.ownerTitle' : 'datasets.trust.certifyTitle', { name: dataset?.name ?? '' })}
      actions={
        <Button size="sm" onClick={onClose} disabled={busy}>
          {t('common.close')}
        </Button>
      }
    >
      <div className="flex flex-col gap-5">
        {part === 'owner' && (
          <section aria-labelledby={`${id}-owner`} className="flex flex-col gap-2">
            <h3 id={`${id}-owner`} className="m-0 text-[14px] font-bold">
              {t('datasets.trust.owner')}
            </h3>
            <p className="m-0">{dataset?.owner ?? t('datasets.trust.noOwner')}</p>
            <p className="m-0 text-[12.5px] text-fg-muted">{t('datasets.trust.ownerHint')}</p>
            <div className="flex flex-wrap items-center gap-2">
              <input
                aria-label={t('datasets.trust.newOwner')}
                placeholder={t('datasets.trust.newOwner')}
                list={`${id}-users`}
                value={owner}
                onChange={(e) => setOwner(e.target.value)}
                className={`${controlClass} min-w-[200px] flex-1`}
              />
              <datalist id={`${id}-users`}>
                {(users.data?.users ?? []).map((u) => (
                  <option key={u} value={u} />
                ))}
              </datalist>
              <Button size="sm" disabled={busy || !newOwner || newOwner === dataset?.owner} onClick={() => transfer.mutate()}>
                {t('datasets.trust.transfer')}
              </Button>
            </div>
          </section>
        )}

        {part === 'certification' && (
          <section aria-labelledby={`${id}-cert`} className="flex flex-col gap-2">
            <h3 id={`${id}-cert`} className="m-0 text-[14px] font-bold">
              {t('datasets.trust.certification')}
            </h3>
            {c ? (
              <div className="flex items-start gap-2 rounded-control bg-success-bg px-3 py-2 text-success-fg">
                <BadgeCheck size={17} aria-hidden="true" className="mt-0.5 shrink-0" />
                <div className="flex min-w-0 flex-col">
                  <span className="font-semibold">
                    {t('datasets.certifiedBy', { by: c.by ?? '?', date: (c.at && formatDateTime(new Date(c.at))) || '' })}
                  </span>
                  {c.note && <span className="text-[13px]">{c.note}</span>}
                </div>
              </div>
            ) : (
              <p className="m-0 text-fg-soft">{t('datasets.trust.notCertified')}</p>
            )}
            <p className="m-0 text-[12.5px] text-fg-muted">{t('datasets.trust.rule')}</p>
            {canCertify ? (
              <>
                <label className="flex flex-col gap-1">
                  <span className="text-[13px] font-semibold">{t('datasets.trust.note')}</span>
                  <textarea
                    rows={2}
                    maxLength={MAX_NOTE}
                    value={note}
                    placeholder={t('datasets.trust.notePlaceholder')}
                    onChange={(e) => setNote(e.target.value)}
                    className="rounded-control border border-border-strong bg-surface px-2.5 py-2 text-fg"
                  />
                </label>
                <div className="flex flex-wrap gap-2">
                  <Button size="sm" variant="primary" disabled={busy} onClick={() => certify.mutate()}>
                    {c ? t('datasets.trust.recertify') : t('datasets.trust.certify')}
                  </Button>
                  {c && (
                    <Button size="sm" disabled={busy} onClick={() => withdraw.mutate()}>
                      {t('datasets.trust.withdraw')}
                    </Button>
                  )}
                </div>
              </>
            ) : (
              <p className="m-0 text-[12.5px] text-fg-muted">{t('datasets.trust.noPermission')}</p>
            )}
          </section>
        )}
      </div>
    </Dialog>
  );
}
