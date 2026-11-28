import { DatasetError, type Definition, type DatasetSource, type DatasetSummary, type LoadJob, type Sample, type Sharing, type StagingState, type Stored } from '../datasets';

/** Rows the fixture's sources return when sampled. */
const ORDERS: Sample = {
  columns: [
    { name: 'ORDERNUMBER', type: 'INTEGER', sourceType: 'INTEGER', nullable: false, table: 'ORDERS' },
    { name: 'ORDERDATE', type: 'DATE', sourceType: 'DATE', nullable: true, table: 'ORDERS' },
    { name: 'STATUS', type: 'STRING', sourceType: 'VARCHAR', nullable: true, table: 'ORDERS' },
    { name: 'AMOUNT', type: 'DECIMAL', sourceType: 'DECIMAL', nullable: true, table: 'ORDERS' },
    { name: 'CUSTOMERNUMBER', type: 'INTEGER', sourceType: 'INTEGER', nullable: false, table: 'ORDERS' },
  ],
  rows: [
    [10100, '2026-01-06', 'Shipped', 10223.83, 363],
    [10101, '2026-01-09', 'Shipped', 10549.01, 128],
    [10102, '2026-01-10', 'On Hold', 5494.78, 181],
  ],
  truncated: true,
};

/** Further tables a TABLES source can join (ORDERS is the sample above, which has CUSTOMERNUMBER too). */
const OTHER_TABLES: Record<string, Sample['columns']> = {
  CUSTOMERS: [
    { name: 'CUSTOMERNUMBER', type: 'INTEGER', sourceType: 'INTEGER', nullable: false, table: 'CUSTOMERS' },
    { name: 'CUSTOMERNAME', type: 'STRING', sourceType: 'VARCHAR', nullable: true, table: 'CUSTOMERS' },
    { name: 'COUNTRY', type: 'STRING', sourceType: 'VARCHAR', nullable: true, table: 'CUSTOMERS' },
  ],
  PRODUCTS: [
    { name: 'PRODUCTCODE', type: 'STRING', sourceType: 'VARCHAR', nullable: false, table: 'PRODUCTS' },
    { name: 'PRODUCTLINE', type: 'STRING', sourceType: 'VARCHAR', nullable: true, table: 'PRODUCTS' },
  ],
};

const FILE_SAMPLE: Sample = {
  columns: [
    { name: 'region', type: 'STRING', sourceType: undefined },
    { name: 'month', type: 'DATE', sourceType: 'MM/dd/yyyy' },
    { name: 'units', type: 'INTEGER', sourceType: '#' },
    { name: 'revenue', type: 'DECIMAL', sourceType: '#.#' },
  ],
  rows: [
    ['EMEA', '2026-01-01', 120, 4410.5],
    ['NA', '2026-01-01', 98, 3920.25],
  ],
  truncated: false,
};

const SAMPLE_DATASETS: Definition[] = [
  {
    schemaVersion: 1,
    id: 'orders',
    name: 'Orders',
    description: 'Steel Wheels orders',
    owner: 'admin',
    source: { type: 'TABLES', connection: 'SampleData', tables: ['ORDERS'] },
    columns: [{ name: 'ORDERNUMBER', table: 'ORDERS', type: 'INTEGER' }],
    legacy: { domainId: 'orders.xmi', modelId: 'MODEL_1', catalogName: 'Orders' },
  },
  {
    schemaVersion: 1,
    id: 'regional-sales',
    name: 'Regional sales',
    owner: 'suzy',
    source: { type: 'FILE', connection: 'Hibernate', file: { format: 'CSV', path: 'regional-sales/1111-fixture.csv', originalName: 'Regional sales.csv', headerRow: true, stagingTable: 'DS_REGIONAL_SALES_MOKX3K2O' } },
    columns: [],
  },
];

const slug = (name: string) =>
  name
    .toLowerCase()
    .replace(/[^a-z0-9]+/g, '-')
    .replace(/^-|-$/g, '') || 'dataset';

