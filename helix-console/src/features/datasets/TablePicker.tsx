/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useId, useMemo, useState } from 'react';
import { Search } from 'lucide-react';
import { Button, Checkbox, cn } from '@helix/ui';
import { describeError, useConnectionTables } from '../../api/datasets';
import { aliasNamed, aliasNameProblem, tableList } from './dataset-form';
import { t, type MessageKey } from '../../i18n';

const inputClass = 'h-10 w-full rounded-control border border-border-strong bg-surface px-3 text-fg';

/**
 * The tables of a TABLES source, picked from what the connection lists. `value` is the form's
 * comma-separated list, in the order chosen. If the connection can't be listed, names are typed.
 * A chosen table can be used again under another name (an alias, CWBA-187), such as a date table as
 * both ORDER_DATE and SHIP_DATE; the aliases join the list.
 */
export function TablePicker({
  connection,
  value,
  onChange,
  aliases = {},
  onAliasesChange,
  problem,
}: {
  connection: string;
  value: string;
  onChange: (value: string) => void;
  aliases?: Record<string, string>;
  onAliasesChange?: (aliases: Record<string, string>, value: string) => void;
  problem?: MessageKey;
}) {
  const id = useId();
  const listing = useConnectionTables(connection);
  const [filter, setFilter] = useState('');
  const all = useMemo(() => tableList(value), [value]);
  // The real tables; aliases are listed apart.
  const chosen = useMemo(() => all.filter((n) => !(n in aliases)), [all, aliases]);
  const listed = listing.data?.tables;

  const visible = useMemo(() => {
    const q = filter.trim().toLowerCase();
    const known = new Set((listed ?? []).map((tb) => tb.qualifiedName));
    // Names chosen before (typed, or from an earlier listing) stay visible and ticked.
    const extra = chosen.filter((n) => !known.has(n)).map((n) => ({ qualifiedName: n, name: n, type: 'TABLE' as string, schema: undefined as string | undefined }));
    return [...extra, ...(listed ?? [])].filter((tb) => !q || tb.qualifiedName.toLowerCase().includes(q));
  }, [listed, chosen, filter]);

  // A real table named like an alias already chosen can't be chosen too (CWBA-192): say which alias is in the way.
  const [clash, setClash] = useState<string | null>(null);
  const toggle = (name: string, on: boolean) => {
    setClash(null);
    if (on) {
      const alias = aliasNamed(name, aliases);
      if (alias) return setClash(alias);
      return onChange([...all, name].join(', '));
    }
    // A table left out takes its aliases with it.
    const gone = new Set([name, ...Object.keys(aliases).filter((a) => aliases[a] === name)]);
    const next = all.filter((n) => !gone.has(n)).join(', ');
    if (onAliasesChange && gone.size > 1) onAliasesChange(Object.fromEntries(Object.entries(aliases).filter(([a]) => !gone.has(a))), next);
    else onChange(next);
  };

  const problemLine = problem && (
    <span id={`${id}-problem`} className="text-[12.5px] text-danger-fg">
      {t(problem)}
    </span>
  );

  if (!connection || listing.isError) {
    return (
      <div className="flex flex-col gap-1.5">
        <label htmlFor={id} className="font-semibold">
          {t('datasets.editor.tables')}
        </label>
        <input
          id={id}
          value={value}
          onChange={(e) => onChange(e.target.value)}
          disabled={!connection}
          aria-describedby={`${id}-hint${problem ? ` ${id}-problem` : ''}`}
          aria-invalid={problem ? true : undefined}
          className={cn(inputClass, 'disabled:opacity-60')}
        />
        <span id={`${id}-hint`} className="text-[12.5px] text-fg-muted">
          {!connection
            ? t('datasets.editor.tablesFirstConnection')
            : `${t('datasets.editor.tablesFailed', { message: describeError(listing.error).replace(/\.?$/, '.') })} ${t('datasets.editor.tablesHint')}`}
        </span>
        {problemLine}
      </div>
    );
  }

  return (
    <fieldset className="m-0 flex flex-col gap-2 border-0 p-0" aria-describedby={`${id}-hint${problem ? ` ${id}-problem` : ''}`}>
      <legend className="mb-1.5 p-0 font-semibold">{t('datasets.editor.tables')}</legend>
      <span id={`${id}-hint`} className="text-[12.5px] text-fg-muted">
        {t('datasets.editor.tablesPick')} {t('datasets.editor.tablesSelected', { count: chosen.length })}
      </span>
      {listing.isPending ? (
        <p className="m-0 text-fg-muted">{t('datasets.editor.tablesLoading')}</p>
      ) : (
        <div className="overflow-hidden rounded-card border border-border">
          <label className="flex h-10 items-center gap-2 border-b border-divider px-3">
            <Search size={15} className="text-fg-muted" aria-hidden="true" />
            <span className="sr-only">{t('datasets.editor.tablesFilter')}</span>
            <input
              type="search"
              value={filter}
              onChange={(e) => setFilter(e.target.value)}
              placeholder={t('datasets.editor.tablesFilterPlaceholder')}
              className="min-w-0 flex-1 bg-transparent text-fg outline-none placeholder:text-fg-muted"
            />
          </label>
          {visible.length === 0 ? (
            <p className="m-0 px-3 py-4 text-fg-muted">{listed?.length ? t('datasets.editor.tablesNoMatch') : t('datasets.editor.tablesNone')}</p>
          ) : (
            <ul className="m-0 max-h-[280px] list-none overflow-y-auto p-0">
              {visible.map((tb) => (
                <li key={tb.qualifiedName} className="border-t border-divider px-3 py-1.5 first:border-t-0">
                  <Checkbox
                    checked={chosen.includes(tb.qualifiedName)}
                    onChange={(on) => toggle(tb.qualifiedName, on)}
                    label={
                      <span className="flex items-center gap-2">
                        <span className="font-mono text-[13px]">{tb.qualifiedName}</span>
                        {tb.type === 'VIEW' && (
                          <span className="rounded-full bg-divider px-2 py-px text-[12px] font-semibold text-fg-soft">{t('datasets.editor.view')}</span>
                        )}
                      </span>
                    }
                  />
                </li>
              ))}
            </ul>
          )}
        </div>
      )}
      {listing.data?.truncated && <span className="text-[12.5px] text-fg-muted">{t('datasets.editor.tablesTruncated')}</span>}
      {clash && (
        <span role="alert" className="text-[12.5px] text-danger-fg">
          {t('datasets.editor.aliases.aliasTaken', { name: clash })}
        </span>
      )}
      {onAliasesChange && chosen.length > 0 && <Aliases tables={chosen} all={all} aliases={aliases} onChange={onAliasesChange} />}
      {problemLine}
    </fieldset>
  );
}

