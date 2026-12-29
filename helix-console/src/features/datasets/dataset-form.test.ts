/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { beforeAll, describe, expect, it } from 'vitest';
import {
  exampleExpression,
  isYearMonth,
  ruleProblems,
  ruleRowsFrom,
  securityFrom,
  calcColumnsFrom,
  calcProblems,
  calcRows,
  columnsFromCalcs,
  expressionProblems,
  measureRow,
  aliasNamed,
  aliasNameProblem,
  columnRowsFrom,
  columnsFrom,
  definitionFrom,
  emptyForm,
  excludedFrom,
  factTable,
  formFrom,
  chainTo,
  joinProblems,
  problemText,
  joinRowsFrom,
  joinsWithFact,
  keepKeptColumns,
  mapMissing,
  modelFormFrom,
  modelFrom,
  modelProblems,
  problems,
  reconcileColumns,
  relationshipsFrom,
  suggestJoins,
  suggestModel,
  type ColumnRow,
  type JoinRow,
  acceptSuggestion,
  type Editable,
} from './dataset-form';
import type { Definition, Sample, Suggestion } from '../../api/datasets';
import { loadTexts } from '../../i18n';

// The area's route loads these.
beforeAll(() => loadTexts('datasets'));

const sample: Sample = {
  columns: [
    { name: 'ID', type: 'INTEGER', table: 'ORDERS' },
    { name: 'AMOUNT', type: 'DECIMAL', table: 'ORDERS' },
    { name: 'NOTE', type: 'STRING', table: 'ORDERS' },
  ],
  rows: [],
  truncated: false,
};

