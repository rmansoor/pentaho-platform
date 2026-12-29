/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { t, type MessageKey } from '../../i18n';
import { AGGREGATIONS, COLUMN_TYPES, type Aggregation, type Column, type ColumnProfile, type ColumnType, type Definition, type Model, type Relationship, type RowRule, type Sample, type SourceType, type Suggestion } from '../../api/datasets';

/** The separators offered for CSV files; '' lets the server detect it. */
export const DELIMITERS = [
  { value: '', label: 'datasets.editor.delimiters.auto' },
  { value: ',', label: 'datasets.editor.delimiters.comma' },
  { value: ';', label: 'datasets.editor.delimiters.semicolon' },
  { value: '\t', label: 'datasets.editor.delimiters.tab' },
  { value: '|', label: 'datasets.editor.delimiters.pipe' },
] as const satisfies ReadonlyArray<{ value: string; label: MessageKey }>;

export const ENCODINGS = ['', 'UTF-8', 'ISO-8859-1', 'windows-1252', 'UTF-16'] as const;

/** What the source step edits. */
export interface DatasetForm {
  name: string;
  description: string;
  sourceType: SourceType;
  connection: string;
  sql: string;
  /** Comma-separated table names, aliases among them. */
  tables: string;
  /** Tables used again under another name: alias -> table (CWBA-187). */
  aliases: Record<string, string>;
  /** The uploaded file's stored name, once uploaded or when editing. */
  filePath: string;
  /** The uploaded file's own name, for display. */
  fileName: string;
  headerRow: boolean;
  delimiter: string;
  encoding: string;
  /** CSV, an Excel workbook, Parquet or JSON; follows the file chosen (or fetched). */
  format: 'CSV' | 'XLSX' | 'PARQUET' | 'JSON';
  /** JSON: where the rows are, such as data.items[*] ('' for the whole document). */
  jsonPath: string;
  /** Where a FILE dataset's file comes from (CWBA-77): uploaded, cloud storage through a VFS connection, or a REST API. */
  origin: 'UPLOAD' | 'CLOUD' | 'API' | 'KTR' | 'CONNECTOR';
  /** CONNECTOR (CWBA-627): a connector connection shared with you for Read, and the table each load reads. */
  nativeConnection: string;
  nativeNamespace: string[];
  nativeTableName: string;
  /** KTR (CWBA-78): the transformation's repository path, the step whose rows the dataset reads, and parameter values. */
  ktrPath: string;
  ktrStep: string;
  ktrParameters: Record<string, string>;
  /** KTR (CWBA-197): run into staging on each load, or queried live through a Data Services connection. */
  ktrMode: 'STAGED' | 'LIVE';
  ktrConnection: string;
  /** CLOUD: the VFS connection, the bucket and prefix, and which file names (a glob). */
  remoteConnection: string;
  remoteFolder: string;
  remotePattern: string;
  /** CLOUD: scheduled reloads load only when a newer file arrived. */
  onlyNew: boolean;
  /** API: the named API connection and the path under it. */
  apiConnection: string;
  apiPath: string;
  /** XLSX: the sheet to read ('' for the first). */
  sheet: string;
  /** XLSX: the row the table starts at, from 1. */
  startRow: number;
}

/** Whether a file name is an Excel workbook. */
export const isWorkbook = (name: string) => /\.xlsx$/i.test(name.trim());

/** The format a file name implies. */
export const formatOf = (name: string): DatasetForm['format'] =>
  isWorkbook(name) ? 'XLSX' : /\.parquet$/i.test(name.trim()) ? 'PARQUET' : /\.json$/i.test(name.trim()) ? 'JSON' : 'CSV';

/** A column as the columns step shows it. */
export interface ColumnRow {
  name: string;
  table?: string;
  sourceName: string;
  type: ColumnType;
  label: string;
  keep: boolean;
  /** In the dataset but not shown to report authors (still usable in joins and security). */
  hidden?: boolean;
  /** What the column means, its display format and other names people use (CWBA-74). */
  description?: string;
  format?: string;
  synonyms?: string[];
  /** For a calculated column offered to the model: its expression (it has no source column). */
  expression?: string;
  /** What the source changed since the dataset was saved: a column it added, retyped, or renamed (confirmed by the author). */
  change?: 'new' | 'retyped' | 'renamed';
  /** Before the change: the column's source name (renamed) and type (retyped). */
  was?: { sourceName?: string; type?: ColumnType };
  /** A source column no stored column has (new, or left out): what a gone column can be mapped to. */
  unmatched?: boolean;
  /** Renamed: the stored column it took over, and the row it replaced, to undo the mapping. */
  from?: string;
  fresh?: ColumnRow;
}

export const emptyForm = (): DatasetForm => ({
  name: '',
  description: '',
  sourceType: 'FILE',
  connection: '',
  sql: '',
  tables: '',
  aliases: {},
  filePath: '',
  fileName: '',
  headerRow: true,
  delimiter: '',
  encoding: '',
  format: 'CSV',
  sheet: '',
  startRow: 1,
  jsonPath: '',
  origin: 'UPLOAD',
  nativeConnection: '',
  nativeNamespace: [],
  nativeTableName: '',
  ktrPath: '',
  ktrStep: '',
  ktrParameters: {},
  ktrMode: 'STAGED',
  ktrConnection: '',
  remoteConnection: '',
  remoteFolder: '',
  remotePattern: '',
  onlyNew: false,
  apiConnection: '',
  apiPath: '',
});

export function formFrom(d: Definition): DatasetForm {
  const s = d.source;
  return {
    ...emptyForm(),
    name: d.name ?? '',
    description: d.description ?? '',
    sourceType: s?.type ?? 'FILE',
    connection: s?.type === 'FILE' ? '' : (s?.connection ?? ''),
    sql: s?.sql ?? '',
    tables: (s?.tables ?? []).join(', '),
    aliases: { ...(s?.aliases ?? {}) },
    filePath: s?.file?.path ?? '',
    fileName: s?.file?.originalName ?? s?.file?.path ?? '',
    headerRow: s?.file?.headerRow ?? true,
    delimiter: s?.file?.delimiter ?? '',
    encoding: s?.file?.encoding ?? '',
    format: s?.file?.format ?? 'CSV',
    sheet: s?.file?.sheet ?? '',
    startRow: s?.file?.startRow ?? 1,
    jsonPath: s?.file?.jsonPath ?? '',
    origin: s?.file?.remote?.nativeConnection ? 'CONNECTOR' : s?.file?.remote?.transformation ? 'KTR' : s?.file?.remote?.apiConnection ? 'API' : s?.file?.remote?.connection ? 'CLOUD' : 'UPLOAD',
    nativeConnection: s?.file?.remote?.nativeConnection ?? '',
    nativeNamespace: [...(s?.file?.remote?.nativeTable?.namespace ?? [])],
    nativeTableName: s?.file?.remote?.nativeTable?.name ?? '',
    ktrPath: s?.file?.remote?.transformation ?? '',
    ktrStep: s?.file?.remote?.step ?? '',
    ktrParameters: { ...(s?.file?.remote?.parameters ?? {}) },
    ktrMode: s?.file?.remote?.dataServiceConnection ? 'LIVE' : 'STAGED',
    ktrConnection: s?.file?.remote?.dataServiceConnection ?? '',
    remoteConnection: s?.file?.remote?.connection ?? '',
    remoteFolder: s?.file?.remote?.folder ?? '',
    remotePattern: s?.file?.remote?.pattern ?? '',
    onlyNew: s?.file?.remote?.onlyNew ?? false,
    apiConnection: s?.file?.remote?.apiConnection ?? '',
    apiPath: s?.file?.remote?.url ?? '',
  };
}

