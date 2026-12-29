/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useId } from 'react';
import { Plus, X } from 'lucide-react';
import { Button, cn } from '@helix/ui';
import { COLUMN_TYPES, type ColumnType } from '../../api/datasets';
import { exampleExpression, type CalcColumn, type ColumnRow } from './dataset-form';
import { t, type MessageKey } from '../../i18n';

const controlClass = 'h-8 rounded-control border border-border bg-surface px-2 text-fg aria-[invalid=true]:border-danger-fg';

/**
 * Calculated columns (CWBA-74): each worked out on each row from the source's columns, such as
 * [QUANTITYORDERED] * [PRICEEACH]. `problems` are what to fix here (shown once `checked`); `serverProblems` what the
 * server said about an expression, with where ("at 14: [PRISE] is not a column of this dataset").
 */
export function CalculatedColumns({
  calcs,
  columns = [],
  onChange,
  problems,
  serverProblems,
  checked,
}: {
  calcs: CalcColumn[];
  /** The dataset's columns, for the example in the hint. */
  columns?: readonly ColumnRow[];
  onChange: (calcs: CalcColumn[]) => void;
  problems: Partial<Record<string, MessageKey>>;
  serverProblems: Record<string, string>;
  checked: boolean;
}) {
  const id = useId();
  const set = (i: number, patch: Partial<CalcColumn>) => onChange(calcs.map((c, j) => (j === i ? { ...c, ...patch } : c)));
  const problem = (key: string) => (checked ? problems[key] : undefined);

  return (
    <section aria-labelledby={`${id}-title`} className="flex flex-col gap-3 rounded-card border border-border p-3.5">
      <div>
        <h2 id={`${id}-title`} className="m-0 text-[15px] font-bold">
          {t('datasets.editor.calcs.title')}
        </h2>
        <p className="m-0 text-[12.5px] text-fg-muted">{t('datasets.editor.calcs.hint', { example: exampleExpression(columns) })}</p>
      </div>
      {calcs.length === 0 && <p className="m-0 text-[13px] text-fg-muted">{t('datasets.editor.calcs.none')}</p>}
      {calcs.map((c, i) => {
        const label = c.name.trim() || String(i + 1);
        const nameProblem = problem(`calcs.${i}.name`);
        const expressionProblem = serverProblems[`calcs.${i}.expression`] ?? (problem(`calcs.${i}.expression`) ? t(problem(`calcs.${i}.expression`)!) : undefined);
        return (
          <div key={i} className="flex flex-col gap-2 rounded-card border border-border p-3">
            <div className="flex flex-wrap items-start gap-2">
              <Field problem={nameProblem ? t(nameProblem) : undefined}>
                {(props) => (
                  <input
                    {...props}
                    aria-label={t('datasets.editor.calcs.nameNamed', { n: i + 1 })}
                    value={c.name}
                    placeholder="LINE_TOTAL"
                    onChange={(e) => set(i, { name: e.target.value })}
                    className={cn(controlClass, 'w-44 font-mono text-[12.5px]')}
                  />
                )}
              </Field>
              <input
                aria-label={t('datasets.editor.calcs.labelNamed', { name: label })}
                value={c.label}
                placeholder={c.name || t('datasets.editor.label')}
                onChange={(e) => set(i, { label: e.target.value })}
                className={cn(controlClass, 'w-44')}
              />
              <select
                aria-label={t('datasets.editor.calcs.typeNamed', { name: label })}
                value={c.type}
                onChange={(e) => set(i, { type: e.target.value as ColumnType })}
                className={controlClass}
              >
                {COLUMN_TYPES.map((type) => (
                  <option key={type} value={type}>
                    {t(`datasets.editor.types.${type}`)}
                  </option>
                ))}
              </select>
              <span className="flex-1" />
              <button
                type="button"
                aria-label={t('datasets.editor.calcs.removeNamed', { name: label })}
                title={t('datasets.editor.calcs.removeNamed', { name: label })}
                onClick={() => onChange(calcs.filter((_, j) => j !== i))}
                className="grid size-8 place-items-center rounded-control text-fg-muted hover:bg-divider hover:text-fg"
              >
                <X size={15} aria-hidden="true" />
              </button>
            </div>
            <Field problem={expressionProblem}>
              {(props) => (
                <textarea
                  {...props}
                  aria-label={t('datasets.editor.calcs.expressionNamed', { name: label })}
                  rows={2}
                  spellCheck={false}
                  value={c.expression}
                  placeholder="[QUANTITYORDERED] * [PRICEEACH]"
                  onChange={(e) => set(i, { expression: e.target.value })}
                  className={cn(controlClass, 'h-auto w-full py-1.5 font-mono text-[12.5px]')}
                />
              )}
            </Field>
            <div className="flex flex-wrap gap-2">
              <input
                aria-label={t('datasets.editor.field.descriptionNamed', { name: label })}
                value={c.description}
                placeholder={t('datasets.editor.description')}
                onChange={(e) => set(i, { description: e.target.value })}
                className={cn(controlClass, 'min-w-[220px] flex-1')}
              />
              <input
                aria-label={t('datasets.editor.field.synonymsNamed', { name: label })}
                value={c.synonyms}
                placeholder={t('datasets.editor.field.synonymsHint')}
                onChange={(e) => set(i, { synonyms: e.target.value })}
                className={cn(controlClass, 'min-w-[220px] flex-1')}
              />
              <input
                aria-label={t('datasets.editor.field.formatNamed', { name: label })}
                value={c.format}
                placeholder="#,##0.00"
                onChange={(e) => set(i, { format: e.target.value })}
                className={cn(controlClass, 'w-28 font-mono text-[12.5px]')}
              />
            </div>
          </div>
        );
      })}
      <p className="m-0 text-[12px] text-fg-muted">{t('datasets.editor.calcs.functions')}</p>
      <div>
        <Button
          size="sm"
          onClick={() => onChange([...calcs, { name: '', label: '', expression: '', type: 'DECIMAL', description: '', synonyms: '', format: '' }])}
        >
          <Plus size={14} aria-hidden="true" />
          {t('datasets.editor.calcs.add')}
        </Button>
      </div>
    </section>
  );
}

type ControlProps = { 'aria-describedby'?: string; 'aria-invalid'?: boolean };

/** A control with its problem underneath, linked for screen readers. */
function Field({ problem, children }: { problem?: string; children: (props: ControlProps) => React.ReactNode }) {
  const id = useId();
  return (
    <span className="flex flex-1 flex-col gap-1">
      {children(problem ? { 'aria-describedby': id, 'aria-invalid': true } : {})}
      {problem && (
        <span id={id} className="text-[12px] text-danger-fg">
          {problem}
        </span>
      )}
    </span>
  );
}
