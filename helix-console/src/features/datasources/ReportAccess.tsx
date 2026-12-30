/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { FileChartColumn } from 'lucide-react';
import { toast } from '@helix/ui';
import { useSession } from '../../api/repo-context';
import { ReportSourcesChanged, useAllowInReports, useReportSources, type ReportSourcesInfo } from '../../api/report-sources';
import { t } from '../../i18n';

/**
 * "Allow in reports" on database connections (CWBA-1281): Studio Reporting's approved data sources, the list its Report
 * Designer dialog "Approved data sources…" changes too. Administrators only: others, and servers without Studio
 * Reporting, see nothing. The server checks the permission again on save.
 */
export interface ReportAccessState {
  /** The list, when this user may change it; else null. */
  info: ReportSourcesInfo | null;
  allow: ReturnType<typeof useAllowInReports>;
}

export function useReportAccess(): ReportAccessState {
  const session = useSession();
  const admin = session.data?.isAdministrator === true;
  const sources = useReportSources(admin);
  const allow = useAllowInReports();
  return { info: admin && sources.data?.admin ? sources.data : null, allow };
}

export function ReportAccess({ access, name }: { access: ReportAccessState; name: string }) {
  const { info, allow } = access;
  // every database connection: they are the ones Studio Reporting offers (its candidates)
  if (!info) return null;
  const pending = allow.isPending && allow.variables?.name === name;
  const on = pending ? allow.variables!.allowed : info.approved.sql.some((s) => s.name === name);
  return (
    <>
      {on && (
        <span className="hidden shrink-0 items-center gap-1 rounded-full bg-accent-soft px-2 py-0.5 text-[12px] font-semibold text-accent sm:inline-flex">
          <FileChartColumn size={13} aria-hidden="true" />
          {t('datasources.inReports.badge')}
        </span>
      )}
      <label className="flex shrink-0 cursor-pointer items-center gap-1.5 text-[12.5px] text-fg-soft has-[:disabled]:cursor-default has-[:disabled]:opacity-60">
        <input
          type="checkbox"
          role="switch"
          checked={on}
          // one save at a time: each one reads the list first, so a second would race the first
          disabled={allow.isPending}
          aria-label={t('datasources.inReports.toggleNamed', { name })}
          onChange={(e) => {
            const allowed = e.target.checked;
            allow.mutate(
              { name, allowed },
              {
                onSuccess: () => toast(t(allowed ? 'datasources.inReports.allowed' : 'datasources.inReports.removed', { name })),
                onError: (err: Error) =>
                  toast(err instanceof ReportSourcesChanged ? t('datasources.inReports.changed') : t('datasources.inReports.failed', { name, message: err.message }), { tone: 'danger' }),
              },
            );
          }}
          className="size-4 accent-[var(--color-accent)]"
        />
        <span aria-hidden="true">{t('datasources.inReports.toggle')}</span>
        {pending && <span className="sr-only">…</span>}
      </label>
    </>
  );
}

export function ReportAccessHelp({ access }: { access: ReportAccessState }) {
  if (!access.info) return null;
  return <p className="m-0 border-t border-divider px-[18px] py-2.5 text-[12.5px] text-fg-muted">{t('datasources.inReports.help')}</p>;
}