export const tableList = (tables: string) =>
  tables
    .split(',')
    .map((t) => t.trim())
    .filter(Boolean);

export type FormProblems = Partial<Record<'name' | 'file' | 'connection' | 'sql' | 'tables' | 'remoteConnection' | 'remoteFolder' | 'apiConnection' | 'apiPath' | 'ktrPath' | 'ktrStep' | 'ktrConnection' | 'nativeConnection' | 'nativeTable', MessageKey>>;

/** A transformation queried live through a data service (CWBA-197): nothing is fetched or loaded. */
export const isLive = (form: DatasetForm) => form.sourceType === 'FILE' && form.origin === 'KTR' && form.ktrMode === 'LIVE';

/** What must be filled in before the source can be previewed. `hasNewFile`: a file is chosen but not uploaded yet. */
export function problems(form: DatasetForm, hasNewFile: boolean): FormProblems {
  const p: FormProblems = {};
  if (!form.name.trim()) p.name = 'datasets.editor.problems.name';
  if (form.sourceType === 'FILE') {
    if (form.origin === 'KTR') {
      if (!/^\/.+\.ktr$/i.test(form.ktrPath.trim())) p.ktrPath = 'datasets.editor.remote.problems.ktrPath';
      if (!form.ktrStep) p.ktrStep = 'datasets.editor.remote.problems.ktrStep';
      if (form.ktrMode === 'LIVE' && !form.ktrConnection) p.ktrConnection = 'datasets.editor.remote.problems.ktrConnection';
    } else if (form.origin === 'CONNECTOR') {
      if (!form.nativeConnection) p.nativeConnection = 'datasets.editor.connector.problems.connection';
      else if (!form.nativeTableName) p.nativeTable = 'datasets.editor.connector.problems.table';
    } else if (form.origin === 'CLOUD') {
      // An empty folder is the connection's root (CWBA-515).
      if (!form.remoteConnection) p.remoteConnection = 'datasets.editor.remote.problems.connection';
    } else if (form.origin === 'API') {
      if (!form.apiConnection) p.apiConnection = 'datasets.editor.remote.problems.apiConnection';
      if (!form.apiPath.trim() || /:\/\/|^\/\//.test(form.apiPath.trim())) p.apiPath = 'datasets.editor.remote.problems.apiPath';
    } else if (!hasNewFile && !form.filePath) p.file = 'datasets.editor.problems.file';
  } else {
    if (!form.connection) p.connection = 'datasets.editor.problems.connection';
    if (form.sourceType === 'SQL' && !form.sql.trim()) p.sql = 'datasets.editor.problems.sql';
    if (form.sourceType === 'TABLES' && tableList(form.tables).length === 0) p.tables = 'datasets.editor.problems.tables';
  }
  return p;
}

/**
 * The definition to store: `base`'s fields this console doesn't edit (model, security, refresh…)
 * kept, the source rebuilt from the form. A file keeps its staging table while it stays the same file.
 */
export function definitionFrom(form: DatasetForm, base?: Definition, columns?: Column[], model?: Model, relationships?: Relationship[]): Definition {
  const old = base?.source;
  let source: Definition['source'];
  if (form.sourceType === 'FILE') {
    const sameFile = old?.type === 'FILE' && old.file?.path === form.filePath;
    source = {
      type: 'FILE',
      ...(sameFile && old?.connection ? { connection: old.connection } : {}),
      file: {
        format: form.format,
        ...(form.filePath ? { path: form.filePath } : {}),
        ...(form.origin === 'CLOUD'
          ? {
              remote: {
                connection: form.remoteConnection,
                folder: form.remoteFolder.trim(),
                ...(form.remotePattern.trim() ? { pattern: form.remotePattern.trim() } : {}),
                ...(form.onlyNew ? { onlyNew: true } : {}),
                ...(old?.file?.remote?.lastFile ? { lastFile: old.file.remote.lastFile } : {}),
              },
            }
          : form.origin === 'CONNECTOR'
            ? {
                remote: {
                  nativeConnection: form.nativeConnection,
                  nativeTable: { ...(form.nativeNamespace.length ? { namespace: form.nativeNamespace } : {}), name: form.nativeTableName },
                  ...(old?.file?.remote?.lastFile ? { lastFile: old.file.remote.lastFile } : {}),
                },
              }
          : form.origin === 'KTR'
            ? {
                remote: {
                  transformation: form.ktrPath.trim(),
                  step: form.ktrStep,
                  ...(form.ktrMode === 'LIVE' ? { dataServiceConnection: form.ktrConnection } : {}),
                  ...(form.ktrMode !== 'LIVE' && Object.values(form.ktrParameters).some((v) => v !== '')
                    ? { parameters: Object.fromEntries(Object.entries(form.ktrParameters).filter(([, v]) => v !== '')) }
                    : {}),
                  ...(old?.file?.remote?.lastFile ? { lastFile: old.file.remote.lastFile } : {}),
                },
              }
            : form.origin === 'API'
            ? { remote: { apiConnection: form.apiConnection, url: form.apiPath.trim(), ...(old?.file?.remote?.lastFile ? { lastFile: old.file.remote.lastFile } : {}) } }
            : {}),
        ...(form.format === 'JSON' && form.jsonPath.trim() ? { jsonPath: form.jsonPath.trim() } : {}),
        ...(sameFile && old?.file?.originalName ? { originalName: old.file.originalName } : {}),
        headerRow: form.headerRow,
        ...(form.format === 'XLSX'
          ? { ...(form.sheet ? { sheet: form.sheet } : {}), ...(form.startRow > 1 ? { startRow: form.startRow } : {}) }
          : form.format === 'CSV'
            ? { ...(form.delimiter ? { delimiter: form.delimiter } : {}), ...(form.encoding ? { encoding: form.encoding } : {}) }
            : {}),
        ...(sameFile && old?.file?.stagingTable ? { stagingTable: old.file.stagingTable } : {}),
        // CWBA-1003: what the server recorded about the loaded file; the impact check and publishing need the staged columns
        ...(sameFile && old?.file?.stagedColumns ? { stagedColumns: old.file.stagedColumns } : {}),
        ...(sameFile && old?.file?.appended ? { appended: old.file.appended } : {}),
      },
    };
  } else if (form.sourceType === 'SQL') {
    source = { type: 'SQL', connection: form.connection, sql: form.sql.trim() };
  } else {
    const tables = tableList(form.tables);
    const aliases = Object.fromEntries(Object.entries(form.aliases).filter(([alias]) => tables.includes(alias)));
    source = { type: 'TABLES', connection: form.connection, tables, ...(Object.keys(aliases).length ? { aliases } : {}) };
  }
  const description = form.description.trim();
  const { description: _old, ...rest } = base ?? { name: '' };
  return {
    ...rest,
    schemaVersion: base?.schemaVersion ?? 1,
    name: form.name.trim(),
    ...(description ? { description } : {}),
    source,
    columns: columns ?? base?.columns ?? [],
    ...(model ?? base?.model ? { model: model ?? base?.model } : {}),
    // Joins only mean something between several tables.
    relationships: form.sourceType === 'TABLES' && tableList(form.tables).length > 1 ? (relationships ?? base?.relationships ?? []) : [],
  };
}

/** The sample's columns, keeping what was already chosen for each stored column (see {@link reconcileColumns}). */
export function columnRowsFrom(sample: Sample, existing: Column[] = []): ColumnRow[] {
  return reconcileColumns(sample, existing).rows;
}

/** A stored column the source no longer has, with the new column that looks like its rename and what in the model uses it. */
export interface MissingColumn {
  column: Column;
  /** The source name of the new column (same table) it was most likely renamed to. */
  suggestion?: string;
  uses: Array<{ kind: 'dimension' | 'measure'; name: string }>;
}

export interface Reconciled {
  rows: ColumnRow[];
  /** For the author to map to a new column or remove; until then they are not in `rows`. */
  missing: MissingColumn[];
}

const keyOf = (table: string | undefined, sourceName: string) => `${table ?? ''}\u0000${sourceName}`;
const normalized = (s: string) => s.toLowerCase().replace(/[^a-z0-9]/g, '');

/** How alike two names are, from 0 to 1 (1 less the edit distance over the longer length), ignoring case and separators. */
export function nameSimilarity(a: string, b: string): number {
  const x = normalized(a);
  const y = normalized(b);
  if (!x || !y) return 0;
  let prev = Array.from({ length: y.length + 1 }, (_, j) => j);
  for (let i = 1; i <= x.length; i++) {
    const cur = [i];
    for (let j = 1; j <= y.length; j++) cur[j] = Math.min(prev[j]! + 1, cur[j - 1]! + 1, prev[j - 1]! + (x[i - 1] === y[j - 1] ? 0 : 1));
    prev = cur;
  }
  return 1 - prev[y.length]! / Math.max(x.length, y.length);
}

/** Whether a column stored as `stored` can still hold values the source now types as `source`. */
export const canHold = (stored: ColumnType, source: ColumnType) =>
  stored === source ||
  stored === 'STRING' ||
  (stored === 'DECIMAL' && source === 'INTEGER') ||
  ((stored === 'DATE' || stored === 'TIMESTAMP') && (source === 'DATE' || source === 'TIMESTAMP'));

/** A stored column's choices on the source column `c` it now reads. */
function rowFromStored(before: Column, c: Sample['columns'][number], databaseTypes: boolean): ColumnRow {
  // A database reports its real types: when the stored one can no longer hold the values, it follows the source.
  // A file's types are a guess the author may have corrected, so theirs stays.
  const retyped = databaseTypes && !canHold(before.type, c.type);
  return {
    name: before.name,
    ...(c.table ? { table: c.table } : {}),
    sourceName: c.name,
    type: retyped ? c.type : before.type,
    label: before.label ?? '',
    keep: true,
    ...(before.hidden ? { hidden: true } : {}),
    ...(before.description ? { description: before.description } : {}),
    ...(before.format ? { format: before.format } : {}),
    ...(before.synonyms?.length ? { synonyms: [...before.synonyms] } : {}),
    ...(retyped ? { change: 'retyped' as const, was: { type: before.type } } : {}),
  };
}

/** What in the model names column `name`. */
function usesOf(name: string, model?: Model): MissingColumn['uses'] {
  return [
    ...(model?.dimensions ?? []).filter((d) => d.levels.includes(name)).map((d) => ({ kind: 'dimension' as const, name: d.name })),
    ...(model?.measures ?? []).filter((m) => m.column === name).map((m) => ({ kind: 'measure' as const, name: m.name })),
  ];
}

/**
 * The sample's columns against the stored ones, so a changed source keeps the work done on the dataset:
 * a stored column is matched by table and source name and keeps its name (which the model refers to), label,
 * description, format and hidden flag. Columns the source added are offered (kept, marked new). Stored
 * columns the source no longer has come back as `missing`, each with the new column it was most likely renamed
 * to; the author confirms with {@link mapMissing}. `databaseTypes`: the sample's types are the database's
 * own (SQL and tables), so a column whose stored type can't hold the new one is retyped.
 */
export function reconcileColumns(
  sample: Sample,
  existing: Column[] = [],
  model?: Model,
  databaseTypes = false,
  excluded?: Definition['excludedColumns'],
): Reconciled {
  const editing = existing.length > 0;
  // Which source columns the author left out is only known when it was recorded: without it, a column not in the
  // dataset may be one they left out, so it stays out and isn't called new.
  const known = !editing || excluded !== undefined;
  const leftOut = new Set((excluded ?? []).map((e) => keyOf(e.table, e.sourceName)));
  const stored = new Map(existing.map((c) => [keyOf(c.table, c.sourceName ?? c.name), c]));
  const matched = new Set<Column>();
  // Names are unique in a dataset: a new column whose name is taken gets its table's name in front, or a number after.
  const taken = new Set(existing.map((c) => c.name.toLowerCase()));
  const rows = sample.columns.map((c): ColumnRow => {
    const before = stored.get(keyOf(c.table, c.name));
    if (before) {
      matched.add(before);
      return rowFromStored(before, c, databaseTypes);
    }
    let name = c.name;
    if (taken.has(name.toLowerCase()) && c.table) name = `${c.table.slice(c.table.lastIndexOf('.') + 1)}_${c.name}`;
    for (let n = 2; taken.has(name.toLowerCase()); n++) name = `${c.name}_${n}`;
    taken.add(name.toLowerCase());
    const out = !known || leftOut.has(keyOf(c.table, c.name));
    return {
      name,
      ...(c.table ? { table: c.table } : {}),
      sourceName: c.name,
      type: c.type,
      label: '',
      keep: !out,
      unmatched: true,
      ...(editing && known && !out ? { change: 'new' as const } : {}),
    };
  });

  const gone = existing.filter((c) => !matched.has(c));
  // A gone column may have become any column not in the dataset yet, other than one the author left out.
  const free = rows.filter((r) => r.unmatched && !leftOut.has(keyOf(r.table, r.sourceName)));
  const claimed = new Set<ColumnRow>();
  const missing = gone.map((column): MissingColumn => {
    const old = column.sourceName ?? column.name;
    const candidates = free.filter((r) => (r.table ?? '') === (column.table ?? '') && !claimed.has(r));
    // Best: the same name but for case and separators; then a similar name of a type that still fits.
    let best: ColumnRow | undefined;
    let bestScore = 0;
    for (const r of candidates) {
      const score = normalized(r.sourceName) === normalized(old) ? 3 : canHold(column.type, r.type) || canHold(r.type, column.type) ? nameSimilarity(r.sourceName, old) : 0;
      if (score >= 0.5 && score > bestScore) [best, bestScore] = [r, score];
    }
    // Else, when this is the only column of its type gone from its table and one of that type came: that one.
    if (!best) {
      const sameType = candidates.filter((r) => r.type === column.type);
      const goneOfType = gone.filter((g) => (g.table ?? '') === (column.table ?? '') && g.type === column.type);
      if (sameType.length === 1 && goneOfType.length === 1) best = sameType[0];
    }
    if (best) claimed.add(best);
    return { column, ...(best ? { suggestion: best.sourceName } : {}), uses: usesOf(column.name, model) };
  });
  return { rows, missing };
}

/**
 * The rows with the author's choice for a stored column the source no longer has: `target` (the source name of a
 * new column in its table) takes over the stored column, keeping its name, label, description, format, hidden flag
 * and model uses; `null` leaves it out. A choice made before for this column is undone first.
 */
export function mapMissing(rows: ColumnRow[], missing: MissingColumn, target: string | null, databaseTypes = false): ColumnRow[] {
  const undone = rows.map((r) => (r.change === 'renamed' && r.from === missing.column.name && r.fresh ? r.fresh : r));
  if (target === null) return undone;
  const table = missing.column.table ?? '';
  return undone.map((r) => {
    if (!isUnclaimed(r) || r.sourceName !== target || (r.table ?? '') !== table) return r;
    const taken = rowFromStored(missing.column, { name: r.sourceName, type: r.type, ...(r.table ? { table: r.table } : {}) } as Sample['columns'][number], databaseTypes);
    return {
      ...taken,
      change: 'renamed',
      was: { sourceName: missing.column.sourceName ?? missing.column.name, ...(taken.was?.type ? { type: taken.was.type } : {}) },
      from: missing.column.name,
      fresh: r,
    };
  });
}

/** Whether a row is a source column no stored column has: new, or not in the dataset yet. */
export const isUnclaimed = (r: ColumnRow) => !!r.unmatched;

/** The source columns left out, as the definition records them. */
export const excludedFrom = (rows: ColumnRow[]): NonNullable<Definition['excludedColumns']> =>
  rows.filter((r) => !r.keep).map((r) => ({ ...(r.table ? { table: r.table } : {}), sourceName: r.sourceName }));

/** The kept columns, as the definition stores them. */
export function columnsFrom(rows: ColumnRow[]): Column[] {
  return rows
    .filter((r) => r.keep)
    .map((r) => ({
      name: r.name,
      ...(r.table ? { table: r.table } : {}),
      sourceName: r.sourceName,
      type: r.type,
      ...(r.label.trim() ? { label: r.label.trim() } : {}),
      ...(r.description ? { description: r.description } : {}),
      ...(r.format ? { format: r.format } : {}),
      ...(r.synonyms?.some((x) => x.trim()) ? { synonyms: r.synonyms.map((x) => x.trim()).filter(Boolean) } : {}),
      ...(r.hidden ? { hidden: true } : {}),
    }));
}

// ------------------------------------------------------------------------------------------------
// Calculations (CWBA-74)

/** A calculated column: worked out on each row from other columns, as the server checks and translates it. */
export interface CalcColumn {
  name: string;
  label: string;
  expression: string;
  type: ColumnType;
  description: string;
  /** Other names, comma separated as typed. */
  synonyms: string;
  format: string;
}

/** "a, b ,, c" -> ["a", "b", "c"]. */
export const synonymsFrom = (text: string) =>
  text
    .split(',')
    .map((s) => s.trim())
    .filter(Boolean);

/** The names an expression reads: what is in square brackets. */
export const referencesOf = (expression: string) => [...expression.matchAll(/\[([^\]]+)\]/g)].map((m) => m[1]!.trim());