describe('dataset form', () => {
  it("takes an empty folder of a cloud connection as its root (CWBA-515)", () => {
    const form = { ...emptyForm(), name: 'x', sourceType: 'FILE' as const, origin: 'CLOUD' as const, remoteConnection: 'Sales lake', remoteFolder: '  ' };
    expect(problems(form, false)).toEqual({});
    expect(definitionFrom(form).source?.file?.remote).toMatchObject({ connection: 'Sales lake', folder: '' });
  });

  it('says what each kind of source still needs', () => {
    expect(problems(emptyForm(), false)).toEqual({ name: 'datasets.editor.problems.name', file: 'datasets.editor.problems.file' });
    expect(problems({ ...emptyForm(), name: 'x' }, true)).toEqual({});
    expect(problems({ ...emptyForm(), name: 'x', sourceType: 'SQL', sql: ' ' }, false)).toEqual({
      connection: 'datasets.editor.problems.connection',
      sql: 'datasets.editor.problems.sql',
    });
    expect(problems({ ...emptyForm(), name: 'x', sourceType: 'TABLES', connection: 'c', tables: ' , ' }, false)).toEqual({
      tables: 'datasets.editor.problems.tables',
    });
  });

  it('builds the source and keeps what this console does not edit', () => {
    const base: Definition = {
      schemaVersion: 1,
      id: 'orders',
      name: 'Old',
      description: 'gone',
      owner: 'suzy',
      model: { dimensions: [], measures: [{ name: 'Revenue', column: 'revenue' }] },
      source: { type: 'FILE', connection: 'Hibernate', file: { path: 'a.csv', stagingTable: 'DS_A_1' } },
    };
    const sql = definitionFrom({ ...emptyForm(), name: ' Orders ', sourceType: 'SQL', connection: 'SampleData', sql: ' SELECT 1 ' }, base);
    expect(sql).toMatchObject({ id: 'orders', owner: 'suzy', name: 'Orders', model: { dimensions: [], measures: [{ name: 'Revenue', column: 'revenue' }] } });
    expect(sql.description).toBeUndefined();
    expect(sql.source).toEqual({ type: 'SQL', connection: 'SampleData', sql: 'SELECT 1' });

    const tables = definitionFrom({ ...emptyForm(), name: 'T', sourceType: 'TABLES', connection: 'c', tables: 'a, sales.b ,' });
    expect(tables.source).toEqual({ type: 'TABLES', connection: 'c', tables: ['a', 'sales.b'] });
  });

  it('keeps a file’s staging table only while it is the same file', () => {
    const base: Definition = { name: 'A', source: { type: 'FILE', connection: 'Hibernate', file: { path: 'a.csv', stagingTable: 'DS_A_1' } } };
    const form = { ...formFrom(base), delimiter: ';' };
    expect(definitionFrom(form, base).source).toEqual({
      type: 'FILE',
      connection: 'Hibernate',
      file: { format: 'CSV', path: 'a.csv', headerRow: true, delimiter: ';', stagingTable: 'DS_A_1' },
    });
    expect(definitionFrom({ ...form, filePath: 'b.csv' }, base).source).toEqual({
      type: 'FILE',
      file: { format: 'CSV', path: 'b.csv', headerRow: true, delimiter: ';' },
    });
  });

  it('keeps what the server recorded about a loaded file while it is the same file (CWBA-1003)', () => {
    // the impact check and publishing read the staged columns; a draft without them answered 422 and skipped the check
    const stagedColumns = [{ name: 'REGION', column: 'REGION', type: 'STRING' }];
    const appended = [{ path: 'a-2.csv', originalName: 'a (2).csv' }];
    const base = { name: 'A', source: { type: 'FILE', connection: 'Hibernate', file: { path: 'a.csv', stagingTable: 'DS_A_1', stagedColumns, appended } } } as unknown as Definition;
    const file = definitionFrom(formFrom(base), base).source?.file as Record<string, unknown>;
    expect(file.stagedColumns).toEqual(stagedColumns);
    expect(file.appended).toEqual(appended);
    const other = definitionFrom({ ...formFrom(base), filePath: 'b.csv' }, base).source?.file as Record<string, unknown>;
    expect([other.stagedColumns, other.appended]).toEqual([undefined, undefined]);
  });

  it('reads an existing definition back into the form', () => {
    expect(formFrom({ name: 'Q', source: { type: 'TABLES', connection: 'c', tables: ['a', 'b'] } })).toMatchObject({
      sourceType: 'TABLES',
      connection: 'c',
      tables: 'a, b',
    });
  });

  it('keeps every column of a new source, and earlier choices for a source seen before', () => {
    expect(columnRowsFrom(sample).every((r) => r.keep)).toBe(true);

    const rows = columnRowsFrom(sample, [{ name: 'ID', table: 'ORDERS', sourceName: 'ID', type: 'STRING', label: 'Order' }]);
    expect(rows.map((r) => [r.sourceName, r.keep, r.type, r.label])).toEqual([
      ['ID', true, 'STRING', 'Order'],
      ['AMOUNT', false, 'DECIMAL', ''],
      ['NOTE', false, 'STRING', ''],
    ]);
    expect(columnsFrom(rows)).toEqual([{ name: 'ID', table: 'ORDERS', sourceName: 'ID', type: 'STRING', label: 'Order' }]);
  });

  describe('a changed source (safe edit)', () => {
    const sql = (...columns: Array<[string, Sample['columns'][number]['type']]>): Sample => ({ columns: columns.map(([name, type]) => ({ name, type })), rows: [], truncated: false });
    const stored = [
      { name: 'Region', sourceName: 'REGION', type: 'STRING' as const, label: 'Sales region', description: 'Where it was sold', hidden: false },
      { name: 'AMOUNT', sourceName: 'AMOUNT', type: 'DECIMAL' as const, label: 'Amount', format: '#,##0.00' },
      { name: 'CUST_ID', sourceName: 'CUST_ID', type: 'INTEGER' as const, hidden: true },
    ];
    const model = {
      dimensions: [{ name: 'Region', levels: ['Region'] }],
      measures: [{ name: 'Sales', column: 'AMOUNT', aggregation: 'SUM' as const, format: '$#,##0' }],
    };

    it('keeps every customization when a column is added, and offers the new column', () => {
      const r = reconcileColumns(sql(['REGION', 'STRING'], ['AMOUNT', 'DECIMAL'], ['CUST_ID', 'INTEGER'], ['QUANTITY', 'INTEGER']), stored, model, true, []);
      expect(r.missing).toEqual([]);
      expect(columnsFrom(r.rows.filter((row) => row.sourceName !== 'QUANTITY'))).toEqual([
        { name: 'Region', sourceName: 'REGION', type: 'STRING', label: 'Sales region', description: 'Where it was sold' },
        { name: 'AMOUNT', sourceName: 'AMOUNT', type: 'DECIMAL', label: 'Amount', format: '#,##0.00' },
        { name: 'CUST_ID', sourceName: 'CUST_ID', type: 'INTEGER', hidden: true },
      ]);
      expect(r.rows.find((row) => row.sourceName === 'QUANTITY')).toMatchObject({ keep: true, change: 'new', type: 'INTEGER' });
      // Nothing the model names went away, so the stored model comes back whole.
      expect(modelFrom(modelFormFrom(model, r.rows))).toEqual(model);
    });

    it("doesn't call a column the author left out new, nor bring it back", () => {
      const r = reconcileColumns(sql(['REGION', 'STRING'], ['AMOUNT', 'DECIMAL'], ['CUST_ID', 'INTEGER'], ['NOTE', 'STRING']), stored, model, true, [
        { sourceName: 'NOTE' },
      ]);
      expect(r.rows.find((row) => row.sourceName === 'NOTE')).toMatchObject({ keep: false });
      expect(r.rows.find((row) => row.sourceName === 'NOTE')!.change).toBeUndefined();
      expect(excludedFrom(r.rows)).toEqual([{ sourceName: 'NOTE' }]);
    });

    it('leaves columns out, unmarked, for a dataset saved before left-out columns were recorded', () => {
      const r = reconcileColumns(sql(['REGION', 'STRING'], ['AMOUNT', 'DECIMAL'], ['CUST_ID', 'INTEGER'], ['QUANTITY', 'INTEGER']), stored, model, true);
      expect(r.rows.find((row) => row.sourceName === 'QUANTITY')).toMatchObject({ keep: false });
      expect(r.rows.find((row) => row.sourceName === 'QUANTITY')!.change).toBeUndefined();
    });

    it('asks about a column the source renamed, and carries everything over once the author confirms', () => {
      const r = reconcileColumns(sql(['REGION', 'STRING'], ['SALES_AMOUNT', 'DECIMAL'], ['CUST_ID', 'INTEGER']), stored, model, true, []);
      // Not applied on its own: AMOUNT is missing until the author chooses, with the likely rename suggested.
      expect(r.missing).toEqual([{ column: stored[1], suggestion: 'SALES_AMOUNT', uses: [{ kind: 'measure', name: 'Sales' }] }]);
      expect(r.rows.map((row) => row.name)).toEqual(['Region', 'SALES_AMOUNT', 'CUST_ID']);

      const confirmed = mapMissing(r.rows, r.missing[0]!, 'SALES_AMOUNT', true);
      expect(confirmed[1]).toMatchObject({ name: 'AMOUNT', sourceName: 'SALES_AMOUNT', label: 'Amount', format: '#,##0.00', change: 'renamed', was: { sourceName: 'AMOUNT' } });
      expect(columnsFrom(confirmed)[1]).toEqual({ name: 'AMOUNT', sourceName: 'SALES_AMOUNT', type: 'DECIMAL', label: 'Amount', format: '#,##0.00' });
      // The measure still names AMOUNT, which still exists: it survives.
      expect(modelFrom(modelFormFrom(model, confirmed))).toEqual(model);

      // Changing one's mind puts the new column back as it came.
      const undone = mapMissing(confirmed, r.missing[0]!, null, true);
      expect(undone[1]).toMatchObject({ name: 'SALES_AMOUNT', sourceName: 'SALES_AMOUNT', change: 'new', label: '' });
    });

    it('suggests the same name in another case or spelling, and the only column of the same type', () => {
      const cased = reconcileColumns(sql(['region', 'STRING'], ['AMOUNT', 'DECIMAL'], ['CUST_ID', 'INTEGER']), stored, model, true, []);
      expect(cased.missing.map((m) => [m.column.name, m.suggestion])).toEqual([['Region', 'region']]);
      const byType = reconcileColumns(sql(['REGION', 'STRING'], ['TOTAL', 'DECIMAL'], ['CUST_ID', 'INTEGER'], ['LABEL', 'STRING']), stored, model, true, []);
      expect(byType.missing.map((m) => [m.column.name, m.suggestion])).toEqual([['AMOUNT', 'TOTAL']]);
      // A column of a type that can't hold it is never suggested.
      const wrongType = reconcileColumns(sql(['REGION', 'STRING'], ['AMOUNTS', 'BOOLEAN'], ['CUST_ID', 'INTEGER']), stored, model, true, []);
      expect(wrongType.missing[0]!.suggestion).toBeUndefined();
    });

    it('lists what a removed column was used for, and drops only that from the model', () => {
      const r = reconcileColumns(sql(['AMOUNT', 'DECIMAL'], ['CUST_ID', 'INTEGER']), stored, model, true, []);
      expect(r.missing).toEqual([{ column: stored[0], uses: [{ kind: 'dimension', name: 'Region' }] }]);
      const removed = mapMissing(r.rows, r.missing[0]!, null, true);
      expect(modelFrom(modelFormFrom(model, removed))).toEqual({ dimensions: [], measures: model.measures });
    });

    it('retypes a database column only when its stored type can no longer hold the values', () => {
      const r = reconcileColumns(sql(['REGION', 'STRING'], ['AMOUNT', 'STRING'], ['CUST_ID', 'DECIMAL']), stored, model, true, []);
      expect(r.rows[1]).toMatchObject({ type: 'STRING', change: 'retyped', was: { type: 'DECIMAL' }, label: 'Amount', format: '#,##0.00' });
      expect(r.rows[2]).toMatchObject({ type: 'DECIMAL', change: 'retyped', was: { type: 'INTEGER' } });
      // Widened the other way round, the stored type still holds it: kept, nothing to report.
      const widened = reconcileColumns(sql(['REGION', 'STRING'], ['AMOUNT', 'INTEGER'], ['CUST_ID', 'INTEGER']), stored, model, true, []);
      expect(widened.rows[1]).toMatchObject({ type: 'DECIMAL' });
      expect(widened.rows[1]!.change).toBeUndefined();
      // A file's types are guesses the author may have corrected: theirs stays.
      const file = reconcileColumns(sql(['REGION', 'STRING'], ['AMOUNT', 'STRING'], ['CUST_ID', 'INTEGER']), stored, model, false, []);
      expect(file.rows[1]).toMatchObject({ type: 'DECIMAL' });
      expect(file.rows[1]!.change).toBeUndefined();
      // A measure that sums a column now text is caught by the model step.
      expect(modelProblems(modelFormFrom(model, r.rows), r.rows)).toHaveProperty(['measures.0.column'], 'datasets.editor.problems.numericAggregation');
    });

    it('matches columns per table, and renames only within a table', () => {
      const two = [
        { name: 'ID', table: 'ORDERS', sourceName: 'ID', type: 'INTEGER' as const },
        { name: 'CUSTOMERS_ID', table: 'CUSTOMERS', sourceName: 'ID', type: 'INTEGER' as const, label: 'Customer' },
      ];
      const s: Sample = {
        columns: [
          { name: 'ID', type: 'INTEGER', table: 'ORDERS' },
          { name: 'CUSTOMER_ID', type: 'INTEGER', table: 'CUSTOMERS' },
        ],
        rows: [],
        truncated: false,
      };
      const r = reconcileColumns(s, two, undefined, true, []);
      expect(r.missing).toMatchObject([{ column: two[1], suggestion: 'CUSTOMER_ID' }]);
      expect(mapMissing(r.rows, r.missing[0]!, 'CUSTOMER_ID', true)[1]).toMatchObject({ name: 'CUSTOMERS_ID', table: 'CUSTOMERS', label: 'Customer' });
    });
  });

  describe('the model', () => {
    const row = (name: string, type: ColumnRow['type'], keep = true, label = ''): ColumnRow => ({ name, sourceName: name, type, label, keep });
    const rows = [row('region', 'STRING'), row('units', 'INTEGER'), row('revenue', 'DECIMAL', true, 'Revenue'), row('note', 'STRING', false)];

    it('makes numbers that identify rows dimensions, not totals', () => {
      const ids = [row('ORDERNUMBER', 'INTEGER'), row('YEAR_ID', 'INTEGER'), row('custid', 'INTEGER'), row('QUANTITYORDERED', 'INTEGER'), row('PRICE', 'DECIMAL')];
      const m = suggestModel(ids);
      expect(m.measures.map((x) => x.column)).toEqual(['QUANTITYORDERED', 'PRICE']);
      expect(m.dimensions.map((x) => x.levels[0])).toEqual(['ORDERNUMBER', 'YEAR_ID', 'custid']);
    });

    it('suggests numbers as summed measures and everything else as a dimension', () => {
      expect(suggestModel(rows)).toEqual({
        dimensions: [{ name: 'region', levels: ['region'], time: false }],
        measures: [
          { name: 'units', column: 'units', aggregation: 'SUM', format: '', calculated: false, expression: '', description: '', synonyms: '' },
          { name: 'Revenue', column: 'revenue', aggregation: 'SUM', format: '', calculated: false, expression: '', description: '', synonyms: '' },
        ],
      });
    });

    it('edits a stored model, or starts from the suggestion when there is none', () => {
      expect(modelFormFrom(undefined, rows)).toEqual(suggestModel(rows));
      expect(modelFormFrom({ dimensions: [], measures: [] }, rows)).toEqual(suggestModel(rows));
      const stored = { dimensions: [{ name: 'Where', levels: ['region'], time: true }], measures: [{ name: 'Avg', column: 'revenue', aggregation: 'AVERAGE' as const, format: '0.0' }] };
      expect(modelFormFrom(stored, rows)).toEqual({
        dimensions: [{ name: 'Where', levels: ['region'], time: true }],
        measures: [{ name: 'Avg', column: 'revenue', aggregation: 'AVERAGE', format: '0.0', calculated: false, expression: '', description: '', synonyms: '' }],
      });
      expect(modelFrom(modelFormFrom(stored, rows))).toEqual(stored);
    });

    it('drops what names a column that is no longer kept', () => {
      const model = {
        dimensions: [
          { name: 'Where', levels: ['region', 'note'], time: false },
          { name: 'Notes', levels: ['note'], time: false },
          { name: 'New', levels: [''], time: false },
        ],
        measures: [
          { name: 'N', column: 'note', aggregation: 'COUNT' as const, format: '', calculated: false, expression: '', description: '', synonyms: '' },
          { name: 'U', column: 'units', aggregation: 'SUM' as const, format: '', calculated: false, expression: '', description: '', synonyms: '' },
        ],
      };
      expect(keepKeptColumns(model, rows)).toEqual({
        dimensions: [
          { name: 'Where', levels: ['region'], time: false },
          { name: 'New', levels: [''], time: false },
        ],
        measures: [{ name: 'U', column: 'units', aggregation: 'SUM', format: '', calculated: false, expression: '', description: '', synonyms: '' }],
      });
    });

    it('wants names, unique ones, levels, and numbers for sums and averages', () => {
      expect(modelProblems(suggestModel(rows), rows)).toEqual({});
      expect(
        modelProblems(
          {
            dimensions: [
              { name: ' ', levels: ['region'], time: false },
              { name: 'Region', levels: [''], time: false },
              { name: 'region ', levels: ['units'], time: false },
            ],
            measures: [
              { name: 'Count', column: 'region', aggregation: 'COUNT', format: '', calculated: false, expression: '', description: '', synonyms: '' },
              { name: 'Sum', column: 'region', aggregation: 'SUM', format: '', calculated: false, expression: '', description: '', synonyms: '' },
              { name: 'count', column: '', aggregation: 'SUM', format: '', calculated: false, expression: '', description: '', synonyms: '' },
              { name: 'REGION', column: 'units', aggregation: 'SUM', format: '', calculated: false, expression: '', description: '', synonyms: '' },
            ],
          },
          rows,
        ),
      ).toEqual({
        'dimensions.0.name': 'datasets.editor.problems.modelName',
        'dimensions.1.levels': 'datasets.editor.problems.levels',
        'dimensions.2.name': 'datasets.editor.problems.duplicateName',
        'measures.1.column': 'datasets.editor.problems.numericAggregation',
        'measures.2.name': 'datasets.editor.problems.duplicateName',
        'measures.2.column': 'datasets.editor.problems.measureColumn',
        // A measure can't take a dimension's name either.
        'measures.3.name': 'datasets.editor.problems.duplicateName',
      });
    });

    it('stores the model with the definition, and keeps a stored one when none is given', () => {
      const model = modelFrom(suggestModel(rows));
      expect(definitionFrom(emptyForm(), undefined, [], model).model).toEqual(model);
      expect(definitionFrom(emptyForm(), { name: 'A', model }).model).toEqual(model);
      expect(definitionFrom(emptyForm(), { name: 'A' })).not.toHaveProperty('model');
    });
  });

  describe('joins between several tables', () => {
    const star: Sample = {
      columns: [
        { name: 'ORDERNUMBER', type: 'INTEGER', table: 'ORDERS' },
        { name: 'CUSTOMERNUMBER', type: 'INTEGER', table: 'ORDERS' },
        { name: 'STATUS', type: 'STRING', table: 'ORDERS' },
        { name: 'CUSTOMERNUMBER', type: 'INTEGER', table: 'CUSTOMERS' },
        { name: 'STATUS', type: 'STRING', table: 'CUSTOMERS' },
        { name: 'PRODUCTLINE', type: 'STRING', table: 'PRODUCTS' },
      ],
      rows: [],
      truncated: false,
    };
    const tables = ['ORDERS', 'CUSTOMERS', 'PRODUCTS'];

    it('guesses each join from a column both tables have, preferring a key', () => {
      expect(suggestJoins(tables, star)).toEqual([
        { fromTable: 'ORDERS', fromColumn: 'CUSTOMERNUMBER', toTable: 'CUSTOMERS', toColumn: 'CUSTOMERNUMBER', outer: false },
        { fromTable: 'ORDERS', fromColumn: '', toTable: 'PRODUCTS', toColumn: '', outer: false },
      ]);
    });

    it('reads stored joins from the many side and fills in the tables they miss', () => {
      const joins = joinRowsFrom(
        [{ fromTable: 'CUSTOMERS', fromColumn: 'CUSTOMERNUMBER', toTable: 'ORDERS', toColumn: 'CUSTNO', joinType: 'LEFT_OUTER', cardinality: 'ONE_TO_MANY' }],
        tables,
        star,
      );
      expect(factTable(joins)).toBe('ORDERS');
      expect(joins).toEqual([
        { fromTable: 'ORDERS', fromColumn: 'CUSTNO', toTable: 'CUSTOMERS', toColumn: 'CUSTOMERNUMBER', outer: true },
        { fromTable: 'ORDERS', fromColumn: '', toTable: 'PRODUCTS', toColumn: '', outer: false },
      ]);
      expect(relationshipsFrom(joins)[0]).toEqual({
        fromTable: 'ORDERS',
        fromColumn: 'CUSTNO',
        toTable: 'CUSTOMERS',
        toColumn: 'CUSTOMERNUMBER',
        joinType: 'LEFT_OUTER',
        cardinality: 'MANY_TO_ONE',
      });
    });

    it('starts again from the new fact table when it changes', () => {
      const joins = joinsWithFact('CUSTOMERS', tables, star, suggestJoins(tables, star));
      expect(joins.map((j) => `${j.fromTable}.${j.fromColumn} = ${j.toTable}.${j.toColumn}`)).toEqual([
        'CUSTOMERS.CUSTOMERNUMBER = ORDERS.CUSTOMERNUMBER',
        'ORDERS. = PRODUCTS.', // kept: still looked up from ORDERS, now through it (a snowflake)
      ]);
      expect(factTable(joins, tables)).toBe('CUSTOMERS');
    });

    it('wants a column on each side, and every table joined once', () => {
      const joins = suggestJoins(tables, star);
      expect(joinProblems(joins, tables)).toEqual({
        'joins.1.fromColumn': 'datasets.editor.problems.joinColumn',
        'joins.1.toColumn': 'datasets.editor.problems.joinColumn',
      });
      expect(joinProblems(joins.slice(0, 1), tables)).toEqual({ joins: 'datasets.editor.problems.joinMissing' });
    });

    it('takes a table looked up from another one (a snowflake), and names the tables of a circular join', () => {
      const row = (from: string, to: string): JoinRow => ({ fromTable: from, fromColumn: 'K', toTable: to, toColumn: 'K', outer: false });
      // Products through customers: one chain of joins each.
      expect(joinProblems([row('ORDERS', 'CUSTOMERS'), row('CUSTOMERS', 'PRODUCTS')], tables)).toEqual({});
      expect(chainTo('PRODUCTS', [row('ORDERS', 'CUSTOMERS'), row('CUSTOMERS', 'PRODUCTS')], 'ORDERS')).toEqual(['ORDERS', 'CUSTOMERS', 'PRODUCTS']);
      // Customers and products look each other up: round in a circle, so ORDERS is the fact table and reaches neither.
      const circle = joinProblems([row('PRODUCTS', 'CUSTOMERS'), row('CUSTOMERS', 'PRODUCTS')], tables);
      expect(circle['joins.0.fromTable']).toEqual({ key: 'datasets.editor.problems.joinCircular', values: { tables: 'CUSTOMERS \u2192 PRODUCTS \u2192 CUSTOMERS' } });
      expect(problemText(circle['joins.0.fromTable']!)).toContain('CUSTOMERS \u2192 PRODUCTS \u2192 CUSTOMERS');
      expect(joinProblems([row('PRODUCTS', 'PRODUCTS')], ['ORDERS', 'PRODUCTS'])['joins.0.fromTable']).toBe('datasets.editor.problems.joinFrom');
    });

    it('names only the tables in a circle, and says a table hanging off it is out of reach (CWBA-190)', () => {
      const row = (from: string, to: string): JoinRow => ({ fromTable: from, fromColumn: 'K', toTable: to, toColumn: 'K', outer: false });
      // A and C look each other up; B is looked up from A, so it hangs off the circle without being part of it.
      const p = joinProblems([row('A', 'C'), row('C', 'A'), row('A', 'B')], ['F', 'A', 'B', 'C']);
      expect(p['joins.0.fromTable']).toEqual({ key: 'datasets.editor.problems.joinCircular', values: { tables: 'C \u2192 A \u2192 C' } });
      expect(p['joins.1.fromTable']).toEqual({ key: 'datasets.editor.problems.joinCircular', values: { tables: 'A \u2192 C \u2192 A' } });
      expect(p['joins.2.fromTable']).toEqual({ key: 'datasets.editor.problems.joinAfterCircle', values: { table: 'A' } });
      expect(problemText(p['joins.2.fromTable']!)).not.toContain('\u2192');
      // Three tables round in a circle read as the joins do.
      const three = joinProblems([row('F', 'X'), row('A', 'B'), row('B', 'C'), row('C', 'A')], ['F', 'X', 'A', 'B', 'C']);
      expect(three['joins.1.fromTable']).toEqual({ key: 'datasets.editor.problems.joinCircular', values: { tables: 'B \u2192 C \u2192 A \u2192 B' } });
    });

    it('takes as the fact table one that joins start from, before a table with no join yet (CWBA-191)', () => {
      const row = (from: string, to: string): JoinRow => ({ fromTable: from, fromColumn: 'K', toTable: to, toColumn: 'K', outer: false });
      expect(factTable([row('FACT', 'DIM_A')], ['DIM_X', 'FACT', 'DIM_A'])).toBe('FACT');
      // No joins at all: the first table.
      expect(factTable([], ['DIM_X', 'FACT'])).toBe('DIM_X');
      // The table with no join is the one left out, not every join.
      expect(joinProblems([row('FACT', 'DIM_A')], ['DIM_X', 'FACT', 'DIM_A'])).toEqual({ joins: 'datasets.editor.problems.joinMissing' });
    });

    it('checks a new alias against the tables chosen, with or without their schema, and SQL\'s words (CWBA-192)', () => {
      const chosen = ['PUBLIC.ORDERS', 'DIM_TIME', 'ORDER_DATE'];
      expect(aliasNameProblem('SHIP_DATE', chosen)).toBeNull();
      expect(aliasNameProblem('orders', chosen)).toBe('datasets.editor.aliases.takenName');
      expect(aliasNameProblem('public.orders', chosen)).toBe('datasets.editor.aliases.invalidName');
      expect(aliasNameProblem('Order_Date', chosen)).toBe('datasets.editor.aliases.takenName');
      expect(aliasNameProblem('order', chosen)).toBe('datasets.editor.aliases.reservedName');
      expect(aliasNameProblem('2DATE', chosen)).toBe('datasets.editor.aliases.invalidName');
      // A real table named like an alias already chosen, with or without its schema.
      expect(aliasNamed('PUBLIC.SHIP_DATE', { SHIP_DATE: 'DIM_TIME' })).toBe('SHIP_DATE');
      expect(aliasNamed('ship_date', { SHIP_DATE: 'DIM_TIME' })).toBe('SHIP_DATE');
      expect(aliasNamed('ORDERS', { SHIP_DATE: 'DIM_TIME' })).toBeUndefined();
    });

    it('takes measures from the fact table, and each dimension from one table', () => {
      const rows: ColumnRow[] = [
        { name: 'units', table: 'ORDERS', sourceName: 'QTY', type: 'INTEGER', label: '', keep: true },
        { name: 'customerNo', table: 'CUSTOMERS', sourceName: 'CUSTOMERNUMBER', type: 'INTEGER', label: '', keep: true },
        { name: 'country', table: 'CUSTOMERS', sourceName: 'COUNTRY', type: 'STRING', label: '', keep: true },
        { name: 'status', table: 'ORDERS', sourceName: 'STATUS', type: 'STRING', label: '', keep: true },
      ];
      const model = suggestModel(rows, 'ORDERS');
      expect(model.measures.map((m) => m.column)).toEqual(['units']);
      expect(model.dimensions.map((d) => d.levels[0])).toEqual(['customerNo', 'country', 'status']);
      expect(
        modelProblems(
          {
            dimensions: [{ name: 'Mixed', levels: ['country', 'status'], time: false }],
            measures: [{ name: 'Customers', column: 'customerNo', aggregation: 'SUM', format: '', calculated: false, expression: '', description: '', synonyms: '' }],
          },
          rows,
          'ORDERS',
        ),
      ).toEqual({
        'dimensions.0.levels': 'datasets.editor.problems.levelsOneBranch',
        'measures.0.column': 'datasets.editor.problems.measureFact',
      });
    });

    it('lets a dimension read tables joined one after another, not two branches', () => {
      const rows: ColumnRow[] = [
        { name: 'units', table: 'ORDERS', sourceName: 'QTY', type: 'INTEGER', label: '', keep: true },
        { name: 'customer', table: 'CUSTOMERS', sourceName: 'NAME', type: 'STRING', label: '', keep: true },
        { name: 'rep', table: 'EMPLOYEES', sourceName: 'LASTNAME', type: 'STRING', label: '', keep: true },
        { name: 'line', table: 'PRODUCTS', sourceName: 'PRODUCTLINE', type: 'STRING', label: '', keep: true },
      ];
      const row = (from: string, to: string): JoinRow => ({ fromTable: from, fromColumn: 'K', toTable: to, toColumn: 'K', outer: false });
      const joins = [row('ORDERS', 'CUSTOMERS'), row('CUSTOMERS', 'EMPLOYEES'), row('ORDERS', 'PRODUCTS')];
      const model = (levels: string[]) => ({
        dimensions: [{ name: 'D', levels, time: false }],
        measures: [{ name: 'Units', column: 'units', aggregation: 'SUM' as const, format: '', calculated: false, expression: '', description: '', synonyms: '' }],
      });
      expect(modelProblems(model(['customer', 'rep']), rows, 'ORDERS', joins)).toEqual({});
      expect(modelProblems(model(['rep', 'line']), rows, 'ORDERS', joins)).toEqual({ 'dimensions.0.levels': 'datasets.editor.problems.levelsOneBranch' });
    });

    it('stores joins only for several tables', () => {
      const joins = relationshipsFrom(suggestJoins(tables, star));
      const several = { ...emptyForm(), name: 'S', sourceType: 'TABLES' as const, connection: 'c', tables: 'ORDERS, CUSTOMERS' };
      expect(definitionFrom(several, undefined, [], undefined, joins).relationships).toEqual(joins);
      expect(definitionFrom({ ...several, tables: 'ORDERS' }, undefined, [], undefined, joins).relationships).toEqual([]);
    });
  });

  describe('calculations (CWBA-74)', () => {
    const rows: ColumnRow[] = [
      { name: 'QTY', table: 'ORDERFACT', sourceName: 'QTY', type: 'INTEGER', label: '', keep: true },
      { name: 'PRICE', table: 'ORDERFACT', sourceName: 'PRICE', type: 'DECIMAL', label: '', keep: true },
    ];

    it('keeps calculated columns apart, and stores them without a source column', () => {
      const stored = [
        { name: 'QTY', sourceName: 'QTY', type: 'INTEGER' as const },
        { name: 'LINE', expression: '[QTY] * [PRICE]', type: 'DECIMAL' as const, label: 'Line value', synonyms: ['line total'] },
      ];
      const calcs = calcColumnsFrom(stored);
      expect(calcs).toEqual([
        { name: 'LINE', label: 'Line value', expression: '[QTY] * [PRICE]', type: 'DECIMAL', description: '', synonyms: 'line total', format: '' },
      ]);
      expect(columnsFromCalcs([{ ...calcs[0]!, synonyms: 'line total, extended price ,', description: ' Qty times price ' }])).toEqual([
        { name: 'LINE', expression: '[QTY] * [PRICE]', type: 'DECIMAL', label: 'Line value', description: 'Qty times price', synonyms: ['line total', 'extended price'] },
      ]);
      // Offered to the model on the table of the columns it reads.
      expect(calcRows(calcs, rows)).toEqual([
        { name: 'LINE', sourceName: '', type: 'DECIMAL', label: 'Line value', keep: true, expression: '[QTY] * [PRICE]', table: 'ORDERFACT' },
      ]);
    });

    it('says what to fix in a calculated column, and places the server\'s word at its field', () => {
      const blank = { name: 'qty', label: '', expression: ' ', type: 'DECIMAL' as const, description: '', synonyms: '', format: '' };
      expect(calcProblems([blank, { ...blank, name: '2x', expression: '[QTY]' }], rows)).toEqual({
        'calcs.0.name': 'datasets.editor.problems.duplicateName',
        'calcs.0.expression': 'datasets.editor.calcs.expressionEmpty',
        'calcs.1.name': 'datasets.editor.calcs.invalidName',
      });
      // Two source columns come first in the definition, then the calculated ones.
      expect(
        expressionProblems(
          [
            { path: 'columns[3].expression', message: 'at 9: [PRISE] is not a column of this dataset' },
            { path: 'columns[0].type', message: 'is required' },
            { path: 'model.measures[1].expression', message: 'at 1: [Sale] is not a measure of the model' },
          ],
          2,
        ),
      ).toEqual({ 'calcs.1.expression': 'at 9: [PRISE] is not a column of this dataset', 'measures.1.expression': 'at 1: [Sale] is not a measure of the model' });
    });

    it('stores a calculated measure by its expression, with its description and other names', () => {
      const form = {
        dimensions: [],
        measures: [
          measureRow('Sales', 'PRICE', 'SUM', '#,##0.00'),
          { ...measureRow('Average price', '', 'SUM', '#,##0.00'), calculated: true, expression: ' [Sales] / [Quantity] ', description: 'Per unit', synonyms: 'unit price' },
        ],
      };
      expect(modelFrom(form).measures).toEqual([
        { name: 'Sales', column: 'PRICE', aggregation: 'SUM', format: '#,##0.00' },
        { name: 'Average price', expression: '[Sales] / [Quantity]', format: '#,##0.00', description: 'Per unit', synonyms: ['unit price'] },
      ]);
      expect(modelFormFrom(modelFrom(form), rows).measures[1]).toEqual(form.measures[1] && { ...form.measures[1], expression: '[Sales] / [Quantity]' });
      // Not dropped for naming no kept column: it names none.
      expect(keepKeptColumns(form, rows).measures).toHaveLength(2);
      expect(modelProblems({ dimensions: [], measures: [{ ...form.measures[1]!, expression: '' }] }, rows)).toEqual({
        'measures.0.expression': 'datasets.editor.calcs.expressionEmpty',
      });
    });
  });

  describe('row security (CWBA-75)', () => {
    const rows: ColumnRow[] = [
      { name: 'TERRITORY', sourceName: 'TERRITORY', type: 'STRING', label: '', keep: true },
      { name: 'DOUBLED', sourceName: '', type: 'DECIMAL', label: '', keep: true, expression: '[X] * 2' },
    ];

    it('reads and stores rules by role, user and attribute', () => {
      const stored = [
        { role: 'EMEA', column: 'TERRITORY', values: ['EMEA', 'APAC'] },
        { user: 'boss', allRows: true },
        { column: 'TERRITORY', attribute: 'region' },
      ];
      const form = ruleRowsFrom(stored);
      expect(form.map((r) => `${r.who}:${r.name}:${r.rows}:${r.values}:${r.attribute}`)).toEqual([
        'ROLE:EMEA:VALUES:EMEA, APAC:',
        'USER:boss:ALL::',
        'EVERYONE::ATTRIBUTE::region',
      ]);
      expect(securityFrom(form)).toEqual({ rules: stored });
      expect(securityFrom([])).toBeUndefined();
    });

    it('says what each rule needs', () => {
      const rule = { who: 'ROLE' as const, name: '', rows: 'VALUES' as const, column: 'DOUBLED', values: ' , ', attribute: '' };
      expect(ruleProblems([rule, { ...rule, who: 'EVERYONE', name: '', column: 'TERRITORY', values: 'EMEA' }, { ...rule, name: 'x', rows: 'ATTRIBUTE', column: 'TERRITORY', attribute: '1x' }], rows)).toEqual({
        'rules.0.name': 'datasets.editor.security.nameNeeded',
        // A calculated column can't be matched by a rule.
        'rules.0.column': 'datasets.editor.security.columnNeeded',
        'rules.0.values': 'datasets.editor.security.valuesNeeded',
        'rules.1.name': 'datasets.editor.security.everyoneByAttribute',
        'rules.2.attribute': 'datasets.editor.security.attributeNeeded',
      });
    });
  });
});

