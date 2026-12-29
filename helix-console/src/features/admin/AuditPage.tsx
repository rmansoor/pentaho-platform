/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useId, useState, type FormEvent } from 'react';
import { keepPreviousData, useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Download } from 'lucide-react';
import { Button, Card, toast } from '@helix/ui';
import {
  AUDIT_OUTCOMES,
  AUDIT_PAGE,
  AUDIT_TYPES,
  auditCsvUrl,
  fetchAudit,
  fetchAuditRetention,
  saveAuditRetention,
  type AuditEvent,
  type AuditFilter,
} from '../../api/audit';
import { formatDateTime } from '../files/format';
import { QueryError } from '../files/QueryError';
import { t } from '../../i18n';

const inputClass = 'h-10 rounded-control border border-border-strong bg-surface px-3 text-fg';
const auditKeys = { list: (f: AuditFilter, offset: number) => ['audit', 'list', f, offset] as const, retention: ['audit', 'retention'] as const };

/**
 * Audit (CWBA-1020 c): who signed in, changed sharing, users, roles or permissions, published or deleted what. Filters
 * by date, user, type and outcome, 100 entries a page, the matching entries as CSV, and how long entries are kept.
 * Administer Security only; reading it is itself recorded. Loaded on its own when the page opens.
 */
export default function AuditPage() {
  const [filter, setFilter] = useState<AuditFilter>({});
  const [userText, setUserText] = useState('');
  const [offset, setOffset] = useState(0);
  const ids = { from: useId(), to: useId(), user: useId(), type: useId(), outcome: useId() };
  const list = useQuery({
    queryKey: auditKeys.list(filter, offset),
    queryFn: ({ signal }) => fetchAudit(filter, offset, signal),
    placeholderData: keepPreviousData,
  });
  const change = (next: AuditFilter) => {
    setFilter(next);
    setOffset(0);
  };
  const applyUser = (e: FormEvent) => {
    e.preventDefault();
    change({ ...filter, user: userText.trim() || undefined });
  };
  const page = list.data;
  const shown = page?.events.length ?? 0;
  const filtered = !!(filter.from || filter.to || filter.user || filter.type || filter.outcome);

  return (
    <div className="flex flex-col gap-5">
      <Card className="flex flex-col gap-4 p-5">
        <div>
          <h2 className="m-0 text-[18px] font-bold">{t('admin.audit.title')}</h2>
          <p className="m-0 mt-1 max-w-[80ch] text-fg-muted">{t('admin.audit.intro')}</p>
        </div>
        <form onSubmit={applyUser} className="flex flex-wrap items-end gap-3" aria-label={t('admin.audit.filters')}>
          <label htmlFor={ids.from} className="flex flex-col gap-1 text-[13px] font-semibold">
            {t('admin.audit.from')}
            <input id={ids.from} type="date" className={inputClass} value={filter.from ?? ''} max={filter.to} onChange={(e) => change({ ...filter, from: e.target.value || undefined })} />
          </label>
          <label htmlFor={ids.to} className="flex flex-col gap-1 text-[13px] font-semibold">
            {t('admin.audit.to')}
            <input id={ids.to} type="date" className={inputClass} value={filter.to ?? ''} min={filter.from} onChange={(e) => change({ ...filter, to: e.target.value || undefined })} />
          </label>
          <label htmlFor={ids.user} className="flex flex-col gap-1 text-[13px] font-semibold">
            {t('admin.audit.user')}
            <input
              id={ids.user}
              type="search"
              className={`${inputClass} w-[200px]`}
              value={userText}
              onChange={(e) => setUserText(e.target.value)}
              onBlur={() => (userText.trim() || undefined) !== filter.user && change({ ...filter, user: userText.trim() || undefined })}
              placeholder={t('admin.audit.userHint')}
            />
          </label>
          <label htmlFor={ids.type} className="flex flex-col gap-1 text-[13px] font-semibold">
            {t('admin.audit.type')}
            <select id={ids.type} className={inputClass} value={filter.type ?? ''} onChange={(e) => change({ ...filter, type: e.target.value || undefined })}>
              <option value="">{t('admin.audit.all')}</option>
              {AUDIT_TYPES.map((type) => (
                <option key={type} value={type}>
                  {typeLabel(type)}
                </option>
              ))}
            </select>
          </label>
          <label htmlFor={ids.outcome} className="flex flex-col gap-1 text-[13px] font-semibold">
            {t('admin.audit.outcome')}
            <select id={ids.outcome} className={inputClass} value={filter.outcome ?? ''} onChange={(e) => change({ ...filter, outcome: e.target.value || undefined })}>
              <option value="">{t('admin.audit.all')}</option>
              {AUDIT_OUTCOMES.map((o) => (
                <option key={o} value={o}>
                  {outcomeLabel(o)}
                </option>
              ))}
            </select>
          </label>
          <Button type="submit" variant="secondary" className="sr-only">
            {t('admin.audit.apply')}
          </Button>
          {filtered && (
            <Button
              type="button"
              variant="ghost"
              onClick={() => {
                setUserText('');
                change({});
              }}
            >
              {t('admin.audit.clear')}
            </Button>
          )}
          <a
            href={auditCsvUrl(filter)}
            download
            className="ml-auto inline-flex h-10 items-center gap-2 rounded-control border border-border-strong px-3.5 text-[14px] font-semibold text-fg no-underline hover:bg-bg"
          >
            <Download size={16} aria-hidden />
            {t('admin.audit.download')}
          </a>
        </form>

        {list.isError && !page ? (
          <QueryError error={list.error} onRetry={() => void list.refetch()} />
        ) : !page ? (
          <p role="status" className="m-0 text-fg-muted">
            {t('common.loading')}
          </p>
        ) : shown === 0 ? (
          <p role="status" className="m-0 text-fg-muted">
            {filtered ? t('admin.audit.noMatch') : t('admin.audit.empty')}
          </p>
        ) : (
          <>
            <div className="overflow-x-auto">
              <table className="w-full border-collapse text-[14px]" aria-busy={list.isFetching}>
                <caption className="sr-only">{t('admin.audit.title')}</caption>
                <thead>
                  <tr className="border-b border-border text-left text-[12px] font-bold uppercase tracking-[0.04em] text-fg-muted">
                    <th scope="col" className="px-2 py-2">{t('admin.audit.cols.time')}</th>
                    <th scope="col" className="px-2 py-2">{t('admin.audit.cols.user')}</th>
                    <th scope="col" className="px-2 py-2">{t('admin.audit.cols.type')}</th>
                    <th scope="col" className="px-2 py-2">{t('admin.audit.cols.outcome')}</th>
                    <th scope="col" className="px-2 py-2">{t('admin.audit.cols.target')}</th>
                    <th scope="col" className="px-2 py-2">{t('admin.audit.cols.detail')}</th>
                    <th scope="col" className="px-2 py-2">{t('admin.audit.cols.client')}</th>
                  </tr>
                </thead>
                <tbody>
                  {page.events.map((e, i) => (
                    <Row key={`${e.at}-${offset + i}`} event={e} />
                  ))}
                </tbody>
              </table>
            </div>
            <div className="flex flex-wrap items-center gap-3">
              <p role="status" className="m-0 text-fg-muted">
                {page.totalCapped
                  ? t('admin.audit.rangeMany', { first: offset + 1, last: offset + shown, total: page.total })
                  : t('admin.audit.range', { first: offset + 1, last: offset + shown, total: page.total })}
              </p>
              <div className="ml-auto flex gap-2">
                <Button size="sm" variant="secondary" disabled={offset === 0 || list.isFetching} onClick={() => setOffset(Math.max(0, offset - AUDIT_PAGE))}>
                  {t('admin.audit.previous')}
                </Button>
                <Button size="sm" variant="secondary" disabled={offset + shown >= page.total || list.isFetching} onClick={() => setOffset(offset + AUDIT_PAGE)}>
                  {t('admin.audit.next')}
                </Button>
              </div>
            </div>
          </>
        )}
      </Card>
      <RetentionCard />
    </div>
  );
}

