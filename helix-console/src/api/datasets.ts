import { createContext, createElement, useContext, type ReactNode } from 'react';
import { useQuery } from '@tanstack/react-query';
import { z } from 'zod';
import { ApiError, getJson, getResponse, PLUGIN_ROOT, send } from './http';

/*
 * Datasets, from the data-access plugin's v2 API (/pentaho/plugin/data-access/api/v2/datasets; the
 * OpenAPI document is at /pentaho/plugin/data-access/api/v2/openapi.json):
 *   GET    /datasets                      -> {datasets: [summary]}
 *   POST   /datasets                      definition -> 201, definition, ETag
 *   GET    /datasets/{id}                 -> definition, ETag (the version)
 *   PUT    /datasets/{id}   If-Match      definition -> definition, ETag
 *   DELETE /datasets/{id}   If-Match      -> 204
 *   POST   /datasets/{id}/sample?limit=   -> {columns, rows, truncated}
 *   POST   /datasets/{id}/preview  {definition?, fields?, measures?, limit?} -> {columns, rows, truncated, millis}
 *   POST   /datasets/{id}/stage  If-Match -> {connection, table, rows, columns, warnings}, ETag
 *   POST   /datasets/{id}/stage?async=true  If-Match -> 202 job; GET .../stage follows it, DELETE .../stage stops it
 *   POST   /datasets/{id}/publish  If-Match -> {domainId, modelId, catalogName, analysis, warnings}, ETag
 *   GET    /connections/{name}/tables     -> {tables: [{schema?, name, type, qualifiedName}], truncated}
 *   GET    /settings/staging              -> {connection?, schema?, saved: {...}, defaults: {...}}
 *   PUT    /settings/staging  {connection?, schema?} (administrators) -> the same
 *   GET    /settings/assistant            -> {enabled, provider, model?, endpoint?, apiKeySet, sendsData}
 *   PUT    /settings/assistant  {enabled, provider, model?, endpoint?, apiKey?} (administrators) -> the same
 *   GET    /datasets/{id}/lineage?refresh=  -> {upstream, published, downstream: [report], hidden, scannedAt?}
 *   POST   /datasets/{id}/impact  {definition} -> {removed, affected: [{path, title, type, via?, missing}], hidden}
 *   POST   /datasets/lineage/scan          -> {scannedAt, scanMillis, scanned, read}
 *   DELETE /datasets/{id}?confirm=true     (409 in-use, the reports in problems, unless confirmed)
 *   POST   /datasets/{id}/suggestions  {definition?} -> {provider, sentData, explanation?, suggestions, warnings} (404: turned off)
 * Errors are {code, message, path?, problems?: [{path, message}]}.
 *   PUT    /datasets/{id}/file?name= If-Match  the file as the body -> definition, ETag (413 too large, 415 not CSV)
 *   POST   /datasets/{id}/files?mode=replace|append&name= If-Match  the file as the body -> 202 job (422 when its columns differ)
 *   GET    /datasets/{id}/refreshes       -> {refreshes: [refresh]}, newest first
 *   GET|PUT|DELETE /datasets/{id}/schedule  {cron, timeZone} -> schedule (GET: 404 when not scheduled)
 */

const BASE = `${PLUGIN_ROOT}/data-access/api/v2/datasets`;
const VFS = `${PLUGIN_ROOT}/data-access/api/v2/settings/vfs-connections`;

export const COLUMN_TYPES = ['STRING', 'INTEGER', 'DECIMAL', 'BOOLEAN', 'DATE', 'TIMESTAMP'] as const;
export type ColumnType = (typeof COLUMN_TYPES)[number];
export type SourceType = 'FILE' | 'SQL' | 'TABLES';

export interface FileSource {
  format?: 'CSV' | 'XLSX' | 'PARQUET' | 'JSON';
  /** The stored file; none yet for a remote file not fetched yet. */
  path?: string;
  /** Where the file comes from when it isn't uploaded (CWBA-77): credentials stay in the named connections. */
  remote?: RemoteSource;
  /** JSON: where the rows are, such as data.items[*]. */
  jsonPath?: string;
  /** The uploaded file's name on the uploader's computer; set by the server. */
  originalName?: string;
  encoding?: string;
  delimiter?: string;
  enclosure?: string;
  headerRow?: boolean;
  /** XLSX: the sheet to read; the first when not set. */
  sheet?: string;
  /** XLSX: the row the table starts at, from 1. */
  startRow?: number;
  stagingTable?: string;
  /** Files appended after this one, loaded after it in order; set by the server. */
  appended?: Array<{ path: string; originalName?: string }>;
}

/** A file in cloud storage (a PDI VFS connection, a folder and a pattern) or what a REST path answers on a named API connection. */
export interface RemoteSource {
  connection?: string;
  folder?: string;
  pattern?: string;
  apiConnection?: string;
  url?: string;
  /** A PDI transformation's repository path (CWBA-78), the step whose rows the dataset reads, and its parameters. */
  transformation?: string;
  step?: string;
  parameters?: Record<string, string>;
  /** CWBA-197: a PDI Data Services connection to query the transformation through, live (nothing is fetched or loaded). */
  dataServiceConnection?: string;
  /** Scheduled reloads load only when a newer file arrived. */
  onlyNew?: boolean;
  /** The file the last fetch read; set by the server. */
  lastFile?: { name: string; modified?: string; size?: number; fetchedAt?: string; rows?: number; runLog?: string };
}

/** A named API connection as the server shows it: header names, never values. */
/** A VFS connection, whether datasets may use it, and the folder they're limited to (administrators). */
export interface FileConnectionAccess {
  name: string;
  type: string;
  allowed: boolean;
  root?: string;
}

/** Where datasets' transformations come from, and whether steps that run code are allowed (administrators). */
export interface TransformationSettings {
  folder: string;
  allowCodeSteps: boolean;
}

export interface ApiConnectionView {
  name: string;
  baseUrl: string;
  headers?: string[];
}

/** What an administrator saves: a header whose value is null keeps the saved one. */
export interface ApiConnectionChange {
  name: string;
  baseUrl: string;
  headers: Record<string, string | null>;
}

export interface Source {
  type: SourceType;
  connection?: string;
  tables?: string[];
  /** A table used more than once under other names (CWBA-187): alias -> table. Each alias is listed in tables. */
  aliases?: Record<string, string>;
  sql?: string;
  file?: FileSource;
}

export interface Column {
  name: string;
  table?: string;
  sourceName?: string;
  type: ColumnType;
  label?: string;
  description?: string;
  format?: string;
  hidden?: boolean;
  /** A calculated column (CWBA-74): worked out on each row from other columns of one table, such as [Quantity] * [Price]. */
  expression?: string;
  /** Other names people use for the column. */
  synonyms?: string[];
}

export const AGGREGATIONS = ['SUM', 'COUNT', 'COUNT_DISTINCT', 'AVERAGE', 'MINIMUM', 'MAXIMUM'] as const;
export type Aggregation = (typeof AGGREGATIONS)[number];

/** A dimension with one hierarchy: its levels are column names, top level first. */
export interface Dimension {
  name: string;
  levels: string[];
  /** A time dimension (Year, Quarter, Month…), so analysis tools offer time functions. */
  time?: boolean;
}

/** An aggregated column. */
export interface Measure {
  name: string;
  /** The column totalled; absent for a calculated measure. */
  column?: string;
  aggregation?: Aggregation;
  format?: string;
  /** A calculated measure (CWBA-74): worked out from the other measures' totals, such as [Profit] / [Sales]. */
  expression?: string;
  description?: string;
  synonyms?: string[];
}

/** What analysis tools see: dimensions to slice by and measures to total. */
export interface Model {
  dimensions: Dimension[];
  measures: Measure[];
}

/** A join between two tables of a TABLES source; published sources join every table to one fact table (a star). */
export interface Relationship {
  fromTable: string;
  fromColumn: string;
  toTable: string;
  toColumn: string;
  joinType?: 'INNER' | 'LEFT_OUTER';
  cardinality?: 'MANY_TO_ONE' | 'ONE_TO_ONE' | 'ONE_TO_MANY';
}

/**
 * A row rule (CWBA-75): a role or user sees rows whose column is one of `values`, or equals their session attribute
 * `attribute` (such a rule may name no role or user: it applies to everyone); with `allRows`, every row.
 */
export interface RowRule {
  role?: string;
  user?: string;
  column?: string;
  values?: string[];
  attribute?: string;
  allRows?: boolean;
}