/** The stored calculated columns, for editing. */
export const calcColumnsFrom = (columns: Column[] = []): CalcColumn[] =>
  columns
    .filter((c) => c.expression)
    .map((c) => ({
      name: c.name,
      label: c.label ?? '',
      expression: c.expression!,
      type: c.type,
      description: c.description ?? '',
      synonyms: (c.synonyms ?? []).join(', '),
      format: c.format ?? '',
    }));

/** The calculated columns as the definition stores them; the server places each on the table it reads. */
export const columnsFromCalcs = (calcs: CalcColumn[]): Column[] =>
  calcs.map((c) => ({
    name: c.name.trim(),
    expression: c.expression.trim(),
    type: c.type,
    ...(c.label.trim() ? { label: c.label.trim() } : {}),
    ...(c.description.trim() ? { description: c.description.trim() } : {}),
    ...(synonymsFrom(c.synonyms).length ? { synonyms: synonymsFrom(c.synonyms) } : {}),
    ...(c.format.trim() ? { format: c.format.trim() } : {}),
  }));

/** The calculated columns as columns the model can use: on the table of the columns they read. */
export const calcRows = (calcs: CalcColumn[], rows: ColumnRow[]): ColumnRow[] =>
  calcs
    .filter((c) => c.name.trim())
    .map((c) => {
      const table = rows.find((r) => referencesOf(c.expression).includes(r.name))?.table;
      return { name: c.name.trim(), sourceName: '', type: c.type, label: c.label, keep: true, expression: c.expression, ...(table ? { table } : {}) };
    });

