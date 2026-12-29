/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useEffect, useId, useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { ArrowUp, Folder } from 'lucide-react';
import { Button, Input, Select } from '@helix/ui';
import { useSchedulerSource } from '../../api/scheduler-context';
import type { CloudOutputTarget } from '../../api/scheduler';
import { ApiError } from '../../api/http';
import { TreeItem, type TreeState } from '../files/FolderTree';
import { Field } from './RecurrenceFields';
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

/** The subfolders of a folder of a connection, as its schedule's owner sees them. */
function useCloudFolders(connectionId: string, folder: string, owner: string | undefined, enabled: boolean) {
  const scheduler = useSchedulerSource();
  return useQuery({
    queryKey: ['scheduler', 'cloud-folders', connectionId, folder, owner ?? ''],
    queryFn: ({ signal }) => scheduler.cloudOutputFolders(connectionId, folder, owner, signal),
    enabled,
    staleTime: 30_000,
    retry: false,
  });
}

/** A folder that isn't there yet, which the first run creates; a missing bucket is another answer. */
const isNotYet = (e: unknown) => e instanceof ApiError && e.status === 404;

/** The connections open to `owner` for output; asked for only when `enabled` (a VFS connection is chosen). */
export function useCloudTargets(owner: string | undefined, enabled = true) {
  const scheduler = useSchedulerSource();
  return useQuery({
    queryKey: ['scheduler', 'cloud-targets', owner ?? ''],
    queryFn: ({ signal }) => scheduler.cloudOutputTargets(owner, signal),
    staleTime: 60_000,
    enabled,
  });
}

/**
 * Why the output can't go to this connection as things stand, or null: a stored target the owner may no
 * longer use (revoked, or the owner changed). Saving waits until another is chosen; the stored one is kept.
 */
export function cloudTargetProblem(output: string, targets: CloudOutputTarget[] | undefined): string | null {
  const parsed = parseCloudOutput(output);
  if (!parsed) return null;
  if (!parsed.connectionId) return t('schedules.cloud.chooseConnection');
  if (targets && !targets.some((c) => c.id === parsed.connectionId)) return t('schedules.cloud.notOpen');
  return cloudFolderProblem(parsed.folder);
}

/** `value`, once it has stopped changing for `ms`. */
function useSettled<T>(value: T, ms: number): T {
  const [settled, setSettled] = useState(value);
  useEffect(() => {
    const timer = setTimeout(() => setSettled(value), ms);
    return () => clearTimeout(timer);
  }, [value, ms]);
  return settled;
}

/** Where a schedule's output goes: the repository, a cloud connection, or (reports only) a connector table. */
export type OutputKind = 'repository' | 'cloud' | 'connector';

/** Repository or cloud connection, or a connector table when `connector` is offered: where the generated content goes. */
export function OutputKindChoice({ kind, onChange, connector = false }: { kind: OutputKind; onChange: (kind: OutputKind) => void; connector?: boolean }) {
  const name = useId();
  const option = (value: OutputKind, label: string) => (
    <label className="flex min-h-6 cursor-pointer items-center gap-2 text-[13.5px]">
      <input type="radio" name={name} checked={kind === value} onChange={() => onChange(value)} className="size-4 accent-[var(--hx-accent)]" />
      {label}
    </label>
  );
  return (
    <fieldset className="m-0 flex flex-col gap-1.5 border-0 p-0">
      <legend className="mb-1 p-0 text-[13px] font-semibold text-fg-soft">{t('schedules.cloud.saveIn')}</legend>
      <div className="flex flex-wrap gap-x-5 gap-y-1">
        {option('repository', t('schedules.cloud.repository'))}
        {option('cloud', t('schedules.cloud.cloud'))}
        {connector && option('connector', t('schedules.connector.kind'))}
      </div>
    </fieldset>
  );
}

/**
 * A cloud connection open to `owner` for scheduled output, and a folder under its root: typed, or chosen
 * from its subfolders.
 */