/** A dataset definition. Fields this console doesn't edit (refresh…) are kept as they are. */
export interface Definition {
  schemaVersion?: number;
  id?: string;
  name: string;
  description?: string;
  owner?: string;
  source?: Source;
  columns?: Column[];
  /**
   * The source's columns the author left out, so an edit can tell them from columns the source added since.
   * Absent on datasets saved before it was recorded.
   */
  excludedColumns?: Array<{ table?: string; sourceName: string }>;
  model?: Model;
  /** Who sees which rows (CWBA-75): reports only; a dataset with rules isn't offered to Analyzer. */
  security?: { rules: RowRule[] };
  /** Set by the server (certify); withdrawn when the source, columns, model, joins or row security change. */
  certification?: Certification;
  relationships?: Relationship[];
  /**
   * The names reports use, fixed when the dataset is first published; set by the server. A dataset upgraded from a
   * Data Source Wizard source holds the source's names from the start, and also what it was upgraded from.
   */
  legacy?: {
    domainId?: string;
    modelId?: string;
    catalogName?: string;
    cubeName?: string;
    upgradedFrom?: WizardKind;
    upgradedAt?: string;
    publishedAt?: string;
    /** Made independent in Studio Models (CWBA-348): publishing leaves it as it is. */
    domainDetached?: Detached;
    catalogDetached?: Detached;
    [other: string]: unknown;
  };
  [other: string]: unknown;
}

/** A join the dataset's tables could use, from its many side: fromTable.fromColumn looks up toTable.toColumn (CWBA-73). */
export interface JoinSuggestion {
  fromTable: string;
  fromColumn: string;
  toTable: string;
  toColumn: string;
  /** FOREIGN_KEY: the database declares it. NAME: the column is named like the other table's primary key. */
  reason: 'FOREIGN_KEY' | 'NAME';
}

/** What made a Data Source Wizard source: an uploaded CSV file, a SQL query, or joined database tables. */
export type WizardKind = 'CSV' | 'SQL' | 'MULTI_TABLE';

/** A source made with the old Data Source Wizard. */
export interface WizardSource {
  /** Its metadata domain id ("Sales.xmi"). */
  domainId: string;
  name?: string;
  /** Absent when the server can only list the sources (it can't upgrade them). */
  kind?: WizardKind;
  /** LISTED: the server can't upgrade sources. */
  status: 'READY' | 'UPGRADED' | 'UNREADABLE' | 'LISTED';
  /** Why it can't be read; it is left as it is. */
  reason?: string;
  /** The dataset it was upgraded to. */
  datasetId?: string;
}

/** A wizard source opened read-only: what upgrading it would make, and what publishing that would change. */
export interface WizardPreview {
  domainId: string;
  name?: string;
  kind: WizardKind;
  datasetId?: string;
  /** Why the source can't be read; then there is no definition. */
  unreadable?: string;
  /** The dataset upgrading would store. */
  definition?: Definition;
  /** What isn't carried over. */
  notes: string[];
  /** What publishing the upgraded dataset would change for saved reports. */
  publish?: { unpublishable?: string; differences: string[] };
}

/** What publishing stored. */
export interface Published {
  /** The metadata domain, as Interactive Reports and Report Designer name it. */
  domainId: string;
  modelId: string;
  /** The Mondrian catalog, also the cube's name in Analyzer. */
  catalogName: string;
  /** Whether a catalog was published (the model has measures). */
  analysis: boolean;
  /** What was published differently from the definition. */
  warnings: string[];
}

export interface Stored {
  definition: Definition;
  /** The ETag; sent back as If-Match on every change. */
  version: string;
}

export interface DatasetSummary {
  id: string;
  name: string;
  description?: string;
  owner?: string;
  sourceType?: SourceType;
  version: string;
  updated: string;
  /**
   * Once published: the names reports find it by, and whether the domain or catalog was made independent of the
   * dataset in Studio Models (CWBA-348): publishing no longer replaces it.
   */
  published?: { domainId: string; catalogName: string; domainDetached?: Detached; catalogDetached?: Detached };
  /** While certified as trusted: who certified it, when, and why. */
  certification?: Certification;
  /** While its latest load has failed (its data is older than it should be); cleared by the next load that succeeds. */
  warning?: { kind: 'REFRESH_FAILED'; at?: string; trigger?: 'USER' | 'SCHEDULE'; message?: string };
  /** Upgraded from a Data Source Wizard source (its domain id), and when. */
  upgraded?: { from: WizardKind; domainId: string; at?: string };
}

export interface Certification {
  by?: string;
  at?: string;
  note?: string;
}

/** Something in a column worth a look, as a code the console words (see ColumnProfiler on the server). */
export interface ProfileProblem {
  kind: 'ALL_EMPTY' | 'MOSTLY_EMPTY' | 'TYPE_MISMATCH' | 'MOSTLY_NUMBERS' | 'CONSTANT';
  /** The share (0 to 1) concerned: empty values, or values that don't fit. */
  share?: number;
  /** Example values, with the file line each is on (header included). */
  examples?: Array<{ value?: string; line?: number }>;
}

export interface ColumnProfile {
  name: string;
  table?: string;
  type: ColumnType;
  values: number;
  empty: number;
  distinct: number;
  /** More distinct values than were counted: `distinct` is a lower bound. */
  distinctAtLeast?: boolean;
  /** Share (0 to 1) of non-empty values that read as `type`. */
  typeConfidence?: number;
  min?: string | number;
  max?: string | number;
  minLength?: number;
  maxLength?: number;
  histogram?: { kind: 'RANGE' | 'TOP'; approximate?: boolean; bins: Array<{ from?: number; to?: number; value?: string; count: number }> };
  problems: ProfileProblem[];
}

/** Each column's profile over the source's first rows. */
export interface DatasetProfile {
  rows: number;
  truncated: boolean;
  /** FILE: types detected from the text (with a confidence); DATABASE: the source's own types. */
  typesFrom?: 'FILE' | 'DATABASE';
  columns: ColumnProfile[];
}

/** The datasets the caller can see (certified first, then by name), and whether they may certify. */
export interface DatasetList {
  datasets: DatasetSummary[];
  canCertify: boolean;
}

/** Who a dataset is shared with: everyone who can use datasets, or (restricted) only the entries. */
export interface Sharing {
  restricted: boolean;
  entries: SharingEntry[];
}

export interface SharingEntry {
  recipient: string;
  type: 'USER' | 'ROLE';
  /** READ sees and uses it; WRITE also changes it. */
  access: 'READ' | 'WRITE';
}

export interface SourceColumn {
  name: string;
  type: ColumnType;
  sourceType?: string;
  nullable?: boolean;
  table?: string;
}

export interface Sample {
  columns: SourceColumn[];
  rows: Array<Array<string | number | boolean | null>>;
  truncated: boolean;
  /** An Excel workbook's sheets, so the one to read can be chosen. */
  sheets?: string[];
}

/** A column of a model preview: a definition column grouped by (FIELD) or a model measure (MEASURE). */
export interface PreviewColumn {
  name: string;
  label: string;
  role: 'FIELD' | 'MEASURE';
  type: ColumnType;
  aggregation?: Aggregation;
  format?: string;
}

/** What reports will see (CWBA-67): a small query on the model publishing would generate. */
export interface ModelPreview {
  columns: PreviewColumn[];
  rows: Array<Array<string | number | boolean | null>>;
  truncated: boolean;
  /** How long the preview took on the server. */
  millis: number;
}

export interface PreviewRequest {
  /** The editor's unsaved definition, previewed instead of the stored one. */
  definition?: Definition;
  /** Columns to group by. */
  fields?: string[];
  /** Model measures to total. */
  measures?: string[];
  limit?: number;
  /** Administrators: the rows a member of this role would see (CWBA-75). */
  asRole?: string;
}

/** A published version of a dataset (CWBA-76). */
export interface DatasetVersion {
  number: number;
  author: string;
  at: string;
  note?: string;
  /** The version this one published again. */
  restoredFrom?: number;
  definition?: Definition;
}

/** One change between two versions. */
export interface DatasetChange {
  section: 'name' | 'description' | 'source' | 'columns' | 'dimensions' | 'measures' | 'relationships' | 'security';
  kind: 'ADDED' | 'REMOVED' | 'CHANGED';
  /** The column, dimension, measure, relationship or rule. */
  name?: string;
  /** For a changed item, its properties that differ. */
  fields?: string[];
  before?: unknown;
  after?: unknown;
}

/** What importing a package would do, or did (CWBA-81). */
export interface DatasetImport {
  datasetId: string;
  /** Whether this server has a dataset with the id (updated) or not (created). */
  exists: boolean;
  applied: boolean;
  problems: Problem[];
  /** What would change, or changed, in the dataset here. */
  changes?: DatasetChange[];
  /** For a new dataset, how many published versions came with it. */
  versions?: number;
  published?: { domainId: string; catalogName: string; analysis: boolean };
  warnings?: string[];
}

export interface StagedTable {
  connection: string;
  table: string;
  rows: number;
  columns: Array<{ sourceName: string; name: string; type: ColumnType; sqlType: string }>;
  warnings: string[];
}

export interface ConnectionTable {
  schema?: string;
  name: string;
  /** TABLE or VIEW. */
  type: string;
  /** What a TABLES source lists: "schema.name", or "name" without a schema. */
  qualifiedName: string;
}

export interface TableList {
  tables: ConnectionTable[];
  truncated: boolean;
}

export interface StagingSettings {
  connection?: string;
  schema?: string;
}

