/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { AlertTriangle } from 'lucide-react';
import type { ColumnProfile, ColumnType, ProfileProblem } from '../../api/datasets';
import { currentLocale, t } from '../../i18n';

const percent = (share: number) => new Intl.NumberFormat(currentLocale(), { style: 'percent', maximumFractionDigits: 1 }).format(share);
const count = (n: number) => new Intl.NumberFormat(currentLocale()).format(n);
const typeName = (type: ColumnType) => t(`datasets.editor.types.${type}`);

/** The examples of a problem, as people read them: "N/A" (line 126), "–" (line 140)… */
function examples(p: ProfileProblem): string {
  return (p.examples ?? [])
    .slice(0, 3)
    .map((e) => (e.line ? t('datasets.profile.exampleOnLine', { value: e.value ?? '', line: e.line }) : t('datasets.profile.example', { value: e.value ?? '' })))
    .join(', ');
}

/** A problem in plain words. `type`: the column's type as chosen now; a mismatch with another type no longer applies. */
export function problemText(p: ProfileProblem, column: ColumnProfile): string {
  switch (p.kind) {
    case 'ALL_EMPTY':
      return t('datasets.profile.problems.allEmpty');
    case 'MOSTLY_EMPTY':
      return t('datasets.profile.problems.mostlyEmpty', { share: percent(p.share ?? 0) });
    case 'TYPE_MISMATCH':
      return t('datasets.profile.problems.typeMismatch', { share: percent(p.share ?? 0), type: typeName(column.type), examples: examples(p) });
    case 'MOSTLY_NUMBERS':
      return t('datasets.profile.problems.mostlyNumbers', { share: percent(p.share ?? 0), examples: examples(p) });
    case 'CONSTANT':
      return t('datasets.profile.problems.constant', { value: p.examples?.[0]?.value ?? '' });
  }
}

/** The problems that still apply with the column read as `type`: one about the detected type goes once it is changed. */
export const problemsFor = (profile: ColumnProfile, type: ColumnType) =>
  profile.problems.filter((p) => p.kind !== 'TYPE_MISMATCH' || type === profile.type);

/** A column's profile in the columns step: a small histogram, the counts that matter, and what to look at. */
export function ProfileCell({ profile, type, state }: { profile?: ColumnProfile; type: ColumnType; state: 'loading' | 'error' | 'ready' }) {
  if (state === 'loading') return <span className="text-[12px] text-fg-muted">{t('datasets.profile.loading')}</span>;
  if (!profile) return <span className="text-[12px] text-fg-muted">{state === 'error' ? t('datasets.profile.failed') : '—'}</span>;
  const stats = [
    profile.values > 0 ? t('datasets.profile.empty', { share: percent(profile.empty / profile.values) }) : null,
    t(profile.distinctAtLeast ? 'datasets.profile.distinctAtLeast' : 'datasets.profile.distinct', { count: count(profile.distinct) }),
    profile.min !== undefined && profile.max !== undefined
      ? t('datasets.profile.range', { min: String(profile.min), max: String(profile.max) })
      : profile.minLength !== undefined && profile.maxLength !== undefined
        ? t('datasets.profile.lengths', { min: profile.minLength, max: profile.maxLength })
        : null,
  ].filter(Boolean);
  const problems = problemsFor(profile, type);
  return (
    <div className="flex min-w-[180px] flex-col gap-1">
      <div className="flex items-center gap-2">
        <Histogram profile={profile} />
        <span className="text-[12px] text-fg-muted">{stats.join(' · ')}</span>
      </div>
      {problems.length > 0 && (
        <ul aria-label={t('datasets.profile.problemsOf', { name: profile.name })} className="m-0 flex list-none flex-col gap-0.5 p-0">
          {problems.map((p) => (
            <li key={p.kind} className="flex items-start gap-1 text-[12px] text-warning-fg">
              <AlertTriangle size={12} aria-hidden="true" className="mt-0.5 shrink-0" />
              <span>{problemText(p, profile)}</span>
            </li>
          ))}
        </ul>
      )}
    </div>
  );
}

/** Bars for each bin: ranges of a number or date, or a text column's most frequent values. */
function Histogram({ profile }: { profile: ColumnProfile }) {
  const bins = profile.histogram?.bins ?? [];
  if (bins.length === 0) return null;
  const most = Math.max(...bins.map((b) => b.count), 1);
  const width = 56;
  const height = 18;
  const bar = width / bins.length;
  const label = bins
    .map((b) => (b.value !== undefined ? `${b.value}: ${count(b.count)}` : `${formatEdge(b.from, profile.type)}–${formatEdge(b.to, profile.type)}: ${count(b.count)}`))
    .join('\n');
  return (
    <svg width={width} height={height} role="img" aria-label={t('datasets.profile.histogramOf', { name: profile.name })} className="shrink-0 text-accent">
      <title>{label}</title>
      {bins.map((b, i) => {
        const h = Math.max(1, Math.round((b.count / most) * height));
        return <rect key={i} x={i * bar + 0.5} y={height - h} width={Math.max(1, bar - 1)} height={h} rx={1} fill="currentColor" opacity={0.75} />;
      })}
    </svg>
  );
}

/** A bin edge as its column reads: dates from days since 1970, timestamps from seconds. */
function formatEdge(edge: number | undefined, type: ColumnType): string {
  if (edge === undefined) return '';
  if (type === 'DATE') return new Date(Math.round(edge) * 86_400_000).toISOString().slice(0, 10);
  if (type === 'TIMESTAMP') return new Date(Math.round(edge) * 1000).toISOString().slice(0, 16).replace('T', ' ');
  return new Intl.NumberFormat(currentLocale(), { maximumFractionDigits: 2 }).format(edge);
}