export type FixtureDatasetSource = DatasetSource & {
  /** Every call, in order: "create orders", "stage orders"… */
  calls: string[];
  /** The stored definitions, by id. */
  stored: Map<string, Stored & { updated: string }>;
  /** When set, the next sample fails with this error. */
  failNextSample?: DatasetError;
  /** How many times a background load reports progress before it finishes (default 0). */
  loadSteps: number;
  /** Who each dataset is shared with, by id. */
  shares: Map<string, Sharing>;
  /** The Data Source Wizard's domain ids (published datasets' among them). */
  wizard: string[];
};

export function createFixtureDatasetSource(initial: Definition[] = SAMPLE_DATASETS, { delayMs = 0 } = {}): FixtureDatasetSource {
  const stored = new Map<string, Stored & { updated: string }>();
  let clock = 0;
  const wait = () => (delayMs ? new Promise((r) => setTimeout(r, delayMs)) : Promise.resolve());
  const put = (definition: Definition) => {
    const entry = { definition: structuredClone(definition), version: String(++clock), updated: new Date(Date.UTC(2026, 10, 20, 9, clock)).toISOString() };
    stored.set(definition.id!, entry);
    return { definition: structuredClone(entry.definition), version: entry.version };
  };
  initial.forEach(put);
  const find = (id: string) => {
    const s = stored.get(id);
    if (!s) throw new DatasetError(404, 'not-found', `No dataset with id "${id}"`);
    return s;
  };
  const check = (id: string, version: string) => {
    if (find(id).version !== version) throw new DatasetError(412, 'stale-version', 'The dataset changed since it was read');
  };

  let job: LoadJob | undefined;
  let pending: { id: string; version: string; steps: number; cancelled?: boolean } | undefined;
  let staging: StagingState = { connection: 'Hibernate', saved: {}, defaults: { connection: 'Hibernate' } };
  const source: FixtureDatasetSource = {
    calls: [],
    stored,
    loadSteps: 0,
    shares: new Map(),
    wizard: ['orders.xmi', 'Inventory.xmi'],
    async list() {
      await wait();
      return [...stored.values()]
        .map(
          (s): DatasetSummary => ({
            id: s.definition.id!,
            name: s.definition.name,
            description: s.definition.description,
            owner: s.definition.owner,
            sourceType: s.definition.source?.type,
            version: s.version,
            updated: s.updated,
            ...(s.definition.legacy?.domainId
              ? { published: { domainId: s.definition.legacy.domainId, catalogName: s.definition.legacy.catalogName ?? s.definition.name } }
              : {}),
          }),
        )
        .sort((a, b) => a.name.localeCompare(b.name));
    },
    async get(id) {
      await wait();
      const s = find(id);
      return { definition: structuredClone(s.definition), version: s.version };
    },
    async create(definition) {
      await wait();
      if (!definition.name?.trim()) throw new DatasetError(400, 'invalid-definition', 'A dataset needs a name', 'name');
      if (!Number.isInteger(definition.schemaVersion)) throw new DatasetError(400, 'invalid-definition', 'schemaVersion: is required and must be a whole number', 'schemaVersion');
      let id = definition.id ?? slug(definition.name);
      for (let n = 2; stored.has(id); n++) id = `${slug(definition.name)}-${n}`;
      source.calls.push(`create ${id}`);
      return put({ owner: 'admin', ...definition, id });
    },
    async update(id, definition, version) {
      await wait();
      check(id, version);
      source.calls.push(`update ${id}`);
      return put({ ...definition, id });
    },
    async remove(id, version) {
      await wait();
      check(id, version);
      source.calls.push(`delete ${id}`);
      stored.delete(id);
    },
    async sample(id, _limit, table) {
      await wait();
      const d = find(id).definition;
      source.calls.push(table ? `sample ${id} ${table}` : `sample ${id}`);
      if (source.failNextSample) {
        const e = source.failNextSample;
        source.failNextSample = undefined;
        throw e;
      }
      if (d.source?.type === 'FILE' && d.source.file?.format === 'XLSX') {
        // A workbook: "Notes" first, then "Sales" (the table) from row 3.
        const sheet = d.source.file.sheet ?? 'Notes';
        if (sheet === 'Notes') return { columns: [{ name: 'Read me first', type: 'STRING' }], rows: [], truncated: false, sheets: ['Notes', 'Sales'] };
        return { ...structuredClone(FILE_SAMPLE), sheets: ['Notes', 'Sales'] };
      }
      if (d.source?.type === 'FILE') return structuredClone(FILE_SAMPLE);
      // Like the server: one table at a time, the first unless `table` says which.
      const which = table ?? d.source?.tables?.[0];
      const other = which ? OTHER_TABLES[which] : undefined;
      return other ? { columns: structuredClone(other), rows: [], truncated: false } : structuredClone(ORDERS);
    },
    async stage(id, version) {
      await wait();
      check(id, version);
      const d = structuredClone(find(id).definition);
      if (d.source?.type !== 'FILE' || !d.source.file) throw new DatasetError(400, 'invalid-request', 'Only FILE sources are loaded into staging tables', 'source.type');
      source.calls.push(`stage ${id}`);
      const table = `DS_${id.toUpperCase().replace(/-/g, '_')}_${clock.toString(36).toUpperCase()}`;
      d.source.connection = 'Hibernate';
      d.source.file.stagingTable = table;
      const { version: next } = put(d);
      return {
        version: next,
        table: {
          connection: 'Hibernate',
          table,
          rows: 2,
          columns: FILE_SAMPLE.columns.map((c) => ({ sourceName: c.name, name: c.name.toUpperCase(), type: c.type, sqlType: c.type === 'STRING' ? 'VARCHAR(4)' : c.type })),
          warnings: [],
        },
      };
    },
    async startLoad(id, version) {
      await wait();
      check(id, version);
      source.calls.push(`start load ${id}`);
      job = { id: 'job-1', state: 'RUNNING', rowsRead: 0, rowsLoaded: 0 };
      pending = { id, version, steps: source.loadSteps };
      return structuredClone(job);
    },
    async loadStatus(id) {
      await wait();
      if (!job || !pending || pending.id !== id) throw new DatasetError(404, 'not-found', 'No load');
      if (job.state === 'RUNNING') {
        if (pending.cancelled) {
          job = { ...job, state: 'CANCELLED' };
        } else if (pending.steps > 0) {
          pending.steps--;
          job = { ...job, rowsRead: 2000, rowsLoaded: job.rowsLoaded + 1000 };
        } else {
          const done = await source.stage(id, pending.version);
          job = { ...job, state: 'SUCCEEDED', rowsLoaded: done.table.rows, table: done.table, version: done.version };
        }
      }
      return structuredClone(job);
    },
    async cancelLoad(id) {
      source.calls.push(`cancel load ${id}`);
      if (pending) pending.cancelled = true;
      return structuredClone(job!);
    },
    async uploadFile(id, version, file) {
      await wait();
      check(id, version);
      source.calls.push(`upload ${id} ${file.name}`);
      const d = structuredClone(find(id).definition);
      const old = d.source?.type === 'FILE' ? d.source.file : undefined;
      const format = /\.xlsx$/i.test(file.name) ? 'XLSX' : /\.parquet$/i.test(file.name) ? 'PARQUET' : 'CSV';
      const same = old?.format === format || (!old?.format && format === 'CSV');
      d.source = {
        ...(d.source ?? {}),
        type: 'FILE',
        file: {
          headerRow: true,
          ...(old ?? {}),
          ...(same ? {} : { sheet: undefined, startRow: undefined }),
          format,
          path: `${id}/0000-fixture.${format.toLowerCase()}`,
          originalName: file.name,
        },
      };
      return put(d);
    },
    async publish(id, version) {
      await wait();
      check(id, version);
      source.calls.push(`publish ${id}`);
      const d = structuredClone(find(id).definition);
      if (d.source?.type === 'FILE' && !d.source.file?.stagingTable) {
        throw new DatasetError(422, 'validation-failed', 'The dataset can\'t be published: load the file first', 'source.file.stagingTable');
      }
      const kept = new Set((d.columns ?? []).filter((c) => !c.hidden).map((c) => c.name));
      if (kept.size === 0) throw new DatasetError(422, 'validation-failed', 'The dataset can\'t be published: keep at least one column', 'columns');
      const model = d.model ?? { dimensions: [], measures: [] };
      model.measures.forEach((m, i) => {
        if (!kept.has(m.column)) {
          throw new DatasetError(422, 'validation-failed', `The model can't be published: names "${m.column}"`, `model.measures[${i}].column`);
        }
      });
      const empty = model.dimensions.length === 0 && model.measures.length === 0;
      const analysis = empty ? (d.columns ?? []).some((c) => !c.hidden && (c.type === 'INTEGER' || c.type === 'DECIMAL')) : model.measures.length > 0;
      const warnings = model.dimensions.filter((x) => x.time && !x.levels.some((l) => /year|month|quarter|week|day|date/i.test(l))).map(
        (x) => `Dimension "${x.name}" was published as a plain dimension`,
      );
      let next = version;
      if (!d.legacy?.domainId) {
        d.legacy = { domainId: `${id}.xmi`, modelId: 'MODEL_1', catalogName: d.name };
        next = put(d).version;
      }
      return { version: next, published: { domainId: d.legacy.domainId!, modelId: d.legacy.modelId!, catalogName: d.legacy.catalogName!, analysis, warnings } };
    },
    async sharing(id) {
      await wait();
      find(id);
      const sharing = source.shares.get(id) ?? { restricted: false, entries: [] };
      return { sharing: structuredClone(sharing), version: `acl-${JSON.stringify(sharing).length}` };
    },
    async setSharing(id, sharing, version) {
      await wait();
      const current = await source.sharing(id);
      if (current.version !== version) throw new DatasetError(412, 'stale-version', 'The sharing changed since it was read');
      if (!sharing.restricted && sharing.entries.length) {
        throw new DatasetError(422, 'validation-failed', 'The sharing is not valid: entries: must be empty unless restricted is true', 'entries');
      }
      source.calls.push(`share ${id}`);
      source.shares.set(id, structuredClone(sharing));
      return source.sharing(id);
    },
    async wizardSources() {
      return [...source.wizard];
    },
    async staging() {
      return structuredClone(staging);
    },
    async setStaging(settings) {
      source.calls.push(`staging ${settings.connection ?? '-'} ${settings.schema ?? '-'}`);
      if (settings.connection && !['AgileBI', 'SampleData'].includes(settings.connection)) {
        throw new DatasetError(422, 'validation-failed', `The connection names no connection this server can open ("${settings.connection}")`, 'connection');
      }
      const saved = { ...(settings.connection ? { connection: settings.connection } : {}), ...(settings.schema ? { schema: settings.schema } : {}) };
      staging = { ...staging.defaults, ...saved, saved, defaults: staging.defaults };
      return structuredClone(staging);
    },
    async connections() {
      return ['AgileBI', 'SampleData'];
    },
    async tables(connection) {
      await wait();
      if (connection !== 'SampleData') throw new DatasetError(422, 'source-failed', `The database refused the request: connection "${connection}" is down`);
      const t = (name: string, type = 'TABLE') => ({ schema: 'PUBLIC', name, type, qualifiedName: name });
      return { tables: [t('CUSTOMERS'), t('EMPLOYEES'), t('ORDERDETAILS'), t('ORDERS'), t('PRODUCTS'), t('BIG_ORDERS', 'VIEW')], truncated: false };
    },
  };
  return source;
}
