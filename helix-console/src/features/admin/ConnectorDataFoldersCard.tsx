/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useId, useState } from 'react';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { Button, Card, ConfirmDialog, toast } from '@helix/ui';
import { httpDataFoldersApi, type DataFolderEntry, type DataFoldersApi } from '../../api/data-folders';
import { t, type MessageKey } from '../../i18n';
import { QueryError } from '../files/QueryError';

const KEY = ['admin', 'connector-data-folders'];

const SOURCE: Record<NonNullable<DataFolderEntry['source']>, MessageKey> = {
  property: 'datasets.dataFolders.source.property',
  environment: 'datasets.dataFolders.source.environment',
  administration: 'datasets.dataFolders.source.administration',
  default: 'datasets.dataFolders.source.default',
};

/**
 * Administration › Connections and models (CWBA-1371): the server folder of each connector that keeps its connections'
 * files on the server (DuckDB, SQLite), where it comes from, and another one to choose, without a restart. Hidden for
 * anyone who isn't an administrator.
 */
export function ConnectorDataFoldersCard({ api = httpDataFoldersApi }: { api?: DataFoldersApi }) {
  const list = useQuery({ queryKey: KEY, queryFn: ({ signal }) => api.list(signal), retry: false });
  if (list.data === null || (list.data && list.data.length === 0)) return null;
  return (
    <Card className="flex flex-col gap-4 p-6">
      <div>
        <h2 className="m-0 text-[17px] font-extrabold">{t('datasets.dataFolders.title')}</h2>
        <p className="m-0 mt-1 text-fg-muted">{t('datasets.dataFolders.intro')}</p>
      </div>
      {list.isError ? (
        <QueryError error={list.error} onRetry={() => void list.refetch()} />
      ) : (
        list.data?.map((e) => <ConnectorFolder key={e.id} entry={e} api={api} />)
      )}
    </Card>
  );
}

function ConnectorFolder({ entry: e, api }: { entry: DataFolderEntry; api: DataFoldersApi }) {
  const queryClient = useQueryClient();
  const ids = useId();
  const [folder, setFolder] = useState('');
  const [asking, setAsking] = useState<'choose' | 'clear' | null>(null);
  const [busy, setBusy] = useState(false);
  const overridden = e.source === 'property' || e.source === 'environment';
  const by = e.source === 'property' ? `-D${e.property ?? ''}` : (e.environment ?? '');

  async function run(kind: 'choose' | 'clear') {
    setBusy(true);
    try {
      const next = kind === 'choose' ? await api.choose(e.id, folder.trim()) : await api.clear(e.id);
      toast(kind === 'choose' ? t('datasets.dataFolders.chosen', { name: e.name, folder: next.chosen ?? '' }) : t('datasets.dataFolders.cleared', { name: e.name }));
      setFolder('');
    } catch (err) {
      toast(t('datasets.dataFolders.refused', { why: err instanceof Error ? err.message : String(err) }), { tone: 'danger' });
    } finally {
      setBusy(false);
      setAsking(null);
      void queryClient.invalidateQueries({ queryKey: KEY });
    }
  }

  return (
    <section aria-labelledby={`${ids}-name`} className="flex flex-col gap-2 rounded-card border border-border px-4 py-3">
      <h3 id={`${ids}-name`} className="m-0 text-[14px] font-bold">
        {e.name}
      </h3>
      {e.error ? (
        <p role="alert" className="m-0 text-[13px] text-danger-fg">
          {t('datasets.dataFolders.error', { message: e.error })}
        </p>
      ) : (
        <p className="m-0 text-[13px]">
          {t('datasets.dataFolders.inUse')} <span className="font-mono text-[12.5px]">{e.folder}</span>
          {e.source && <span className="text-fg-muted"> · {t(SOURCE[e.source], { name: by })}</span>}
        </p>
      )}
      {overridden && <p className="m-0 text-[13px] text-warning-fg">{t('datasets.dataFolders.wins', { name: by })}</p>}
      {e.chosen && (
        <p className="m-0 text-[13px] text-fg-soft">
          {t('datasets.dataFolders.chosenHere')} <span className="font-mono text-[12.5px]">{e.chosen}</span>
        </p>
      )}
      <form
        className="flex flex-wrap items-end gap-2"
        onSubmit={(ev) => {
          ev.preventDefault();
          if (folder.trim()) setAsking('choose');
        }}
      >
        <label htmlFor={`${ids}-folder`} className="flex min-w-[260px] flex-1 flex-col gap-1">
          <span className="text-[13px] font-semibold text-fg-soft">{t('datasets.dataFolders.field', { name: e.name })}</span>
          <input
            id={`${ids}-folder`}
            value={folder}
            onChange={(ev) => setFolder(ev.target.value)}
            placeholder={t('datasets.dataFolders.placeholder')}
            className="h-9 rounded-control border border-border-strong bg-surface px-2 font-mono text-[13px] text-fg"
          />
        </label>
        <Button type="submit" disabled={busy || !folder.trim()}>
          {t('datasets.dataFolders.change')}
        </Button>
        {e.chosen && (
          <Button type="button" variant="ghost" disabled={busy} onClick={() => setAsking('clear')}>
            {t('datasets.dataFolders.useDefault')}
          </Button>
        )}
      </form>
      <ConfirmDialog
        open={asking !== null}
        title={asking === 'clear' ? t('datasets.dataFolders.askClear', { name: e.name }) : t('datasets.dataFolders.askChoose', { name: e.name })}
        description={t('datasets.dataFolders.notMoved', { old: e.folder ?? '', folder: asking === 'clear' ? t('datasets.dataFolders.theDefault') : folder.trim() })}
        confirmLabel={asking === 'clear' ? t('datasets.dataFolders.useDefault') : t('datasets.dataFolders.change')}
        cancelLabel={t('common.cancel')}
        busy={busy}
        onConfirm={() => asking && void run(asking)}
        onClose={() => setAsking(null)}
      />
    </section>
  );
}
