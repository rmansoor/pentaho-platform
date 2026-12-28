/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { createContext, createElement, useContext, type ReactNode } from 'react';
import { useQuery } from '@tanstack/react-query';
import { PLUGIN_ROOT } from './http';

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
 *   PUT    /settings/assistant  {enabled, provider, model?, endpoint?, deployment?, apiVersion?, apiKey?} (administrators) -> the same
 *   POST   /settings/assistant/test  the same body (administrators) -> {ok, error?}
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

export const BASE = `${PLUGIN_ROOT}/data-access/api/v2/datasets`;
/** CWBA-573: the VFS connections live in the cloud storage plugin; data-access answers its old address with 308. */
export const VFS = `${PLUGIN_ROOT}/helix-cloud-storage/api/v1/connections`;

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
  /** The columns the file was loaded into the staging table as; set by the server, sent back unchanged (CWBA-1003). */
  stagedColumns?: Array<Record<string, unknown>>;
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
  /** A native connector connection shared with the owner for Read (CWBA-627), and the table each load reads through it. */
  nativeConnection?: string;
  nativeTable?: NativeTable;
  /** Scheduled reloads load only when a newer file arrived. */
  onlyNew?: boolean;
  /** The file the last fetch read; set by the server. */
  lastFile?: { name: string; modified?: string; size?: number; fetchedAt?: string; rows?: number; runLog?: string };
}

/** A table of a connector connection: its namespace (such as a schema; the connector's default when empty) and name. */
export interface NativeTable {
  namespace?: string[];
  name: string;
  /** Reading: the columns to read, in order (all when empty). Writing: none (the dataset's columns are written). */
  columns?: string[];
}

/**
 * Where a FILE dataset's loaded rows are written (CWBA-628): a table of a connector connection the author and the owner
 * may write to. REPLACE only through connectors that replace in one transaction.
 */
export interface ConnectorOutput {
  nativeConnection: string;
  nativeTable: NativeTable;
  mode: 'APPEND' | 'REPLACE';
  /** Written after each successful load, scheduled loads included; else only when asked. */
  afterLoad?: boolean;
}

/** A named API connection as the server shows it: header names, never values. */
/** A VFS connection, whether datasets may use it, and the folder they're limited to (administrators). */
/**
 * CWBA-542: the former cloud connections file the upgrade to VFS connections left (`cloud-connections.json`). No
 * secret: each connection's name and type, and whether it is still a VFS connection. `removable` false with
 * `refusal` saying why (the connections haven't been copied yet, or a file can't be read).
 */
/**
 * Folders of the server that VFS connections of type `local` may use (CWBA-1080): `allowed` are the operator's
 * (system property vfs.local.roots; empty: none can be chosen), `chosen` the administrators' choice inside them,
 * `network` the chosen ones on a network share (offered without an atomic create).
 */
export interface ServerFolders {
  allowed: string[];
  chosen: string[];
  network: string[];
}

export interface FormerCloudConnections {
  present: boolean;
  changed: number | null;
  connections: Array<{ name: string; type: string; stillThere: boolean }>;
  versions: number;
  removable: boolean;
  refusal: string | null;
}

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
  /** Where the loaded rows are written (CWBA-628). */
  connectorOutput?: ConnectorOutput;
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

/**
 * A file dataset's first rows, loaded for its previews before the first save (CWBA-828): for this user and browser
 * session only, on the server node that answered. `loaded`: the dataset reads its own table, nothing was made.
 */
export interface DraftTableState {
  ready: boolean;
  loaded: boolean;
  rows: number;
  capped: boolean;
  cap: number;
  warnings: string[];
  /** Why previews can't read the rows yet, in words to show. */
  reason?: string;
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
  /** For administrators: datasets moved to another database whose old tables are kept until the move is undone or finished (CWBA-413). */
  moved?: number;
}

export type StagingMoveItemState = 'READY' | 'MOVED' | 'SKIPPED' | 'FAILED';

/** One dataset in a move of uploaded data (CWBA-413). */
export interface StagingMoveItem {
  id: string;
  name?: string;
  connection?: string;
  table?: string;
  rows?: number;
  appended: number;
  /** False: a file it was loaded from is gone, so it can't be loaded again (its data still moves). */
  reloadable?: boolean;
  published: boolean;
  canMove: boolean;
  reason?: string;
  state?: StagingMoveItemState;
  movedTo?: string;
  error?: string;
  warning?: string;
}

/** A dry run, or a move running or done. */
export interface StagingMove {
  to: string;
  schema?: string;
  state: 'DRY_RUN' | 'RUNNING' | 'DONE';
  by?: string;
  started?: string;
  finished?: string;
  moved: number;
  failed: number;
  left: number;
  datasets: StagingMoveItem[];
  /** Data Source Wizard models from uploaded files that weren't upgraded to datasets; they stay where they are. */
  wizardModels: string[];
}

