/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import {
  DatasetError,
  type AssistantSettings,
  type ApiConnectionChange,
  type VfsAccess,
  type VfsConnection,
  type VfsConnectionChange,
  type VfsType,
  type DatasetImpact,
  type LineageReport,
  type Suggestion,
  type DatasetRefresh,
  type ColumnProfile,
  type DatasetProfile,
  type DatasetSchedule,
  type Definition,
  type DatasetSource,
  type DatasetSummary,
  type LoadJob,
  type Sample,
  type Sharing,
  type StagingState,
  type StagingMove,
  type ApiConnectionMove,
  type StagedTable,
  type Stored,
  type JoinSuggestion,
  type ModelPreview,
  type DatasetChange,
  type DatasetVersion,
  type PreviewColumn,
  type WizardPreview,
  type WizardSource,
  type AiProvidersChange,
  type AiProvidersSetting,
  type AiProviderId,
  type AiProviderInfo,
} from '../datasets';

/** The providers whose suggestions send data outside the server (CWBA-751). */
const SENDS_DATA: AssistantSettings['provider'][] = ['CLAUDE', 'OPENAI', 'AZURE_OPENAI', 'GEMINI', 'BEDROCK'];

/** The AI providers as the server lists them (studio-common's AiProvider). */
export const AI_PROVIDERS: AiProviderInfo[] = [
  { id: 'claude', label: 'Anthropic Claude', usesModel: true, usesEndpoint: false, usesDeployment: false, needsKey: true, usesAws: false },
  { id: 'openai', label: 'OpenAI', usesModel: true, usesEndpoint: false, usesDeployment: false, needsKey: true, usesAws: false },
  { id: 'azure-openai', label: 'Azure OpenAI', usesModel: false, usesEndpoint: true, usesDeployment: true, needsKey: true, usesAws: false },
  { id: 'gemini', label: 'Google Gemini', usesModel: true, usesEndpoint: false, usesDeployment: false, needsKey: true, usesAws: false },
  { id: 'bedrock', label: 'AWS Bedrock', usesModel: true, usesEndpoint: false, usesDeployment: false, needsKey: true, usesAws: true },
  { id: 'openai-compatible', label: 'Other OpenAI-compatible endpoint', usesModel: true, usesEndpoint: true, usesDeployment: false, needsKey: false, usesAws: false },
];

/** The shared AI provider as Datasets names it. */
const AS_DATASETS: Record<AiProviderId, AssistantSettings['provider']> = {
  claude: 'CLAUDE',
  openai: 'OPENAI',
  'azure-openai': 'AZURE_OPENAI',
  gemini: 'GEMINI',
  bedrock: 'BEDROCK',
  'openai-compatible': 'ON_PREM',
};

/** What the server keeps of the shared AI provider, keys included (the fixture's own copy; never returned). */
export interface FixtureAi {
  provider: AiProviderId | null;
  model: string;
  endpoint: string;
  deployment: string;
  apiVersion: string;
  apiKey: string;
  region: string;
  accessKeyId: string;
  sessionToken: string;
  updatedBy?: string;
}

export const NO_AI: FixtureAi = { provider: null, model: '', endpoint: '', deployment: '', apiVersion: '', apiKey: '', region: '', accessKeyId: '', sessionToken: '' };

function missingOf(a: FixtureAi): string[] {
  const p = AI_PROVIDERS.find((x) => x.id === a.provider);
  if (!p) return ['provider'];
  const out: string[] = [];
  if (p.usesModel && !a.model) out.push('model');
  if (p.usesEndpoint && !a.endpoint) out.push('endpoint');
  if (p.usesDeployment && !a.deployment) out.push('deployment');
  if (p.usesDeployment && !a.apiVersion) out.push('apiVersion');
  if (p.usesAws) {
    if (!a.region) out.push('region');
    if (!a.accessKeyId) out.push('accessKeyId');
    if (!a.apiKey) out.push('secretAccessKey');
  } else if (p.needsKey && !a.apiKey) out.push('apiKey');
  return out;
}

/** The shared setting as the server shows administrators: no key, only whether one is saved. */
export function aiView(a: FixtureAi): AiProvidersSetting {
  const missing = missingOf(a);
  return {
    provider: a.provider,
    model: a.model,
    endpoint: a.endpoint,
    deployment: a.deployment,
    apiVersion: a.apiVersion,
    keySaved: !!a.apiKey,
    region: a.region,
    accessKeyId: a.accessKeyId,
    sessionTokenSaved: !!a.sessionToken,
    ready: missing.length === 0,
    missing,
    updatedBy: a.updatedBy ?? null,
    providers: structuredClone(AI_PROVIDERS),
  };
}

/** A change applied as on the server (AiSettings.with): a key is kept only while the provider stays the same. */
function aiWith(a: FixtureAi, c: AiProvidersChange): FixtureAi {
  const provider = c.provider === undefined ? a.provider : c.provider || null;
  const same = provider === a.provider;
  const p = AI_PROVIDERS.find((x) => x.id === provider);
  if (provider && !p) throw new DatasetError(422, 'validation-failed', 'Not a provider');
  if (!p) return { ...NO_AI, updatedBy: 'admin' };
  const pick = (k: 'model' | 'endpoint' | 'deployment' | 'apiVersion' | 'region' | 'accessKeyId') => (c[k] !== undefined ? c[k]!.trim() : same ? a[k] : '');
  let apiKey = same ? a.apiKey : '';
  let sessionToken = same ? a.sessionToken : '';
  if (c.clearApiKey) {
    apiKey = '';
    sessionToken = '';
  }
  if (c.clearSessionToken) sessionToken = '';
  const newKey = c.apiKey || c.secretAccessKey;
  if (newKey) apiKey = newKey.trim();
  if (c.sessionToken) sessionToken = c.sessionToken.trim();
  const endpoint = p.usesEndpoint ? pick('endpoint') : '';
  if (endpoint && !(p.id === 'azure-openai' ? /^https:\/\/.+/i : /^https?:\/\/.+/i).test(endpoint)) {
    throw new DatasetError(422, 'validation-failed', p.id === 'azure-openai' ? 'The endpoint must be an https:// address.' : 'The endpoint must be an http:// or https:// address.');
  }
  return {
    provider: p.id,
    model: p.usesModel ? pick('model') : '',
    endpoint,
    deployment: p.usesDeployment ? pick('deployment') : '',
    apiVersion: p.usesDeployment ? pick('apiVersion') : '',
    apiKey,
    region: p.usesAws ? pick('region') : '',
    accessKeyId: p.usesAws ? pick('accessKeyId') : '',
    sessionToken: p.usesAws ? sessionToken : '',
    updatedBy: 'admin',
  };
}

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
    { name: 'SALESREPEMPLOYEENUMBER', type: 'INTEGER', sourceType: 'INTEGER', nullable: true, table: 'CUSTOMERS' },
  ],
  // A snowflake: customers' sales reps, and the reps' offices.
  EMPLOYEES: [
    { name: 'EMPLOYEENUMBER', type: 'INTEGER', sourceType: 'INTEGER', nullable: false, table: 'EMPLOYEES' },
    { name: 'LASTNAME', type: 'STRING', sourceType: 'VARCHAR', nullable: true, table: 'EMPLOYEES' },
    { name: 'OFFICECODE', type: 'STRING', sourceType: 'VARCHAR', nullable: true, table: 'EMPLOYEES' },
  ],
  OFFICES: [
    { name: 'OFFICECODE', type: 'STRING', sourceType: 'VARCHAR', nullable: false, table: 'OFFICES' },
    { name: 'CITY', type: 'STRING', sourceType: 'VARCHAR', nullable: true, table: 'OFFICES' },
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

/** The old wizard's sources: one ready to upgrade, one whose joins can't be published yet, one that can't be read. */
const WIZARD_SOURCES: WizardSource[] = [
  { domainId: 'Inventory.xmi', name: 'Inventory', kind: 'CSV', status: 'READY' },
  { domainId: 'Shipments.xmi', name: 'Shipments', kind: 'MULTI_TABLE', status: 'READY' },
  { domainId: 'Legacy_Sales.xmi', name: 'Legacy sales', kind: 'SQL', status: 'UNREADABLE', reason: "the wizard's saved state can't be read (it was changed by hand)" },
];

const WIZARD_PREVIEWS: Record<string, Omit<WizardPreview, 'datasetId'>> = {
  'Inventory.xmi': {
    domainId: 'Inventory.xmi',
    name: 'Inventory',
    kind: 'CSV',
    definition: {
      schemaVersion: 1,
      name: 'Inventory',
      description: 'Stock on hand by product',
      source: { type: 'FILE', connection: 'Hibernate', file: { format: 'CSV', path: 'inventory.csv', originalName: 'inventory.csv', headerRow: true, stagingTable: 'inventory' } },
      // The fixture's file sample, so the editor opens it as it is.
      columns: [
        { name: 'region', type: 'STRING', label: 'Region' },
        { name: 'month', type: 'DATE', label: 'Month' },
        { name: 'units', type: 'INTEGER', label: 'Units in stock' },
        { name: 'revenue', type: 'DECIMAL', label: 'Stock value', hidden: true },
      ],
      model: { dimensions: [{ name: 'Region', levels: ['region'] }], measures: [{ name: 'Units in stock', column: 'units', aggregation: 'SUM' }] },
      legacy: { domainId: 'Inventory.xmi', modelId: 'MODEL_1', catalogName: 'Inventory', cubeName: 'Inventory', upgradedFrom: 'CSV' },
    },
    notes: ['Calculated field "Value" isn\'t carried over: a dataset has no calculated fields yet'],
    publish: { differences: [] },
  },
  'Shipments.xmi': {
    domainId: 'Shipments.xmi',
    name: 'Shipments',
    kind: 'MULTI_TABLE',
    definition: {
      schemaVersion: 1,
      name: 'Shipments',
      source: { type: 'TABLES', connection: 'SampleData', tables: ['ORDERS', 'ORDERDETAILS', 'PRODUCTS'] },
      columns: [
        { name: 'ORDERNUMBER', table: 'ORDERS', type: 'INTEGER' },
        { name: 'QUANTITYORDERED', table: 'ORDERDETAILS', type: 'INTEGER' },
        { name: 'PRODUCTNAME', table: 'PRODUCTS', type: 'STRING' },
      ],
      legacy: { domainId: 'Shipments.xmi', modelId: 'MODEL_1', catalogName: 'Shipments', upgradedFrom: 'MULTI_TABLE' },
    },
    notes: [],
    publish: {
      unpublishable: 'relationships[1] must start at the fact table "ORDERS": every other table joins the fact table directly (a star)',
      differences: [],
    },
  },
  'Legacy_Sales.xmi': { domainId: 'Legacy_Sales.xmi', name: 'Legacy sales', kind: 'SQL', unreadable: WIZARD_SOURCES[2]!.reason, notes: [] },
};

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
  /** The Data Source Wizard's sources still on the server. */
  wizard: WizardSource[];
  /** CWBA-413: the move of uploaded data running or last run, and the datasets moved whose old tables are kept. */
  move?: StagingMove;
  movedFrom: Map<string, { connection: string; table: string }>;
  /** CWBA-1055: what a plan of moving API connections shows; the last check or move. */
  apiMovePlan: ApiConnectionMove;
  apiMoveRun?: ApiConnectionMove;
  /** Each dataset's loads, newest first. */
  history: Map<string, DatasetRefresh[]>;
  /** Profiles to answer with, by dataset id; others are worked out from the sample. */
  profiles: Map<string, DatasetProfile>;
  /** Whether the caller holds the Certify Datasets permission (default false). */
  canCertify: boolean;
  /** Each dataset's scheduled reload. */
  schedules: Map<string, DatasetSchedule>;
  /** When set, the next model preview fails with this error. */
  failNextPreview?: DatasetError;
  /** Datasets with this session's preview rows (CWBA-828), by the file they come from. */
  draftTables: Map<string, string>;
  /** When set, preparing preview rows answers not ready with this reason (as a call without a session would). */
  draftTableRefused?: string;
  /** Each dataset's published versions, oldest first (CWBA-76). */
  versionsOf: Map<string, DatasetVersion[]>;
  /** Cloud folders by "connection/folder": their files (CWBA-77); and the API connections, with their secrets. */
  lake: Map<string, Array<{ name: string; modified: string; size: number; text: string }>>;
  apiConnectionsSaved: ApiConnectionChange[];
  /** CWBA-367: cloud connections, with their secrets' values (the API never returns them). */
  vfs: Array<VfsConnection & { secretValues: Record<string, string> }>;
  /** Names of datasets reading from each cloud connection, as a delete would list them. */
  vfsUsage: Map<string, string[]>;
  /** Review of #30: the VFS connections datasets may use, with their roots. */
  fileAccess: Array<{ name: string; root?: string }>;
  ktrSettings: { folder: string; allowCodeSteps: boolean };
  /** CWBA-542: the former cloud connections file; tests set it (none by default, as on a new server). */
  formerCloud: import('../datasets').FormerCloudConnections;
  serverFolderState: import('../datasets').ServerFolders;
  /** What each API path answers (JSON text), by "connection path". */
  apiAnswers: Map<string, string>;
  /** Transformations in the repository, by path (CWBA-78): their steps and parameters. */
  transformations: Map<string, { steps: string[]; parameters: Record<string, string | null> }>;
  /** Reports that use each dataset, by id (CWBA-80); and what publishing a change would break. */
  reportsUsing: Map<string, LineageReport[]>;
  nextImpact?: DatasetImpact;
  /** The modeling assistant's settings (CWBA-79): on or off, and the shared AI provider as Datasets names it. */
  assistantSettings: AssistantSettings;
  /** The AI provider of all assistants (CWBA-969), keys included, as the server keeps it. */
  ai: FixtureAi;
  /** Whether the caller may see and change the AI provider (administrators only). */
  aiAdmin: boolean;
  /** What the AI provider answers to the Test button: an error message, or nothing when it works. */
  aiTestError?: string;
};

