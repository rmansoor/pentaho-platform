import { useId } from 'react';
import { useQuery } from '@tanstack/react-query';
import { ArrowUp, Folder } from 'lucide-react';
import { Button, cn } from '@helix/ui';
import { useSchedulerSource } from '../../api/scheduler-context';
import type { CloudOutputTarget } from '../../api/scheduler';
import { Field, inputClass } from './RecurrenceFields';
import { t } from '../../i18n';

/*
 * Scheduled output to a cloud connection (CWBA-377). A schedule names it in its output location as
 * "cloud:<connectionId>/<folder>", the folder relative to the connection's root ("" is the root); the server
 * checks it for the schedule's owner and writes there, never to the repository.
 */

export const CLOUD_PREFIX = 'cloud:';

export const isCloudOutput = (output: string) => output.startsWith(CLOUD_PREFIX);

/** "cloud:<id>/<folder>" -> its parts; null for a repository folder. */
export function parseCloudOutput(output: string): { connectionId: string; folder: string } | null {
  if (!isCloudOutput(output)) return null;
  const rest = output.slice(CLOUD_PREFIX.length);
  const slash = rest.indexOf('/');
  // the folder as typed (a trailing "/" while typing is kept; the server ignores it)
  return slash < 0 ? { connectionId: rest, folder: '' } : { connectionId: rest.slice(0, slash), folder: rest.slice(slash + 1) };
}

export const cloudOutput = (connectionId: string, folder: string) =>
  `${CLOUD_PREFIX}${connectionId}${trimSlashes(folder) ? `/${trimSlashes(folder)}` : ''}`;

const trimSlashes = (s: string) => s.replace(/^\/+|\/+$/g, '');

/** Why a typed folder can't be used, or null. The server checks it too. */
export function cloudFolderProblem(folder: string): string | null {
  return /(^|\/)\.\.(\/|$)|\\|%/.test(folder) || folder.startsWith('/') ? t('schedules.cloud.badFolder') : null;
}

/** A cloud output as people read it: "<connection> / <folder>". */
export function describeCloudOutput(output: string, targets: CloudOutputTarget[] | undefined): string {
  const parsed = parseCloudOutput(output);
  if (!parsed) return output;
  const name = targets?.find((c) => c.id === parsed.connectionId)?.name ?? t('schedules.cloud.connection');
  return parsed.folder ? `${name} / ${parsed.folder.split('/').join(' / ')}` : name;
}

export function useCloudTargets(owner: string | undefined) {
  const scheduler = useSchedulerSource();
  return useQuery({
    queryKey: ['scheduler', 'cloud-targets', owner ?? ''],
    queryFn: ({ signal }) => scheduler.cloudOutputTargets(owner, signal),
    staleTime: 60_000,
  });
}

/** Repository or cloud connection: where the generated content goes. */
export function OutputKindChoice({ cloud, onChange }: { cloud: boolean; onChange: (cloud: boolean) => void }) {
  const name = useId();
  const option = (value: boolean, label: string) => (
    <label className="flex min-h-6 cursor-pointer items-center gap-2 text-[13.5px]">
      <input type="radio" name={name} checked={cloud === value} onChange={() => onChange(value)} className="size-4 accent-[var(--hx-accent)]" />
      {label}
    </label>
  );
  return (
    <fieldset className="m-0 flex flex-col gap-1.5 border-0 p-0">
      <legend className="mb-1 p-0 text-[13px] font-semibold text-fg-soft">{t('schedules.cloud.saveIn')}</legend>
      <div className="flex flex-wrap gap-x-5 gap-y-1">
        {option(false, t('schedules.cloud.repository'))}
        {option(true, t('schedules.cloud.cloud'))}
      </div>
    </fieldset>
  );
}

/**
 * A cloud connection open to `owner` for scheduled output, and a folder under its root: typed, or chosen
 * from its subfolders.
 */