/** What undo or finish did with one moved dataset. */
export interface StagingMoveOutcome {
  id: string;
  name?: string;
  state: 'MOVED' | 'SKIPPED' | 'FAILED';
  reason?: string;
  warning?: string;
}

/** CWBA-1055: an API connection in a move to the REST connector: how it would sign in (never a value) or why it can't. */
export interface ApiMoveConnection {
  name: string;
  /** The REST connection's name. */
  moveTo?: string;
  signIn?: 'NONE' | 'TOKEN' | 'PASSWORD' | 'API_KEY';
  /** Header names only. */
  headers: string[];
  canMove: boolean;
  reason?: string;
  readersBefore?: string;
  readersAfter: string[];
  datasets: number;
  created: boolean;
}

/** CWBA-1055: a dataset on an API connection: what the check found, what the move did. Never a value. */
export interface ApiMoveDataset {
  id: string;
  name?: string;
  owner?: string;
  connection?: string;
  path?: string;
  /** Query parameter names only. */
  query: string[];
  resource?: string;
  result: 'NOT_CHECKED' | 'SAME' | 'DIFFERS' | 'CANT_MAP' | 'FAILS';
  detail?: string;
  moved: 'NO' | 'MOVED' | 'SKIPPED' | 'FAILED';
}

/** CWBA-1055: a plan (calls nothing), or a check or move running or done. */
export interface ApiConnectionMove {
  state: 'PLAN' | 'CHECKING' | 'MOVING' | 'DONE';
  by?: string;
  started?: string;
  finished?: string;
  restInstalled: boolean;
  /** Outside calls a check makes. */
  calls: number;
  stoppedEarly: boolean;
  /** Datasets moved earlier, waiting for undo or finish. */
  pending: number;
  /** The API connections finishing now would remove. */
  finishRemoves: string[];
  moved: number;
  connections: ApiMoveConnection[];
  datasets: ApiMoveDataset[];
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

/**
 * The AI provider the modeling assistant uses, as Datasets names it: since CWBA-968 the one shared by all assistants
 * (none while it isn't set up). ON_PREM is another OpenAI-compatible endpoint (its name from before CWBA-751).
 */
export type AssistantProvider = 'NONE' | 'CLAUDE' | 'OPENAI' | 'AZURE_OPENAI' | 'GEMINI' | 'BEDROCK' | 'ON_PREM';

/** The result of a Test button: one small call to the AI provider, nothing saved. */
export interface AssistantTest {
  ok: boolean;
  /** The provider's own words when it failed, without any key. */
  error?: string;
}

/** The modeling assistant's settings as anyone who may see datasets sees them: on or off, and the shared provider. */
export interface AssistantSettings {
  enabled: boolean;
  provider: AssistantProvider;
  /** The provider's name as administrators see it, such as AWS Bedrock. */
  providerLabel?: string;
  /** The model (for Azure OpenAI, the deployment). */
  model?: string;
  /** Whether the shared AI provider is set up completely. */
  apiKeySet: boolean;
  /** Suggestions send column names, statistics and a few values outside the server (every provider but ON_PREM). */
  sendsData: boolean;
}

/** What an administrator changes on Datasets' own assistant: only whether it is offered (CWBA-968). */
export interface AssistantSettingsChange {
  enabled: boolean;
}

/** The AI providers to choose from (CWBA-969), by the server's ids. */
export type AiProviderId = 'claude' | 'openai' | 'azure-openai' | 'gemini' | 'bedrock' | 'openai-compatible';

/** A provider and the fields it uses, as the server lists them. */
export interface AiProviderInfo {
  id: AiProviderId;
  label: string;
  usesModel: boolean;
  usesEndpoint: boolean;
  usesDeployment: boolean;
  needsKey: boolean;
  usesAws: boolean;
}

/**
 * The AI provider of all assistants (Datasets, Studio Pipelines, Studio Dashboards), as administrators see it: keys,
 * secret access keys and session tokens are never returned, only whether one is saved.
 */
export interface AiProvidersSetting {
  provider: AiProviderId | null;
  model: string;
  endpoint: string;
  deployment: string;
  apiVersion: string;
  keySaved: boolean;
  region: string;
  accessKeyId: string;
  sessionTokenSaved: boolean;
  ready: boolean;
  /** The fields still missing, by name (model, endpoint, deployment, apiVersion, apiKey, region, accessKeyId, secretAccessKey). */
  missing: string[];
  updatedBy?: string | null;
  updatedAt?: number;
  /** Why the saved setting can't be used, if so. */
  problem?: string;
  providers: AiProviderInfo[];
}

/** A change: a key left out (or empty) keeps the saved one while the provider stays; '' as provider is none. */
export interface AiProvidersChange {
  provider?: AiProviderId | '';
  model?: string;
  endpoint?: string;
  deployment?: string;
  apiVersion?: string;
  apiKey?: string;
  clearApiKey?: boolean;
  region?: string;
  accessKeyId?: string;
  secretAccessKey?: string;
  sessionToken?: string;
  clearSessionToken?: boolean;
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
  /**
   * LOAD read the dataset's files again; REPLACE loaded a new file instead; APPEND added one after them; WRITE wrote the
   * loaded rows to the dataset's connector table (CWBA-628).
   */
  mode: 'LOAD' | 'REPLACE' | 'APPEND' | 'WRITE';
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

/** A cloud storage connection shared with the caller (CWBA-785): what it is called and what it allows, nothing else. */
export interface SharedCloudConnection {
  id: string;
  name: string;
  type: string;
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
  /** Loads a FILE dataset's first rows for this session's previews, before it is saved (CWBA-828). */
  prepareDraftTable(id: string, signal?: AbortSignal): Promise<DraftTableState>;
  /** The editor closed without saving: drops this session's preview rows of the dataset. */
  dropDraftTable(id: string): Promise<void>;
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
  /** Writes the loaded rows to the dataset's connector table now (CWBA-628); the WRITE recorded in its history. */
  writeToConnector(id: string): Promise<DatasetRefresh>;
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
  /** Administrators: the server folders local connections may use (CWBA-1080). */
  serverFolders(signal?: AbortSignal): Promise<ServerFolders>;
  /** Replaces the chosen server folders; each must be inside an allowed one (422 names the first that isn't). */
  chooseServerFolders(folders: string[]): Promise<ServerFolders>;
  /** Lists the root without saving; with `id`, the saved secrets fill those left out. The error holds no secret. */
  testVfsConnection(change: VfsConnectionChange | null, id?: string): Promise<{ ok: boolean; error?: string }>;
  /** Administrators (CWBA-376): roles or users whose names contain `q`, searched on the server. */
  vfsPrincipals(kind: 'roles' | 'users', q: string, signal?: AbortSignal): Promise<Principals>;
  /** The cloud storage connections shared with the caller and what each allows (CWBA-785); empty without the plugin. */
  sharedCloudConnections(signal?: AbortSignal): Promise<SharedCloudConnection[]>;
  /** The API connections' names for dataset authors (CWBA-785), never an address; empty on an older server. */
  apiConnectionNames(signal?: AbortSignal): Promise<string[]>;
  /** The named API connections for REST sources (names, addresses and header names). */
  apiConnections(signal?: AbortSignal): Promise<ApiConnectionView[]>;
  /** Administrators: replace the API connections. */
  setApiConnections(connections: ApiConnectionChange[]): Promise<ApiConnectionView[]>;
  /** Administrators: every VFS connection and whether datasets may use it (review of #30). */
  fileConnectionAccess(signal?: AbortSignal): Promise<FileConnectionAccess[]>;
  setFileConnectionAccess(allowed: Array<{ name: string; root?: string }>): Promise<FileConnectionAccess[]>;
  /** Administrators (CWBA-542): the former cloud connections file, if the upgrade left one. */
  formerCloudConnections(signal?: AbortSignal): Promise<FormerCloudConnections>;
  /** Administrators: deletes it permanently; refused (409) while it may not go yet. Answers the new state. */
  removeFormerCloudConnections(): Promise<FormerCloudConnections>;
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
  /** Administrators: turn the modeling assistant on or off (its provider is the shared one). */
  setAssistant(settings: AssistantSettingsChange): Promise<AssistantSettings>;
  /** Administrators: the AI provider of all assistants (CWBA-969). */
  aiProviders(signal?: AbortSignal): Promise<AiProvidersSetting>;
  /** Administrators: change the AI provider of all assistants. */
  setAiProviders(change: AiProvidersChange): Promise<AiProvidersSetting>;
  /** Administrators: one small call to the AI provider as the form stands (a key left out: the saved one); nothing saved. */
  testAiProviders(change: AiProvidersChange): Promise<AssistantTest>;
  /** Database connection names, for SQL and TABLES sources. */
  connections(signal?: AbortSignal): Promise<string[]>;
  /** The tables and views on a connection, for a TABLES source. */
  tables(connection: string, signal?: AbortSignal): Promise<TableList>;
  /** Where uploaded files are loaded. */
  staging(signal?: AbortSignal): Promise<StagingState>;
  /** Administrators: change where uploaded files are loaded; empty values go back to the server's defaults. */
  setStaging(settings: StagingSettings): Promise<StagingState>;
  /** Administrators: what moving the data of datasets loaded from files to `to` would do; nothing changes (CWBA-413). */
  planStagingMove(to: string, schema?: string): Promise<StagingMove>;
  /** Administrators: start that move in the background; from then on uploaded files load into `to`. */
  startStagingMove(to: string, schema?: string): Promise<StagingMove>;
  /** Administrators: the move running now or the last one; undefined when none ran since the server started. */
  stagingMove(signal?: AbortSignal): Promise<StagingMove | undefined>;
  /** Administrators: move back what a move moved, except datasets loaded again since. */
  undoStagingMove(): Promise<StagingMoveOutcome[]>;
  /** Administrators: drop the old tables a move kept; undo is no longer possible. */
  finishStagingMove(): Promise<StagingMoveOutcome[]>;
  /** Administrators: what moving the API connections to the REST connector would do; calls nothing outside (CWBA-1055). */
  planApiConnectionMove(signal?: AbortSignal): Promise<ApiConnectionMove>;
  /** Administrators: start a check (`dryRun`, reads both ways, changes nothing) or the move, in the background. */
  startApiConnectionMove(dryRun: boolean): Promise<ApiConnectionMove>;
  /** Administrators: the check or move running now or the last one; undefined when none ran since the server started. */
  apiConnectionMove(signal?: AbortSignal): Promise<ApiConnectionMove | undefined>;
  /** Administrators: move the datasets back to their API connections; answers how many. */
  undoApiConnectionMove(): Promise<number>;
  /** Administrators: end the move, removing the API connections nothing reads; answers how many datasets. */
  finishApiConnectionMove(): Promise<number>;
}

/** The HTTP implementation, loaded with the first call (CWBA-597: it isn't needed for the first screen). */
const http = () => import('./datasets-http').then((m) => m.httpDatasetSource);
const enc = encodeURIComponent;
const urls: Pick<DatasetSource, 'wizardOriginalUrl' | 'runLogUrl'> = {
  wizardOriginalUrl: (id) => `${BASE}/${enc(id)}/wizard-original`,
  runLogUrl: (id, logId) => `${BASE}/${enc(id)}/runlogs/${enc(logId)}`,
};

/** Every call but the two address builders loads the HTTP implementation first, then forwards. */
export const httpDatasetSource = new Proxy(urls, {
  get: (target, name) =>
    name in target
      ? target[name as keyof typeof urls]
      : (...args: unknown[]) => http().then((source) => (source[name as keyof DatasetSource] as (...a: unknown[]) => unknown)(...args)),
}) as DatasetSource;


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
  stagingMove: ['datasets', 'staging', 'move'] as const,
  assistant: ['datasets', 'assistant'] as const,
  aiProviders: ['datasets', 'ai-providers'] as const,
  suggestions: (id: string) => ['datasets', 'suggestions', id] as const,
  lineage: (id: string) => ['datasets', 'lineage', id] as const,
  fileConnections: ['datasets', 'file-connections'] as const,
  remoteFiles: (connection: string, folder: string, pattern: string) => ['datasets', 'remote-files', connection, folder, pattern] as const,
  apiConnections: ['datasets', 'api-connections'] as const,
  apiConnectionMovePlan: ['datasets', 'api-connections', 'move', 'plan'] as const,
  apiConnectionMove: ['datasets', 'api-connections', 'move'] as const,
  sharedCloudConnections: ['datasets', 'shared-cloud-connections'] as const,
  apiConnectionNames: ['datasets', 'api-connection-names'] as const,
  remoteFolders: (connection: string, folder: string) => ['datasets', 'remote-folders', connection, folder] as const,
  vfsConnections: ['datasets', 'vfs-connections'] as const,
  vfsConnectionTypes: ['datasets', 'vfs-connection-types'] as const,
  serverFolders: ['datasets', 'server-folders'] as const,
  fileConnectionAccess: ['datasets', 'file-connection-access'] as const,
  formerCloudConnections: ['datasets', 'former-cloud-connections'] as const,
  transformationSettings: ['datasets', 'transformation-settings'] as const,
  transformation: (path: string) => ['datasets', 'transformation', path] as const,
  sharing: (id: string) => ['datasets', 'sharing', id] as const,
  wizardSources: ['datasets', 'wizard-sources'] as const,
  wizardSource: (domainId: string) => ['datasets', 'wizard-sources', domainId] as const,
  refreshes: (id: string) => ['datasets', 'refreshes', id] as const,
  schedule: (id: string) => ['datasets', 'schedule', id] as const,
  versions: (id: string) => ['datasets', 'versions', id] as const,
  diff: (id: string, from: number, to?: number) => ['datasets', 'diff', id, from, to ?? 'now'] as const,
  /**
   * A file dataset's first rows for previews before the first save, by the file they come from (CWBA-828). Outside
   * `all`: refreshing the datasets after a save mustn't load them again.
   */
  draftTable: (id: string, file: string) => ['dataset-draft-table', id, file] as const,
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