/** What to fix in the calculated columns before going on, by field: `calcs.0.name`, `calcs.0.expression`. */
export function calcProblems(calcs: CalcColumn[], rows: ColumnRow[]): Partial<Record<string, MessageKey>> {
  const p: Partial<Record<string, MessageKey>> = {};
  const taken = new Set(rows.map((r) => r.name.toLowerCase()));
  calcs.forEach((c, i) => {
    const name = c.name.trim();
    if (!/^[A-Za-z_][A-Za-z0-9_]*$/.test(name)) p[`calcs.${i}.name`] = 'datasets.editor.calcs.invalidName';
    else if (taken.has(name.toLowerCase())) p[`calcs.${i}.name`] = 'datasets.editor.problems.duplicateName';
    taken.add(name.toLowerCase());
    if (!c.expression.trim()) p[`calcs.${i}.expression`] = 'datasets.editor.calcs.expressionEmpty';
  });
  return p;
}

/**
 * The server's expression problems (from a preview), by field: `calcs.N.expression` for the Nth calculated column,
 * `measures.N.expression` for the Nth measure. `sourceColumns` is how many source columns come before the calculated
 * ones in the definition.
 */
export function expressionProblems(problems: Array<{ path: string; message: string }>, sourceColumns: number): Record<string, string> {
  const out: Record<string, string> = {};
  for (const p of problems) {
    const column = /^columns\[(\d+)\]\.expression$/.exec(p.path);
    if (column && Number(column[1]) >= sourceColumns) out[`calcs.${Number(column[1]) - sourceColumns}.expression`] = p.message;
    const measure = /^model\.measures\[(\d+)\]\.expression$/.exec(p.path);
    if (measure) out[`measures.${measure[1]}.expression`] = p.message;
  }
  return out;
}