/** Where uploaded files are loaded: in effect, as saved, and the server's settings.xml defaults. */
export interface StagingState extends StagingSettings {
  saved: StagingSettings;
  defaults: StagingSettings;
}

/** A report that uses a dataset (CWBA-80): directly, or a dashboard showing one that does (`via`). */
export interface LineageReport {
  path: string;
  title: string;
  /** The file's extension: prpt, prpti, xanalyzer, cda, xdash, xview, xtable, xboard. */
  type: string;
  via?: string;
  references?: Array<{ kind: 'DOMAIN' | 'CATALOG'; name: string; model?: string; fields?: string[] }>;
}

/** When a published model was made independent of its dataset, and by whom (CWBA-348). */
export interface Detached {
  at?: string;
  by?: string;
}

/** What feeds a dataset, and the reports that use what it published. */
export interface DatasetLineage {
  upstream: {
    type?: SourceType;
    connection?: string;
    tables?: string[];
    sql?: string;
    file?: string;
    stagingTable?: string;
    schedule?: string;
    upgradedFrom?: string;
  };
  published: boolean;
  domainId?: string;
  catalogName?: string;
  domainDetached?: Detached;
  catalogDetached?: Detached;
  downstream: LineageReport[];
  /** Reports the caller can't open that use it too. */
  hidden: number;
  /** When the repository's reports were last scanned; none before the first scan. */
  scannedAt?: string;
}

/** Which reports publishing a change would break, and the names each reads that it removes. */
export interface DatasetImpact {
  removed: string[];
  affected: Array<{ path: string; title: string; type: string; via?: string; missing: string[] }>;
  hidden: number;
}

/** The modeling assistant's language model (CWBA-79): none (rules on the server only), Claude, or one on the customer's network. */
export type AssistantProvider = 'NONE' | 'CLAUDE' | 'ON_PREM';

/** The modeling assistant's settings as the server shows them: the API key is never returned. */
export interface AssistantSettings {
  enabled: boolean;
  provider: AssistantProvider;
  model?: string;
  endpoint?: string;
  apiKeySet: boolean;
  /** Suggestions send column names, statistics and a few values outside the server (Claude). */
  sendsData: boolean;
}

/** What an administrator saves: `apiKey` left out keeps the saved key, '' removes it. */
export interface AssistantSettingsChange {
  enabled: boolean;
  provider: AssistantProvider;
  model?: string;
  endpoint?: string;
  apiKey?: string;
}

export type SuggestionKind = 'TYPE' | 'MEASURE' | 'HIERARCHY' | 'DESCRIPTION' | 'JOIN';

/** One thing the assistant proposes; accepting it is the author's call, and `change` says what it does. */
export interface Suggestion {
  /** Stable for the same proposal, so a dismissed one stays dismissed. */
  id: string;
  kind: SuggestionKind;
  /** RULES: worked out on the server. MODEL: from the language model. */
  source: 'RULES' | 'MODEL';
  title: string;
  reason?: string;
  change: Record<string, unknown>;
}

export interface Suggestions {
  provider: AssistantProvider;
  sentData: boolean;
  explanation?: string;
  suggestions: Suggestion[];
  warnings: string[];
}

export interface LoadJob {
  id: string;
  state: 'RUNNING' | 'SUCCEEDED' | 'FAILED' | 'CANCELLED';
  rowsRead: number;
  rowsLoaded: number;
  table?: StagedTable;
  /** When it succeeded: the dataset's new version. */
  version?: string;
  error?: { code: string; message: string; path?: string };
}

/** One load of a file dataset, from the console, the API or its schedule. */
export interface DatasetRefresh {
  id: string;
  /** LOAD read the dataset's files again; REPLACE loaded a new file instead; APPEND added one after them. */
  mode: 'LOAD' | 'REPLACE' | 'APPEND';
  trigger: 'USER' | 'SCHEDULE';
  user?: string;
  /** The new file's name (REPLACE, APPEND). */
  file?: string;
  started: string;
  finished?: string;
  state: 'SUCCEEDED' | 'FAILED';
  rows?: number;
  error?: string;
  warnings: string[];
  /** Whether reports were brought up to date (published datasets). */
  /** A transformation dataset (CWBA-78): its run's log. */
  runLog?: string;
  republished?: boolean;
}

export type RefreshMode = 'REPLACE' | 'APPEND';

/** A file dataset's scheduled reload: a Quartz cron (seconds first, with the year) read in a time zone. */
export interface DatasetSchedule {
  cron: string;
  timeZone?: string;
  jobId?: string;
  /** NORMAL, PAUSED, BLOCKED…: the scheduler's. */
  state?: string;
  owner?: string;
  nextRun?: string;
  lastRun?: string;
}

export interface Problem {
  path: string;
  message: string;
}

/** An error the datasets API explained: its code, the field at fault and every problem found. */
/** One field of a VFS connection type (CWBA-367, CWBA-392): secret ones are write-only. */
export interface VfsField {
  name: string;
  secret: boolean;
  /** The authentication methods it belongs to (none: every one). */
  auth?: string[];
  required: boolean;
  choices?: string[];
}

/** CWBA-376: an S3-compatible store: its endpoint as a template ({region}, {account}… to fill in), region and path-style. */
export interface VfsPreset {
  key: string;
  label: string;
  endpoint: string;
  region?: string;
  pathStyle: boolean;
  hint?: string;
}

/** A kind of VFS connection: every storage provider on the server (CWBA-392). */
export interface VfsType {
  key: string;
  label: string;
  auth: string[];
  fields: VfsField[];
  /** S3: the S3-compatible stores offered as presets. */
  presets?: VfsPreset[];
}

/** CWBA-376: roles or users found on the server for "Shared with", a page at a time. */
export interface Principals {
  names: string[];
  more: boolean;
}

/** What a share lets a role or user do with a VFS connection (CWBA-392); each is separate. */
export type VfsAccess = 'READ' | 'WRITE' | 'SCHEDULED_OUTPUT';
export const VFS_ACCESS: VfsAccess[] = ['READ', 'WRITE', 'SCHEDULED_OUTPUT'];

/** A role or user a connection is shared with, and what it may do. */
export interface VfsShare {
  kind: 'role' | 'user';
  name: string;
  access: VfsAccess[];
}

/** A VFS connection as administrators see it: secrets only say whether one is saved. */
export interface VfsConnection {
  id: string;
  name: string;
  type: string;
  settings: Record<string, string>;
  secrets: Record<string, boolean>;
  /** The bucket (S3, Google Cloud Storage) or container (Azure). */
  container: string;
  prefix?: string;
  shares: VfsShare[];
  createdBy?: string;
  created?: string;
  changedBy?: string;
  changed?: string;
  /** After a save: names shared with that this server doesn't list (kept, with this warning). */
  warnings?: string[];
}

/** A VFS connection as sent: a secret left out or null keeps the saved one, '' removes it; shares left out are kept. */
export interface VfsConnectionChange {
  name?: string;
  type?: string;
  settings?: Record<string, string | null>;
  secrets?: Record<string, string | null>;
  container?: string;
  prefix?: string | null;
  shares?: VfsShare[];
}

export class DatasetError extends Error {
  constructor(
    readonly status: number,
    readonly code: string,
    message: string,
    readonly path?: string,
    readonly problems: Problem[] = [],
  ) {
    super(message);
    this.name = 'DatasetError';
  }
}

