/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useCallback, useEffect, useId, useRef, useState, type FormEvent } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useNavigate } from '@tanstack/react-router';
import { Button, Checkbox, Dialog, Input, Select, toast } from '@helix/ui';
import { useSession } from '../../api/repo-context';
import { schedulerKeys, useSchedulerSource } from '../../api/scheduler-context';
import { FolderTree } from '../files/FolderTree';
import { displayFolder } from '../files/columns';
import { ReportParameters, type ReportParametersHandle } from './ReportParameters';
import { Field } from './RecurrenceFields';
import { ACTION_USER, isSystemParameter, outputOptions } from './schedule-form';
import { CloudTargetField, cloudTargetProblem, describeCloudOutput, isCloudOutput, OutputKindChoice, useCloudTargets } from './CloudOutput';
import { t } from '../../i18n';

/** What to run in the background: a repository file the scheduler can run. */
export interface BackgroundTarget {
  file: string;
  title?: string;
  /** Values to start from, e.g. the report viewer's current ones (RPT-10). */
  parameters?: Record<string, string[]>;
}

/** The date formats the classic dialog offered to add to the output's name. */
export const DATE_FORMATS = ['yyyy-MM-dd', 'yyyyMMdd', 'yyyyMMddHHmmss', 'MM-dd-yyyy', 'MM-dd-yy', 'dd-MM-yyyy'] as const;

const titleOf = (file: string) => file.slice(file.lastIndexOf('/') + 1).replace(/\.[^.]+$/, '');

/**
 * Run in background (CWBA-31, BG-01/BG-02): run a report once, now, on the server, and save its output
 * in a folder, as the classic console's dialog did. The request is the scheduler's run-in-background
 * job (POST /scheduler/job with runInBackground and no trigger). The toast says where the output goes.
 */
export function RunInBackgroundDialog({ target, onClose }: { target: BackgroundTarget | null; onClose: () => void }) {
  // Only while open: the report viewer's own "move to the background" dialog has the same title.
  if (!target) return null;
  return (
    <Dialog
      variant="sheet"
      open
      onClose={onClose}
      title={t('schedules.background.title')}
      description={`${target.file.slice(target.file.lastIndexOf('/') + 1)} · ${displayFolder(target.file.slice(0, target.file.lastIndexOf('/')))}`}
      actions={null}
    >
      <Body key={target.file} target={target} onClose={onClose} />
    </Dialog>
  );
}