// ------------------------------------------------------------------------------------------------
// The model: what analysis tools slice by (dimensions) and total (measures).

export interface DimensionRow {
  name: string;
  /** Column names, top level first. */
  levels: string[];
  time: boolean;
}

export interface MeasureRow {
  name: string;
  column: string;
  aggregation: Aggregation;
  format: string;
  /** Worked out from the other measures' totals by `expression`, rather than totalling a column. */
  calculated: boolean;
  expression: string;
  description: string;
  /** Other names, comma separated as typed. */
  synonyms: string;
}

/** A measure totalling a column, with nothing else said about it. */
export const measureRow = (name: string, column: string, aggregation: Aggregation, format = ''): MeasureRow => ({
  name,
  column,
  aggregation,
  format,
  calculated: false,
  expression: '',
  description: '',
  synonyms: '',
});

export interface ModelForm {
  dimensions: DimensionRow[];
  measures: MeasureRow[];
}

export const isNumeric = (type: ColumnType) => type === 'INTEGER' || type === 'DECIMAL';
/** A column as people see it: its label, else its name. */
export const columnLabel = (r: ColumnRow) => r.label.trim() || r.name;

/**
 * A first model: numbers are summed measures, everything else (and numbers that identify, such as
 * ORDERNUMBER or YEAR_ID) a dimension, each column one or the other, since dimensions and measures
 * share names. With several tables, measures come from the fact table only.
 */
export function suggestModel(rows: ColumnRow[], fact?: string): ModelForm {
  const kept = rows.filter((r) => r.keep);
  // Numbers that identify rather than count (ORDERNUMBER, CUSTOMER_ID, YEAR_ID…) are for slicing by, not adding up.
  const identifies = (r: ColumnRow) => /(^|_)id$|[a-z]id$|number$|code$|key$|(^|_)no$/i.test(r.sourceName || r.name);
  const measure = (r: ColumnRow) => isNumeric(r.type) && !identifies(r) && (!fact || r.table === fact);
  return {
    dimensions: kept.filter((r) => !measure(r)).map((r) => ({ name: columnLabel(r), levels: [r.name], time: false })),
    measures: kept.filter(measure).map((r) => measureRow(columnLabel(r), r.name, 'SUM')),
  };
}

/** The stored model, for editing; the suggestion when there is none yet. */
export function modelFormFrom(model: Model | undefined, rows: ColumnRow[], fact?: string): ModelForm {
  if (!model || (model.dimensions.length === 0 && model.measures.length === 0)) return suggestModel(rows, fact);
  return keepKeptColumns(
    {
      dimensions: model.dimensions.map((d) => ({ name: d.name, levels: [...d.levels], time: !!d.time })),
      measures: model.measures.map((m) => ({
        ...measureRow(m.name, m.column ?? '', m.aggregation ?? 'SUM', m.format ?? ''),
        calculated: !!m.expression,
        expression: m.expression ?? '',
        description: m.description ?? '',
        synonyms: (m.synonyms ?? []).join(', '),
      })),
    },
    rows,
  );
}

/** The model without what names a column that is no longer kept (a dimension left with no level goes too). */
export function keepKeptColumns(model: ModelForm, rows: ColumnRow[]): ModelForm {
  const kept = new Set(rows.filter((r) => r.keep).map((r) => r.name));
  return {
    dimensions: model.dimensions.flatMap((d) => {
      const levels = d.levels.filter((l) => !l || kept.has(l));
      // Gone only when every column it named is gone; one still being filled in stays.
      return d.levels.some(Boolean) && !levels.some(Boolean) ? [] : [{ ...d, levels }];
    }),
    measures: model.measures.filter((m) => m.calculated || !m.column || kept.has(m.column)),
  };
}

export type ModelProblems = Partial<Record<string, MessageKey>>;

/**
 * What must be fixed before saving, by field: `dimensions.0.name`, `dimensions.0.levels`,
 * `measures.1.column`… Names are required and unique among dimensions and among measures.
 */
export function modelProblems(model: ModelForm, rows: ColumnRow[], fact?: string, joins: JoinRow[] = []): ModelProblems {
  const p: ModelProblems = {};
  const types = new Map(rows.map((r) => [r.name, r.type]));
  const tables = new Map(rows.map((r) => [r.name, r.table]));
  // Dimensions and measures share one set of names, as the server checks.
  const all = [...model.dimensions.map((d) => d.name.trim()), ...model.measures.map((m) => m.name.trim())];
  const seenAt = (i: number) => all.slice(0, i).some((n) => n.toLowerCase() === all[i]!.toLowerCase());
  const dims = model.dimensions.map((d) => d.name.trim());
  model.dimensions.forEach((d, i) => {
    if (!dims[i]) p[`dimensions.${i}.name`] = 'datasets.editor.problems.modelName';
    else if (seenAt(i)) p[`dimensions.${i}.name`] = 'datasets.editor.problems.duplicateName';
    if (!d.levels.some(Boolean)) p[`dimensions.${i}.levels`] = 'datasets.editor.problems.levels';
    else if (fact && !oneBranch(d.levels.filter(Boolean).map((l) => tables.get(l) ?? ''), joins, fact)) {
      p[`dimensions.${i}.levels`] = 'datasets.editor.problems.levelsOneBranch';
    }
  });
  const measures = model.measures.map((m) => m.name.trim());
  model.measures.forEach((m, i) => {
    if (!measures[i]) p[`measures.${i}.name`] = 'datasets.editor.problems.modelName';
    else if (seenAt(dims.length + i)) p[`measures.${i}.name`] = 'datasets.editor.problems.duplicateName';
    if (m.calculated) {
      // The server checks what it reads (CWBA-74); here only that there is something to read.
      if (!m.expression.trim()) p[`measures.${i}.expression`] = 'datasets.editor.calcs.expressionEmpty';
      return;
    }
    if (!m.column) p[`measures.${i}.column`] = 'datasets.editor.problems.measureColumn';
    else if ((m.aggregation === 'SUM' || m.aggregation === 'AVERAGE') && !isNumeric(types.get(m.column) ?? 'STRING')) {
      p[`measures.${i}.column`] = 'datasets.editor.problems.numericAggregation';
    } else if (fact && tables.get(m.column) !== fact) {
      p[`measures.${i}.column`] = 'datasets.editor.problems.measureFact';
    }
  });
  return p;
}