/** A new file's columns don't match when its name says so ("…-bad.csv"); one with a bad value fails its load ("…-misfit.csv"). */
const MISMATCH = /-bad\./i;
const MISFIT = /-misfit\./i;

/** What changed between two definitions, as the server lists it (CWBA-76). */
function diffDefinitions(a: Definition, b: Definition): DatasetChange[] {
  const out: DatasetChange[] = [];
  for (const k of ['name', 'description'] as const) if (JSON.stringify(a[k]) !== JSON.stringify(b[k])) out.push({ section: k, kind: 'CHANGED', before: a[k], after: b[k] });
  if (JSON.stringify(a.source) !== JSON.stringify(b.source)) out.push({ section: 'source', kind: 'CHANGED', before: a.source, after: b.source });
  const items = <T extends object>(section: DatasetChange['section'], before: T[] = [], after: T[] = [], key: (x: T) => string) => {
    const was = new Map(before.map((x) => [key(x), x]));
    const now = new Map(after.map((x) => [key(x), x]));
    for (const [k, x] of was) {
      const y = now.get(k);
      if (!y) out.push({ section, kind: 'REMOVED', name: k, before: x });
      else if (JSON.stringify(x) !== JSON.stringify(y)) {
        const fields = [...new Set([...Object.keys(x), ...Object.keys(y)])].filter(
          (f) => JSON.stringify((x as Record<string, unknown>)[f]) !== JSON.stringify((y as Record<string, unknown>)[f]),
        );
        out.push({ section, kind: 'CHANGED', name: k, fields, before: x, after: y });
      }
    }
    for (const [k, y] of now) if (!was.has(k)) out.push({ section, kind: 'ADDED', name: k, after: y });
  };
  items('columns', a.columns, b.columns, (c) => c.name);
  items('dimensions', a.model?.dimensions, b.model?.dimensions, (d) => d.name);
  items('measures', a.model?.measures, b.model?.measures, (m) => m.name);
  items('relationships', a.relationships, b.relationships, (r) => `${r.fromTable}.${r.fromColumn} → ${r.toTable}.${r.toColumn}`);
  items('security', a.security?.rules, b.security?.rules, (r) => JSON.stringify(r));
  return out;
}

/** The server's VFS connections (the fixture allows both for datasets until a test says otherwise). */
const FILE_CONNECTIONS = [
  { name: 'Sales lake', type: 's3' },
  { name: 'Archive', type: 'azure' },
];

const VFS_TYPES: VfsType[] = [
  {
    key: 's3',
    label: 'Amazon S3 and S3-compatible',
    auth: ['keys', 'iam'],
    presets: [
      { key: 'minio', label: 'MinIO', endpoint: 'http://{host}:9000', region: 'us-east-1', pathStyle: true, hint: "The MinIO server's address" },
      { key: 'r2', label: 'Cloudflare R2', endpoint: 'https://{account}.r2.cloudflarestorage.com', region: 'auto', pathStyle: true, hint: 'Your Cloudflare account ID' },
      { key: 'wasabi', label: 'Wasabi', endpoint: 'https://s3.{region}.wasabisys.com', region: 'us-east-1', pathStyle: false, hint: "Your bucket's region" },
    ],
    fields: [
      { name: 'auth', secret: false, required: true, choices: ['keys', 'iam'] },
      { name: 'preset', secret: false, required: false, choices: ['minio', 'r2', 'wasabi'] },
      { name: 'accessKey', secret: false, auth: ['keys'], required: true },
      { name: 'secretKey', secret: true, auth: ['keys'], required: true },
      { name: 'sessionToken', secret: true, auth: ['keys'], required: false },
      { name: 'region', secret: false, required: false },
      { name: 'endpoint', secret: false, required: false },
      { name: 'pathStyleAccess', secret: false, required: false, choices: ['true', 'false'] },
    ],
  },
  {
    key: 'azure',
    label: 'Azure Blob / Data Lake',
    auth: ['sharedKey', 'sas', 'servicePrincipal'],
    fields: [
      { name: 'auth', secret: false, required: true, choices: ['sharedKey', 'sas', 'servicePrincipal'] },
      { name: 'accountName', secret: false, required: true },
      { name: 'sharedKey', secret: true, auth: ['sharedKey'], required: true },
      { name: 'sasToken', secret: true, auth: ['sas'], required: true },
      { name: 'tenantId', secret: false, auth: ['servicePrincipal'], required: true },
      { name: 'clientId', secret: false, auth: ['servicePrincipal'], required: true },
      { name: 'clientSecret', secret: true, auth: ['servicePrincipal'], required: true },
      { name: 'endpoint', secret: false, required: false },
    ],
  },
  {
    key: 'gcs',
    label: 'Google Cloud Storage',
    auth: ['serviceAccount'],
    fields: [
      { name: 'serviceAccountKey', secret: true, required: true },
      { name: 'endpoint', secret: false, required: false },
    ],
  },
  {
    // CWBA-1046: as the server lists vfs-smb (the container is the share, \\server\share)
    key: 'smb',
    label: 'SMB (Windows and Samba shares)',
    auth: ['password'],
    fields: [
      { name: 'port', secret: false, required: false },
      { name: 'username', secret: false, required: true },
      { name: 'domain', secret: false, required: false },
      { name: 'encryption', secret: false, required: false, choices: ['when available', 'required'] },
      { name: 'password', secret: true, auth: ['password'], required: true },
    ],
  },
];

