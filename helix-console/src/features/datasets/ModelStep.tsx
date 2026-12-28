/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { Fragment, useId, useState } from 'react';
import { Plus, Sparkles, X } from 'lucide-react';
import { Button, Checkbox, cn } from '@helix/ui';
import { AGGREGATIONS, type Aggregation } from '../../api/datasets';
import { columnLabel, isNumeric, measureRow, suggestModel, type ColumnRow, type ModelForm, type ModelProblems } from './dataset-form';
import { t, type MessageKey } from '../../i18n';

const controlClass = 'h-8 rounded-control border border-border bg-surface px-2 text-fg aria-[invalid=true]:border-danger-fg';

/**
 * Dimensions (what results are broken down by) and measures (what is totalled) over the kept
 * columns. `problems` are shown once `checked`.
 */
export function ModelStep({
  model,
  rows,
  fact,
  onChange,
  problems,
  serverProblems = {},
  checked,
}: {
  model: ModelForm;
  rows: ColumnRow[];
  /** With several tables: the fact table, where measures come from. */
  fact?: string;
  onChange: (model: ModelForm) => void;
  problems: ModelProblems;
  /** What the server said about a calculated measure's expression, by `measures.N.expression` (CWBA-74). */
  serverProblems?: Record<string, string>;
  checked: boolean;
}) {
  const kept = rows.filter((r) => r.keep);
  // Measures whose description and other names are open for editing.
  const [describing, setDescribing] = useState<number[]>([]);
  const problem = (key: string) => (checked ? problems[key] : undefined);
  const setDimension = (i: number, patch: Partial<ModelForm['dimensions'][number]>) =>
    onChange({ ...model, dimensions: model.dimensions.map((d, j) => (j === i ? { ...d, ...patch } : d)) });
  const setMeasure = (i: number, patch: Partial<ModelForm['measures'][number]>) =>
    onChange({ ...model, measures: model.measures.map((m, j) => (j === i ? { ...m, ...patch } : m)) });

  return (
    <div className="flex flex-col gap-5">
      <div className="flex flex-wrap items-start gap-3">
        <p className="m-0 flex-1 text-fg-soft">{t('datasets.editor.model.intro')}</p>
        <Button size="sm" onClick={() => onChange(suggestModel(rows, fact))}>
          <Sparkles size={14} aria-hidden="true" />
          {t('datasets.editor.model.suggest')}
        </Button>
      </div>

      <Section title={t('datasets.editor.model.dimensions')} hint={t('datasets.editor.model.dimensionsHint')}>
        {model.dimensions.length === 0 && <p className="m-0 text-[13px] text-fg-muted">{t('datasets.editor.model.noDimensions')}</p>}
        {model.dimensions.map((d, i) => {
          const label = d.name.trim() || String(i + 1);
          return (
            <div key={i} className="flex flex-col gap-2 rounded-card border border-border p-3">
              <div className="flex flex-wrap items-start gap-3">
                <Labelled problem={problem(`dimensions.${i}.name`)}>
                  {(props) => (
                    <input
                      {...props}
                      aria-label={t('datasets.editor.model.dimensionName', { n: i + 1 })}
                      value={d.name}
                      onChange={(e) => setDimension(i, { name: e.target.value })}
                      className={cn(controlClass, 'w-56 font-semibold')}
                    />
                  )}
                </Labelled>
                <Checkbox
                  label={t('datasets.editor.model.time')}
                  aria-label={t('datasets.editor.model.timeNamed', { dimension: label })}
                  checked={d.time}
                  onChange={(time) => setDimension(i, { time })}
                />
                <span className="flex-1" />
                <IconButton label={t('datasets.editor.model.removeDimension', { name: label })} onClick={() => onChange({ ...model, dimensions: model.dimensions.filter((_, j) => j !== i) })} />
              </div>
              <div className="flex flex-wrap items-center gap-2">
                {d.levels.map((level, l) => (
                  <span key={l} className="flex items-center gap-1">
                    {l > 0 && <span aria-hidden="true" className="text-fg-muted">›</span>}
                    <select
                      aria-label={t('datasets.editor.model.level', { level: l + 1, dimension: label })}
                      aria-invalid={problem(`dimensions.${i}.levels`) ? true : undefined}
                      value={level}
                      onChange={(e) => setDimension(i, { levels: d.levels.map((x, k) => (k === l ? e.target.value : x)) })}
                      className={controlClass}
                    >
                      <option value="">{t('datasets.editor.model.chooseColumn')}</option>
                      {kept.map((r) => (
                        <option key={r.name} value={r.name}>
                          {columnLabel(r)}
                        </option>
                      ))}
                    </select>
                    {d.levels.length > 1 && (
                      <IconButton
                        label={t('datasets.editor.model.removeLevel', { level: l + 1, dimension: label })}
                        onClick={() => setDimension(i, { levels: d.levels.filter((_, k) => k !== l) })}
                      />
                    )}
                  </span>
                ))}
                <Button size="sm" variant="ghost" onClick={() => setDimension(i, { levels: [...d.levels, ''] })}>
                  <Plus size={14} aria-hidden="true" />
                  {t('datasets.editor.model.addLevel')}
                </Button>
              </div>
              {problem(`dimensions.${i}.levels`) && <span className="text-[12.5px] text-danger-fg">{t(problem(`dimensions.${i}.levels`)!)}</span>}
              {d.time && <span className="text-[12.5px] text-fg-muted">{t('datasets.editor.model.timeHint')}</span>}
            </div>
          );
        })}
        <div>
          <Button size="sm" onClick={() => onChange({ ...model, dimensions: [...model.dimensions, { name: '', levels: [''], time: false }] })}>
            <Plus size={14} aria-hidden="true" />
            {t('datasets.editor.model.addDimension')}
          </Button>
        </div>
      </Section>

      <Section title={t('datasets.editor.model.measures')} hint={t('datasets.editor.model.measuresHint')}>
        {model.measures.length === 0 ? (
          <p className="m-0 text-[13px] text-fg-muted">{t('datasets.editor.model.noMeasures')}</p>
        ) : (
          <div className="overflow-x-auto rounded-card border border-border">
            <table className="w-full border-collapse text-left text-[13.5px]">
              <thead className="bg-divider/50 text-[12px] font-semibold text-fg-muted uppercase">
                <tr>
                  <th className="px-3 py-2">{t('datasets.editor.model.name')}</th>
                  <th className="px-3 py-2">{t('datasets.editor.model.column')}</th>
                  <th className="px-3 py-2">{t('datasets.editor.model.aggregation')}</th>
                  <th className="px-3 py-2">{t('datasets.editor.model.format')}</th>
                  <th className="w-10 px-3 py-2" />
                </tr>
              </thead>
              <tbody>
                {model.measures.map((m, i) => {
                  const label = m.name.trim() || String(i + 1);
                  const open = describing.includes(i);
                  const expressionProblem =
                    serverProblems[`measures.${i}.expression`] ?? (problem(`measures.${i}.expression`) ? t(problem(`measures.${i}.expression`)!) : undefined);
                  return (
                    <Fragment key={i}>
                    <tr className="border-t border-divider align-top">
                      <td className="px-3 py-1.5">
                        <Labelled problem={problem(`measures.${i}.name`)}>
                          {(props) => (
                            <input
                              {...props}
                              aria-label={t('datasets.editor.model.measureName', { n: i + 1 })}
                              value={m.name}
                              onChange={(e) => setMeasure(i, { name: e.target.value })}
                              className={cn(controlClass, 'w-full min-w-[140px]')}
                            />
                          )}
                        </Labelled>
                      </td>
                      {m.calculated ? (
                        <td colSpan={2} className="px-3 py-1.5">
                          <TextLabelled problem={expressionProblem}>
                            {(props) => (
                              <input
                                {...props}
                                aria-label={t('datasets.editor.model.expressionNamed', { name: label })}
                                value={m.expression}
                                spellCheck={false}
                                placeholder="[Profit] / [Sales]"
                                title={t('datasets.editor.model.calculatedHint')}
                                onChange={(e) => setMeasure(i, { expression: e.target.value })}
                                className={cn(controlClass, 'w-full min-w-[220px] font-mono text-[12.5px]')}
                              />
                            )}
                          </TextLabelled>
                        </td>
                      ) : (
                      <>
                      <td className="px-3 py-1.5">
                        <Labelled problem={problem(`measures.${i}.column`)}>
                          {(props) => (
                            <select {...props} aria-label={t('datasets.editor.model.columnNamed', { name: label })} value={m.column} onChange={(e) => setMeasure(i, { column: e.target.value })} className={controlClass}>
                              <option value="">{t('datasets.editor.model.chooseColumn')}</option>
                              {kept.map((r) => (
                                <option key={r.name} value={r.name}>
                                  {columnLabel(r)}
                                </option>
                              ))}
                            </select>
                          )}
                        </Labelled>
                      </td>
                      <td className="px-3 py-1.5">
                        <select
                          aria-label={t('datasets.editor.model.aggregationNamed', { name: label })}
                          value={m.aggregation}
                          onChange={(e) => setMeasure(i, { aggregation: e.target.value as Aggregation })}
                          className={controlClass}
                        >
                          {AGGREGATIONS.map((a) => (
                            <option key={a} value={a}>
                              {t(`datasets.editor.model.aggregations.${a}`)}
                            </option>
                          ))}
                        </select>
                      </td>
                      </>
                      )}
                      <td className="px-3 py-1.5">
                        <input
                          aria-label={t('datasets.editor.model.formatNamed', { name: label })}
                          value={m.format}
                          placeholder="#,##0.00"
                          onChange={(e) => setMeasure(i, { format: e.target.value })}
                          className={cn(controlClass, 'w-28 font-mono text-[12.5px]')}
                        />
                      </td>
                      <td className="px-3 py-1.5">
                        <span className="flex items-center">
                          <button
                            type="button"
                            aria-expanded={open}
                            aria-label={t('datasets.editor.field.detailsNamed', { name: label })}
                            onClick={() => setDescribing((d) => (open ? d.filter((x) => x !== i) : [...d, i]))}
                            className="h-8 rounded-control px-2 text-[12.5px] font-semibold text-fg-soft hover:bg-divider"
                          >
                            {t('datasets.editor.field.details')}
                          </button>
                          <IconButton
                            label={t('datasets.editor.model.removeMeasure', { name: label })}
                            onClick={() => {
                              setDescribing([]);
                              onChange({ ...model, measures: model.measures.filter((_, j) => j !== i) });
                            }}
                          />
                        </span>
                      </td>
                    </tr>
                    {open && (
                      <tr className="align-top">
                        <td colSpan={5} className="px-3 pb-2">
                          <div className="flex flex-wrap gap-2">
                            <input
                              aria-label={t('datasets.editor.field.descriptionNamed', { name: label })}
                              value={m.description}
                              placeholder={t('datasets.editor.description')}
                              onChange={(e) => setMeasure(i, { description: e.target.value })}
                              className={cn(controlClass, 'min-w-[220px] flex-1')}
                            />
                            <input
                              aria-label={t('datasets.editor.field.synonymsNamed', { name: label })}
                              value={m.synonyms}
                              placeholder={t('datasets.editor.field.synonymsHint')}
                              onChange={(e) => setMeasure(i, { synonyms: e.target.value })}
                              className={cn(controlClass, 'min-w-[220px] flex-1')}
                            />
                          </div>
                        </td>
                      </tr>
                    )}
                    </Fragment>
                  );
                })}
              </tbody>
            </table>
          </div>
        )}
        <div>
          <Button
            size="sm"
            onClick={() => {
              const first = kept.find((r) => isNumeric(r.type) && (!fact || r.table === fact));
              onChange({ ...model, measures: [...model.measures, measureRow('', first?.name ?? '', first ? 'SUM' : 'COUNT')] });
            }}
          >
            <Plus size={14} aria-hidden="true" />
            {t('datasets.editor.model.addMeasure')}
          </Button>{' '}
          <Button
            size="sm"
            disabled={!model.measures.some((m) => !m.calculated)}
            onClick={() => onChange({ ...model, measures: [...model.measures, { ...measureRow('', '', 'SUM'), calculated: true }] })}
          >
            <Plus size={14} aria-hidden="true" />
            {t('datasets.editor.model.addCalculated')}
          </Button>
        </div>
      </Section>
    </div>
  );
}

