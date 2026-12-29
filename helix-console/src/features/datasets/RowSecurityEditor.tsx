/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useId } from 'react';
import { Plus, X } from 'lucide-react';
import { Button, cn } from '@helix/ui';
import { columnLabel, type ColumnRow, type RuleRow } from './dataset-form';
import { t, type MessageKey } from '../../i18n';

const controlClass = 'h-8 rounded-control border border-border bg-surface px-2 text-fg aria-[invalid=true]:border-danger-fg';
const WHO: RuleRow['who'][] = ['ROLE', 'USER', 'EVERYONE'];
const ROWS: RuleRow['rows'][] = ['VALUES', 'ATTRIBUTE', 'ALL'];

/**
 * Who sees which rows (CWBA-75): rules by role, user or user attribute, kept in the reporting metadata. Anyone no rule
 * names sees no rows; a dataset with rules isn't offered to Analyzer.
 */
export function RowSecurityEditor({
  rules,
  rows,
  onChange,
  problems,
  checked,
}: {
  rules: RuleRow[];
  rows: ColumnRow[];
  onChange: (rules: RuleRow[]) => void;
  problems: Partial<Record<string, MessageKey>>;
  checked: boolean;
}) {
  const id = useId();
  const columns = rows.filter((r) => r.keep && !r.expression);
  const set = (i: number, patch: Partial<RuleRow>) => onChange(rules.map((r, j) => (j === i ? { ...r, ...patch } : r)));
  const problem = (key: string) => (checked ? problems[key] : undefined);

  return (
    <section aria-labelledby={`${id}-title`} className="flex flex-col gap-3 rounded-card border border-border p-3.5">
      <div>
        <h2 id={`${id}-title`} className="m-0 text-[15px] font-bold">
          {t('datasets.editor.security.title')}
        </h2>
        <p className="m-0 text-[12.5px] text-fg-muted">{t('datasets.editor.security.hint')}</p>
      </div>
      {rules.length === 0 && <p className="m-0 text-[13px] text-fg-muted">{t('datasets.editor.security.none')}</p>}
      {rules.length > 0 && (
        <ol aria-label={t('datasets.editor.security.title')} className="m-0 flex list-none flex-col gap-2 p-0">
          {rules.map((r, i) => {
            const n = i + 1;
            return (
              <li key={i} aria-label={t('datasets.editor.security.ruleNamed', { n })} className="flex flex-wrap items-start gap-2 rounded-card border border-border p-2.5">
                <select
                  aria-label={t('datasets.editor.security.whoNamed', { n })}
                  value={r.who}
                  onChange={(e) => {
                    const who = e.target.value as RuleRow['who'];
                    set(i, who === 'EVERYONE' ? { who, rows: 'ATTRIBUTE', name: '' } : { who });
                  }}
                  className={controlClass}
                >
                  {WHO.map((w) => (
                    <option key={w} value={w}>
                      {t(`datasets.editor.security.whoOptions.${w}`)}
                    </option>
                  ))}
                </select>
                {r.who !== 'EVERYONE' && (
                  <Problem problem={problem(`rules.${i}.name`)}>
                    {(props) => (
                      <input
                        {...props}
                        aria-label={t('datasets.editor.security.nameNamed', { n })}
                        value={r.name}
                        placeholder={r.who === 'ROLE' ? 'Sales EMEA' : 'suzy'}
                        onChange={(e) => set(i, { name: e.target.value })}
                        className={cn(controlClass, 'w-40')}
                      />
                    )}
                  </Problem>
                )}
                <select
                  aria-label={t('datasets.editor.security.rowsNamed', { n })}
                  aria-invalid={problem(`rules.${i}.name`) === 'datasets.editor.security.everyoneByAttribute' ? true : undefined}
                  value={r.rows}
                  onChange={(e) => set(i, { rows: e.target.value as RuleRow['rows'] })}
                  className={controlClass}
                >
                  {ROWS.filter((x) => r.who !== 'EVERYONE' || x === 'ATTRIBUTE').map((x) => (
                    <option key={x} value={x}>
                      {t(`datasets.editor.security.rowsOptions.${x}`)}
                    </option>
                  ))}
                </select>
                {r.rows !== 'ALL' && (
                  <Problem problem={problem(`rules.${i}.column`)}>
                    {(props) => (
                      <select {...props} aria-label={t('datasets.editor.security.columnNamed', { n })} value={r.column} onChange={(e) => set(i, { column: e.target.value })} className={controlClass}>
                        <option value="">{t('datasets.editor.model.chooseColumn')}</option>
                        {columns.map((c) => (
                          <option key={c.name} value={c.name}>
                            {columnLabel(c)}
                          </option>
                        ))}
                      </select>
                    )}
                  </Problem>
                )}
                {r.rows === 'VALUES' && (
                  <Problem problem={problem(`rules.${i}.values`)}>
                    {(props) => (
                      <input
                        {...props}
                        aria-label={t('datasets.editor.security.valuesNamed', { n })}
                        value={r.values}
                        placeholder={t('datasets.editor.security.valuesHint')}
                        onChange={(e) => set(i, { values: e.target.value })}
                        className={cn(controlClass, 'w-52')}
                      />
                    )}
                  </Problem>
                )}
                {r.rows === 'ATTRIBUTE' && (
                  <Problem problem={problem(`rules.${i}.attribute`)}>
                    {(props) => (
                      <input
                        {...props}
                        aria-label={t('datasets.editor.security.attributeNamed', { n })}
                        value={r.attribute}
                        placeholder="region"
                        onChange={(e) => set(i, { attribute: e.target.value })}
                        className={cn(controlClass, 'w-36 font-mono text-[12.5px]')}
                      />
                    )}
                  </Problem>
                )}
                <span className="flex-1" />
                <button
                  type="button"
                  aria-label={t('datasets.editor.security.removeNamed', { n })}
                  title={t('datasets.editor.security.removeNamed', { n })}
                  onClick={() => onChange(rules.filter((_, j) => j !== i))}
                  className="grid size-8 place-items-center rounded-control text-fg-muted hover:bg-divider hover:text-fg"
                >
                  <X size={15} aria-hidden="true" />
                </button>
                {checked && problems[`rules.${i}.name`] === 'datasets.editor.security.everyoneByAttribute' && (
                  <span className="basis-full text-[12px] text-danger-fg">{t('datasets.editor.security.everyoneByAttribute')}</span>
                )}
              </li>
            );
          })}
        </ol>
      )}
      <div>
        <Button size="sm" onClick={() => onChange([...rules, { who: 'ROLE', name: '', rows: 'VALUES', column: '', values: '', attribute: '' }])}>
          <Plus size={14} aria-hidden="true" />
          {t('datasets.editor.security.add')}
        </Button>
      </div>
    </section>
  );
}

type ControlProps = { 'aria-describedby'?: string; 'aria-invalid'?: boolean };

function Problem({ problem, children }: { problem?: MessageKey; children: (props: ControlProps) => React.ReactNode }) {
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