/** The server's roles and users, for "Shared with" (CWBA-376). */
export const FIXTURE_ROLES = ['Administrator', 'Business Analyst', 'Power User', 'Report Author'];
export const FIXTURE_USERS = ['admin', 'pat', 'suzy', 'tiffany', ...Array.from({ length: 80 }, (_, i) => `user${i}`)];

function unknownShares(c: VfsConnection): string[] | undefined {
  const w = [
    ...c.shares.filter((x) => x.kind === 'role' && !FIXTURE_ROLES.includes(x.name)).map((x) => `The role "${x.name}" isn't known on this server; it applies once a user with it signs in`),
    ...c.shares.filter((x) => x.kind === 'user' && !FIXTURE_USERS.includes(x.name)).map((x) => `The user "${x.name}" isn't known on this server; it applies once they sign in`),
  ];
  return w.length ? w : undefined;
}

type StoredVfs = VfsConnection & { secretValues: Record<string, string> };

function vfsView(c: StoredVfs): VfsConnection {
  const type = VFS_TYPES.find((x) => x.key === c.type);
  const secrets = Object.fromEntries((type?.fields ?? []).filter((f) => f.secret).map((f) => [f.name, !!c.secretValues[f.name]]));
  const { secretValues: _hidden, ...rest } = c;
  return structuredClone({ ...rest, secrets });
}