/**
 * Whether a dimension's level tables are one table, or tables joined one after another from the fact table (a
 * snowflake's branch); the fact table itself only alone.
 */
function oneBranch(tables: string[], joins: JoinRow[], fact: string): boolean {
  const distinct = [...new Set(tables)];
  if (distinct.length <= 1) return true;
  if (distinct.includes(fact)) return false;
  const chains = distinct.map((t) => chainTo(t, joins, fact));
  if (chains.some((c) => c === null)) return false;
  const longest = chains.reduce((a, b) => (b!.length > a!.length ? b : a))!;
  return distinct.every((t) => longest.includes(t));
}

/** The model as the definition stores it. */
export function modelFrom(form: ModelForm): Model {
  return {
    dimensions: form.dimensions.map((d) => ({ name: d.name.trim(), levels: d.levels.filter(Boolean), ...(d.time ? { time: true } : {}) })),
    measures: form.measures.map((m) => ({
      name: m.name.trim(),
      // A calculated measure is worked out from the other measures: no column or aggregation of its own (CWBA-74).
      ...(m.calculated ? { expression: m.expression.trim() } : { column: m.column, aggregation: m.aggregation }),
      ...(m.format.trim() ? { format: m.format.trim() } : {}),
      ...(m.description.trim() ? { description: m.description.trim() } : {}),
      ...(synonymsFrom(m.synonyms).length ? { synonyms: synonymsFrom(m.synonyms) } : {}),
    })),
  };
}

// ------------------------------------------------------------------------------------------------
// Joins between several tables (CWBA-73): a star or a snowflake. Each table but the fact table is looked up from one
// other table (the fact table, or a table reached from it), so every table is reached by exactly one chain of joins.

export interface JoinRow {
  /** The table this one is looked up from (the many side). */
  fromTable: string;
  fromColumn: string;
  /** The table looked up (the one side); one row per table but the fact table. */
  toTable: string;
  toColumn: string;
  /** Keep rows that have no match (a left outer join). */
  outer: boolean;
}

/** The columns of each table, from the sample. */
export const tableColumns = (sample: Sample, table: string) => sample.columns.filter((c) => c.table === table).map((c) => c.name);

const keyish = (c: string) => /(id|number|code|key|no)$/i.test(c);

/**
 * A first guess: the first table is the fact table. Each other table, in order, is looked up from a table already
 * placed (the fact table first) on a column both have, preferring ones that look like keys: …ID, …NUMBER, …CODE, …KEY.
 */
export function suggestJoins(tables: string[], sample: Sample): JoinRow[] {
  const [fact, ...others] = tables;
  if (!fact) return [];
  const placed = [fact];
  return others.map((t) => {
    const mine = tableColumns(sample, t);
    const shared = (from: string) => tableColumns(sample, from).filter((c) => mine.includes(c));
    const from = placed.find((x) => shared(x).some(keyish)) ?? placed.find((x) => shared(x).length > 0) ?? fact;
    const column = shared(from).find(keyish) ?? shared(from)[0] ?? '';
    placed.push(t);
    return { fromTable: from, fromColumn: column, toTable: t, toColumn: column, outer: false };
  });
}

/** Stored relationships from their many side. */
const fromManySide = (relationships: Relationship[] | undefined): JoinRow[] =>
  (relationships ?? []).map((r) =>
    r.cardinality === 'ONE_TO_MANY'
      ? { fromTable: r.toTable, fromColumn: r.toColumn, toTable: r.fromTable, toColumn: r.fromColumn, outer: r.joinType === 'LEFT_OUTER' }
      : { fromTable: r.fromTable, fromColumn: r.fromColumn, toTable: r.toTable, toColumn: r.toColumn, outer: r.joinType === 'LEFT_OUTER' },
  );

/**
 * One join per table but the fact table: the stored ones (read from the many side), else the guess. The fact table is
 * the one the stored joins start from and never look up, else the first table.
 */
export function joinRowsFrom(relationships: Relationship[] | undefined, tables: string[], sample: Sample): JoinRow[] {
  const stored = fromManySide(relationships).filter((j) => tables.includes(j.fromTable) && tables.includes(j.toTable));
  const looked = new Set(stored.map((j) => j.toTable));
  const fact = stored.map((j) => j.fromTable).find((t) => !looked.has(t)) ?? tables[0];
  return fact ? joinsWithFact(fact, tables, sample, stored) : [];
}

/** The joins with `fact` as the fact table: each other table keeps its join where it has one, else gets the guess. */
export function joinsWithFact(fact: string, tables: string[], sample: Sample, current: JoinRow[] = []): JoinRow[] {
  return suggestJoins([fact, ...tables.filter((t) => t !== fact)], sample).map(
    (guess) => current.find((j) => j.toTable === guess.toTable && j.fromTable !== j.toTable && tables.includes(j.fromTable)) ?? guess,
  );
}

/** The fact table: the one table nothing looks up (with the tables), else where the first join starts. */
export function factTable(joins: JoinRow[], tables?: string[]): string | undefined {
  const looked = new Set(joins.map((j) => j.toTable));
  const starts = new Set(joins.map((j) => j.fromTable).filter(Boolean));
  // A table nothing looks up but some join starts from; a table with no join yet only when there is none (CWBA-191).
  return (
    tables?.find((t) => !looked.has(t) && starts.has(t)) ??
    tables?.find((t) => !looked.has(t)) ??
    joins.map((j) => j.fromTable).find((t) => !looked.has(t)) ??
    (joins[0]?.fromTable || undefined)
  );
}

