/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useEffect, useId, useState } from 'react';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { AlertTriangle, CheckCircle2 } from 'lucide-react';
import { Button, Checkbox, Dialog, toast } from '@helix/ui';
import { datasetKeys, describeError, useDatasetSource, type DatasetChange, type DatasetImport } from '../../api/datasets';
import { t } from '../../i18n';

/**
 * Importing a dataset exported as files (CWBA-81): the zip (or its dataset.json) is checked first: problems, and what
 * would change in the dataset here. Then it is imported, and published unless the author says not to.
 */
export function ImportSheet({ open, onClose }: { open: boolean; onClose: () => void }) {
  const api = useDatasetSource();
  const queryClient = useQueryClient();
  const fileId = useId();
  const [file, setFile] = useState<File | null>(null);
  const [publish, setPublish] = useState(true);
  const [checked, setChecked] = useState<DatasetImport | null>(null);

  useEffect(() => {
    if (!open) {
      setFile(null);
      setChecked(null);
      setPublish(true);
    }
  }, [open]);

  const check = useMutation({
    mutationFn: (f: File) => api.importPackage(f, { apply: false, publish: false }),
    onMutate: () => setChecked(null),
    onSuccess: setChecked,
    onError: (e) => toast(t('datasets.import.checkFailed', { message: describeError(e) }), { tone: 'danger' }),
  });
  const run = useMutation({
    mutationFn: () => api.importPackage(file!, { apply: true, publish }),
    onSuccess: (result) => {
      toast(t(result.published ? 'datasets.import.publishedDone' : 'datasets.import.done', { id: result.datasetId }));
      void queryClient.invalidateQueries({ queryKey: datasetKeys.all });
      onClose();
    },
    onError: (e) => toast(t('datasets.import.failed', { message: describeError(e) }), { tone: 'danger' }),
  });
  const busy = check.isPending || run.isPending;
  const ready = !!checked && checked.problems.length === 0;

  return (
    <Dialog
      variant="sheet"
      open={open}
      dismissible={!busy}
      onClose={() => !busy && onClose()}
      title={t('datasets.import.title')}
      description={t('datasets.import.description')}
      actions={
        <>
          <Button size="sm" disabled={busy} onClick={onClose}>
            {t('datasets.import.cancel')}
          </Button>
          <Button variant="primary" size="sm" disabled={!ready || busy} onClick={() => run.mutate()}>
            {run.isPending ? t('datasets.import.importing') : t('datasets.import.import')}
          </Button>
        </>
      }
    >
      <div className="flex flex-col gap-4">
        <div className="flex flex-col gap-1.5">
          <label htmlFor={fileId} className="font-semibold">
            {t('datasets.import.file')}
          </label>
          <input
            id={fileId}
            type="file"
            accept=".zip,.json,application/zip,application/json"
            disabled={busy}
            onChange={(e) => {
              const f = e.target.files?.[0] ?? null;
              setFile(f);
              if (f) check.mutate(f);
            }}
          />
          <span className="text-[12.5px] text-fg-muted">{t('datasets.import.fileHint')}</span>
        </div>

        {check.isPending && <p className="m-0 text-fg-muted">{t('datasets.import.checking')}</p>}
        {checked && (
          <section aria-label={t('datasets.import.checkTitle')} className="flex flex-col gap-2">
            <p className="m-0 font-semibold">
              {checked.exists ? t('datasets.import.updates', { id: checked.datasetId }) : t('datasets.import.creates', { id: checked.datasetId })}
              {!checked.exists && checked.versions ? ` ${t('datasets.import.withVersions', { count: checked.versions })}` : ''}
            </p>
            {checked.problems.length > 0 ? (
              <ul role="alert" className="m-0 flex list-none flex-col gap-1 rounded-card bg-danger-bg p-3 text-danger-fg">
                {checked.problems.map((p, i) => (
                  <li key={i} className="flex gap-2 text-[13.5px]">
                    <AlertTriangle size={15} aria-hidden="true" className="mt-0.5 shrink-0" />
                    <span>
                      <span className="font-mono text-[12.5px]">{p.path}</span> {p.message}
                    </span>
                  </li>
                ))}
              </ul>
            ) : (
              <p className="m-0 flex items-center gap-2 text-[13.5px] text-success-fg">
                <CheckCircle2 size={15} aria-hidden="true" />
                {t('datasets.import.noProblems')}
              </p>
            )}
            {checked.exists &&
              (checked.changes?.length ? (
                <ul aria-label={t('datasets.import.changes')} className="m-0 flex list-none flex-col gap-1 p-0 text-[13.5px]">
                  {checked.changes.map((c, i) => (
                    <li key={i}>{changeText(c)}</li>
                  ))}
                </ul>
              ) : (
                <p className="m-0 text-[13.5px] text-fg-muted">{t('datasets.import.unchanged')}</p>
              ))}
            {(checked.warnings ?? []).map((w, i) => (
              <p key={i} className="m-0 text-[13px] text-warning-fg">
                {w}
              </p>
            ))}
            <Checkbox label={t('datasets.import.publish')} checked={publish} disabled={busy} onChange={setPublish} />
          </section>
        )}
      </div>
    </Dialog>
  );
}

function changeText(c: DatasetChange) {
  const what = t(`datasets.versions.sections.${c.section}`);
  const text =
    c.kind === 'CHANGED'
      ? c.fields?.length
        ? t('datasets.versions.changedFields', { what, name: c.name ?? '', fields: c.fields.join(', ') })
        : t('datasets.versions.changedWhole', { what, name: c.name ?? '' })
      : t(c.kind === 'ADDED' ? 'datasets.versions.added' : 'datasets.versions.removed', { what, name: c.name ?? '' });
  return text.replace(/\s+/g, ' ').trim();
}