/** Tables used again under another name: each alias, and a way to add one (CWBA-187). */
function Aliases({
  tables,
  all,
  aliases,
  onChange,
}: {
  tables: string[];
  all: string[];
  aliases: Record<string, string>;
  onChange: (aliases: Record<string, string>, value: string) => void;
}) {
  const id = useId();
  const [table, setTable] = useState(tables[0] ?? '');
  const [name, setName] = useState('');
  const [problem, setProblem] = useState<MessageKey | null>(null);
  const of = tables.includes(table) ? table : (tables[0] ?? '');
  const add = () => {
    const n = name.trim();
    const why = aliasNameProblem(n, all);
    if (why) return setProblem(why);
    setProblem(null);
    setName('');
    onChange({ ...aliases, [n]: of }, [...all, n].join(', '));
  };
  const remove = (a: string) => {
    const { [a]: _gone, ...rest } = aliases;
    onChange(rest, all.filter((x) => x !== a).join(', '));
  };
  return (
    <div className="flex flex-col gap-2 rounded-card border border-border p-3">
      <div>
        <p id={`${id}-title`} className="m-0 font-semibold">
          {t('datasets.editor.aliases.title')}
        </p>
        <p className="m-0 text-[12.5px] text-fg-muted">{t('datasets.editor.aliases.hint')}</p>
      </div>
      {Object.keys(aliases).length > 0 && (
        <ul aria-labelledby={`${id}-title`} className="m-0 flex list-none flex-col gap-1 p-0">
          {Object.entries(aliases).map(([a, real]) => (
            <li key={a} className="flex items-center gap-2 text-[13px]">
              <span className="font-mono">{a}</span>
              <span className="text-fg-muted">{t('datasets.editor.aliases.as', { table: real })}</span>
              <Button size="sm" variant="ghost" aria-label={t('datasets.editor.aliases.removeNamed', { name: a })} onClick={() => remove(a)}>
                {t('datasets.editor.aliases.remove')}
              </Button>
            </li>
          ))}
        </ul>
      )}
      <div className="flex flex-wrap items-end gap-2">
        <label className="flex flex-col gap-1 text-[13px]">
          <span>{t('datasets.editor.aliases.table')}</span>
          <select value={of} onChange={(e) => setTable(e.target.value)} className="h-9 rounded-control border border-border-strong bg-surface px-2 text-fg">
            {tables.map((x) => (
              <option key={x} value={x}>
                {x}
              </option>
            ))}
          </select>
        </label>
        <label className="flex flex-col gap-1 text-[13px]">
          <span>{t('datasets.editor.aliases.name')}</span>
          <input
            value={name}
            onChange={(e) => setName(e.target.value)}
            onKeyDown={(e) => {
              if (e.key === 'Enter') {
                e.preventDefault();
                add();
              }
            }}
            aria-invalid={problem ? true : undefined}
            aria-describedby={problem ? `${id}-problem` : undefined}
            placeholder="SHIP_DATE"
            className="h-9 w-44 rounded-control border border-border-strong bg-surface px-2 font-mono text-fg"
          />
        </label>
        <Button size="sm" onClick={add} disabled={!name.trim()}>
          {t('datasets.editor.aliases.add')}
        </Button>
      </div>
      {problem && (
        <span id={`${id}-problem`} className="text-[12.5px] text-danger-fg">
          {t(problem)}
        </span>
      )}
    </div>
  );
}