export function CloudTargetField({ value, onChange, owner }: { value: string; onChange: (output: string) => void; owner?: string }) {
  const scheduler = useSchedulerSource();
  const targets = useCloudTargets(owner);
  const parsed = parseCloudOutput(value) ?? { connectionId: '', folder: '' };
  const folderProblem = cloudFolderProblem(parsed.folder);
  const folders = useQuery({
    queryKey: ['scheduler', 'cloud-folders', parsed.connectionId, trimSlashes(parsed.folder), owner ?? ''],
    queryFn: ({ signal }) => scheduler.cloudOutputFolders(parsed.connectionId, trimSlashes(parsed.folder), owner, signal),
    enabled: !!parsed.connectionId && !folderProblem,
    staleTime: 30_000,
  });

  const set = (patch: Partial<typeof parsed>) => {
    const next = { ...parsed, ...patch };
    onChange(`${CLOUD_PREFIX}${next.connectionId}${next.folder ? `/${next.folder}` : ''}`);
  };
  const current = trimSlashes(parsed.folder);
  const up = () => set({ folder: current.includes('/') ? current.slice(0, current.lastIndexOf('/')) : '' });

  if (targets.isSuccess && targets.data.length === 0) {
    return (
      <p role="alert" className="m-0 text-[13px] text-fg-muted">
        {t('schedules.cloud.noConnections')}
      </p>
    );
  }

  return (
    <div className="flex flex-col gap-3">
      <Field label={t('schedules.cloud.connection')}>
        {(id) => (
          <select id={id} value={parsed.connectionId} onChange={(e) => set({ connectionId: e.target.value, folder: '' })} className={inputClass}>
            <option value="" disabled>
              {targets.isLoading ? t('common.loading') : t('schedules.cloud.chooseConnection')}
            </option>
            {(targets.data ?? []).map((c) => (
              <option key={c.id} value={c.id}>
                {c.name}
              </option>
            ))}
          </select>
        )}
      </Field>
      {parsed.connectionId && (
        <>
          <Field label={t('schedules.cloud.folder')} hint={folderProblem ? undefined : t('schedules.cloud.folderHint')}>
            {(id) => (
              <input
                id={id}
                value={parsed.folder}
                onChange={(e) => set({ folder: e.target.value })}
                placeholder={t('schedules.cloud.root')}
                className={cn(inputClass, 'font-mono')}
                spellCheck={false}
              />
            )}
          </Field>
          {folderProblem ? (
            <p role="alert" className="-mt-2 m-0 text-[13px] text-danger-fg">
              {folderProblem}
            </p>
          ) : (
            <div className="flex flex-col gap-1">
              <div className="flex items-center gap-2 text-[12.5px] text-fg-muted">
                <span>{t('schedules.cloud.subfolders', { folder: parsed.folder || t('schedules.cloud.root') })}</span>
                {parsed.folder && (
                  <Button size="sm" variant="ghost" icon={<ArrowUp size={14} aria-hidden="true" />} onClick={up}>
                    {t('schedules.cloud.up')}
                  </Button>
                )}
              </div>
              {folders.isError ? (
                <p role="alert" className="m-0 text-[13px] text-danger-fg">
                  {t('schedules.cloud.foldersFailed', { message: (folders.error as Error).message })}
                </p>
              ) : folders.data && folders.data.length === 0 ? (
                <p className="m-0 text-[13px] text-fg-muted">{t('schedules.cloud.noSubfolders')}</p>
              ) : (
                <ul aria-label={t('schedules.cloud.subfolders', { folder: parsed.folder || t('schedules.cloud.root') })} className="m-0 flex list-none flex-wrap gap-1.5 p-0">
                  {(folders.data ?? []).map((sub) => (
                    <li key={sub}>
                      <Button
                        size="sm"
                        icon={<Folder size={14} aria-hidden="true" />}
                        aria-label={t('schedules.cloud.open', { name: sub })}
                        onClick={() => set({ folder: current ? `${current}/${sub}` : sub })}
                      >
                        {sub}
                      </Button>
                    </li>
                  ))}
                </ul>
              )}
            </div>
          )}
        </>
      )}
      <p className="m-0 text-[12.5px] text-fg-muted">{t('schedules.cloud.note')}</p>
    </div>
  );
}