function Body({ target, onClose }: { target: BackgroundTarget; onClose: () => void }) {
  const session = useSession();
  const scheduler = useSchedulerSource();
  const queryClient = useQueryClient();
  const navigate = useNavigate();
  const formId = useId();
  const user = session.data?.userName ?? '';
  const home = user ? `/home/${user}` : '/public';
  const [name, setName] = useState(target.title || titleOf(target.file));
  const [folder, setFolder] = useState(home);
  const [dateFormat, setDateFormat] = useState('');
  const [overwrite, setOverwrite] = useState(false);
  // or a cloud connection (CWBA-377)
  const cloud = isCloudOutput(folder);
  const [repositoryFolder, setRepositoryFolder] = useState(home);
  // asked for only once a VFS connection is chosen (servers without it don't answer)
  const targets = useCloudTargets(undefined, cloud);
  const chooseKind = (toCloud: boolean) => {
    if (toCloud === cloud) return;
    if (toCloud) setRepositoryFolder(folder);
    setFolder(toCloud ? 'cloud:' : repositoryFolder);
  };
  const where = cloud ? describeCloudOutput(folder, targets.data) : displayFolder(folder);
  // The home folder becomes known once the session loads.
  useEffect(() => setFolder((f) => (f === '/public' && user ? home : f)), [user, home]);

  const hasParameters = useQuery({ queryKey: ['scheduler', 'has-parameters', target.file], queryFn: ({ signal }) => scheduler.hasParameters(target.file, signal), staleTime: 60_000 });
  const prompt = useRef<ReportParametersHandle>(null);
  const [parametersComplete, setParametersComplete] = useState(true);
  const onCompleteChange = useCallback((complete: boolean) => setParametersComplete(complete), []);

  const trimmed = name.trim();
  const problem = !trimmed
    ? t('schedules.background.nameMissing')
    : /[/\\\t]/.test(trimmed)
      ? t('schedules.background.nameInvalid')
      : hasParameters.data && !parametersComplete
        ? t('schedules.sheet.fillParameters')
        : cloud
          ? cloudTargetProblem(folder, targets.data)
          : null;

  const run = useMutation({
    mutationFn: () => {
      const parameters = hasParameters.data ? prompt.current?.collect() : [];
      if (!parameters) throw new Error(t('schedules.sheet.parametersNotLoaded'));
      return scheduler.createJob({
        inputFile: target.file,
        jobName: trimmed,
        outputFile: folder,
        runInBackground: true,
        jobParameters: [
          ...parameters.filter((p) => !isSystemParameter(p.name)),
          ...outputOptions(dateFormat, overwrite),
          { name: ACTION_USER, type: 'string', stringValue: [user || 'admin'] },
        ],
      });
    },
    onSuccess: async () => {
      await queryClient.invalidateQueries({ queryKey: schedulerKeys.all });
      toast(
        t('schedules.background.started', { name: trimmed, folder: where }),
        cloud ? {} : { action: { label: t('schedules.background.openFolder'), onClick: () => void navigate({ to: '/files', search: { path: folder } } as never) } },
      );
      onClose();
    },
    onError: (e: Error) => toast(t('schedules.background.failed', { message: e.message }), { tone: 'danger' }),
  });

  const submit = (e: FormEvent) => {
    e.preventDefault();
    if (!problem && !run.isPending) run.mutate();
  };

  return (
    <div className="flex h-full flex-col">
      <form id={formId} onSubmit={submit} className="flex flex-col gap-5">
        <Field label={t('schedules.background.name')} hint={t('schedules.background.nameHint')}>
          {(id) => <Input id={id} value={name} onChange={(e) => setName(e.target.value)} className="w-full" />}
        </Field>
        <Field label={t('schedules.background.dateSuffix')}>
          {(id) => (
            <Select id={id} value={dateFormat} onChange={(e) => setDateFormat(e.target.value)} size="md" className="w-full">
              <option value="">{t('schedules.background.noDate')}</option>
              {DATE_FORMATS.map((f) => (
                <option key={f} value={f}>
                  {f}
                </option>
              ))}
            </Select>
          )}
        </Field>
        <OutputKindChoice kind={cloud ? 'cloud' : 'repository'} onChange={(kind) => chooseKind(kind === 'cloud')} />
        {cloud ? (
          <CloudTargetField value={folder} onChange={setFolder} />
        ) : (
          <div className="flex flex-col gap-1.5">
            <span className="text-[13px] font-semibold text-fg-soft">
              {t('schedules.background.folder')}: <span className="font-normal text-fg">{displayFolder(folder)}</span>
            </span>
            <div className="max-h-[260px] overflow-y-auto rounded-control border border-border-strong p-1.5">
              <FolderTree currentPath={folder} onSelect={setFolder} />
            </div>
          </div>
        )}
        <Checkbox checked={overwrite} onChange={setOverwrite} label={t('schedules.background.overwrite')} />

        {hasParameters.data && (
          <section aria-labelledby={`${formId}-params`} className="flex flex-col gap-2">
            <h3 id={`${formId}-params`} className="m-0 text-[13px] font-semibold text-fg-soft">
              {t('schedules.sheet.reportParameters')}
            </h3>
            <ReportParameters ref={prompt} file={target.file} saved={target.parameters ?? {}} onCompleteChange={onCompleteChange} />
          </section>
        )}
      </form>

      <div className="sticky bottom-0 -mx-6 mt-auto -mb-5 flex items-center justify-end gap-2 border-t border-divider bg-surface px-6 py-4">
        {problem && <span className="mr-auto text-[13px] text-fg-muted">{problem}</span>}
        <Button size="sm" onClick={onClose}>
          {t('common.cancel')}
        </Button>
        <Button size="sm" variant="primary" type="submit" form={formId} aria-disabled={!!problem || run.isPending} title={problem ?? undefined}>
          {run.isPending ? t('schedules.background.starting') : t('schedules.background.run')}
        </Button>
      </div>
    </div>
  );
}