const columnType = z.enum(COLUMN_TYPES);
const detachedSchema = z.object({ at: z.string().optional(), by: z.string().optional() });
const summarySchema = z.object({
  id: z.string(),
  name: z.string(),
  description: z.string().optional(),
  owner: z.string().optional(),
  sourceType: z.enum(['FILE', 'SQL', 'TABLES']).optional(),
  version: z.string(),
  updated: z.string(),
  published: z
    .object({ domainId: z.string(), catalogName: z.string(), domainDetached: detachedSchema.optional(), catalogDetached: detachedSchema.optional() })
    .optional(),
  certification: z.object({ by: z.string().optional(), at: z.string().optional(), note: z.string().optional() }).optional(),
  warning: z
    .object({ kind: z.literal('REFRESH_FAILED'), at: z.string().optional(), trigger: z.enum(['USER', 'SCHEDULE']).optional(), message: z.string().optional() })
    .optional(),
  upgraded: z.object({ from: z.enum(['CSV', 'SQL', 'MULTI_TABLE']), domainId: z.string(), at: z.string().optional() }).optional(),
});
const wizardKind = z.enum(['CSV', 'SQL', 'MULTI_TABLE']);
const wizardSourcesSchema = z.object({
  sources: z.array(
    z.object({
      domainId: z.string(),
      name: z.string().optional(),
      kind: wizardKind,
      status: z.enum(['READY', 'UPGRADED', 'UNREADABLE']),
      reason: z.string().optional(),
      datasetId: z.string().optional(),
    }),
  ),
});
const wizardPreviewSchema = z.object({
  domainId: z.string(),
  name: z.string().optional(),
  kind: wizardKind,
  datasetId: z.string().optional(),
  unreadable: z.string().optional(),
  definition: z.looseObject({ name: z.string() }).optional(),
  notes: z.array(z.string()),
  publish: z.object({ unpublishable: z.string().optional(), differences: z.array(z.string()) }).optional(),
}) as unknown as z.ZodType<WizardPreview>;
const sharingSchema = z.object({
  restricted: z.boolean(),
  entries: z.array(z.object({ recipient: z.string(), type: z.enum(['USER', 'ROLE']), access: z.enum(['READ', 'WRITE']) })),
});
const listSchema = z.object({ datasets: z.array(summarySchema), canCertify: z.boolean().optional() });
const definitionSchema = z.looseObject({ name: z.string() }) as unknown as z.ZodType<Definition>;
const sampleSchema = z.object({
  columns: z.array(
    z.object({ name: z.string(), type: columnType, sourceType: z.string().optional(), nullable: z.boolean().optional(), table: z.string().optional() }),
  ),
  rows: z.array(z.array(z.union([z.string(), z.number(), z.boolean(), z.null()]))),
  truncated: z.boolean(),
  sheets: z.array(z.string()).optional(),
});
const versionsSchema = z.object({
  versions: z.array(
    z.object({ number: z.number(), author: z.string(), at: z.string(), note: z.string().optional(), restoredFrom: z.number().optional() }),
  ),
});
const changesSchema = z.object({
  changes: z.array(
    z.object({
      section: z.enum(['name', 'description', 'source', 'columns', 'dimensions', 'measures', 'relationships', 'security']),
      kind: z.enum(['ADDED', 'REMOVED', 'CHANGED']),
      name: z.string().optional(),
      fields: z.array(z.string()).optional(),
      before: z.unknown().optional(),
      after: z.unknown().optional(),
    }),
  ),
});
const importSchema = z.object({
  datasetId: z.string(),
  exists: z.boolean(),
  applied: z.boolean(),
  problems: z.array(z.object({ path: z.string(), message: z.string() })),
  changes: changesSchema.shape.changes.optional(),
  versions: z.number().optional(),
  published: z.object({ domainId: z.string(), catalogName: z.string(), analysis: z.boolean() }).optional(),
  warnings: z.array(z.string()).optional(),
});
const previewSchema = z.object({
  columns: z.array(
    z.object({
      name: z.string(),
      label: z.string(),
      role: z.enum(['FIELD', 'MEASURE']),
      type: columnType,
      aggregation: z.enum(AGGREGATIONS).optional(),
      format: z.string().optional(),
    }),
  ),
  rows: z.array(z.array(z.union([z.string(), z.number(), z.boolean(), z.null()]))),
  truncated: z.boolean(),
  millis: z.number(),
});
const profileSchema = z.object({
  rows: z.number(),
  truncated: z.boolean(),
  typesFrom: z.enum(['FILE', 'DATABASE']).optional(),
  columns: z.array(
    z.object({
      name: z.string(),
      table: z.string().optional(),
      type: columnType,
      values: z.number(),
      empty: z.number(),
      distinct: z.number(),
      distinctAtLeast: z.boolean().optional(),
      typeConfidence: z.number().optional(),
      min: z.union([z.string(), z.number()]).optional(),
      max: z.union([z.string(), z.number()]).optional(),
      minLength: z.number().optional(),
      maxLength: z.number().optional(),
      histogram: z
        .object({
          kind: z.enum(['RANGE', 'TOP']),
          approximate: z.boolean().optional(),
          bins: z.array(z.object({ from: z.number().optional(), to: z.number().optional(), value: z.string().optional(), count: z.number() })),
        })
        .optional(),
      problems: z.array(
        z.object({
          kind: z.enum(['ALL_EMPTY', 'MOSTLY_EMPTY', 'TYPE_MISMATCH', 'MOSTLY_NUMBERS', 'CONSTANT']),
          share: z.number().optional(),
          examples: z.array(z.object({ value: z.string().optional(), line: z.number().optional() })).optional(),
        }),
      ),
    }),
  ),
});
const stagedSchema = z.object({
  connection: z.string(),
  table: z.string(),
  rows: z.number(),
  columns: z.array(z.object({ sourceName: z.string(), name: z.string(), type: columnType, sqlType: z.string() })),
  warnings: z.array(z.string()),
});
/** An optional string the server may send as null: read as absent. */
const optionalString = z
  .string()
  .nullish()
  .transform((v) => v ?? undefined);
const publishedSchema = z.object({
  domainId: z.string(),
  modelId: z.string(),
  catalogName: z.string(),
  analysis: z.boolean(),
  warnings: z.array(z.string()),
});
const tableListSchema = z.object({
  tables: z.array(z.object({ schema: optionalString, name: z.string(), type: z.string(), qualifiedName: z.string() })),
  truncated: z.boolean(),
});
const stagingSettingsSchema = z.object({ connection: optionalString, schema: optionalString });
const stagingStateSchema = stagingSettingsSchema.extend({ saved: stagingSettingsSchema, defaults: stagingSettingsSchema });
const pulledSchema = z.object({
  file: z.object({ name: z.string(), modified: z.string().optional(), size: z.number().optional(), fetchedAt: z.string().optional() }),
  unchanged: z.boolean(),
});
const fileConnectionsSchema = z.object({ connections: z.array(z.object({ name: z.string(), type: z.string().nullish().transform((v) => v ?? undefined) })) });
const remoteFilesSchema = z.object({ files: z.array(z.object({ name: z.string(), modified: z.string(), size: z.number() })) });
const fileConnectionAccessSchema = z.array(z.object({ name: z.string(), type: z.string(), allowed: z.boolean(), root: z.string().optional() }));
const transformationSettingsSchema = z.object({ folder: z.string(), allowCodeSteps: z.boolean() });
const vfsConnectionSchema = z.object({
  id: z.string(),
  name: z.string(),
  type: z.string(),
  settings: z.record(z.string(), z.string()).default({}),
  secrets: z.record(z.string(), z.boolean()).default({}),
  container: z.string(),
  prefix: z.string().nullish().transform((v) => v ?? undefined),
  shares: z
    .array(z.object({ kind: z.enum(['role', 'user']), name: z.string(), access: z.array(z.enum(['READ', 'WRITE', 'SCHEDULED_OUTPUT'])) }))
    .default([]),
  createdBy: z.string().optional(),
  created: z.string().optional(),
  changedBy: z.string().optional(),
  changed: z.string().optional(),
  warnings: z.array(z.string()).nullish().transform((v) => v ?? undefined),
});
const principalsSchema = z.object({ names: z.array(z.string()), more: z.boolean() });
const vfsTypesSchema = z.array(
  z.object({
    key: z.string(),
    label: z.string(),
    auth: z.array(z.string()),
    fields: z.array(
      z.object({
        name: z.string(),
        secret: z.boolean(),
        auth: z.array(z.string()).nullish().transform((v) => v ?? undefined),
        required: z.boolean(),
        choices: z.array(z.string()).nullish().transform((v) => v ?? undefined),
      }),
    ),
    presets: z
      .array(
        z.object({
          key: z.string(),
          label: z.string(),
          endpoint: z.string(),
          region: z.string().nullish().transform((v) => v ?? undefined),
          pathStyle: z.boolean(),
          hint: z.string().nullish().transform((v) => v ?? undefined),
        }),
      )
      .nullish()
      .transform((v) => v ?? undefined),
  }),
);
const apiConnectionsSchema = z.array(z.object({ name: z.string(), baseUrl: z.string(), headers: z.array(z.string()).optional() }));
const lineageReportSchema = z.object({
  path: z.string(),
  title: z.string(),
  type: z.string(),
  via: z.string().optional(),
  references: z
    .array(z.object({ kind: z.enum(['DOMAIN', 'CATALOG']), name: z.string(), model: z.string().optional(), fields: z.array(z.string()).optional() }))
    .optional(),
});
const lineageSchema = z.object({
  upstream: z.object({
    type: z.enum(['FILE', 'SQL', 'TABLES']).optional(),
    connection: z.string().optional(),
    tables: z.array(z.string()).optional(),
    sql: z.string().optional(),
    file: z.string().optional(),
    stagingTable: z.string().optional(),
    schedule: z.string().optional(),
    upgradedFrom: z.string().optional(),
  }),
  published: z.boolean(),
  domainId: z.string().optional(),
  catalogName: z.string().optional(),
  domainDetached: detachedSchema.optional(),
  catalogDetached: detachedSchema.optional(),
  downstream: z.array(lineageReportSchema).default([]),
  hidden: z.number().default(0),
  scannedAt: z.string().optional(),
});
const impactSchema = z.object({
  removed: z.array(z.string()).default([]),
  affected: z
    .array(z.object({ path: z.string(), title: z.string(), type: z.string(), via: z.string().optional(), missing: z.array(z.string()).default([]) }))
    .default([]),
  hidden: z.number().default(0),
});
const assistantProviderSchema = z.enum(['NONE', 'CLAUDE', 'ON_PREM']);
const assistantSettingsSchema = z.object({
  enabled: z.boolean(),
  provider: assistantProviderSchema,
  model: z.string().optional(),
  endpoint: z.string().optional(),
  apiKeySet: z.boolean().default(false),
  sendsData: z.boolean().default(false),
});
const suggestionsSchema = z.object({
  provider: assistantProviderSchema,
  sentData: z.boolean(),
  explanation: z.string().optional(),
  suggestions: z.array(
    z.object({
      id: z.string(),
      kind: z.enum(['TYPE', 'MEASURE', 'HIERARCHY', 'DESCRIPTION', 'JOIN']),
      source: z.enum(['RULES', 'MODEL']),
      title: z.string(),
      reason: z.string().optional(),
      change: z.record(z.string(), z.unknown()),
    }),
  ),
  warnings: z.array(z.string()).default([]),
});
const loadJobSchema = z.object({
  id: z.string(),
  state: z.enum(['RUNNING', 'SUCCEEDED', 'FAILED', 'CANCELLED']),
  rowsRead: z.number(),
  rowsLoaded: z.number(),
  table: stagedSchema.optional(),
  version: z.string().optional(),
  error: z.object({ code: z.string(), message: z.string(), path: z.string().optional() }).optional(),
});
const refreshSchema = z.object({
  id: z.string(),
  mode: z.enum(['LOAD', 'REPLACE', 'APPEND']),
  trigger: z.enum(['USER', 'SCHEDULE']),
  user: optionalString,
  file: optionalString,
  started: z.string(),
  finished: optionalString,
  state: z.enum(['SUCCEEDED', 'FAILED']),
  rows: z.number().nullish().transform((v) => v ?? undefined),
  error: optionalString,
  warnings: z.array(z.string()).optional().default([]),
  republished: z.boolean().nullish().transform((v) => v ?? undefined),
  runLog: optionalString,
});
const scheduleSchema = z.object({
  cron: z.string(),
  timeZone: optionalString,
  jobId: optionalString,
  state: optionalString,
  owner: optionalString,
  nextRun: optionalString,
  lastRun: optionalString,
});
const errorSchema = z.object({
  code: z.string(),
  message: z.string(),
  path: z.string().optional(),
  problems: z.array(z.object({ path: z.string(), message: z.string() })).optional(),
});