/** The tables from the fact table to `table`, by the table each is looked up from; null when they go round in a circle. */
export function chainTo(table: string, joins: JoinRow[], fact: string | undefined): string[] | null {
  const chain = [table];
  for (let t = table; t !== fact; ) {
    const j = joins.find((x) => x.toTable === t);
    if (!j) return chain;
    if (chain.includes(j.fromTable)) return null;
    chain.unshift(j.fromTable);
    t = j.fromTable;
  }
  return chain;
}

/** Words SQL reserves: the server refuses them as table aliases (CWBA-193). */
const SQL_RESERVED = new Set(
  (
    'ALL ALTER AND ANY ARRAY AS ASC BETWEEN BIGINT BINARY BOOLEAN BOTH BY CALL CASE CAST CHAR CHARACTER CHECK COLUMN CONSTRAINT ' +
    'CREATE CROSS CUBE CURRENT CURRENT_DATE CURRENT_TIME CURRENT_TIMESTAMP CURRENT_USER DATE DAY DEC DECIMAL DEFAULT DELETE ' +
    'DESC DISTINCT DOUBLE DROP ELSE END EXCEPT EXISTS FALSE FETCH FILTER FLOAT FOR FOREIGN FROM FULL FUNCTION GRANT GROUP ' +
    'GROUPING HAVING HOUR IF IN INNER INSERT INT INTEGER INTERSECT INTERVAL INTO IS JOIN KEY LEADING LEFT LIKE LIMIT LOCAL ' +
    'MERGE MINUS MINUTE MONTH NATURAL NOT NULL NUMERIC OF OFFSET ON OR ORDER OUTER OVER PARTITION PRIMARY RANGE REFERENCES ' +
    'RIGHT ROLLUP ROW ROWNUM ROWS SECOND SELECT SET SMALLINT SOME TABLE THEN TIME TIMESTAMP TO TOP TRAILING TRUE UNION UNIQUE ' +
    'UNKNOWN UPDATE USER USING VALUE VALUES VARCHAR WHEN WHERE WINDOW WITH YEAR'
  ).split(' '),
);
const bare = (t: string) => t.slice(t.lastIndexOf('.') + 1).toLowerCase();

/**
 * Why `name` can't be a new alias, or null (CWBA-192): a plain name, not a word SQL reserves, and not the name of a
 * table or alias already chosen, with or without its schema, in any case.
 */
export function aliasNameProblem(name: string, chosen: string[]): MessageKey | null {
  if (!/^[A-Za-z_][A-Za-z0-9_]*$/.test(name)) return 'datasets.editor.aliases.invalidName';
  if (SQL_RESERVED.has(name.toUpperCase())) return 'datasets.editor.aliases.reservedName';
  if (chosen.some((x) => x.toLowerCase() === name.toLowerCase() || bare(x) === name.toLowerCase())) return 'datasets.editor.aliases.takenName';
  return null;
}

/** The alias a real table would be confused with when chosen: one named like it, with or without its schema. */
export function aliasNamed(table: string, aliases: Record<string, string>): string | undefined {
  return Object.keys(aliases).find((a) => a.toLowerCase() === table.toLowerCase() || a.toLowerCase() === bare(table));
}

/** A problem with a field: a message, with the values it names. */
export type FieldProblem = MessageKey | { key: MessageKey; values: Record<string, string> };
export type JoinProblems = Partial<Record<string, FieldProblem>>;

/**
 * What stops the joins forming one tree from the fact table, by field: `joins.0.fromColumn`…, `joins.0.fromTable` for
 * a table looked up from itself or round in a circle (naming the tables), `joins` for a table left out.
 */
export function joinProblems(joins: JoinRow[], tables: string[]): JoinProblems {
  const p: JoinProblems = {};
  const fact = factTable(joins, tables);
  const seen = new Set<string>();
  const short = (t: string) => t.slice(t.lastIndexOf('.') + 1);
  joins.forEach((j, i) => {
    if (!j.fromColumn) p[`joins.${i}.fromColumn`] = 'datasets.editor.problems.joinColumn';
    if (!j.toColumn) p[`joins.${i}.toColumn`] = 'datasets.editor.problems.joinColumn';
    if (!j.toTable || j.toTable === fact || seen.has(j.toTable)) p[`joins.${i}.toTable`] = 'datasets.editor.problems.joinOnce';
    else if (!tables.includes(j.fromTable) || j.fromTable === j.toTable) p[`joins.${i}.fromTable`] = 'datasets.editor.problems.joinFrom';
    else if (chainTo(j.toTable, joins, fact) === null) {
      // Walk back from this table (each looked up from one other) until a table repeats (CWBA-190).
      const path = [j.toTable];
      for (let t = j.fromTable; !path.includes(t); t = joins.find((x) => x.toTable === t)?.fromTable ?? t) path.push(t);
      const repeated = joins.find((x) => x.toTable === path[path.length - 1])?.fromTable ?? path[path.length - 1]!;
      if (repeated === j.toTable) {
        // In the circle: name it as the joins read, from this table round to it again.
        const loop = [j.toTable, ...path.slice(1).reverse(), j.toTable];
        p[`joins.${i}.fromTable`] = { key: 'datasets.editor.problems.joinCircular', values: { tables: loop.map(short).join(' \u2192 ') } };
      } else {
        // Hangs off a circle: it can't be reached from the fact table, but it isn't part of the circle.
        p[`joins.${i}.fromTable`] = { key: 'datasets.editor.problems.joinAfterCircle', values: { table: short(repeated) } };
      }
    }
    seen.add(j.toTable);
  });
  if (tables.some((t) => t !== fact && !seen.has(t))) p.joins = 'datasets.editor.problems.joinMissing';
  return p;
}

/** The text of a problem. */
export const problemText = (p: FieldProblem) => (typeof p === 'string' ? t(p) : t(p.key, p.values));

/** The joins as the definition stores them. */
export const relationshipsFrom = (joins: JoinRow[]): Relationship[] =>
  joins.map((j) => ({
    fromTable: j.fromTable,
    fromColumn: j.fromColumn,
    toTable: j.toTable,
    toColumn: j.toColumn,
    joinType: j.outer ? 'LEFT_OUTER' : 'INNER',
    cardinality: 'MANY_TO_ONE',
  }));

// ------------------------------------------------------------------------------------------------
// Row security (CWBA-75)

/** A row rule as the editor holds it. */
export interface RuleRow {
  /** Whom it grants rows: a role, a user, or (for a rule by user attribute) everyone. */
  who: 'ROLE' | 'USER' | 'EVERYONE';
  name: string;
  /** Which rows: those whose column is one of the values, or equals the user's attribute, or all. */
  rows: 'VALUES' | 'ATTRIBUTE' | 'ALL';
  column: string;
  /** Comma separated, as typed. */
  values: string;
  attribute: string;
}