function applyVfs(c: StoredVfs, change: VfsConnectionChange, serverFolders: string[] = []): StoredVfs {
  const name = (change.name ?? c.name).trim();
  if (!/^[A-Za-z0-9][A-Za-z0-9 _.-]{0,63}$/.test(name)) throw new DatasetError(422, 'validation-failed', "The VFS connection's name is letters, digits, spaces, _ . or -", 'name');
  const container = (change.container ?? c.container).trim();
  const type = change.type ?? c.type;
  if (type === 'local') {
    // CWBA-1080: a chosen server folder, or a folder inside one, as the server checks it
    if (!serverFolders.some((f) => container === f || container.startsWith(`${f}/`)))
      throw new DatasetError(422, 'validation-failed', "The VFS connection's container must be one of the chosen server folders, or inside one", 'container');
  } else if (type === 'smb') {
    // CWBA-1046: the share's address, as vfs-smb checks it
    if (!/^(\\\\|\/\/)[A-Za-z0-9._:[\]-]+[\\/][^\\/:*?"<>|]{1,80}[\\/]?$/.test(container))
      throw new DatasetError(422, 'validation-failed', "The VFS connection isn't valid: The container must be a share, such as \\\\server\\share or //server/share; folders in it go in the prefix.", 'container');
  } else if (!container || container.includes('/')) throw new DatasetError(422, 'validation-failed', "The VFS connection's container is required", 'container');
  // As the server reads it: left out or null keeps the saved folder, '' removes it.
  const prefix = change.prefix == null ? c.prefix : change.prefix.trim() || undefined;
  if (prefix && /(^|\/)\.\.(\/|$)|[%$\\]/.test(prefix)) throw new DatasetError(422, 'validation-failed', "The VFS connection's prefix may not contain .. folders", 'prefix');
  const settings = { ...c.settings };
  for (const [k, v] of Object.entries(change.settings ?? {})) {
    if (v) settings[k] = v;
    else delete settings[k];
  }
  const secretValues = { ...c.secretValues };
  for (const [k, v] of Object.entries(change.secrets ?? {})) {
    if (v === null || v === undefined) continue;
    if (v === '') delete secretValues[k];
    else secretValues[k] = v;
  }
  if (change.type === 's3' || (!change.type && c.type === 's3')) {
    if ((settings.auth ?? 'keys') === 'keys' && !secretValues.secretKey) throw new DatasetError(422, 'validation-failed', "The VFS connection's secrets.secretKey is required", 'secrets.secretKey');
  }
  return {
    ...c,
    name,
    type: change.type ?? c.type,
    settings,
    secretValues,
    container,
    prefix,
    shares: structuredClone(change.shares ?? c.shares),
    changed: new Date(0).toISOString(),
  };
}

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
  let pending: { id: string; steps: number; cancelled?: boolean; finish: () => Promise<{ table: StagedTable; version: string }> } | undefined;
  let refreshNo = 0;
  const record = (id: string, r: Omit<DatasetRefresh, 'id' | 'started' | 'finished' | 'user' | 'warnings'> & { warnings?: string[] }) => {
    const at = new Date(Date.UTC(2026, 10, 28, 9, ++refreshNo)).toISOString();
    const entry: DatasetRefresh = { id: `refresh-${refreshNo}`, user: 'admin', started: at, finished: at, warnings: [], ...r };
    source.history.set(id, [entry, ...(source.history.get(id) ?? [])].slice(0, 100));
  };
  /** Swaps a new staging table in, as the server does after a load. */
  const load = (id: string, change: (file: NonNullable<NonNullable<Definition['source']>['file']>) => void, rows: number) => {
    const d = structuredClone(find(id).definition);
    const table = `DS_${id.toUpperCase().replace(/-/g, '_')}_${clock.toString(36).toUpperCase()}`;
    d.source!.connection = 'Hibernate';
    change(d.source!.file!);
    d.source!.file!.stagingTable = table;
    const { version } = put(d);
    const staged: StagedTable = {
      connection: 'Hibernate',
      table,
      rows,
      columns: FILE_SAMPLE.columns.map((c) => ({ sourceName: c.name, name: c.name.toUpperCase(), type: c.type, sqlType: c.type === 'STRING' ? 'VARCHAR(4)' : c.type })),
      warnings: [],
    };
    return { table: staged, version, republished: d.legacy?.domainId ? true : undefined };
  };
  let staging: StagingState = { connection: 'Hibernate', saved: {}, defaults: { connection: 'Hibernate' } };
  const planMove = (to: string, schema: string | undefined, state: StagingMove['state']): StagingMove => {
    if (['hibernate', 'quartz', 'jackrabbit'].includes(to.toLowerCase())) {
      throw new DatasetError(422, 'validation-failed', `"${to}" is one of the server's own databases; uploaded data goes in a database of its own, such as Datasets`, 'to');
    }
    const datasets = [...stored.values()]
      .map((e) => e.definition)
      .filter((d) => d.source?.type === 'FILE' && d.source.file?.stagingTable && d.source.connection)
      .map((d) => {
        const moved = source.movedFrom.has(d.id!);
        const same = d.source!.connection === to;
        return {
          id: d.id!,
          name: d.name,
          connection: d.source!.connection,
          table: d.source!.file!.stagingTable,
          rows: moved || same ? undefined : 1200,
          appended: 0,
          reloadable: d.source!.file!.path !== 'inventory.csv',
          published: Boolean(d.legacy?.domainId),
          canMove: !moved && !same,
          reason: moved ? 'Moved before: undo or finish that move first' : same ? `Already on ${to}` : undefined,
          state: moved || same ? ('SKIPPED' as const) : ('READY' as const),
        };
      });
    return {
      to,
      schema,
      state,
      by: 'admin',
      moved: 0,
      failed: 0,
      left: datasets.filter((i) => i.canMove).length,
      datasets,
      wizardModels: source.wizard.filter((w) => w.kind === 'CSV' && w.status !== 'UPGRADED').map((w) => w.name ?? w.domainId),
    };
  };
  const apiPlan = (): ApiConnectionMove => ({
    state: 'PLAN',
    by: 'admin',
    restInstalled: true,
    calls: 9, // three checkable datasets: the old read, then the REST columns and rows (CWBA-1066)
    stoppedEarly: false,
    pending: 0,
    finishRemoves: [],
    moved: 0,
    connections: [
      { name: 'Shop', moveTo: 'Shop', signIn: 'TOKEN', headers: ['Authorization'], canMove: true, readersBefore: 'anyone who may make datasets', readersAfter: [], datasets: 2, created: false },
      { name: 'Rates', moveTo: 'Rates', signIn: 'API_KEY', headers: ['X-Api-Key'], canMove: true, readersBefore: 'anyone who may make datasets', readersAfter: [], datasets: 1, created: false },
      {
        name: 'Partners',
        headers: ['X-Api-Key', 'X-Tenant'],
        canMove: false,
        reason: 'it sends 2 headers; the REST connector sends one sign-in header',
        readersAfter: [],
        datasets: 1,
        created: false,
      },
    ],
    datasets: [
      { id: 'orders', name: 'Open orders', owner: 'ann', connection: 'Shop', path: '/orders', query: ['status'], resource: 'orders', result: 'NOT_CHECKED', moved: 'NO' },
      { id: 'prices', name: 'Prices', owner: 'bob', connection: 'Shop', path: '/prices', query: [], resource: 'prices', result: 'NOT_CHECKED', moved: 'NO' },
      { id: 'rates', name: 'Exchange rates', owner: 'bob', connection: 'Rates', path: '/rates', query: [], resource: 'rates', result: 'NOT_CHECKED', moved: 'NO' },
      {
        id: 'partners',
        name: 'Partners',
        owner: 'ann',
        connection: 'Partners',
        path: '/list',
        query: [],
        result: 'CANT_MAP',
        detail: "its API connection can't move: it sends 2 headers; the REST connector sends one sign-in header",
        moved: 'NO',
      },
    ],
  });
  const source: FixtureDatasetSource = {
    calls: [],
    apiMovePlan: apiPlan(),
    stored,
    loadSteps: 0,
    shares: new Map(),
    wizard: structuredClone(WIZARD_SOURCES),
    movedFrom: new Map(),
    history: new Map(),
    schedules: new Map(),
    draftTables: new Map(),
    canCertify: false,
    profiles: new Map(),
    versionsOf: new Map(),
    reportsUsing: new Map(),
    lake: new Map(),
    apiConnectionsSaved: [],
    vfs: [],
    vfsUsage: new Map(),
    fileAccess: [{ name: 'Sales lake' }, { name: 'Archive' }],
    ktrSettings: { folder: '/public/datasets/transformations', allowCodeSteps: false },
    formerCloud: { present: false, changed: null, connections: [], versions: 0, removable: false, refusal: null },
    serverFolderState: { allowed: [], chosen: [], network: [] },
    apiAnswers: new Map(),
    transformations: new Map(),
    assistantSettings: { enabled: true, provider: 'NONE', apiKeySet: false, sendsData: false },
    ai: { ...NO_AI },
    aiAdmin: true,
    async certify(id, note) {
      await wait();
      if (!source.canCertify) throw new DatasetError(403, 'forbidden', "You don't have permission to certify datasets");
      const s = find(id);
      source.calls.push(`certify ${id}`);
      return put({ ...s.definition, certification: { by: 'admin', at: new Date().toISOString(), ...(note?.trim() ? { note: note.trim() } : {}) } });
    },
    async uncertify(id) {
      await wait();
      if (!source.canCertify) throw new DatasetError(403, 'forbidden', "You don't have permission to certify datasets");
      const { certification: _gone, ...rest } = find(id).definition;
      source.calls.push(`uncertify ${id}`);
      return put(rest as Definition);
    },
    async list() {
      await wait();
      const datasets = [...stored.values()]
        .map(
          (s): DatasetSummary => ({
            id: s.definition.id!,
            name: s.definition.name,
            description: s.definition.description,
            owner: s.definition.owner,
            sourceType: s.definition.source?.type,
            version: s.version,
            updated: s.updated,
            // Like the server: an upgraded dataset holds the wizard source's names, but only owns them once published.
            ...(s.definition.legacy?.domainId && (!s.definition.legacy.upgradedFrom || s.definition.legacy.publishedAt)
              ? {
                  published: {
                    domainId: s.definition.legacy.domainId,
                    catalogName: s.definition.legacy.catalogName ?? s.definition.name,
                    ...(s.definition.legacy.domainDetached ? { domainDetached: s.definition.legacy.domainDetached } : {}),
                    ...(s.definition.legacy.catalogDetached ? { catalogDetached: s.definition.legacy.catalogDetached } : {}),
                  },
                }
              : {}),
            ...(s.definition.legacy?.upgradedFrom && s.definition.legacy.domainId
              ? { upgraded: { from: s.definition.legacy.upgradedFrom, domainId: s.definition.legacy.domainId, at: s.definition.legacy.upgradedAt } }
              : {}),
            ...(s.definition.certification ? { certification: s.definition.certification } : {}),
            ...((last) => (last?.state === 'FAILED' ? { warning: { kind: 'REFRESH_FAILED' as const, at: last.finished, trigger: last.trigger, message: last.error } } : {}))(
              source.history.get(s.definition.id!)?.[0],
            ),
          }),
        )
        // Like the server: certified first, then by name.
        .sort((a, b) => Number(!a.certification) - Number(!b.certification) || a.name.localeCompare(b.name));
      return { datasets, canCertify: source.canCertify };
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
    async prepareDraftTable(id) {
      await wait();
      const d = find(id).definition;
      source.calls.push(`draft-table ${id}`);
      if (d.source?.type !== 'FILE' || d.source.connection) return { ready: true, loaded: true, rows: 0, capped: false, cap: 1000, warnings: [] };
      if (source.draftTableRefused) return { ready: false, loaded: false, rows: 0, capped: false, cap: 1000, warnings: [], reason: source.draftTableRefused };
      source.draftTables.set(id, d.source.file?.path ?? '');
      return { ready: true, loaded: false, rows: 2, capped: false, cap: 1000, warnings: [] };
    },
    async dropDraftTable(id) {
      await wait();
      source.calls.push(`drop draft-table ${id}`);
      source.draftTables.delete(id);
    },
    async remove(id, version, confirm) {
      await wait();
      check(id, version);
      const using = source.reportsUsing.get(id) ?? [];
      if (using.length > 0 && !confirm) {
        throw new DatasetError(409, 'in-use', `${using.length} reports use this dataset; they stop working when it is deleted. Confirm to delete it anyway.`, '', using.map((r) => ({ path: r.path, message: r.via ? `shows ${r.via}, which uses this dataset` : 'uses this dataset' })));
      }
      source.calls.push(`delete ${id}${confirm ? ' (confirmed)' : ''}`);
      stored.delete(id);
      source.history.delete(id);
      source.schedules.delete(id);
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
      // An alias reads its table, its columns named for the alias (CWBA-187).
      const real = which ? (d.source?.aliases?.[which] ?? which) : undefined;
      const other = real ? OTHER_TABLES[real] : undefined;
      return other ? { columns: other.map((c) => ({ ...c, table: which })), rows: [], truncated: false } : structuredClone(ORDERS);
    },
    async previewModel(id, request) {
      await wait();
      const stored = find(id).definition;
      const d = request.definition ?? stored;
      source.calls.push(`preview ${id} ${(request.fields ?? []).join(',')}|${(request.measures ?? []).join(',')}${request.definition ? ' draft' : ''}`);
      if (source.failNextPreview) {
        const e = source.failNextPreview;
        source.failNextPreview = undefined;
        throw e;
      }
      if (d.source?.type === 'FILE' && !stored.source?.connection && source.draftTables.get(id) !== stored.source?.file?.path) {
        throw new DatasetError(422, 'validation-failed', 'Save to load the file; then this shows what reports will see.', 'draftTable');
      }
      // Like the server, each expression may only read names it knows, said with where (CWBA-74).
      const problems: Array<{ path: string; message: string }> = [];
      const unknownAt = (expression: string, known: (n: string) => boolean) => {
        for (const m of expression.matchAll(/\[([^\]]+)\]/g)) if (!known(m[1]!.trim())) return { at: m.index! + 1, name: m[1]!.trim() };
        return null;
      };
      const plainColumns = new Set((d.columns ?? []).filter((c) => !c.expression).map((c) => c.name));
      (d.columns ?? []).forEach((c, i) => {
        const bad = c.expression ? unknownAt(c.expression, (n) => plainColumns.has(n)) : null;
        if (bad) problems.push({ path: `columns[${i}].expression`, message: `at ${bad.at}: [${bad.name}] is not a column of this dataset` });
      });
      const plainMeasures = new Set((d.model?.measures ?? []).filter((m) => !m.expression).map((m) => m.name));
      (d.model?.measures ?? []).forEach((m, i) => {
        const bad = m.expression ? unknownAt(m.expression, (n) => plainMeasures.has(n)) : null;
        if (bad) problems.push({ path: `model.measures[${i}].expression`, message: `at ${bad.at}: [${bad.name}] is not a measure of the model` });
      });
      if (problems.length) {
        throw new DatasetError(422, 'validation-failed', `The dataset can't be previewed: ${problems[0]!.path}: ${problems[0]!.message}`, problems[0]!.path, problems);
      }
      // Like the server, over the fixture's rows: a file's, else the orders' (other tables have no rows here).
      const sample = d.source?.type === 'FILE' ? FILE_SAMPLE : ORDERS;
      const measuresByName = new Map((d.model?.measures ?? []).map((m) => [m.name, m]));
      let fields = request.fields;
      let measures = request.measures;
      if (!fields && !measures) {
        measures = (d.model?.measures ?? []).map((m) => m.name);
        const first = d.model?.dimensions?.[0]?.levels?.[0];
        fields = measures.length ? (first ? [first] : []) : (d.columns ?? []).filter((c) => !c.hidden).slice(0, 8).map((c) => c.name);
      }
      fields ??= [];
      measures ??= [];
      const index = (column: string, path: string) => {
        const c = (d.columns ?? []).find((x) => x.name === column);
        if (!c) throw new DatasetError(400, 'invalid-request', `"${column}" is not a column the dataset keeps`, path);
        return { c, i: sample.columns.findIndex((s) => s.name === (c.sourceName ?? c.name)) };
      };
      const cols: PreviewColumn[] = [];
      const fieldAt = fields.map((f, k) => {
        const { c, i } = index(f, `fields[${k}]`);
        cols.push({ name: f, label: c.label?.trim() || f, role: 'FIELD', type: c.type, ...(c.format ? { format: c.format } : {}) });
        return i;
      });
      const measureAt = measures.map((name, k) => {
        const m = measuresByName.get(name);
        if (!m) throw new DatasetError(400, 'invalid-request', `"${name}" is not a measure of the model`, `measures[${k}]`);
        if (m.expression) {
          // Worked out from two measures' totals, [A] / [B]; anything else is left empty here.
          const ratio = /^\[([^\]]+)\]\s*\/\s*\[([^\]]+)\]$/.exec(m.expression.trim());
          cols.push({ name, label: name, role: 'MEASURE', type: 'DECIMAL', ...(m.format ? { format: m.format } : {}) });
          return { i: -1, aggregation: 'SUM', ratio: ratio ? [ratio[1]!, ratio[2]!] : undefined };
        }
        const { i } = index(m.column ?? '', `measures[${k}]`);
        const aggregation = m.aggregation ?? 'SUM';
        const counted = aggregation === 'COUNT' || aggregation === 'COUNT_DISTINCT';
        cols.push({ name, label: name, role: 'MEASURE', type: counted ? 'INTEGER' : 'DECIMAL', aggregation, ...(m.format ? { format: m.format } : {}) });
        return { i, aggregation, ratio: undefined as [string, string] | undefined };
      });
      type Row = (typeof sample.rows)[number];
      // Row security (CWBA-75): the fixture's user is admin (role Administrator), or the role previewed as.
      const rules = d.security?.rules ?? [];
      const grants = rules.filter((r) => (request.asRole ? r.role === request.asRole : r.user === 'admin' || r.role === 'Administrator'));
      const granted = (row: Row) =>
        rules.length === 0 ||
        grants.some((r) => {
          if (r.allRows) return true;
          const c = (d.columns ?? []).find((x) => x.name === r.column);
          const at = c ? sample.columns.findIndex((x) => x.name === (c.sourceName ?? c.name)) : -1;
          return at >= 0 && (r.values ?? []).includes(String(row[at]));
        });
      const groups = new Map<string, { key: ModelPreview['rows'][number]; values: Array<Array<string | number | boolean | null>>; raw: Row[] }>();
      for (const row of sample.rows.filter(granted)) {
        const key = fieldAt.map((i) => (i < 0 ? null : (row[i] ?? null)));
        const k = JSON.stringify(key);
        if (!groups.has(k)) groups.set(k, { key, values: measureAt.map(() => []), raw: [] });
        groups.get(k)!.raw.push(row);
        measureAt.forEach(({ i }, n) => groups.get(k)!.values[n]!.push(i < 0 ? null : (row[i] ?? null)));
      }
      const total = (values: Array<string | number | boolean | null>, aggregation: string): number | null => {
        const nums = values.filter((v): v is number => typeof v === 'number');
        if (aggregation === 'COUNT') return values.filter((v) => v !== null).length;
        if (aggregation === 'COUNT_DISTINCT') return new Set(values.filter((v) => v !== null)).size;
        if (!nums.length) return null;
        if (aggregation === 'AVERAGE') return nums.reduce((a, b) => a + b, 0) / nums.length;
        if (aggregation === 'MINIMUM') return Math.min(...nums);
        if (aggregation === 'MAXIMUM') return Math.max(...nums);
        return Math.round(nums.reduce((a, b) => a + b, 0) * 100) / 100;
      };
      const rows = [...groups.values()]
        .map((g) => {
          // A measure's total over a group's rows, for a calculated measure reading it.
          const totalOf = (name: string) => {
            const m = measuresByName.get(name);
            const at = m && !m.expression ? sample.columns.findIndex((c) => c.name === ((d.columns ?? []).find((x) => x.name === m.column)?.sourceName ?? m.column)) : -1;
            return at < 0 ? null : total(g.raw.map((r) => r[at] ?? null), m!.aggregation ?? 'SUM');
          };
          const value = (m: (typeof measureAt)[number], n: number) => {
            if (!m.ratio) return total(g.values[n]!, m.aggregation);
            const [a, b] = [totalOf(m.ratio[0]!), totalOf(m.ratio[1]!)];
            return a === null || !b ? null : a / b;
          };
          return measureAt.length ? [...g.key, ...measureAt.map(value)] : g.key;
        })
        .sort((a, b) => JSON.stringify(a).localeCompare(JSON.stringify(b)));
      const limit = request.limit ?? 100;
      return { columns: cols, rows: rows.slice(0, limit), truncated: rows.length > limit, millis: 12 };
    },
    async profile(id, table) {
      await wait();
      source.calls.push(table ? `profile ${id} ${table}` : `profile ${id}`);
      if (source.profiles.has(id)) return structuredClone(source.profiles.get(id)!);
      // Profiled from the sample's rows, as a database source is.
      const sample = await source.sample(id, undefined, table);
      source.calls.pop();
      const columns = sample.columns.map((c, i): ColumnProfile => {
        const values = sample.rows.map((r) => r[i]);
        const present = values.filter((v) => v !== null && v !== '');
        return {
          name: c.name,
          ...(c.table ? { table: c.table } : {}),
          type: c.type,
          values: values.length,
          empty: values.length - present.length,
          distinct: new Set(present.map(String)).size,
          ...(present.length ? { typeConfidence: 1 } : {}),
          problems: [],
        };
      });
      return { rows: sample.rows.length, truncated: sample.truncated, typesFrom: 'DATABASE', columns };
    },
    async stage(id, version) {
      await wait();
      check(id, version);
      const d = structuredClone(find(id).definition);
      if (d.source?.type !== 'FILE' || !d.source.file) throw new DatasetError(400, 'invalid-request', 'Only FILE sources are loaded into staging tables', 'source.type');
      source.calls.push(`stage ${id}`);
      const rows = 2 * (1 + (d.source.file.appended?.length ?? 0));
      const done = load(id, () => {}, rows);
      record(id, { mode: 'LOAD', trigger: 'USER', state: 'SUCCEEDED', rows, republished: done.republished });
      return { version: done.version, table: done.table };
    },
    async startLoad(id, version) {
      await wait();
      check(id, version);
      source.calls.push(`start load ${id}`);
      job = { id: 'job-1', state: 'RUNNING', rowsRead: 0, rowsLoaded: 0 };
      pending = { id, steps: source.loadSteps, finish: () => source.stage(id, version) };
      return structuredClone(job);
    },
    async refreshWithFile(id, version, file, mode) {
      await wait();
      check(id, version);
      const d = find(id).definition;
      if (d.source?.type !== 'FILE' || !d.source.file) throw new DatasetError(400, 'invalid-request', 'Only FILE sources are loaded into staging tables', 'source.type');
      if (mode === 'APPEND' && !d.source.file.stagingTable) {
        throw new DatasetError(422, 'validation-failed', 'The dataset hasn\'t been loaded yet: load it before appending to it', 'mode');
      }
      if (MISMATCH.test(file.name)) {
        const problems = [
          { path: 'file.columns', message: 'column "region" is missing' },
          { path: 'file.columns', message: 'column "area" isn\'t one of the dataset\'s' },
        ];
        throw new DatasetError(422, 'validation-failed', `The file's columns don't match the dataset's: ${problems[0]!.message}`, 'file', problems);
      }
      source.calls.push(`refresh ${id} ${mode.toLowerCase()} ${file.name}`);
      job = { id: `job-${refreshNo + 2}`, state: 'RUNNING', rowsRead: 0, rowsLoaded: 0 };
      const path = `${id}/${refreshNo + 2}-fixture.${file.name.split('.').pop()?.toLowerCase() ?? 'csv'}`;
      pending = {
        id,
        steps: source.loadSteps,
        finish: async () => {
          if (MISFIT.test(file.name)) {
            const message = '1 value(s) don\'t fit their column\'s type, so nothing was changed: column "units", row 3: "twelve"';
            record(id, { mode, trigger: 'USER', file: file.name, state: 'FAILED', error: message });
            throw new DatasetError(422, 'validation-failed', message, 'file');
          }
          const before = find(id).definition.source!.file!;
          const rows = mode === 'REPLACE' ? 2 : 2 * (2 + (before.appended?.length ?? 0));
          const done = load(
            id,
            (f) => {
              if (mode === 'REPLACE') {
                f.path = path;
                f.originalName = file.name;
                f.appended = [];
              } else {
                f.appended = [...(f.appended ?? []), { path, originalName: file.name }];
              }
            },
            rows,
          );
          record(id, { mode, trigger: 'USER', file: file.name, state: 'SUCCEEDED', rows, republished: done.republished });
          return done;
        },
      };
      return structuredClone(job);
    },
    async writeToConnector(id) {
      await wait();
      const d = find(id).definition;
      const out = d.connectorOutput;
      if (!out) throw new DatasetError(400, 'invalid-request', "This dataset isn't written anywhere", 'connectorOutput');
      if (!d.source?.file?.stagingTable) throw new DatasetError(409, 'conflict', 'Load the dataset first: there are no loaded rows to write');
      source.calls.push(`write ${id}`);
      record(id, { mode: 'WRITE', trigger: 'USER', state: 'SUCCEEDED', rows: FILE_SAMPLE.rows.length });
      return structuredClone(source.history.get(id)![0]!);
    },
    async refreshes(id) {
      await wait();
      find(id);
      return structuredClone(source.history.get(id) ?? []);
    },
    async schedule(id) {
      await wait();
      find(id);
      return structuredClone(source.schedules.get(id) ?? null);
    },
    async setSchedule(id, schedule) {
      await wait();
      const d = find(id).definition;
      if (d.source?.type !== 'FILE') throw new DatasetError(400, 'invalid-request', 'Only file datasets are loaded on a schedule', 'source.type');
      if (!d.source.file?.stagingTable) throw new DatasetError(422, 'validation-failed', 'Load the dataset once before scheduling it');
      const fields = schedule.cron.trim().split(/\s+/);
      if (fields.length < 6 || fields.length > 7) throw new DatasetError(400, 'invalid-request', 'cron must be a Quartz expression with six or seven fields', 'cron');
      source.calls.push(`schedule ${id} ${schedule.cron}`);
      const saved: DatasetSchedule = {
        cron: fields.length === 6 ? [...fields, '*'].join(' ') : fields.join(' '),
        timeZone: schedule.timeZone,
        jobId: `admin\tRefresh ${d.name}\t1`,
        state: 'NORMAL',
        owner: 'admin',
        nextRun: '2026-11-30T11:00:00Z',
      };
      source.schedules.set(id, saved);
      return structuredClone(saved);
    },
    async removeSchedule(id) {
      await wait();
      find(id);
      source.calls.push(`unschedule ${id}`);
      source.schedules.delete(id);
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
          try {
            const done = await pending.finish();
            job = { ...job, state: 'SUCCEEDED', rowsLoaded: done.table.rows, table: done.table, version: done.version };
          } catch (e) {
            const error = e as DatasetError;
            job = { ...job, state: 'FAILED', error: { code: error.code, message: error.message, path: error.path } };
          }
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
    async exportPackage(id) {
      await wait();
      source.calls.push(`export ${id}`);
      // Here the "zip" is the portable dataset.json alone; the server's has versions and generated files too.
      const { owner: _o, certification: _c, ...portable } = structuredClone(find(id).definition);
      return new Blob([JSON.stringify(portable, null, 2)], { type: 'application/zip' });
    },
    async importPackage(file, { apply, publish }) {
      await wait();
      let d: Definition;
      try {
        d = JSON.parse(await file.text()) as Definition;
      } catch {
        throw new DatasetError(400, 'invalid-definition', 'dataset.json: is not JSON');
      }
      source.calls.push(`import ${d.id}${apply ? ' apply' : ''}${publish ? ' publish' : ''}`);
      const here = d.id ? stored.get(d.id) : undefined;
      const problems: Array<{ path: string; message: string }> = [];
      const connection = d.source?.connection;
      if (d.source?.type !== 'FILE' && connection && !['SampleData', 'Hibernate'].includes(connection)) {
        problems.push({
          path: 'source.connection',
          message: `there is no connection named "${connection}" on this server; create it first (connections are exported by name, never with their passwords)`,
        });
      }
      const changes = here ? diffDefinitions(here.definition, d) : undefined;
      if (!apply || problems.length) return { datasetId: d.id!, exists: !!here, applied: false, problems, ...(changes ? { changes } : {}), warnings: [] };
      const { version } = put({ ...d, owner: here?.definition.owner ?? 'admin' });
      const published = publish ? (await source.publish(d.id!, version, 'Imported')).published : undefined;
      return { datasetId: d.id!, exists: !!here, applied: true, problems: [], ...(changes ? { changes } : {}), ...(published ? { published } : {}), warnings: [] };
    },
    async versions(id) {
      await wait();
      find(id);
      return [...(source.versionsOf.get(id) ?? [])].reverse().map(({ definition: _d, ...v }) => v);
    },
    async diffVersions(id, from, to) {
      await wait();
      const list = source.versionsOf.get(id) ?? [];
      const at = (n: number) => {
        const v = list.find((x) => x.number === n);
        if (!v) throw new DatasetError(404, 'not-found', `Dataset "${id}" has no version ${n}`);
        return v.definition!;
      };
      return diffDefinitions(at(from), to ? at(to) : find(id).definition);
    },
    async restoreVersion(id, number, version, note) {
      await wait();
      check(id, version);
      const old = (source.versionsOf.get(id) ?? []).find((v) => v.number === number)?.definition;
      if (!old) throw new DatasetError(404, 'not-found', `Dataset "${id}" has no version ${number}`);
      source.calls.push(`restore ${id} ${number}`);
      const d = structuredClone(find(id).definition);
      const { name, description, columns, excludedColumns, model, relationships, security } = structuredClone(old);
      Object.assign(d, { name, description, columns, excludedColumns, model, relationships, security });
      const saved = put(d);
      const out = await source.publish(id, saved.version, note?.trim() || `Restored version ${number}`);
      const list = source.versionsOf.get(id)!;
      list[list.length - 1]!.restoredFrom = number;
      return out;
    },
    async reattach(id, version, artifact) {
      await wait();
      check(id, version);
      source.calls.push(`reattach ${id} ${artifact}`);
      const d = structuredClone(find(id).definition);
      if (!d.legacy?.domainId) throw new DatasetError(422, 'validation-failed', "The dataset hasn't published anything yet, so there is nothing to give back to it");
      if (artifact !== 'catalog') delete d.legacy.domainDetached;
      if (artifact !== 'domain') delete d.legacy.catalogDetached;
      return put(d);
    },
    async publish(id, version, note) {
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
        if (m.expression) return;
        if (!kept.has(m.column ?? '')) {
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
      } else if (d.legacy.upgradedFrom && !d.legacy.publishedAt) {
        // First published over the wizard source: from now on the names are the dataset's own.
        d.legacy = { ...d.legacy, publishedAt: '2026-12-01T13:00:00Z' };
        source.wizard = source.wizard.filter((w) => w.domainId !== d.legacy!.domainId);
        next = put(d).version;
      }
      // Each publish is the next version (CWBA-76).
      const list = source.versionsOf.get(id) ?? [];
      list.push({
        number: (list[list.length - 1]?.number ?? 0) + 1,
        author: 'admin',
        at: new Date(Date.UTC(2026, 11, 3, 9, list.length)).toISOString(),
        ...(note?.trim() ? { note: note.trim() } : {}),
        definition: structuredClone(find(id).definition),
      });
      source.versionsOf.set(id, list);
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
      await wait();
      return structuredClone(source.wizard);
    },
    async suggestJoins(id) {
      await wait();
      const d = find(id).definition;
      const tables = d.source?.type === 'TABLES' ? (d.source.tables ?? []) : [];
      // Like a database declaring foreign keys: a key-like column two tables share, looked up from the first listed.
      const out: JoinSuggestion[] = [];
      const columns = (t: string) => (OTHER_TABLES[t] ?? ORDERS.columns).map((c) => c.name);
      tables.forEach((from, i) =>
        tables.slice(i + 1).forEach((to) =>
          columns(from)
            .filter((c) => /(id|number|code|key)$/i.test(c) && columns(to).includes(c))
            .forEach((c) => out.push({ fromTable: from, fromColumn: c, toTable: to, toColumn: c, reason: 'FOREIGN_KEY' })),
        ),
      );
      // A sales rep's number names the employees' key.
      if (tables.includes('CUSTOMERS') && tables.includes('EMPLOYEES')) {
        out.push({ fromTable: 'CUSTOMERS', fromColumn: 'SALESREPEMPLOYEENUMBER', toTable: 'EMPLOYEES', toColumn: 'EMPLOYEENUMBER', reason: 'NAME' });
      }
      const have = new Set((d.relationships ?? []).map((r) => `${r.fromTable}.${r.fromColumn}>${r.toTable}.${r.toColumn}`));
      return out.filter((s) => !have.has(`${s.fromTable}.${s.fromColumn}>${s.toTable}.${s.toColumn}`));
    },
    async wizardSource(domainId) {
      await wait();
      const w = source.wizard.find((x) => x.domainId === domainId);
      const p = WIZARD_PREVIEWS[domainId];
      if (!w || !p) throw new DatasetError(404, 'not-found', `No Data Source Wizard source with id "${domainId}"`);
      return { ...structuredClone(p), ...(w.datasetId ? { datasetId: w.datasetId } : {}) };
    },
    async upgradeWizardSource(domainId) {
      await wait();
      const w = source.wizard.find((x) => x.domainId === domainId);
      const p = WIZARD_PREVIEWS[domainId];
      if (!w || !p) throw new DatasetError(404, 'not-found', `No Data Source Wizard source with id "${domainId}"`);
      if (w.datasetId) return { ...(await source.get(w.datasetId)), created: false };
      if (!p.definition) {
        throw new DatasetError(422, 'validation-failed', `"${p.name}" can't be upgraded: ${p.unreadable}. It is left as it is.`);
      }
      let id = slug(p.definition.name);
      for (let n = 2; stored.has(id); n++) id = `${slug(p.definition.name)}-${n}`;
      source.calls.push(`upgrade ${domainId}`);
      const d = structuredClone(p.definition);
      d.legacy = { ...d.legacy, upgradedAt: '2026-12-01T12:00:00Z' };
      const created = put({ ...d, id, owner: 'admin' });
      w.status = 'UPGRADED';
      w.datasetId = id;
      return { ...created, created: true };
    },
    wizardOriginalUrl(id) {
      return `/fixture/datasets/${id}/wizard-original`;
    },
    async pull(id, version, onlyNew) {
      await wait();
      check(id, version);
      const d = find(id).definition;
      const r = d.source?.file?.remote;
      if (!r) throw new DatasetError(400, 'invalid-request', "This dataset's file isn't fetched from anywhere", 'source.file.remote');
      source.calls.push(`pull ${id}`);
      let name: string;
      let modified: string;
      let size: number;
      if (r.transformation) {
        if (!source.transformations.has(r.transformation)) throw new DatasetError(422, 'source-failed', `No transformation you can open is at ${r.transformation}`, 'source.file.remote');
        const lastFile = { name: r.transformation, modified: '2026-12-04T09:00:00Z', size: 64, fetchedAt: '2026-12-04T09:00:00Z', rows: 3, runLog: 'log-1' };
        const base = r.transformation.split('/').pop()!.replace(/\.ktr$/i, '');
        const next = put({ ...d, source: { ...d.source!, file: { ...d.source!.file!, path: `${id}/run-${base}.csv`, originalName: `${base}.csv`, format: 'CSV', remote: { ...r, lastFile } } } });
        return { version: next.version, file: lastFile, unchanged: false };
      }
      if (r.nativeConnection && r.nativeTable) {
        // CWBA-627: the connector's rows, as a CSV file named for the connection and the table
        const table = [...(r.nativeTable.namespace ?? []), r.nativeTable.name].join('.');
        const lastFile = { name: `${r.nativeConnection}: ${table}`, modified: '2026-12-22T09:00:00Z', size: 96, fetchedAt: '2026-12-22T09:00:00Z', rows: 3 };
        const next = put({ ...d, source: { ...d.source!, file: { ...d.source!.file!, path: `${id}/connector-${r.nativeTable.name}.csv`, originalName: lastFile.name, format: 'CSV', remote: { ...r, lastFile } } } });
        return { version: next.version, file: lastFile, unchanged: false };
      }
      if (r.connection) {
        const files = [...(source.lake.get(`${r.connection}/${r.folder}`) ?? [])].sort((a, b) => b.modified.localeCompare(a.modified));
        const re = new RegExp(`^${(r.pattern || '*').replace(/[.+^${}()|[\]\\]/g, '\\$&').replace(/\*/g, '.*').replace(/\?/g, '.')}$`);
        const newest = files.find((f) => re.test(f.name));
        if (!newest) throw new DatasetError(422, 'source-failed', `No file in ${r.folder} matches ${r.pattern ?? '*'}`, 'source.file.remote');
        if (onlyNew && r.lastFile?.name === newest.name && r.lastFile.modified === newest.modified) {
          return { version, file: r.lastFile, unchanged: true };
        }
        ({ name, modified, size } = newest);
      } else {
        const answer = source.apiAnswers.get(`${r.apiConnection} ${r.url}`);
        if (answer === undefined) throw new DatasetError(422, 'source-failed', `The file couldn't be fetched: ${r.apiConnection} answered 404`, 'source.file.remote');
        name = `${(r.url ?? '').split('?')[0]!.split('/').pop() || 'answer'}.json`;
        modified = new Date().toISOString();
        size = answer.length;
      }
      const lastFile = { name, modified, size, fetchedAt: '2026-12-04T09:00:00Z' };
      const isJson = name.endsWith('.json');
      const next = put({
        ...d,
        source: { ...d.source!, file: { ...d.source!.file!, path: `${id}/pulled-${name}`, originalName: name, format: isJson ? 'JSON' : 'CSV', remote: { ...r, lastFile } } },
      });
      return { version: next.version, file: lastFile, unchanged: false };
    },
    async describeTransformation(path) {
      await wait();
      const t = source.transformations.get(path);
      if (!t) throw new DatasetError(422, 'source-failed', `No transformation you can open is at ${path}`, 'path');
      return structuredClone(t);
    },
    runLogUrl(id, logId) {
      return `/mock/datasets/${id}/runlogs/${logId}`;
    },
    async fileConnections() {
      // Cloud connections shared with the caller (CWBA-367; the fixture's caller may use them all), then PDI's that an
      // administrator allowed for datasets (review of #30).
      return [
        ...source.vfs.map((c) => ({ name: c.name, type: c.type })),
        ...FILE_CONNECTIONS.filter((c) => source.fileAccess.some((a) => a.name === c.name)),
      ];
    },
    async remoteFiles(connection, folder, pattern) {
      await wait();
      const re = new RegExp(`^${(pattern || '*').replace(/[.+^${}()|[\]\\]/g, '\\$&').replace(/\*/g, '.*').replace(/\?/g, '.')}$`);
      return [...(source.lake.get(`${connection}/${folder}`) ?? [])]
        .filter((f) => re.test(f.name))
        .sort((a, b) => b.modified.localeCompare(a.modified))
        .map(({ name, modified, size }) => ({ name, modified, size }));
    },
    async remoteFolders(connection, folder) {
      const prefix = `${connection}/${folder ? `${folder.replace(/\/+$/, '')}/` : ''}`;
      const names = new Set<string>();
      for (const key of source.lake.keys()) {
        if (key.startsWith(prefix) && key.length > prefix.length) names.add(key.slice(prefix.length).split('/')[0]!);
      }
      return [...names].sort();
    },
    async vfsConnections() {
      return source.vfs.map(vfsView);
    },
    async vfsConnectionTypes() {
      // as the server: "Local folder" only while a server folder is chosen (CWBA-1080)
      const local = source.serverFolderState.chosen.length > 0 ? [{ key: 'local', label: 'Local folder', auth: ['none'], fields: [] }] : [];
      return structuredClone([...VFS_TYPES, ...local]);
    },
    async createVfsConnection(change) {
      source.calls.push(`vfs create ${change.name}`);
      const c = applyVfs({ id: `cc-${source.vfs.length + 1}`, name: '', type: 's3', settings: {}, secrets: {}, container: '', shares: [], secretValues: {} }, change, source.serverFolderState.chosen);
      source.vfs.push(c);
      return { ...vfsView(c), warnings: unknownShares(c) };
    },
    async updateVfsConnection(id, change) {
      source.calls.push(`vfs update ${id}`);
      const i = source.vfs.findIndex((c) => c.id === id);
      if (i < 0) throw new DatasetError(404, 'not-found', `No VFS connection ${id}`);
      source.vfs[i] = applyVfs(structuredClone(source.vfs[i]!), change, source.serverFolderState.chosen);
      return { ...vfsView(source.vfs[i]!), warnings: unknownShares(source.vfs[i]!) };
    },
    async vfsPrincipals(kind, q) {
      const needle = q.trim().toLowerCase();
      const all = (kind === 'roles' ? FIXTURE_ROLES : FIXTURE_USERS).filter((n) => n.toLowerCase().includes(needle)).sort();
      return { names: all.slice(0, 50), more: all.length > 50 };
    },
    async serverFolders() {
      return structuredClone(source.serverFolderState);
    },
    async chooseServerFolders(folders) {
      const clean = [...new Set(folders.map((f) => f.trim().replace(/\/+$/, '')))];
      for (const f of clean) {
        if (!source.serverFolderState.allowed.some((a) => f === a || f.startsWith(`${a}/`))) {
          throw new DatasetError(422, 'validation-failed', `'${f}' can't be chosen: it must be an existing folder inside one of the folders the operator allowed, and must not be or hold one of the server's own folders.`);
        }
      }
      source.calls.push(`server-folders choose ${clean.join(',')}`);
      source.serverFolderState = { ...source.serverFolderState, chosen: clean };
      return structuredClone(source.serverFolderState);
    },
    async deleteVfsConnection(id, confirm) {
      const c = source.vfs.find((x) => x.id === id);
      if (!c) throw new DatasetError(404, 'not-found', `No VFS connection ${id}`);
      const used = source.vfsUsage.get(c.name) ?? [];
      if (used.length && !confirm) {
        throw new DatasetError(409, 'in-use', `${used.length} dataset(s) read from ${c.name}`, '', used.map((name, k) => ({ path: `datasets.d${k}`, message: name })));
      }
      source.calls.push(`vfs delete ${c.name}${confirm ? ' confirmed' : ''}`);
      source.vfs = source.vfs.filter((x) => x.id !== id);
    },
    async testVfsConnection(change, id) {
      source.calls.push(`vfs test ${id ?? change?.name ?? ''}`);
      const saved = source.vfs.find((x) => x.id === id);
      const secret = change?.secrets?.secretKey ?? saved?.secretValues.secretKey;
      return secret === 'wrong' ? { ok: false, error: 'The request signature we calculated does not match (403)' } : { ok: true };
    },
    async sharedCloudConnections() {
      await wait();
      // the fixture's caller may read every connection; what else each share gives them
      return source.vfs
        .map((c) => ({ id: c.id, name: c.name, type: c.type, access: [...new Set<VfsAccess>(['READ', ...c.shares.flatMap((s) => s.access)])] }))
        .sort((a, b) => a.name.localeCompare(b.name));
    },
    async apiConnectionNames() {
      await wait();
      return source.apiConnectionsSaved.map((c) => c.name).sort((a, b) => a.localeCompare(b));
    },
    async apiConnections() {
      return source.apiConnectionsSaved.map((c) => ({ name: c.name, baseUrl: c.baseUrl, headers: Object.keys(c.headers) }));
    },
    async setApiConnections(connections) {
      source.calls.push(`api-connections ${connections.map((c) => c.name).join(',')}`);
      const bad = connections.findIndex((c) => !/^https?:\/\/\S+$/i.test(c.baseUrl));
      if (bad >= 0) throw new DatasetError(422, 'validation-failed', `The API connections can't be saved: [${bad}].baseUrl: must be an http(s) address`, `[${bad}].baseUrl`);
      const saved = source.apiConnectionsSaved;
      source.apiConnectionsSaved = connections.map((c) => ({
        ...c,
        headers: Object.fromEntries(Object.entries(c.headers).map(([k, v]) => [k, v ?? saved.find((s) => s.name === c.name)?.headers[k] ?? null])),
      }));
      return source.apiConnectionsSaved.map((c) => ({ name: c.name, baseUrl: c.baseUrl, headers: Object.keys(c.headers) }));
    },
    async fileConnectionAccess() {
      return FILE_CONNECTIONS.map((c) => {
        const a = source.fileAccess.find((x) => x.name === c.name);
        return { name: c.name, type: c.type, allowed: !!a, ...(a?.root ? { root: a.root } : {}) };
      });
    },
    async setFileConnectionAccess(allowed) {
      source.calls.push(`file-connections ${allowed.map((a) => (a.root ? `${a.name}:${a.root}` : a.name)).join(',')}`);
      source.fileAccess = allowed.map((a) => ({ name: a.name, ...(a.root ? { root: a.root.replace(/^\/+|\/+$/g, '') } : {}) }));
      return source.fileConnectionAccess();
    },
    async formerCloudConnections() {
      return structuredClone(source.formerCloud);
    },
    async removeFormerCloudConnections() {
      source.calls.push('former-cloud-connections remove');
      if (!source.formerCloud.present) throw new DatasetError(409, 'conflict', 'There is no former cloud connections file');
      if (!source.formerCloud.removable) throw new DatasetError(409, 'conflict', source.formerCloud.refusal ?? 'It may not be removed yet');
      source.formerCloud = { present: false, changed: null, connections: [], versions: 0, removable: false, refusal: null };
      return structuredClone(source.formerCloud);
    },
    async transformationSettings() {
      return { ...source.ktrSettings };
    },
    async setTransformationSettings(settings) {
      source.calls.push(`transformations ${settings.folder} ${settings.allowCodeSteps}`);
      if (!settings.folder.startsWith('/') || settings.folder.includes('..'))
        throw new DatasetError(422, 'validation-failed', 'folder: must be a repository folder such as /public/datasets/transformations', 'folder');
      source.ktrSettings = { ...settings };
      return { ...source.ktrSettings };
    },
    async lineage(id, refresh) {
      await wait();
      const d = find(id).definition;
      if (refresh) source.calls.push(`lineage scan ${id}`);
      return {
        upstream: { type: d.source?.type, connection: d.source?.connection, tables: d.source?.tables, sql: d.source?.sql, file: d.source?.file?.originalName },
        published: !!d.legacy?.publishedAt || source.versionsOf.has(id),
        domainId: d.legacy?.domainId,
        catalogName: d.legacy?.catalogName,
        domainDetached: d.legacy?.domainDetached,
        catalogDetached: d.legacy?.catalogDetached,
        downstream: source.reportsUsing.get(id) ?? [],
        hidden: 0,
        scannedAt: '2026-12-03T02:00:00Z',
      };
    },
    async impact(id) {
      await wait();
      source.calls.push(`impact ${id}`);
      return source.nextImpact ?? { removed: [], affected: [], hidden: 0 };
    },
    async suggestions(id, definition) {
      await wait();
      if (!source.assistantSettings.enabled) throw new DatasetError(404, 'not-found', 'The modeling assistant is turned off');
      source.calls.push(`suggestions ${id}`);
      const d = definition ?? find(id).definition;
      // Like the server's rules, much simplified: numbers that aren't identifiers are totals, text is something to slice by.
      const measured = new Set((d.model?.measures ?? []).map((m) => m.column));
      const levelled = new Set((d.model?.dimensions ?? []).flatMap((x) => x.levels));
      const out: Suggestion[] = [];
      for (const c of d.columns ?? []) {
        if (c.hidden || c.expression || measured.has(c.name) || levelled.has(c.name)) continue;
        if ((c.type === 'INTEGER' || c.type === 'DECIMAL') && !/(id|number|code|key|no)$/i.test(c.sourceName ?? c.name)) {
          const name = c.label || c.name;
          out.push({
            id: `measure:${c.name}`,
            kind: 'MEASURE',
            source: 'RULES',
            title: `Measure ${name} (sum of ${name})`,
            reason: "A number that isn't an identifier: totals add up",
            change: { measure: { name, column: c.name, aggregation: 'SUM' } },
          });
        } else if (c.type === 'STRING') {
          const name = c.label || c.name;
          out.push({ id: `hierarchy:${c.name}`, kind: 'HIERARCHY', source: 'RULES', title: `Dimension ${name}`, reason: 'A text column to break totals down by', change: { dimension: { name, levels: [c.name] } } });
        }
      }
      const model = source.assistantSettings.provider !== 'NONE' && (source.assistantSettings.provider !== 'CLAUDE' || source.assistantSettings.apiKeySet);
      if (model) {
        for (const c of (d.columns ?? []).filter((x) => !x.description).slice(0, 2)) {
          out.push({ id: `description:column:${c.name}`, kind: 'DESCRIPTION', source: 'MODEL', title: `Describe ${c.name}`, reason: `What ${c.name} holds.`, change: { column: c.name, description: `What ${c.name} holds.` } });
        }
      }
      return {
        provider: model ? source.assistantSettings.provider : 'NONE',
        sentData: model && SENDS_DATA.includes(source.assistantSettings.provider),
        ...(model ? { explanation: `${d.name}: what it holds, in plain words.` } : {}),
        suggestions: out,
        warnings: [],
      };
    },
    async assistant() {
      return structuredClone(source.assistantSettings);
    },
    async setAssistant(change) {
      source.calls.push(`assistant ${change.enabled ? 'on' : 'off'}`);
      source.assistantSettings = { ...source.assistantSettings, enabled: change.enabled, sendsData: change.enabled && SENDS_DATA.includes(source.assistantSettings.provider) };
      return structuredClone(source.assistantSettings);
    },
    async aiProviders() {
      if (!source.aiAdmin) throw new DatasetError(403, 'forbidden', 'Only administrators may see the AI provider setting');
      return aiView(source.ai);
    },
    async setAiProviders(change) {
      if (!source.aiAdmin) throw new DatasetError(403, 'forbidden', 'Only administrators may change the AI provider');
      source.calls.push(`ai save ${change.provider ?? source.ai.provider ?? 'none'}`);
      source.ai = aiWith(source.ai, change);
      // What Datasets' assistant shows follows the shared provider.
      const view = aiView(source.ai);
      const provider = view.ready && source.ai.provider ? AS_DATASETS[source.ai.provider] : 'NONE';
      source.assistantSettings = {
        enabled: source.assistantSettings.enabled,
        provider,
        ...(provider !== 'NONE' ? { model: source.ai.provider === 'azure-openai' ? source.ai.deployment : source.ai.model } : {}),
        apiKeySet: provider !== 'NONE',
        sendsData: source.assistantSettings.enabled && SENDS_DATA.includes(provider),
      };
      return view;
    },
    async testAiProviders(change) {
      if (!source.aiAdmin) throw new DatasetError(403, 'forbidden', 'Only administrators may test the AI provider');
      const tried = aiWith(source.ai, change);
      source.calls.push(`ai test ${tried.provider ?? 'none'}`);
      if (!tried.provider) return { ok: false, error: 'Choose an AI provider to test.' };
      const missing = missingOf(tried);
      if (missing.length) return { ok: false, error: `Not set up completely: ${missing.join(', ')} missing.` };
      return source.aiTestError ? { ok: false, error: source.aiTestError } : { ok: true };
    },
    async staging() {
      return structuredClone({ ...staging, moved: source.movedFrom.size });
    },
    async planStagingMove(to, schema) {
      source.calls.push(`plan move ${to}`);
      return planMove(to, schema, 'DRY_RUN');
    },
    async startStagingMove(to, schema) {
      source.calls.push(`start move ${to}`);
      source.move = planMove(to, schema, 'RUNNING');
      return structuredClone(source.move);
    },
    async stagingMove() {
      const move = source.move;
      if (move?.state === 'RUNNING') {
        // the first look after the start finds it done
        for (const item of move.datasets.filter((i) => i.canMove)) {
          const entry = stored.get(item.id)!;
          source.movedFrom.set(item.id, { connection: entry.definition.source!.connection!, table: entry.definition.source!.file!.stagingTable! });
          entry.definition.source!.connection = move.to;
          item.state = 'MOVED';
          item.movedTo = `DS_${item.id.toUpperCase()}_MOVED`;
          entry.definition.source!.file!.stagingTable = item.movedTo;
        }
        move.moved = move.datasets.filter((i) => i.state === 'MOVED').length;
        move.left = 0;
        move.state = 'DONE';
        move.finished = new Date().toISOString();
        const saved = { connection: move.to };
        staging = { ...saved, saved, defaults: staging.defaults };
      }
      return move ? structuredClone(move) : undefined;
    },
    async undoStagingMove() {
      source.calls.push('undo move');
      const out = [...source.movedFrom].map(([id, from]) => {
        const d = stored.get(id)!.definition;
        d.source!.connection = from.connection;
        d.source!.file!.stagingTable = from.table;
        return { id, name: d.name, state: 'MOVED' as const };
      });
      source.movedFrom.clear();
      source.move = undefined;
      staging = { connection: staging.defaults.connection, saved: {}, defaults: staging.defaults };
      return out;
    },
    async planApiConnectionMove() {
      source.calls.push('api move plan');
      return structuredClone(source.apiMovePlan);
    },
    async startApiConnectionMove(dryRun) {
      source.calls.push(dryRun ? 'api move check' : 'api move');
      const run = structuredClone(source.apiMovePlan);
      run.state = dryRun ? 'CHECKING' : 'MOVING';
      source.apiMoveRun = run;
      return structuredClone(run);
    },
    async apiConnectionMove() {
      const run = source.apiMoveRun;
      if (run && run.state !== 'DONE') {
        // the first look after the start finds it done
        const moving = run.state === 'MOVING';
        for (const d of run.datasets.filter((x) => x.result === 'NOT_CHECKED')) {
          if (d.id === 'prices') {
            d.result = 'DIFFERS';
            d.detail = 'row 3 differs in column price';
          } else {
            d.result = 'SAME';
            d.detail = '2 rows, 4 columns';
            if (moving) d.moved = 'MOVED';
          }
        }
        if (moving) {
          const moved = run.datasets.filter((d) => d.moved === 'MOVED');
          run.moved = moved.length;
          for (const c of run.connections) {
            const owners = [...new Set(moved.filter((d) => d.connection === c.name).map((d) => d.owner!))];
            if (owners.length) Object.assign(c, { created: true, readersAfter: owners });
          }
          const plan = source.apiMovePlan;
          plan.datasets = plan.datasets.filter((d) => !moved.some((m) => m.id === d.id));
          plan.pending += moved.length;
          plan.finishRemoves = plan.connections.map((c) => c.name).filter((n) => moved.some((m) => m.connection === n) && !plan.datasets.some((d) => d.connection === n));
          plan.calls = 3 * plan.datasets.filter((d) => d.result !== 'CANT_MAP').length;
        }
        run.state = 'DONE';
      }
      return run && structuredClone(run);
    },
    async undoApiConnectionMove() {
      source.calls.push('api move undo');
      const n = source.apiMovePlan.pending;
      source.apiMovePlan = apiPlan();
      source.apiMoveRun = undefined;
      return n;
    },
    async finishApiConnectionMove() {
      source.calls.push(`api move finish ${source.apiMovePlan.finishRemoves.join(',')}`);
      const n = source.apiMovePlan.pending;
      source.apiMovePlan = { ...source.apiMovePlan, pending: 0, finishRemoves: [] };
      source.apiMoveRun = undefined;
      return n;
    },
    async finishStagingMove() {
      source.calls.push('finish move');
      const out = [...source.movedFrom.keys()].map((id) => ({ id, name: stored.get(id)!.definition.name, state: 'MOVED' as const }));
      source.movedFrom.clear();
      source.move = undefined;
      return out;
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
      return { tables: [t('CUSTOMERS'), t('EMPLOYEES'), t('OFFICES'), t('ORDERDETAILS'), t('ORDERS'), t('PRODUCTS'), t('BIG_ORDERS', 'VIEW')], truncated: false };
    },
  };
  return source;
}