const enc = encodeURIComponent;
/** `"3"` or `W/"3"` -> `3`. */
const versionOf = (response: Response) => (response.headers.get('ETag') ?? '').replace(/^W\//, '').replace(/^"|"$/g, '');
const ifMatch = (version: string) => `"${version}"`;

/** The response's JSON, or a DatasetError built from its error body. */
async function read<T>(response: Response, schema: z.ZodType<T>): Promise<T> {
  const type = response.headers.get('Content-Type') ?? '';
  const body: unknown = type.includes('json') ? await response.json().catch(() => null) : null;
  if (!response.ok) {
    const error = errorSchema.safeParse(body);
    if (error.success) {
      throw new DatasetError(response.status, error.data.code, error.data.message, error.data.path, error.data.problems ?? []);
    }
    throw new ApiError(response.status, response.url, `${response.status} ${response.statusText}`.trim());
  }
  return schema.parse(body);
}

export interface DatasetSource {
  list(signal?: AbortSignal): Promise<DatasetList>;
  /** Certify Datasets permission: certifies the dataset as trusted, as the caller, with an optional note. */
  certify(id: string, note?: string): Promise<Stored>;
  /** Certify Datasets permission: withdraws the dataset's certification. */
  uncertify(id: string): Promise<Stored>;
  get(id: string, signal?: AbortSignal): Promise<Stored>;
  create(definition: Definition): Promise<Stored>;
  update(id: string, definition: Definition, version: string): Promise<Stored>;
  /** Deletes the dataset. Unless `confirm`, refused (409 in-use, each report in `problems`) when reports use it (CWBA-80). */
  remove(id: string, version: string, confirm?: boolean): Promise<void>;
  /** The first rows of the source; for a TABLES source with several tables, of `table` (the first by default). */
  sample(id: string, limit?: number, table?: string): Promise<Sample>;
  /** Each column's profile over the source's first rows (a file's 100,000; a database's 1,000); `table` as for sample. */
  profile(id: string, table?: string): Promise<DatasetProfile>;
  /**
   * What reports will see: fields grouped by and measures totalled through the model publishing would generate. With
   * `definition`, the editor's unsaved definition is previewed; nothing is stored. The server stops it after 15 seconds.
   */
  previewModel(id: string, request: PreviewRequest, signal?: AbortSignal): Promise<ModelPreview>;
  /** Loads a FILE dataset's file into its staging table; the dataset's version changes. */
  stage(id: string, version: string): Promise<{ table: StagedTable; version: string }>;
  /** Starts loading a FILE dataset's file in the background. */
  startLoad(id: string, version: string): Promise<LoadJob>;
  /** The dataset's running or last background load. */
  loadStatus(id: string): Promise<LoadJob>;
  /** Asks the running background load to stop. */
  cancelLoad(id: string): Promise<LoadJob>;
  /** Uploads the dataset's CSV file; the server records it in `source.file` and the version changes. */
  uploadFile(id: string, version: string, file: File): Promise<Stored>;
  /**
   * Publishes the dataset for reporting (its metadata domain and, with measures, its Mondrian catalog).
   * The version changes on the first publish, when the names reports use are fixed.
   */
  publish(id: string, version: string, note?: string): Promise<{ version: string; published: Published }>;
  /**
   * Gives a domain or catalog made independent in Studio Models back to the dataset (CWBA-348): the next publish
   * replaces it, and the changes made to it meanwhile are lost then.
   */
  reattach(id: string, version: string, artifact: 'domain' | 'catalog' | 'both'): Promise<Stored>;
  /** The dataset as files to review and promote: a zip of dataset.json, versions.json, the generated XMI and Mondrian (CWBA-81). */
  exportPackage(id: string): Promise<Blob>;
  /**
   * Imports an exported zip (or a dataset.json). Without `apply`, only the checks and what would change; with it,
   * created or updated, and with `publish`, published as the next version.
   */
  importPackage(file: Blob, options: { apply: boolean; publish: boolean }): Promise<DatasetImport>;
  /** Each publish of the dataset, newest first (CWBA-76). */
  versions(id: string, signal?: AbortSignal): Promise<DatasetVersion[]>;
  /** What changed from version `from` to version `to`, or to the dataset as it is now. */
  diffVersions(id: string, from: number, to?: number, signal?: AbortSignal): Promise<DatasetChange[]>;
  /** Publishes version `number` again, as the next version; the dataset's version changes. */
  restoreVersion(id: string, number: number, version: string, note?: string): Promise<{ version: string; published: Published }>;
  /**
   * Starts refreshing a file dataset with a new file: REPLACE loads it instead of the dataset's files,
   * APPEND after them. Refused (422, every difference in `problems`) when its columns differ. Strict:
   * a value that doesn't fit fails the job and the dataset keeps its data. Follow it with loadStatus.
   */
  refreshWithFile(id: string, version: string, file: File, mode: RefreshMode): Promise<LoadJob>;
  /** The dataset's loads, newest first. */
  refreshes(id: string, signal?: AbortSignal): Promise<DatasetRefresh[]>;
  /** The dataset's scheduled reload, or null when it has none. */
  schedule(id: string, signal?: AbortSignal): Promise<DatasetSchedule | null>;
  /** Schedules the dataset's reload, replacing its schedule; the caller owns the job. */
  setSchedule(id: string, schedule: { cron: string; timeZone?: string }): Promise<DatasetSchedule>;
  /** Stops the dataset's scheduled reloads. */
  removeSchedule(id: string): Promise<void>;
  /** Who the dataset is shared with; the version is the sharing's own. */
  sharing(id: string, signal?: AbortSignal): Promise<{ sharing: Sharing; version: string }>;
  /** Owner or administrator: replace who the dataset is shared with. */
  setSharing(id: string, sharing: Sharing, version: string): Promise<{ sharing: Sharing; version: string }>;
  /** Joins the dataset's tables could use: the database's foreign keys, then key-like names; not those it has. */
  suggestJoins(id: string, signal?: AbortSignal): Promise<JoinSuggestion[]>;
  /** The Data Source Wizard's sources still on the server, and whether each can be upgraded. */
  wizardSources(signal?: AbortSignal): Promise<WizardSource[]>;
  /** A wizard source opened read-only: the dataset upgrading would make; nothing is stored. */
  wizardSource(domainId: string, signal?: AbortSignal): Promise<WizardPreview>;
  /**
   * Upgrades a wizard source to a dataset the caller owns, or returns the dataset it was upgraded to. The source is
   * left as it is: reports keep running on it until the dataset is published.
   */
  upgradeWizardSource(domainId: string): Promise<Stored & { created: boolean }>;
  /** Where the original files of the wizard source a dataset was upgraded from download (a zip). */
  wizardOriginalUrl(id: string): string;
  /**
   * Fetches a remote file dataset's file now (CWBA-77): the newest file matching its pattern, or what its REST path
   * answers. It becomes the dataset's file and the version changes; `unchanged` when `onlyNew` and nothing newer arrived.
   */
  pull(id: string, version: string, onlyNew?: boolean): Promise<{ version: string; file: NonNullable<RemoteSource['lastFile']>; unchanged: boolean }>;
  /** A PDI transformation in the repository (CWBA-78): its steps and its parameters with their defaults. */
  describeTransformation(path: string, signal?: AbortSignal): Promise<{ steps: string[]; parameters: Record<string, string | null> }>;
  /** Where a transformation run's log opens (text). */
  runLogUrl(id: string, logId: string): string;
  /** PDI's VFS connections a remote file dataset may read from. */
  fileConnections(signal?: AbortSignal): Promise<Array<{ name: string; type?: string }>>;
  /** The files in a folder of a VFS connection matching a pattern, newest first. */
  remoteFiles(connection: string, folder: string, pattern: string, signal?: AbortSignal): Promise<Array<{ name: string; modified: string; size: number }>>;
  /** The subfolders of a folder of a file connection, to browse under its root (CWBA-367). */
  remoteFolders(connection: string, folder: string, signal?: AbortSignal): Promise<string[]>;
  /** Administrators: the VFS connections (CWBA-367, CWBA-392); secrets only say whether one is saved. */
  vfsConnections(signal?: AbortSignal): Promise<VfsConnection[]>;
  /** Administrators: the kinds this server can make, with their fields. */
  vfsConnectionTypes(signal?: AbortSignal): Promise<VfsType[]>;
  createVfsConnection(change: VfsConnectionChange): Promise<VfsConnection>;
  updateVfsConnection(id: string, change: VfsConnectionChange): Promise<VfsConnection>;
  /** Refused (409 in-use, the datasets in `problems`) while datasets read from it, unless `confirm`. */
  deleteVfsConnection(id: string, confirm?: boolean): Promise<void>;
  /** Lists the root without saving; with `id`, the saved secrets fill those left out. The error holds no secret. */
  testVfsConnection(change: VfsConnectionChange | null, id?: string): Promise<{ ok: boolean; error?: string }>;
  /** Administrators (CWBA-376): roles or users whose names contain `q`, searched on the server. */
  vfsPrincipals(kind: 'roles' | 'users', q: string, signal?: AbortSignal): Promise<Principals>;
  /** The named API connections for REST sources (names, addresses and header names). */
  apiConnections(signal?: AbortSignal): Promise<ApiConnectionView[]>;
  /** Administrators: replace the API connections. */
  setApiConnections(connections: ApiConnectionChange[]): Promise<ApiConnectionView[]>;
  /** Administrators: every VFS connection and whether datasets may use it (review of #30). */
  fileConnectionAccess(signal?: AbortSignal): Promise<FileConnectionAccess[]>;
  setFileConnectionAccess(allowed: Array<{ name: string; root?: string }>): Promise<FileConnectionAccess[]>;
  /** Administrators: where transformations come from, whether code steps are allowed (review of #31). */
  transformationSettings(signal?: AbortSignal): Promise<TransformationSettings>;
  setTransformationSettings(settings: TransformationSettings): Promise<TransformationSettings>;
  /** What feeds the dataset and the reports that use it; `refresh` scans the repository for changed reports first (CWBA-80). */
  lineage(id: string, refresh?: boolean, signal?: AbortSignal): Promise<DatasetLineage>;
  /** Which reports publishing the changed `definition` would break. */
  impact(id: string, definition: Definition): Promise<DatasetImpact>;
  /**
   * What the modeling assistant proposes for the dataset, or the editor's unsaved `definition` (CWBA-79). Nothing is
   * applied. 404 when an administrator turned the assistant off.
   */
  suggestions(id: string, definition?: Definition, signal?: AbortSignal): Promise<Suggestions>;
  /** The modeling assistant's settings (the console hides the assistant when it is off). */
  assistant(signal?: AbortSignal): Promise<AssistantSettings>;
  /** Administrators: turn the assistant on or off and choose its language model. */
  setAssistant(settings: AssistantSettingsChange): Promise<AssistantSettings>;
  /** Database connection names, for SQL and TABLES sources. */
  connections(signal?: AbortSignal): Promise<string[]>;
  /** The tables and views on a connection, for a TABLES source. */
  tables(connection: string, signal?: AbortSignal): Promise<TableList>;
  /** Where uploaded files are loaded. */
  staging(signal?: AbortSignal): Promise<StagingState>;
  /** Administrators: change where uploaded files are loaded; empty values go back to the server's defaults. */
  setStaging(settings: StagingSettings): Promise<StagingState>;
}

export const httpDatasetSource: DatasetSource = {
  async list(signal) {
    const body = await getJson(BASE, listSchema, signal);
    return { datasets: body.datasets, canCertify: body.canCertify ?? false };
  },
  async certify(id, note) {
    const response = await send('PUT', `${BASE}/${enc(id)}/certification`, {
      body: JSON.stringify(note?.trim() ? { note: note.trim() } : {}),
      contentType: 'application/json',
      accept: 'application/json',
    });
    return { definition: await read(response, definitionSchema), version: versionOf(response) };
  },
  async uncertify(id) {
    const response = await send('DELETE', `${BASE}/${enc(id)}/certification`, { accept: 'application/json' });
    return { definition: await read(response, definitionSchema), version: versionOf(response) };
  },
  async get(id, signal) {
    const response = await getResponse(`${BASE}/${enc(id)}`, signal);
    return { definition: await read(response, definitionSchema), version: versionOf(response) };
  },
  async create(definition) {
    const response = await send('POST', BASE, { body: JSON.stringify(definition), contentType: 'application/json', accept: 'application/json' });
    return { definition: await read(response, definitionSchema), version: versionOf(response) };
  },
  async update(id, definition, version) {
    const response = await send('PUT', `${BASE}/${enc(id)}`, {
      body: JSON.stringify(definition),
      contentType: 'application/json',
      accept: 'application/json',
      headers: { 'If-Match': ifMatch(version) },
    });
    return { definition: await read(response, definitionSchema), version: versionOf(response) };
  },
  async remove(id, version, confirm) {
    const response = await send('DELETE', `${BASE}/${enc(id)}${confirm ? '?confirm=true' : ''}`, { accept: 'application/json', headers: { 'If-Match': ifMatch(version) } });
    if (!response.ok) await read(response, z.unknown());
  },
  async previewModel(id, request, signal) {
    // Aborted when a newer preview replaces it; the server also stops the caller's previous preview query.
    const response = await send('POST', `${BASE}/${enc(id)}/preview`, {
      body: JSON.stringify(request),
      contentType: 'application/json',
      accept: 'application/json',
      signal,
    });
    return read(response, previewSchema);
  },
  async sample(id, limit = 100, table) {
    const response = await send('POST', `${BASE}/${enc(id)}/sample?limit=${limit}${table ? `&table=${enc(table)}` : ''}`, { accept: 'application/json' });
    return read(response, sampleSchema);
  },
  async profile(id, table) {
    const response = await send('POST', `${BASE}/${enc(id)}/profile${table ? `?table=${enc(table)}` : ''}`, { accept: 'application/json' });
    return read(response, profileSchema);
  },
  async stage(id, version) {
    const response = await send('POST', `${BASE}/${enc(id)}/stage`, { accept: 'application/json', headers: { 'If-Match': ifMatch(version) } });
    return { table: await read(response, stagedSchema), version: versionOf(response) };
  },
  async startLoad(id, version) {
    const response = await send('POST', `${BASE}/${enc(id)}/stage?async=true`, { accept: 'application/json', headers: { 'If-Match': ifMatch(version) } });
    return read(response, loadJobSchema);
  },
  async loadStatus(id) {
    return read(await getResponse(`${BASE}/${enc(id)}/stage`), loadJobSchema);
  },
  async cancelLoad(id) {
    return read(await send('DELETE', `${BASE}/${enc(id)}/stage`, { accept: 'application/json' }), loadJobSchema);
  },
  async uploadFile(id, version, file) {
    const response = await send('PUT', `${BASE}/${enc(id)}/file?name=${enc(file.name)}`, {
      body: file,
      contentType: file.type || 'text/csv',
      accept: 'application/json',
      headers: { 'If-Match': ifMatch(version) },
    });
    return { definition: await read(response, definitionSchema), version: versionOf(response) };
  },
  async publish(id, version, note) {
    const response = await send('POST', `${BASE}/${enc(id)}/publish`, {
      accept: 'application/json',
      headers: { 'If-Match': ifMatch(version) },
      ...(note?.trim() ? { body: JSON.stringify({ note: note.trim() }), contentType: 'application/json' } : {}),
    });
    return { published: await read(response, publishedSchema), version: versionOf(response) };
  },
  async reattach(id, version, artifact) {
    const response = await send('POST', `${BASE}/${enc(id)}/reattach`, {
      body: JSON.stringify({ artifact }),
      contentType: 'application/json',
      accept: 'application/json',
      headers: { 'If-Match': ifMatch(version) },
    });
    return { definition: await read(response, definitionSchema), version: versionOf(response) };
  },
  async exportPackage(id) {
    const response = await getResponse(`${BASE}/${enc(id)}/export`, undefined, 'application/zip');
    if (!response.ok) await read(response, z.unknown());
    return response.blob();
  },
  async importPackage(file, { apply, publish }) {
    const response = await send('POST', `${BASE}/import?apply=${apply}&publish=${publish}`, {
      body: file,
      contentType: file.type === 'application/json' ? 'application/json' : 'application/zip',
      accept: 'application/json',
    });
    return read(response, importSchema);
  },
  async versions(id, signal) {
    return (await read(await getResponse(`${BASE}/${enc(id)}/versions`, signal), versionsSchema)).versions;
  },
  async diffVersions(id, from, to, signal) {
    const path = `${BASE}/${enc(id)}/versions/${from}/diff${to ? `?to=${to}` : ''}`;
    return (await read(await getResponse(path, signal), changesSchema)).changes;
  },
  async restoreVersion(id, number, version, note) {
    const response = await send('POST', `${BASE}/${enc(id)}/versions/${number}/restore`, {
      accept: 'application/json',
      headers: { 'If-Match': ifMatch(version) },
      ...(note?.trim() ? { body: JSON.stringify({ note: note.trim() }), contentType: 'application/json' } : {}),
    });
    return { published: await read(response, publishedSchema), version: versionOf(response) };
  },
  async refreshWithFile(id, version, file, mode) {
    const response = await send('POST', `${BASE}/${enc(id)}/files?mode=${mode.toLowerCase()}&name=${enc(file.name)}`, {
      body: file,
      contentType: file.type || 'application/octet-stream',
      accept: 'application/json',
      headers: { 'If-Match': ifMatch(version) },
    });
    return read(response, loadJobSchema);
  },
  async refreshes(id, signal) {
    return (await read(await getResponse(`${BASE}/${enc(id)}/refreshes`, signal), z.object({ refreshes: z.array(refreshSchema) }))).refreshes;
  },
  async schedule(id, signal) {
    const response = await getResponse(`${BASE}/${enc(id)}/schedule`, signal);
    if (response.status === 404) {
      // 404 also means "no such dataset": tell them apart by the message the server sends.
      const body: unknown = await response.clone().json().catch(() => null);
      const parsed = errorSchema.safeParse(body);
      if (parsed.success && /isn't scheduled/.test(parsed.data.message)) return null;
    }
    return read(response, scheduleSchema);
  },
  async setSchedule(id, schedule) {
    const response = await send('PUT', `${BASE}/${enc(id)}/schedule`, { body: JSON.stringify(schedule), contentType: 'application/json', accept: 'application/json' });
    return read(response, scheduleSchema);
  },
  async removeSchedule(id) {
    const response = await send('DELETE', `${BASE}/${enc(id)}/schedule`, { accept: 'application/json' });
    if (!response.ok) await read(response, z.unknown());
  },
  async sharing(id, signal) {
    const response = await getResponse(`${BASE}/${enc(id)}/acl`, signal);
    return { sharing: await read(response, sharingSchema), version: versionOf(response) };
  },
  async setSharing(id, sharing, version) {
    const response = await send('PUT', `${BASE}/${enc(id)}/acl`, {
      body: JSON.stringify(sharing),
      contentType: 'application/json',
      accept: 'application/json',
      headers: { 'If-Match': ifMatch(version) },
    });
    return { sharing: await read(response, sharingSchema), version: versionOf(response) };
  },
  async wizardSources(signal) {
    try {
      return (await read(await getResponse(`${BASE}/wizard-sources`, signal), wizardSourcesSchema)).sources;
    } catch (e) {
      // Before CWBA-64 the path reads as a dataset id: "No dataset with id wizard-sources".
      if (!((e instanceof DatasetError || e instanceof ApiError) && e.status === 404)) throw e;
    }
    // A server without upgrades (before CWBA-64) can only list them.
    const body = await getJson(`${PLUGIN_ROOT}/data-access/api/datasource/dsw/ids`, z.object({ Item: z.union([z.string(), z.array(z.string())]).optional() }), signal);
    const ids = body.Item === undefined ? [] : Array.isArray(body.Item) ? body.Item : [body.Item];
    return ids.map((domainId) => ({ domainId, name: domainId.replace(/\.xmi$/, ''), status: 'LISTED' as const }));
  },
  async suggestJoins(id, signal) {
    const schema = z.object({
      suggestions: z.array(
        z.object({ fromTable: z.string(), fromColumn: z.string(), toTable: z.string(), toColumn: z.string(), reason: z.enum(['FOREIGN_KEY', 'NAME']) }),
      ),
    });
    return (await read(await getResponse(`${BASE}/${enc(id)}/relationships/suggestions`, signal), schema)).suggestions;
  },
  async wizardSource(domainId, signal) {
    return read(await getResponse(`${BASE}/wizard-sources/${enc(domainId)}`, signal), wizardPreviewSchema);
  },
  async upgradeWizardSource(domainId) {
    const response = await send('POST', `${BASE}/wizard-sources/${enc(domainId)}/upgrade`, { accept: 'application/json' });
    return { definition: await read(response, definitionSchema), version: versionOf(response), created: response.status === 201 };
  },
  wizardOriginalUrl(id) {
    return `${BASE}/${enc(id)}/wizard-original`;
  },
  async connections(signal) {
    const items = z.object({
      Item: z
        .union([z.string(), z.array(z.string())])
        .nullish()
        .transform((v) => (v == null ? [] : Array.isArray(v) ? v : [v])),
    });
    return (await getJson(`${PLUGIN_ROOT}/data-access/api/datasource/jdbc/connection`, items, signal)).Item.sort((a, b) => a.localeCompare(b));
  },
  async pull(id, version, onlyNew) {
    const response = await send('POST', `${BASE}/${enc(id)}/pull${onlyNew ? '?onlyNew=true' : ''}`, {
      accept: 'application/json',
      headers: { 'If-Match': ifMatch(version) },
    });
    const body = await read(response, pulledSchema);
    return { ...body, version: versionOf(response) };
  },
  async describeTransformation(path, signal) {
    const schema = z.object({ steps: z.array(z.string()), parameters: z.record(z.string(), z.string().nullable()).default({}) });
    return read(await getResponse(`${PLUGIN_ROOT}/data-access/api/v2/connections/transformation?path=${enc(path)}`, signal), schema);
  },
  runLogUrl(id, logId) {
    return `${BASE}/${enc(id)}/runlogs/${enc(logId)}`;
  },
  async fileConnections(signal) {
    return (await read(await getResponse(`${PLUGIN_ROOT}/data-access/api/v2/connections/files`, signal), fileConnectionsSchema)).connections;
  },
  async remoteFiles(connection, folder, pattern, signal) {
    const query = `folder=${enc(folder)}${pattern ? `&pattern=${enc(pattern)}` : ''}`;
    return (await read(await getResponse(`${PLUGIN_ROOT}/data-access/api/v2/connections/files/${enc(connection)}?${query}`, signal), remoteFilesSchema)).files;
  },
  async remoteFolders(connection, folder, signal) {
    const schema = z.object({ folders: z.array(z.string()) });
    return (await read(await getResponse(`${PLUGIN_ROOT}/data-access/api/v2/connections/files/${enc(connection)}/folders?folder=${enc(folder)}`, signal), schema))
      .folders;
  },
  async vfsConnections(signal) {
    return read(await getResponse(VFS, signal), z.array(vfsConnectionSchema));
  },
  async vfsConnectionTypes(signal) {
    return read(await getResponse(`${VFS}/types`, signal), vfsTypesSchema);
  },
  async createVfsConnection(change) {
    const response = await send('POST', VFS, { body: JSON.stringify(change), contentType: 'application/json', accept: 'application/json' });
    return read(response, vfsConnectionSchema);
  },
  async updateVfsConnection(id, change) {
    const response = await send('PUT', `${VFS}/${enc(id)}`, { body: JSON.stringify(change), contentType: 'application/json', accept: 'application/json' });
    return read(response, vfsConnectionSchema);
  },
  async deleteVfsConnection(id, confirm) {
    await send('DELETE', `${VFS}/${enc(id)}${confirm ? '?confirm=true' : ''}`, { accept: 'application/json' });
  },
  async vfsPrincipals(kind, q, signal) {
    return read(await getResponse(`${VFS}/principals?kind=${kind}&q=${enc(q)}&limit=50`, signal), principalsSchema);
  },
  async testVfsConnection(change, id) {
    const response = await send('POST', `${VFS}/test${id ? `?id=${enc(id)}` : ''}`, {
      body: change ? JSON.stringify(change) : '',
      contentType: 'application/json',
      accept: 'application/json',
    });
    return read(response, z.object({ ok: z.boolean(), error: z.string().optional() }));
  },
  async apiConnections(signal) {
    return read(await getResponse(`${PLUGIN_ROOT}/data-access/api/v2/settings/api-connections`, signal), apiConnectionsSchema);
  },
  async setApiConnections(connections) {
    const response = await send('PUT', `${PLUGIN_ROOT}/data-access/api/v2/settings/api-connections`, {
      body: JSON.stringify(connections),
      contentType: 'application/json',
      accept: 'application/json',
    });
    return read(response, apiConnectionsSchema);
  },
  async fileConnectionAccess(signal) {
    return read(await getResponse(`${PLUGIN_ROOT}/data-access/api/v2/settings/file-connections`, signal), fileConnectionAccessSchema);
  },
  async setFileConnectionAccess(allowed) {
    const response = await send('PUT', `${PLUGIN_ROOT}/data-access/api/v2/settings/file-connections`, {
      body: JSON.stringify(allowed),
      contentType: 'application/json',
      accept: 'application/json',
    });
    return read(response, fileConnectionAccessSchema);
  },
  async transformationSettings(signal) {
    return read(await getResponse(`${PLUGIN_ROOT}/data-access/api/v2/settings/transformations`, signal), transformationSettingsSchema);
  },
  async setTransformationSettings(settings) {
    const response = await send('PUT', `${PLUGIN_ROOT}/data-access/api/v2/settings/transformations`, {
      body: JSON.stringify(settings),
      contentType: 'application/json',
      accept: 'application/json',
    });
    return read(response, transformationSettingsSchema);
  },
  async lineage(id, refresh, signal) {
    return read(await getResponse(`${BASE}/${enc(id)}/lineage${refresh ? '?refresh=true' : ''}`, signal), lineageSchema);
  },
  async impact(id, definition) {
    const response = await send('POST', `${BASE}/${enc(id)}/impact`, { body: JSON.stringify({ definition }), contentType: 'application/json', accept: 'application/json' });
    return read(response, impactSchema);
  },
  async suggestions(id, definition, signal) {
    const response = await send('POST', `${BASE}/${enc(id)}/suggestions`, {
      body: JSON.stringify(definition ? { definition } : {}),
      contentType: 'application/json',
      accept: 'application/json',
      signal,
    });
    return read(response, suggestionsSchema);
  },
  async assistant(signal) {
    return read(await getResponse(`${PLUGIN_ROOT}/data-access/api/v2/settings/assistant`, signal), assistantSettingsSchema);
  },
  async setAssistant(settings) {
    const response = await send('PUT', `${PLUGIN_ROOT}/data-access/api/v2/settings/assistant`, {
      body: JSON.stringify(settings),
      contentType: 'application/json',
      accept: 'application/json',
    });
    return read(response, assistantSettingsSchema);
  },
  async staging(signal) {
    return read(await getResponse(`${PLUGIN_ROOT}/data-access/api/v2/settings/staging`, signal), stagingStateSchema);
  },
  async setStaging(settings) {
    const response = await send('PUT', `${PLUGIN_ROOT}/data-access/api/v2/settings/staging`, {
      body: JSON.stringify(settings),
      contentType: 'application/json',
      accept: 'application/json',
    });
    return read(response, stagingStateSchema);
  },
  async tables(connection, signal) {
    return read(await getResponse(`${PLUGIN_ROOT}/data-access/api/v2/connections/${enc(connection)}/tables`, signal), tableListSchema);
  },
};

const Context = createContext<DatasetSource>(httpDatasetSource);

export function DatasetSourceProvider({ source, children }: { source: DatasetSource; children: ReactNode }) {
  return createElement(Context.Provider, { value: source }, children);
}

export const datasetKeys = {
  all: ['datasets'] as const,
  one: (id: string) => ['datasets', 'one', id] as const,
  connections: ['datasets', 'connections'] as const,
  tables: (connection: string) => ['datasets', 'tables', connection] as const,
  staging: ['datasets', 'staging'] as const,
  assistant: ['datasets', 'assistant'] as const,
  suggestions: (id: string) => ['datasets', 'suggestions', id] as const,
  lineage: (id: string) => ['datasets', 'lineage', id] as const,
  fileConnections: ['datasets', 'file-connections'] as const,
  remoteFiles: (connection: string, folder: string, pattern: string) => ['datasets', 'remote-files', connection, folder, pattern] as const,
  apiConnections: ['datasets', 'api-connections'] as const,
  remoteFolders: (connection: string, folder: string) => ['datasets', 'remote-folders', connection, folder] as const,
  vfsConnections: ['datasets', 'vfs-connections'] as const,
  vfsConnectionTypes: ['datasets', 'vfs-connection-types'] as const,
  fileConnectionAccess: ['datasets', 'file-connection-access'] as const,
  transformationSettings: ['datasets', 'transformation-settings'] as const,
  transformation: (path: string) => ['datasets', 'transformation', path] as const,
  sharing: (id: string) => ['datasets', 'sharing', id] as const,
  wizardSources: ['datasets', 'wizard-sources'] as const,
  wizardSource: (domainId: string) => ['datasets', 'wizard-sources', domainId] as const,
  refreshes: (id: string) => ['datasets', 'refreshes', id] as const,
  schedule: (id: string) => ['datasets', 'schedule', id] as const,
  versions: (id: string) => ['datasets', 'versions', id] as const,
  diff: (id: string, from: number, to?: number) => ['datasets', 'diff', id, from, to ?? 'now'] as const,
  /** A model preview, by the request it answers (draft included). */
  preview: (id: string, request: string) => ['datasets', 'preview', id, request] as const,
  /** A dataset version's profile: a new version (its source changed) is profiled again. */
  profile: (id: string, version: string, tables: string[]) => ['datasets', 'profile', id, version, ...tables] as const,
};

export function useDatasetSource() {
  return useContext(Context);
}

export function useDatasets() {
  const source = useContext(Context);
  // Checked every half minute, so a scheduled refresh that failed shows within a minute.
  return useQuery({ queryKey: datasetKeys.all, queryFn: ({ signal }) => source.list(signal), refetchInterval: 30_000 });
}

/** The Data Source Wizard's sources; none when the server can't list them (listing is a convenience here). */
export function useWizardSources() {
  const source = useContext(Context);
  return useQuery({
    queryKey: datasetKeys.wizardSources,
    queryFn: ({ signal }) => source.wizardSources(signal).catch(() => [] as WizardSource[]),
  });
}

/** A wizard source opened read-only (null: none open). */
export function useWizardPreview(domainId: string | null) {
  const source = useContext(Context);
  return useQuery({
    queryKey: datasetKeys.wizardSource(domainId ?? ''),
    queryFn: ({ signal }) => source.wizardSource(domainId!, signal),
    enabled: !!domainId,
    staleTime: 0,
  });
}

export function useSharing(id: string | null) {
  const source = useContext(Context);
  return useQuery({ queryKey: datasetKeys.sharing(id ?? ''), queryFn: ({ signal }) => source.sharing(id!, signal), enabled: !!id, staleTime: 0 });
}

export function useDatasetVersions(id: string | null) {
  const source = useContext(Context);
  return useQuery({ queryKey: datasetKeys.versions(id ?? ''), queryFn: ({ signal }) => source.versions(id!, signal), enabled: !!id, staleTime: 0 });
}

export function useRefreshes(id: string | null) {
  const source = useContext(Context);
  return useQuery({ queryKey: datasetKeys.refreshes(id ?? ''), queryFn: ({ signal }) => source.refreshes(id!, signal), enabled: !!id, staleTime: 0 });
}

export function useDatasetSchedule(id: string | null) {
  const source = useContext(Context);
  return useQuery({ queryKey: datasetKeys.schedule(id ?? ''), queryFn: ({ signal }) => source.schedule(id!, signal), enabled: !!id, staleTime: 0 });
}

export function useDataset(id: string | undefined) {
  const source = useContext(Context);
  return useQuery({ queryKey: datasetKeys.one(id ?? ''), queryFn: ({ signal }) => source.get(id!, signal), enabled: !!id, staleTime: 0 });
}

export function useConnectionNames(enabled = true) {
  const source = useContext(Context);
  return useQuery({ queryKey: datasetKeys.connections, queryFn: ({ signal }) => source.connections(signal), enabled });
}

export function useConnectionTables(connection: string, enabled = true) {
  const source = useContext(Context);
  return useQuery({
    queryKey: datasetKeys.tables(connection),
    queryFn: ({ signal }) => source.tables(connection, signal),
    enabled: enabled && !!connection,
    retry: false,
  });
}

/** The API's explanation of an error, for display. */
export function describeError(error: unknown): string {
  if (error instanceof DatasetError) {
    const first = error.problems[0];
    return first && error.problems.length > 1 ? `${error.message} (+${error.problems.length - 1})` : error.message;
  }
  return error instanceof Error ? error.message : String(error);
}

/**
 * The modeling assistant's settings; off when the server can't say (one without the assistant, before CWBA-79), so the
 * console shows no assistant there.
 */
export function useAssistantSettings() {
  const source = useContext(Context);
  return useQuery({
    queryKey: datasetKeys.assistant,
    queryFn: ({ signal }) =>
      source.assistant(signal).catch((): AssistantSettings => ({ enabled: false, provider: 'NONE', apiKeySet: false, sendsData: false })),
    staleTime: 60_000,
  });
}