export const ruleRowsFrom = (rules: RowRule[] = []): RuleRow[] =>
  rules.map((r) => ({
    who: r.role ? 'ROLE' : r.user ? 'USER' : 'EVERYONE',
    name: r.role ?? r.user ?? '',
    rows: r.allRows ? 'ALL' : r.attribute ? 'ATTRIBUTE' : 'VALUES',
    column: r.column ?? '',
    values: (r.values ?? []).join(', '),
    attribute: r.attribute ?? '',
  }));

/** The rules as the definition stores them; undefined when there are none. */
export function securityFrom(rows: RuleRow[]): Definition['security'] {
  if (rows.length === 0) return undefined;
  return {
    rules: rows.map((r) => ({
      ...(r.who === 'ROLE' ? { role: r.name.trim() } : r.who === 'USER' ? { user: r.name.trim() } : {}),
      ...(r.rows === 'ALL'
        ? { allRows: true }
        : { column: r.column, ...(r.rows === 'ATTRIBUTE' ? { attribute: r.attribute.trim() } : { values: synonymsFrom(r.values) }) }),
    })),
  };
}

/** What to fix in the rules, by field: `rules.0.name`, `rules.0.column`, `rules.0.values`, `rules.0.attribute`. */
export function ruleProblems(rules: RuleRow[], rows: ColumnRow[]): Partial<Record<string, MessageKey>> {
  const p: Partial<Record<string, MessageKey>> = {};
  const columns = new Set(rows.filter((r) => !r.expression).map((r) => r.name));
  rules.forEach((r, i) => {
    if (r.who !== 'EVERYONE' && !r.name.trim()) p[`rules.${i}.name`] = 'datasets.editor.security.nameNeeded';
    if (r.who === 'EVERYONE' && r.rows !== 'ATTRIBUTE') p[`rules.${i}.name`] = 'datasets.editor.security.everyoneByAttribute';
    if (r.rows === 'ALL') return;
    if (!columns.has(r.column)) p[`rules.${i}.column`] = 'datasets.editor.security.columnNeeded';
    if (r.rows === 'VALUES' && synonymsFrom(r.values).length === 0) p[`rules.${i}.values`] = 'datasets.editor.security.valuesNeeded';
    if (r.rows === 'ATTRIBUTE' && !/^[A-Za-z_][A-Za-z0-9_.-]*$/.test(r.attribute.trim())) p[`rules.${i}.attribute`] = 'datasets.editor.security.attributeNeeded';
  });
  return p;
}

/** What accepting an assistant suggestion changes in the editor (CWBA-79). */
export interface Editable {
  rows: ColumnRow[];
  model: ModelForm;
  joins: JoinRow[];
}

const text = (v: unknown) => (typeof v === 'string' ? v : '');
const record = (v: unknown): Record<string, unknown> => (v && typeof v === 'object' && !Array.isArray(v) ? (v as Record<string, unknown>) : {});

/**
 * Accepts one of the modeling assistant's suggestions: a column's type, a measure, a dimension, a description or a join.
 * Returns the editor's state unchanged when the suggestion no longer fits it (its column is gone, its name is taken).
 */
export function acceptSuggestion(s: Suggestion, state: Editable): Editable {
  const c = s.change;
  switch (s.kind) {
    case 'TYPE': {
      const type = text(c.type) as ColumnType;
      if (!COLUMN_TYPES.includes(type)) return state;
      return { ...state, rows: state.rows.map((r) => (r.name === c.column ? { ...r, type } : r)) };
    }
    case 'MEASURE': {
      const m = record(c.measure);
      const name = text(m.name).trim();
      const column = text(m.column);
      const aggregation = (AGGREGATIONS as readonly string[]).includes(text(m.aggregation)) ? (text(m.aggregation) as Aggregation) : 'SUM';
      if (!name || !state.rows.some((r) => r.name === column) || state.model.measures.some((x) => x.name.toLowerCase() === name.toLowerCase())) return state;
      return { ...state, model: { ...state.model, measures: [...state.model.measures, measureRow(name, column, aggregation, text(m.format))] } };
    }
    case 'HIERARCHY': {
      const d = record(c.dimension);
      const name = text(d.name).trim();
      const levels = Array.isArray(d.levels) ? d.levels.map(text).filter((l) => state.rows.some((r) => r.name === l)) : [];
      if (!name || levels.length === 0 || state.model.dimensions.some((x) => x.name.toLowerCase() === name.toLowerCase())) return state;
      // A column is a level of one dimension: one-level dimensions the new one takes columns from go.
      const dimensions = state.model.dimensions.filter((x) => !(x.levels.length === 1 && levels.includes(x.levels[0]!)));
      return { ...state, model: { ...state.model, dimensions: [...dimensions, { name, levels, time: d.time === true }] } };
    }
    case 'DESCRIPTION': {
      const description = text(c.description).trim();
      if (typeof c.measure === 'string') {
        return { ...state, model: { ...state.model, measures: state.model.measures.map((m) => (m.name === c.measure ? { ...m, description } : m)) } };
      }
      return { ...state, rows: state.rows.map((r) => (r.name === c.column ? { ...r, description } : r)) };
    }
    case 'JOIN': {
      const r = record(c.relationship);
      const join: JoinRow = { fromTable: text(r.fromTable), fromColumn: text(r.fromColumn), toTable: text(r.toTable), toColumn: text(r.toColumn), outer: r.joinType === 'LEFT_OUTER' };
      // One join per looked-up table: the suggestion replaces a join to the same table.
      return { ...state, joins: [...state.joins.filter((j) => j.toTable !== join.toTable), join] };
    }
  }
}

/**
 * An example expression from the dataset's own columns (CWBA-785 D5): two number columns multiplied, else one column
 * in brackets; none yet, a neutral one.
 */
export function exampleExpression(columns: readonly ColumnRow[]): string {
  const kept = columns.filter((c) => c.keep && !c.expression);
  const numbers = kept.filter((c) => c.type === 'INTEGER' || c.type === 'DECIMAL');
  if (numbers.length >= 2) return `[${numbers[0]!.name}] * [${numbers[1]!.name}]`;
  if (numbers.length === 1) return `[${numbers[0]!.name}] * 2`;
  if (kept.length > 0) return `[${kept[0]!.name}]`;
  return '[QUANTITY] * [PRICE]';
}

/** Year-month values such as 2026-01 (CWBA-785 D5): the server reads dates as a whole day, so they stay text. */
const YEAR_MONTH = /^\d{4}-(0[1-9]|1[0-2])$/;
export const isYearMonth = (p: ColumnProfile | undefined) =>
  !!p && p.values > p.empty && YEAR_MONTH.test(String(p.min ?? '')) && YEAR_MONTH.test(String(p.max ?? ''));