export function CloudTargetField({
  value,
  onChange,
  owner,
  onBrowse,
}: {
  value: string;
  onChange: (output: string) => void;
  owner?: string;
  /** Opens the folder browser at the folder (CWBA-519). */
  onBrowse?: () => void;
}) {
  const targets = useCloudTargets(owner);
  const parsed = parseCloudOutput(value) ?? { connectionId: '', folder: '' };
  const folderProblem = cloudFolderProblem(parsed.folder);
  const known = targets.data?.some((c) => c.id === parsed.connectionId) ?? false;
  // the storage is asked once typing has paused, not for every half-typed name
  const settledFolder = useSettled(trimSlashes(parsed.folder), 500);
  const folders = useCloudFolders(parsed.connectionId, settledFolder, owner, !!parsed.connectionId && known && !cloudFolderProblem(settledFolder));
  const notYet = isNotYet(folders.error);

  const set = (patch: Partial<typeof parsed>) => {
    const next = { ...parsed, ...patch };
    onChange(`${CLOUD_PREFIX}${next.connectionId}${next.folder ? `/${next.folder}` : ''}`);
  };
  const current = trimSlashes(parsed.folder);
  const up = () => set({ folder: current.includes('/') ? current.slice(0, current.lastIndexOf('/')) : '' });

  if (targets.isError) {
    return (
      <p role="alert" className="m-0 text-[13px] text-danger-fg">
        {t('schedules.cloud.targetsFailed', { message: (targets.error as Error).message })}
      </p>
    );
  }
  if (targets.isSuccess && targets.data.length === 0 && !parsed.connectionId) {
    return (
      <p role="alert" className="m-0 text-[13px] text-fg-muted">
        {owner ? t('schedules.cloud.noConnectionsFor', { owner }) : t('schedules.cloud.noConnections')}
      </p>
    );
  }

  return (
    <div className="flex flex-col gap-3">
      <Field label={t('schedules.cloud.connection')}>
        {(id) => (
          <Select id={id} value={parsed.connectionId} onChange={(e) => set({ connectionId: e.target.value, folder: '' })} size="md" className="w-full">
            <option value="" disabled>
              {targets.isLoading ? t('common.loading') : t('schedules.cloud.chooseConnection')}
            </option>
            {(targets.data ?? []).map((c) => (
              <option key={c.id} value={c.id}>
                {c.name}
              </option>
            ))}
            {/* the stored target, kept until another is chosen, though the owner may no longer use it */}
            {targets.isSuccess && parsed.connectionId && !known && <option value={parsed.connectionId}>{t('schedules.cloud.unavailable')}</option>}
          </Select>
        )}
      </Field>
      {targets.isSuccess && parsed.connectionId && !known && (
        <p role="alert" className="-mt-2 m-0 text-[13px] text-danger-fg">
          {t('schedules.cloud.notOpen')}
        </p>
      )}
      {parsed.connectionId && known && (
        <>
          <Field label={t('schedules.cloud.folder')} hint={folderProblem ? undefined : t('schedules.cloud.folderHint')}>
            {(id) => (
              <div className="flex gap-2">
                <Input
                  id={id}
                  value={parsed.folder}
                  onChange={(e) => set({ folder: e.target.value })}
                  placeholder={t('schedules.cloud.root')}
                  className="w-full flex-1 font-mono"
                  spellCheck={false}
                />
                {onBrowse && (
                  <Button size="sm" onClick={onBrowse}>
                    {t('schedules.sheet.browse')}
                  </Button>
                )}
              </div>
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
              {notYet ? (
                <p className="m-0 text-[13px] text-fg-muted">{t('schedules.cloud.newFolder')}</p>
              ) : folders.isError ? (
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

/**
 * The VFS connections open to `owner` for scheduled output, in the folder browser next to the repository
 * (CWBA-519): each connection is its root and can be chosen, its folders load when it is opened. Without one
 * there is nothing: no word of connections that aren't shared.
 */
export function CloudFolders({ tree, owner }: { tree: TreeState; owner?: string }) {
  const targets = useCloudTargets(owner);
  // a server without VFS connections has no such address
  const failed = targets.isError && !isNotYet(targets.error);
  if (!failed && !targets.data?.length) return null;
  return (
    <TreeItem
      tree={tree}
      path={CLOUD_PREFIX}
      label={t('schedules.cloud.connections')}
      level={1}
      group
      message={failed && <span className="text-danger-fg">{t('schedules.cloud.targetsFailed', { message: (targets.error as Error).message })}</span>}
    >
      {(targets.data ?? []).map((c) => (
        <CloudFolder key={c.id} tree={tree} connectionId={c.id} folder="" label={c.name} level={2} owner={owner} />
      ))}
    </TreeItem>
  );
}

function CloudFolder(props: { tree: TreeState; connectionId: string; folder: string; label: string; level: number; owner?: string }) {
  const { tree, connectionId, folder, label, level, owner } = props;
  const path = cloudOutput(connectionId, folder);
  const folders = useCloudFolders(connectionId, folder, owner, tree.expanded.has(path));
  const parent = !folder ? CLOUD_PREFIX : cloudOutput(connectionId, folder.includes('/') ? folder.slice(0, folder.lastIndexOf('/')) : '');
  return (
    <TreeItem
      tree={tree}
      path={path}
      label={label}
      level={level}
      parent={parent}
      isLeaf={folders.data?.length === 0}
      isPending={folders.isPending}
      message={
        isNotYet(folders.error) ? (
          <span className="text-fg-muted">{t('schedules.cloud.newFolder')}</span>
        ) : (
          folders.isError && <span className="text-danger-fg">{t('schedules.cloud.foldersFailed', { message: folders.error.message })}</span>
        )
      }
    >
      {(folders.data ?? []).map((sub) => (
        <CloudFolder key={sub} {...props} folder={folder ? `${folder}/${sub}` : sub} label={sub} level={level + 1} />
      ))}
    </TreeItem>
  );
}