function Section({ title, hint, children }: { title: string; hint: string; children: React.ReactNode }) {
  const id = useId();
  return (
    <section aria-labelledby={id} className="flex flex-col gap-2.5">
      <div>
        <h2 id={id} className="m-0 text-[15px] font-bold">
          {title}
        </h2>
        <p className="m-0 text-[12.5px] text-fg-muted">{hint}</p>
      </div>
      {children}
    </section>
  );
}

type ControlProps = { 'aria-describedby'?: string; 'aria-invalid'?: boolean };

/** A control with its problem underneath, linked for screen readers. */
function Labelled({ problem, children }: { problem?: MessageKey; children: (props: ControlProps) => React.ReactNode }) {
  const id = useId();
  return (
    <span className="flex flex-col gap-1">
      {children(problem ? { 'aria-describedby': id, 'aria-invalid': true } : {})}
      {problem && (
        <span id={id} className="text-[12px] text-danger-fg">
          {t(problem)}
        </span>
      )}
    </span>
  );
}

/** As Labelled, for a problem whose text is already written (the server's). */
function TextLabelled({ problem, children }: { problem?: string; children: (props: ControlProps) => React.ReactNode }) {
  const id = useId();
  return (
    <span className="flex flex-col gap-1">
      {children(problem ? { 'aria-describedby': id, 'aria-invalid': true } : {})}
      {problem && (
        <span id={id} className="text-[12px] text-danger-fg">
          {problem}
        </span>
      )}
    </span>
  );
}

function IconButton({ label, onClick }: { label: string; onClick: () => void }) {
  return (
    <button type="button" aria-label={label} title={label} onClick={onClick} className="grid size-8 place-items-center rounded-control text-fg-muted hover:bg-divider hover:text-fg">
      <X size={15} aria-hidden="true" />
    </button>
  );
}
