/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import type { ReactNode } from 'react';
import { Card } from '@helix/ui';
import { useLicense, type LicenseGrant, type LicenseStatus } from '../../api/license';
import { formatDate, formatDateTime } from '../files/format';
import { QueryError } from '../files/QueryError';
import { LicenseInstallPanel } from './LicenseInstallPanel';
import { t } from '../../i18n';

/** A yyyy-mm-dd day from the server, shown as that day wherever the browser is. */
const day = (s: string | null | undefined) => {
  if (!s) return null;
  const [y = 1970, m = 1, d = 1] = s.split('-').map(Number);
  return new Date(y, m - 1, d);
};

const stateLabel = (s: LicenseStatus['state']) =>
  s === 'LICENSED'
    ? t('admin.license.state.licensed')
    : s === 'TRIAL'
      ? t('admin.license.state.trial')
      : s === 'ENDING'
        ? t('admin.license.state.ending')
        : s === 'ENDED'
          ? t('admin.license.state.ended')
          : t('admin.license.state.notLicensed');

const stateTone = (s: LicenseStatus['state']) =>
  s === 'LICENSED' || s === 'TRIAL' ? 'text-success' : s === 'ENDING' ? 'text-warning' : 'text-danger';

function warningText(code: string, status: LicenseStatus): string {
  const end = formatDate(day(status.license?.graceEndsAt ?? status.license?.endsAt));
  if (code === 'CLOCK_BACK') return t('admin.license.warnings.clockBack');
  if (code === 'GRACE') return t('admin.license.warnings.grace', { date: end });
  return t('admin.license.warnings.ending', { date: end });
}

function Row({ label, children }: { label: string; children: ReactNode }) {
  return (
    <div className="contents">
      <dt className="font-semibold text-fg-muted">{label}</dt>
      <dd className="m-0">{children}</dd>
    </div>
  );
}

/** A grant with no end of its own ends with the license (CWBA-1234); only when neither ends does it never end. */
function GrantRow({ grant, licenseEndsAt }: { grant: LicenseGrant; licenseEndsAt: string | null }) {
  const ends = grant.endsAt ?? licenseEndsAt;
  return (
    <tr className="border-t border-divider">
      <td className="py-2 pr-4 font-mono text-[13px]">{grant.id}</td>
      <td className="py-2 pr-4">{ends ? formatDate(day(ends)) : t('admin.license.never')}</td>
      <td className="py-2 pr-4">{grant.count != null ? `${grant.count}${grant.unit ? ` ${grant.unit}` : ''}` : t('admin.license.unlimited')}</td>
      <td className="py-2">{grant.active ? t('admin.license.active') : t('admin.license.inactive')}</td>
    </tr>
  );
}

/**
 * Administration > License (CWBA-574): the license Helix read at start-up or since, its customer, end and grants, or
 * "no license", then the install and renew panel (CWBA-575). Nothing is blocked yet.
 */
export function LicensePage() {
  const license = useLicense();
  if (license.isPending) {
    return (
      <p role="status" className="m-0 text-fg-muted">
        {t('common.loading')}
      </p>
    );
  }
  if (license.isError) return <QueryError error={license.error} onRetry={() => void license.refetch()} />;
  const status = license.data;
  const l = status.license;
  return (
    <div className="flex flex-col gap-5">
      <Card className="flex flex-col gap-4 p-5" aria-labelledby="license-title">
        <div>
          <h2 id="license-title" className="m-0 text-[18px] font-bold">
            {t('admin.license.title')}
          </h2>
          <p className="m-0 mt-1 max-w-[80ch] text-fg-muted">{t('admin.license.intro')}</p>
        </div>
        <p className="m-0 text-[15px]">
          <span className="font-semibold">{t('admin.license.stateLabel')} </span>
          <span className={`font-bold ${stateTone(status.state)}`} data-testid="license-state">
            {stateLabel(status.state)}
          </span>
        </p>
        {status.warnings.map((w) => (
          <p key={w.code} role="alert" className="m-0 rounded-control bg-warning-bg px-3.5 py-2.5 text-warning-fg">
            {warningText(w.code, status)}
          </p>
        ))}
        {!l ? (
          <div className="flex flex-col gap-1">
            <p className="m-0 font-semibold">{status.source === 'none' ? t('admin.license.none') : t('admin.license.unreadable')}</p>
            <p className="m-0 max-w-[80ch] text-fg-muted">{t('admin.license.noneHint')}</p>
            {status.reason ? <p className="m-0 max-w-[80ch] text-[13px] text-fg-muted">{status.reason}</p> : null}
          </div>
        ) : (
          <>
            {status.state === 'NOT_LICENSED' && status.reason ? <p className="m-0 max-w-[80ch] text-fg-muted">{status.reason}</p> : null}
            <dl className="m-0 grid grid-cols-[max-content_1fr] gap-x-6 gap-y-2">
              <Row label={t('admin.license.customer')}>{l.customer ?? '—'}</Row>
              <Row label={t('admin.license.kind')}>{l.trial ? t('admin.license.trial') : t('admin.license.paid')}</Row>
              <Row label={t('admin.license.issued')}>{formatDate(day(l.issuedAt))}</Row>
              <Row label={t('admin.license.ends')}>{l.endsAt ? formatDate(day(l.endsAt)) : t('admin.license.never')}</Row>
              {l.graceEndsAt ? <Row label={t('admin.license.graceEnds')}>{formatDate(day(l.graceEndsAt))}</Row> : null}
              {l.instances ? <Row label={t('admin.license.instances')}>{l.instances}</Row> : null}
              <Row label={t('admin.license.id')}>
                <span className="font-mono text-[13px]">{l.id ?? '—'}</span>
              </Row>
            </dl>
            {l.grants.length > 0 ? (
              <table className="w-full border-collapse text-left">
                <caption className="pb-2 text-left font-semibold">{t('admin.license.grants')}</caption>
                <thead>
                  <tr className="text-[13px] text-fg-muted">
                    <th className="pb-1 pr-4 font-semibold">{t('admin.license.grant')}</th>
                    <th className="pb-1 pr-4 font-semibold">{t('admin.license.ends')}</th>
                    <th className="pb-1 pr-4 font-semibold">{t('admin.license.count')}</th>
                    <th className="pb-1 font-semibold">{t('admin.license.grantState')}</th>
                  </tr>
                </thead>
                <tbody>
                  {l.grants.map((g) => (
                    <GrantRow key={g.id} grant={g} licenseEndsAt={l.endsAt} />
                  ))}
                </tbody>
              </table>
            ) : null}
          </>
        )}
        <p className="m-0 text-[13px] text-fg-muted">
          {t('admin.license.checked', { time: formatDateTime(new Date(status.checkedAt)) ?? '—' })} · {t('admin.license.nothingBlocked')}
        </p>
      </Card>
      {/* CWBA-575: install a license, or renew the one in use */}
      <LicenseInstallPanel />
    </div>
  );
}
