/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useId, useState } from 'react';
import { useMutation } from '@tanstack/react-query';
import { Sparkles } from 'lucide-react';
import { Button, Checkbox, toast } from '@helix/ui';
import { describeError, useDatasetSource, type JoinSuggestion, type Sample } from '../../api/datasets';
import { chainTo, factTable, joinsWithFact, problemText, tableColumns, type FieldProblem, type JoinProblems, type JoinRow } from './dataset-form';
import { t } from '../../i18n';

const controlClass = 'h-8 rounded-control border border-border bg-surface px-2 text-fg aria-[invalid=true]:border-danger-fg';
/** "PUBLIC.ORDERS" -> "ORDERS": the schema is noise here. */
const short = (table: string) => table.slice(table.lastIndexOf('.') + 1);

/**
 * How several tables join (CWBA-73): a fact table, and each other table looked up from it or from a table that is (a
 * snowflake), on a column of each. One row per other table, so each is reached by one chain of joins; a diagram shows
 * them, and the database's keys can be suggested.
 */
export function JoinsEditor({
  datasetId,
  tables,
  sample,
  joins,
  onChange,
  problems,
  checked,
}: {
  /** The stored dataset, for suggestions from the database's keys. */
  datasetId?: string;
  tables: string[];
  sample: Sample;
  joins: JoinRow[];
  onChange: (joins: JoinRow[]) => void;
  problems: JoinProblems;
  checked: boolean;
}) {
  const id = useId();
  const api = useDatasetSource();
  const fact = factTable(joins, tables) ?? tables[0] ?? '';
  const set = (i: number, patch: Partial<JoinRow>) => onChange(joins.map((j, k) => (k === i ? { ...j, ...patch } : j)));
  const problem = (key: string) => (checked ? problems[key] : undefined);
  // Suggestions are for the tables they were asked for: once the tables change they are dropped (CWBA-195).
  const tablesKey = tables.join('\u0000');
  const [suggested, setSuggested] = useState<{ tables: string; list: JoinSuggestion[] } | null>(null);
  const suggestions = suggested?.tables === tablesKey ? suggested.list.filter((s) => tables.includes(s.fromTable) && tables.includes(s.toTable)) : null;
  const suggest = useMutation({
    mutationFn: () => api.suggestJoins(datasetId!),
    onSuccess: (list) => setSuggested({ tables: tablesKey, list }),
    onError: (e: Error) => toast(t('datasets.editor.joins.suggestFailed', { message: describeError(e) }), { tone: 'danger' }),
  });
  const use = (s: JoinSuggestion) => {
    const i = joins.findIndex((j) => j.toTable === s.toTable);
    if (i >= 0) set(i, { fromTable: s.fromTable, fromColumn: s.fromColumn, toColumn: s.toColumn });
  };
  const focusRow = (table: string) => document.getElementById(`${id}-from-${table}`)?.focus();

  return (
    <section aria-labelledby={`${id}-title`} className="flex flex-col gap-3 rounded-card border border-border p-3.5">
      <div>
        <h2 id={`${id}-title`} className="m-0 text-[15px] font-bold">
          {t('datasets.editor.joins.title')}
        </h2>
        <p className="m-0 text-[12.5px] text-fg-muted">{t('datasets.editor.joins.hint')}</p>
      </div>
      <div className="flex flex-wrap items-center gap-3">
        <label className="flex flex-wrap items-center gap-2">
          <span className="font-semibold">{t('datasets.editor.joins.fact')}</span>
          <select value={fact} onChange={(e) => onChange(joinsWithFact(e.target.value, tables, sample, joins))} className={controlClass}>
            {tables.map((table) => (
              <option key={table} value={table}>
                {short(table)}
              </option>
            ))}
          </select>
        </label>
        {datasetId ? (
          <Button size="sm" icon={<Sparkles size={15} aria-hidden="true" />} disabled={suggest.isPending} onClick={() => suggest.mutate()}>
            {suggest.isPending ? t('datasets.editor.joins.suggesting') : t('datasets.editor.joins.suggest')}
          </Button>
        ) : (
          <span className="text-[12.5px] text-fg-muted">{t('datasets.editor.joins.suggestAfterSave')}</span>
        )}
      </div>
      {suggestions && (
        <div className="rounded-control bg-accent-soft px-3 py-2 text-[13px]">
          <p className="m-0 font-semibold">{t('datasets.editor.joins.suggestions')}</p>
          {suggestions.length === 0 ? (
            <p className="m-0 text-fg-soft">{t('datasets.editor.joins.noSuggestions')}</p>
          ) : (
            <ul aria-label={t('datasets.editor.joins.suggestions')} className="m-0 mt-1 flex list-none flex-col gap-1 p-0">
              {suggestions.map((s) => (
                <li key={`${s.fromTable}.${s.fromColumn}>${s.toTable}.${s.toColumn}`} className="flex flex-wrap items-center gap-2">
                  <span className="font-mono text-[12.5px]">
                    {short(s.fromTable)}.{s.fromColumn} → {short(s.toTable)}.{s.toColumn}
                  </span>
                  <span className="text-fg-muted">{t(`datasets.editor.joins.reason.${s.reason}`, { table: short(s.toTable) })}</span>
                  {s.toTable !== fact && joins.some((j) => j.toTable === s.toTable) && (
                    <Button size="sm" aria-label={t('datasets.editor.joins.useNamed', { table: short(s.toTable) })} onClick={() => use(s)}>
                      {t('datasets.editor.joins.use')}
                    </Button>
                  )}
                </li>
              ))}
            </ul>
          )}
        </div>
      )}
      <JoinDiagram tables={tables} joins={joins} fact={fact} onTable={focusRow} />
      <ul className="m-0 flex list-none flex-col gap-2 p-0">
        {joins.map((j, i) => {
          const names = { fact: short(j.fromTable), table: short(j.toTable) };
          return (
            <li key={j.toTable} aria-label={t('datasets.editor.joins.join', { table: names.table })} className="flex flex-wrap items-start gap-2 text-[13.5px]">
              <span className="flex flex-col gap-1">
                <span className="flex items-center gap-1.5">
                  <label htmlFor={`${id}-from-${j.toTable}`} className="font-semibold">
                    {t('datasets.editor.joins.lookedUpFrom', { table: names.table })}
                  </label>
                  <select
                    id={`${id}-from-${j.toTable}`}
                    aria-label={t('datasets.editor.joins.lookedUpFromNamed', { table: names.table })}
                    aria-invalid={problem(`joins.${i}.fromTable`) ? true : undefined}
                    aria-describedby={problem(`joins.${i}.fromTable`) ? `${id}-from-${j.toTable}-problem` : undefined}
                    value={j.fromTable}
                    onChange={(e) => set(i, { fromTable: e.target.value, fromColumn: tableColumns(sample, e.target.value).find((c) => c === j.toColumn) ?? '' })}
                    className={controlClass}
                  >
                    {tables
                      .filter((x) => x !== j.toTable)
                      .map((x) => (
                        <option key={x} value={x}>
                          {short(x)}
                        </option>
                      ))}
                  </select>
                </span>
                {problem(`joins.${i}.fromTable`) && (
                  <span id={`${id}-from-${j.toTable}-problem`} className="text-[12px] text-danger-fg">
                    {problemText(problem(`joins.${i}.fromTable`)!)}
                  </span>
                )}
              </span>
              <Choice
                label={t('datasets.editor.joins.factColumn', names)}
                value={j.fromColumn}
                options={tableColumns(sample, j.fromTable)}
                prefix={names.fact}
                problem={problem(`joins.${i}.fromColumn`)}
                onChange={(fromColumn) => set(i, { fromColumn })}
              />
              <span className="pt-1.5 text-fg-muted">{t('datasets.editor.joins.equals')}</span>
              <Choice
                label={t('datasets.editor.joins.tableColumn', names)}
                value={j.toColumn}
                options={tableColumns(sample, j.toTable)}
                prefix={names.table}
                problem={problem(`joins.${i}.toColumn`)}
                onChange={(toColumn) => set(i, { toColumn })}
              />
              <span className="pt-1">
                <Checkbox label={t('datasets.editor.joins.outer')} aria-label={t('datasets.editor.joins.outerNamed', names)} checked={j.outer} onChange={(outer) => set(i, { outer })} />
              </span>
            </li>
          );
        })}
      </ul>
      {problem('joins') && <p className="m-0 text-[12.5px] text-danger-fg">{problemText(problem('joins')!)}</p>}
    </section>
  );
}