describe('accepting the modeling assistant’s suggestions (CWBA-79)', () => {
  const row = (name: string, type: ColumnRow['type'], table = 'ORDERFACT'): ColumnRow => ({ name, table, sourceName: name, type, label: '', keep: true });
  const state = (): Editable => ({
    rows: [row('year', 'INTEGER'), row('quarter', 'INTEGER'), row('qty', 'STRING'), row('city', 'STRING', 'CUSTOMERS')],
    model: { dimensions: [{ name: 'year', levels: ['year'], time: false }], measures: [] },
    joins: [],
  });
  const s = (kind: Suggestion['kind'], change: Record<string, unknown>): Suggestion => ({ id: `${kind}:x`, kind, source: 'RULES', title: kind, change });

  it('applies each kind to the editor', () => {
    let st = acceptSuggestion(s('TYPE', { column: 'qty', type: 'INTEGER' }), state());
    expect(st.rows.find((r) => r.name === 'qty')!.type).toBe('INTEGER');
    st = acceptSuggestion(s('MEASURE', { measure: { name: 'Quantity', column: 'qty', aggregation: 'SUM', format: '#,##0' } }), st);
    expect(st.model.measures).toEqual([measureRow('Quantity', 'qty', 'SUM', '#,##0')]);
    st = acceptSuggestion(s('HIERARCHY', { dimension: { name: 'Time', levels: ['year', 'quarter'], time: true } }), st);
    // The one-level "year" dimension gives its column to the hierarchy.
    expect(st.model.dimensions).toEqual([{ name: 'Time', levels: ['year', 'quarter'], time: true }]);
    st = acceptSuggestion(s('DESCRIPTION', { measure: 'Quantity', description: 'Units ordered' }), st);
    st = acceptSuggestion(s('DESCRIPTION', { column: 'city', description: 'Where the customer is' }), st);
    expect(st.model.measures[0]!.description).toBe('Units ordered');
    expect(st.rows.find((r) => r.name === 'city')!.description).toBe('Where the customer is');
    st = acceptSuggestion(
      s('JOIN', { relationship: { fromTable: 'ORDERFACT', fromColumn: 'CUSTOMERNUMBER', toTable: 'CUSTOMERS', toColumn: 'CUSTOMERNUMBER', joinType: 'INNER' } }),
      st,
    );
    expect(st.joins).toEqual([{ fromTable: 'ORDERFACT', fromColumn: 'CUSTOMERNUMBER', toTable: 'CUSTOMERS', toColumn: 'CUSTOMERNUMBER', outer: false }]);
  });

  it('leaves the editor as it is when a suggestion no longer fits', () => {
    const st = state();
    expect(acceptSuggestion(s('MEASURE', { measure: { name: 'Gone', column: 'nope' } }), st)).toBe(st);
    expect(acceptSuggestion(s('HIERARCHY', { dimension: { name: 'year', levels: ['quarter'] } }), st)).toBe(st);
    expect(acceptSuggestion(s('TYPE', { column: 'qty', type: 'MONEY' }), st)).toBe(st);
  });
});