function Row({ event }: { event: AuditEvent }) {
  const notOk = event.outcome !== 'ok';
  return (
    <tr className="border-b border-border align-top">
      <td className="whitespace-nowrap px-2 py-2">{formatDateTime(new Date(event.at))}</td>
      <td className="px-2 py-2">{event.actor === 'unknown user' ? <em className="text-fg-muted">{t('admin.audit.unknownUser')}</em> : event.actor}</td>
      <td className="whitespace-nowrap px-2 py-2">{typeLabel(event.type)}</td>
      <td className={notOk ? 'whitespace-nowrap px-2 py-2 font-semibold text-danger-fg' : 'whitespace-nowrap px-2 py-2'}>{outcomeLabel(event.outcome)}</td>
      <td className="break-all px-2 py-2">{event.target}</td>
      <td className="px-2 py-2">{event.detail}</td>
      <td className="whitespace-nowrap px-2 py-2 text-fg-muted">{event.clientIp}</td>
    </tr>
  );
}

function RetentionCard() {
  const id = useId();
  const queryClient = useQueryClient();
  const retention = useQuery({ queryKey: auditKeys.retention, queryFn: ({ signal }) => fetchAuditRetention(signal) });
  const [days, setDays] = useState<string | null>(null);
  const value = days ?? (retention.data != null ? String(retention.data) : '');
  const n = Number(value);
  const valid = Number.isInteger(n) && n >= 1 && n <= 3650;
  const save = useMutation({
    mutationFn: saveAuditRetention,
    onSuccess: (saved) => {
      queryClient.setQueryData(auditKeys.retention, saved);
      setDays(null);
      toast(t('admin.audit.retentionSaved', { days: saved }));
    },
    onError: (e: Error) => toast(e.message, { tone: 'danger' }),
  });
  if (retention.isError) return null;
  return (
    <Card className="flex flex-col gap-3 p-5">
      <h2 className="m-0 text-[18px] font-bold">{t('admin.audit.retentionTitle')}</h2>
      <p className="m-0 max-w-[80ch] text-fg-muted">{t('admin.audit.retentionIntro')}</p>
      <form
        className="flex flex-wrap items-end gap-3"
        onSubmit={(e) => {
          e.preventDefault();
          if (valid) save.mutate(n);
        }}
      >
        <label htmlFor={id} className="flex flex-col gap-1 text-[13px] font-semibold">
          {t('admin.audit.retentionDays')}
          <input
            id={id}
            type="number"
            min={1}
            max={3650}
            className={`${inputClass} w-[120px]`}
            value={value}
            disabled={retention.isPending}
            aria-invalid={!valid && value !== ''}
            onChange={(e) => setDays(e.target.value)}
          />
        </label>
        <Button type="submit" disabled={!valid || days === null || n === retention.data || save.isPending}>
          {t('common.save')}
        </Button>
        {!valid && value !== '' && (
          <p role="alert" className="m-0 text-danger-fg">
            {t('admin.audit.retentionRange')}
          </p>
        )}
      </form>
    </Card>
  );
}

const typeLabel = (type: string) =>
  type === 'sign-in'
    ? t('admin.audit.types.signIn')
    : type === 'sign-out'
      ? t('admin.audit.types.signOut')
      : type === 'permission'
        ? t('admin.audit.types.permission')
        : type === 'security'
          ? t('admin.audit.types.security')
          : type === 'publish'
            ? t('admin.audit.types.publish')
            : type === 'delete'
              ? t('admin.audit.types.delete')
              : type;

const outcomeLabel = (o: string) =>
  o === 'ok' ? t('admin.audit.outcomes.ok') : o === 'refused' ? t('admin.audit.outcomes.refused') : o === 'failed' ? t('admin.audit.outcomes.failed') : o;