const BOX_W = 150;
const BOX_H = 40;
const GAP_X = 72;
const GAP_Y = 14;

/**
 * The joins as a diagram: the fact table on the left, each table one column further than the table it is looked up from,
 * a line to each. Every table is a button that moves to its join in the list (the same joins, as a table).
 */
function JoinDiagram({ tables, joins, fact, onTable }: { tables: string[]; joins: JoinRow[]; fact: string; onTable: (table: string) => void }) {
  const id = useId();
  // Depth: how many joins from the fact table; tables round in a circle go last.
  const depth = new Map<string, number>();
  for (const table of tables) {
    const chain = chainTo(table, joins, fact);
    depth.set(table, chain && chain[0] === fact ? chain.length - 1 : -1);
  }
  const deepest = Math.max(0, ...depth.values());
  const columns: string[][] = Array.from({ length: deepest + 2 }, () => []);
  tables.forEach((table) => columns[(depth.get(table) ?? -1) < 0 ? deepest + 1 : depth.get(table)!]!.push(table));
  const at = new Map<string, { x: number; y: number }>();
  columns.forEach((col, c) => col.forEach((table, r) => at.set(table, { x: c * (BOX_W + GAP_X), y: r * (BOX_H + GAP_Y) })));
  const width = columns.filter((c) => c.length).length * (BOX_W + GAP_X) - GAP_X + 8;
  const height = Math.max(...columns.map((c) => c.length)) * (BOX_H + GAP_Y) - GAP_Y + 8;
  const edges = joins.filter((j) => at.has(j.fromTable) && at.has(j.toTable) && j.fromTable !== j.toTable);

  return (
    <figure aria-labelledby={`${id}-caption`} className="m-0 flex flex-col gap-1.5">
      <figcaption id={`${id}-caption`} className="text-[12.5px] text-fg-muted">
        <span className="font-semibold text-fg-soft">{t('datasets.editor.joins.diagram')}.</span> {t('datasets.editor.joins.diagramHint')}
      </figcaption>
      <div className="overflow-x-auto rounded-control border border-divider bg-bg p-2">
        <div className="relative" style={{ width: Math.max(width, BOX_W + 8), height }}>
          <svg aria-hidden="true" className="absolute inset-0 overflow-visible" width={Math.max(width, BOX_W)} height={height}>
            <defs>
              <marker id={`${id}-arrow`} viewBox="0 0 8 8" refX="7" refY="4" markerWidth="7" markerHeight="7" orient="auto">
                <path d="M0,0 L8,4 L0,8 z" className="fill-fg-muted" />
              </marker>
            </defs>
            {edges.map((j) => {
              const a = at.get(j.fromTable)!;
              const b = at.get(j.toTable)!;
              const forward = b.x > a.x;
              const x1 = forward ? a.x + BOX_W : a.x + BOX_W / 2;
              const y1 = forward ? a.y + BOX_H / 2 : a.y + BOX_H;
              const x2 = forward ? b.x : b.x + BOX_W / 2;
              const y2 = forward ? b.y + BOX_H / 2 : b.y;
              return (
                <g key={j.toTable}>
                  <line
                    x1={x1}
                    y1={y1}
                    x2={x2}
                    y2={y2}
                    markerEnd={`url(#${id}-arrow)`}
                    strokeWidth={1.5}
                    strokeDasharray={j.outer ? '4 3' : undefined}
                    className="stroke-fg-muted"
                  />
                  <text /* small-text-ok: drawn on the join diagram */ x={(x1 + x2) / 2} y={(y1 + y2) / 2 - 5} textAnchor="middle" className="fill-fg-soft text-[10.5px]">
                    {j.fromColumn && j.toColumn ? (j.fromColumn === j.toColumn ? j.fromColumn : `${j.fromColumn} = ${j.toColumn}`) : '?'}
                  </text>
                  <text /* small-text-ok: drawn on the join diagram */ x={x2 - (forward ? 10 : -10)} y={y2 - (forward ? 6 : 4)} textAnchor="middle" className="fill-fg-muted text-[10px]">
                    1
                  </text>
                  <text /* small-text-ok: drawn on the join diagram */ x={x1 + (forward ? 10 : 8)} y={y1 - (forward ? 6 : -12)} textAnchor="middle" className="fill-fg-muted text-[10px]">
                    *
                  </text>
                </g>
              );
            })}
          </svg>
          <ul aria-label={t('datasets.editor.joins.diagram')} className="m-0 list-none p-0">
            {tables.map((table) => {
              const p = at.get(table)!;
              const j = joins.find((x) => x.toTable === table);
              const isFact = table === fact;
              const label = isFact
                ? t('datasets.editor.joins.diagramFact', { table: short(table) })
                : j
                  ? `${t('datasets.editor.joins.diagramTable', { table: short(table) })}. ${t('datasets.editor.joins.diagramEdge', {
                      from: short(j.fromTable),
                      fromColumn: j.fromColumn || '?',
                      to: short(table),
                      toColumn: j.toColumn || '?',
                      kind: j.outer ? t('datasets.editor.joins.outerKind') : t('datasets.editor.joins.inner'),
                    })}`
                  : t('datasets.editor.joins.diagramTable', { table: short(table) });
              return (
                <li key={table} className="absolute" style={{ left: p.x, top: p.y, width: BOX_W, height: BOX_H }}>
                  <button
                    type="button"
                    aria-label={label}
                    disabled={isFact}
                    onClick={() => onTable(table)}
                    className={
                      'flex h-full w-full items-center justify-center gap-1.5 truncate rounded-control border px-2 text-[13px] font-semibold ' +
                      (isFact ? 'border-accent bg-accent-soft text-accent' : 'border-border-strong bg-surface text-fg hover:border-accent')
                    }
                  >
                    <span className="truncate">{short(table)}</span>
                    {isFact && <span className="shrink-0 rounded-full bg-accent px-1.5 text-[12px] font-semibold text-accent-ink">{t('datasets.editor.joins.factBadge')}</span>}
                  </button>
                </li>
              );
            })}
          </ul>
        </div>
      </div>
    </figure>
  );
}

function Choice({
  label,
  value,
  options,
  prefix,
  problem,
  onChange,
}: {
  label: string;
  value: string;
  options: string[];
  prefix: string;
  problem?: FieldProblem;
  onChange: (value: string) => void;
}) {
  const id = useId();
  return (
    <span className="flex flex-col gap-1">
      <span className="flex items-center gap-1.5">
        <span className="font-mono text-[12.5px] text-fg-soft">{prefix}.</span>
        <select
          aria-label={label}
          aria-invalid={problem ? true : undefined}
          aria-describedby={problem ? id : undefined}
          value={value}
          onChange={(e) => onChange(e.target.value)}
          className={controlClass}
        >
          <option value="">{t('datasets.editor.model.chooseColumn')}</option>
          {options.map((o) => (
            <option key={o} value={o}>
              {o}
            </option>
          ))}
        </select>
      </span>
      {problem && (
        <span id={id} className="text-[12px] text-danger-fg">
          {problemText(problem)}
        </span>
      )}
    </span>
  );
}