describe('helps with columns (CWBA-785 D5)', () => {
  const col = (name: string, type: ColumnRow['type'], keep = true): ColumnRow => ({ name, sourceName: name, type, label: name, keep });

  it("builds the calculated-column example from the dataset's own columns", () => {
    expect(exampleExpression([col('REGION', 'STRING'), col('UNITS', 'INTEGER'), col('REVENUE', 'DECIMAL')])).toBe('[UNITS] * [REVENUE]');
    expect(exampleExpression([col('REGION', 'STRING'), col('UNITS', 'INTEGER')])).toBe('[UNITS] * 2');
    expect(exampleExpression([col('UNITS', 'INTEGER', false), col('REGION', 'STRING')])).toBe('[REGION]');
    expect(exampleExpression([])).toBe('[QUANTITY] * [PRICE]');
  });

  it('spots year-month text such as 2026-01', () => {
    const profile = (min: string, max: string) => ({ name: 'month', type: 'STRING' as const, values: 3, empty: 0, distinct: 3, min, max, problems: [] });
    expect(isYearMonth(profile('2026-01', '2026-12'))).toBe(true);
    expect(isYearMonth(profile('2026-01-01', '2026-12-01'))).toBe(false);
    expect(isYearMonth(profile('2026-00', '2026-13'))).toBe(false);
    expect(isYearMonth(undefined)).toBe(false);
  });
});
