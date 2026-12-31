/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { z } from 'zod/mini';
import { legacySession, sessionFromBootstrap, type Session } from './bootstrap';
import { ApiError, getJson, getResponseWithErrors, getText, send, sendOk } from './http';
import { t } from '../i18n';

/*
 * Repository browsing over the platform REST API:
 *   GET /api/repo/files/{pathId}/tree?depth=1&showHidden=false&filter=*
 * which returns a RepositoryFileTreeDto { file, children[] } of RepositoryFileDto.
 *
 * The JAXB JSON provider sends dates as epoch-millisecond strings, may send booleans and
 * numbers as strings, and may collapse a one-element list into a bare object. The schemas
 * below absorb all three.
 */

const boolish = z.pipe(z.optional(z.union([z.boolean(), z.string()])), z.transform((v) => v === true || v === 'true'));

const numberish = z.pipe(z.optional(z.union([z.number(), z.string()])), z.transform((v) => (v === undefined || v === '' ? undefined : Number(v))));

const dateish = z.pipe(
  z.optional(z.union([z.number(), z.string()])),
  z.transform((v) => {
    if (v === undefined || v === '') return null;
    const ms = typeof v === 'number' ? v : /^\d+$/.test(v) ? Number(v) : Date.parse(v);
    return Number.isFinite(ms) ? new Date(ms) : null;
  }),
);

const fileDtoSchema = z.object({
  id: z.nullish(z.string()),
  name: z.string(),
  path: z.string(),
  title: z.nullish(z.string()),
  description: z.nullish(z.string()),
  folder: boolish,
  hidden: boolish,
  fileSize: numberish,
  createdDate: dateish,
  lastModifiedDate: dateish,
  owner: z.nullish(z.string()),
  creatorId: z.nullish(z.string()),
  deletedDate: dateish,
  originalParentFolderPath: z.nullish(z.string()),
});

/** GET /repo/files/deleted: {repositoryFileDto: null | dto | dto[]}. */
const deletedWrapperSchema = z.object({
  repositoryFileDto: z.pipe(z.nullish(z.union([fileDtoSchema, z.array(fileDtoSchema)])), z.transform((v) => (v == null ? [] : Array.isArray(v) ? v : [v]))),
});

interface TreeDtoInput {
  file: z.input<typeof fileDtoSchema>;
  children?: TreeDtoInput | TreeDtoInput[];
}
interface TreeDto {
  file: z.output<typeof fileDtoSchema>;
  children: TreeDto[];
}

const treeDtoSchema: z.ZodMiniType<TreeDto, TreeDtoInput> = z.lazy(() =>
  z.object({
    file: fileDtoSchema,
    children: z.pipe(z.optional(z.union([treeDtoSchema, z.array(treeDtoSchema)])), z.transform((c) => (c === undefined ? [] : Array.isArray(c) ? c : [c]))),
  }),
);

export type FileKind =
  | 'folder'
  | 'report'
  | 'interactive-report'
  | 'analysis'
  | 'dashboard'
  | 'transformation'
  | 'job'
  | 'action'
  | 'link'
  | 'file';

export interface RepoItem {
  /** Repository id; what the trash, restore and delete endpoints take. */
  id: string;
  path: string;
  name: string;
  /** Localized display name; falls back to the file name without its extension. */
  title: string;
  description?: string;
  folder: boolean;
  hidden: boolean;
  kind: FileKind;
  size?: number;
  created: Date | null;
  modified: Date | null;
  /** Not sent by the tree endpoint today (it lives in the file's ACL); kept for when it is. */
  owner?: string;
  /** Set for items in the trash. */
  deleted?: Date;
  /** For items in the trash: the folder it was deleted from. */
  originalFolder?: string;
}

export interface RepoFolder {
  folder: RepoItem;
  children: RepoItem[];
}

export interface ChildrenPage {
  items: RepoItem[];
  /** No more children after these. */
  done: boolean;
}

/**
 * Reads a /children answer for a requested page. Fewer items than the limit: the last page. More
 * than the limit: a server without paging sent the whole folder, which is also the last page.
 */
export function parseChildrenPage(json: unknown, limit: number): ChildrenPage {
  const items = deletedWrapperSchema.parse(json).repositoryFileDto.map(toItem);
  return { items, done: items.length !== limit };
}

const KIND_BY_EXTENSION: Record<string, FileKind> = {
  prpt: 'report',
  prpti: 'interactive-report',
  xanalyzer: 'analysis',
  wcdf: 'dashboard',
  xcdf: 'dashboard',
  ktr: 'transformation',
  kjb: 'job',
  xaction: 'action',
  url: 'link',
};

/** "Report", "Folder"…, in the console's language. */
export const kindLabel = (kind: FileKind): string => t(`files.kind.${kind}`);

function extensionOf(name: string): string {
  const dot = name.lastIndexOf('.');
  return dot > 0 ? name.slice(dot + 1).toLowerCase() : '';
}

/** File kind from its name (or path); folders are known only from the server. */
export function kindOf(name: string, folder = false): FileKind {
  return folder ? 'folder' : (KIND_BY_EXTENSION[extensionOf(name)] ?? 'file');
}

function toItem(dto: z.output<typeof fileDtoSchema>): RepoItem {
  const ext = extensionOf(dto.name);
  const kind = kindOf(dto.name, dto.folder);
  const bare = !dto.folder && ext ? dto.name.slice(0, -(ext.length + 1)) : dto.name;
  return {
    id: dto.id || dto.path,
    path: dto.path,
    name: dto.name,
    // CWBA-785 F3: the server's title is the file name, extension included, when none was saved (a report saved
    // from Studio Report, an upload): list it as the name without the extension, as a file without a title
    title: (dto.title?.trim() && dto.title.trim() !== dto.name ? dto.title.trim() : '') || bare || dto.path,
    description: dto.description || undefined,
    folder: dto.folder,
    hidden: dto.hidden,
    kind,
    // Folders report fileSize -1.
    size: dto.folder || dto.fileSize === undefined || dto.fileSize < 0 ? undefined : dto.fileSize,
    created: dto.createdDate,
    // Folders come back with an empty lastModifiedDate; their creation date is the best we have.
    modified: dto.lastModifiedDate ?? dto.createdDate,
    owner: dto.owner || dto.creatorId || undefined,
    deleted: dto.deletedDate ?? undefined,
    originalFolder: dto.originalParentFolderPath || undefined,
  };
}

/** Parses the trash listing. Exported for tests. */
export function parseTrashResponse(json: unknown): RepoItem[] {
  return deletedWrapperSchema.parse(json).repositoryFileDto.map(toItem);
}

/** Parses GET /repo/files/{id}/properties. Exported for tests. */
export function parseItemResponse(json: unknown): RepoItem {
  return toItem(fileDtoSchema.parse(json));
}

/** Parses one tree response into the folder and its direct children. Exported for tests. */
export function parseFolderResponse(json: unknown): RepoFolder {
  const tree = treeDtoSchema.parse(json);
  return { folder: toItem(tree.file), children: tree.children.map((c) => toItem(c.file)) };
}

/** Repository path ("/public/Steel Wheels") to the REST path id (":public:Steel Wheels"), URL-encoded. */
/** GET /repo/files/search: {files: dto[], more} (CWBA-1021). */
const nameSearchSchema = z.object({ files: z.array(fileDtoSchema), more: z.optional(z.boolean()), partial: z.optional(z.boolean()) });

export function parseNameSearch(json: unknown): { items: RepoItem[]; more: boolean; partial: boolean } {
  const found = nameSearchSchema.parse(json);
  // partial: the server stopped at its folder or time cap before reading every folder
  return { items: found.files.filter((f) => !f.folder).map(toItem), more: found.more === true, partial: found.partial === true };
}

/** The fixture's search: the files whose name holds `text` whatever the case, by name, and whether more than `limit` were found. */
export function pickMatches(items: RepoItem[], text: string, limit: number): { items: RepoItem[]; more: boolean } {
  const want = text.replace(/[*|]/g, ' ').trim().toLowerCase();
  const hits = items.filter((i) => i.name.toLowerCase().includes(want)).sort((a, b) => a.name.localeCompare(b.name) || a.path.localeCompare(b.path));
  return { items: hits.slice(0, limit), more: hits.length > limit };
}

export function toPathId(path: string): string {
  const id = path.replace(/:/g, '\t').replace(/\//g, ':');
  return encodeURIComponent(id || ':');
}

/*
 * Sharing. Permission ordinals follow RepositoryFilePermission: READ 0, WRITE 1, DELETE 2,
 * ACL_MANAGEMENT 3, ALL 4. A single permission arrives as a string, several as an array.
 */
export type Permission = 'read' | 'write' | 'delete' | 'manage';
export const PERMISSIONS: readonly Permission[] = ['read', 'write', 'delete', 'manage'];
const ORDINAL: Record<Permission, string> = { read: '0', write: '1', delete: '2', manage: '3' };
const ALL_ORDINAL = '4';

export interface AclEntry {
  recipient: string;
  kind: 'user' | 'role';
  permissions: Set<Permission>;
  /** False for entries the server adds for display (the Administrator role); never sent back. */
  modifiable: boolean;
}

export interface FileAcl {
  owner: string;
  ownerKind: 'user' | 'role';
  /** When true, `entries` are the effective ones inherited from the parent folder. */
  inheriting: boolean;
  entries: AclEntry[];
}

const stringList = z.pipe(z.nullish(z.union([z.string(), z.number(), z.array(z.union([z.string(), z.number()]))])), z.transform((v) => (v == null ? [] : (Array.isArray(v) ? v : [v]).map(String))));

const aclDtoSchema = z.object({
  owner: z.nullish(z.string()),
  ownerType: numberish,
  entriesInheriting: boolish,
  aces: z.pipe(z.nullish(z.union([
      z.object({ recipient: z.string(), recipientType: numberish, modifiable: boolish, permissions: stringList }),
      z.array(z.object({ recipient: z.string(), recipientType: numberish, modifiable: boolish, permissions: stringList })),
    ])), z.transform((v) => (v == null ? [] : Array.isArray(v) ? v : [v]))),
});

/** Parses GET /repo/files/{id}/acl. Exported for tests. */
export function parseAclResponse(json: unknown): FileAcl {
  const dto = aclDtoSchema.parse(json);
  return {
    owner: dto.owner ?? '',
    ownerKind: dto.ownerType === 1 ? 'role' : 'user',
    inheriting: dto.entriesInheriting,
    entries: dto.aces.map((ace) => ({
      recipient: ace.recipient,
      kind: ace.recipientType === 1 ? 'role' : 'user',
      modifiable: ace.modifiable,
      permissions: ace.permissions.includes(ALL_ORDINAL)
        ? new Set(PERMISSIONS)
        : new Set(PERMISSIONS.filter((p) => ace.permissions.includes(ORDINAL[p]))),
    })),
  };
}

/**
 * Body for PUT /repo/files/{id}/acl. Inheriting sends no `aces` at all; its own entries
 * send them with entriesInheriting false. (Before CWBA-1068 the server's list setter reset
 * entriesInheriting to false, so inheriting with an empty list was stored as not inheriting.)
 * Display-only entries are dropped.
 */
export function aclRequestBody(acl: FileAcl): string {
  const base = { owner: acl.owner, ownerType: acl.ownerKind === 'role' ? 1 : 0 };
  if (acl.inheriting) return JSON.stringify({ ...base, entriesInheriting: true });
  const aces = acl.entries
    .filter((e) => e.modifiable && e.permissions.size > 0)
    .map((e) => ({
      recipient: e.recipient,
      recipientType: e.kind === 'role' ? 1 : 0,
      modifiable: true,
      permissions:
        e.permissions.size === PERMISSIONS.length ? [ALL_ORDINAL] : PERMISSIONS.filter((p) => e.permissions.has(p)).map((p) => ORDINAL[p]),
    }));
  return JSON.stringify({ ...base, aces, entriesInheriting: false });
}

/** Per-file flags kept as repository metadata. */
export interface FileFlags {
  hidden: boolean;
  schedulable: boolean;
}

const metadataSchema = z.object({
  stringKeyStringValueDto: z.pipe(z.nullish(z.union([z.object({ key: z.string(), value: z.nullish(z.string()) }), z.array(z.object({ key: z.string(), value: z.nullish(z.string()) }))])), z.transform((v) => (v == null ? [] : Array.isArray(v) ? v : [v]))),
});

export function parseMetadataResponse(json: unknown): FileFlags {
  const entries = metadataSchema.parse(json).stringKeyStringValueDto;
  const get = (key: string) => entries.find((e) => e.key === key)?.value;
  return { hidden: get('_PERM_HIDDEN') === 'true', schedulable: get('_PERM_SCHEDULABLE') !== 'false' };
}

export interface Recipients {
  users: string[];
  roles: string[];
}

/** How a restore went; the server can refuse the original folder (no write access there). */
export type RestoreOutcome =
  /** Back in its original folder. */
  | 'restored'
  /** Can't go back; it can go to the user's home folder with no name clashes. */
  | 'home-available'
  /** Can't go back; the home folder already has items with the same names. */
  | 'home-conflict';

/** What the signed-in user may do with one file or folder: GET /repo/files/{id}/canAccessMap. */
export interface FileAccess {
  /** Change it: edit, rename, move (RepositoryFilePermission.WRITE, 1). */
  write: boolean;
  /** Send it to the trash (DELETE, 2). */
  delete: boolean;
  /** Change who may use it: Share (ACL_MANAGEMENT, 3). */
  manage: boolean;
}

/** {"setting":[{"name":"1","value":"true"}]}: one entry per permission asked for (an object when only one). */
export function parseAccessMap(json: unknown): FileAccess {
  const body = z.object({ setting: z.nullish(z.union([z.array(z.object({ name: z.string(), value: z.string() })), z.object({ name: z.string(), value: z.string() })])) })
    .parse(json);
  const list = body.setting == null ? [] : Array.isArray(body.setting) ? body.setting : [body.setting];
  const has = (ordinal: string) => list.some((e) => e.name === ordinal && e.value === 'true');
  return { write: has('1'), delete: has('2'), manage: has('3') };
}

/** What to do with name clashes when restoring to the home folder (server MODE_* values). */
export const OVERWRITE_MODE = { replace: 1, keepBoth: 2, skip: 3 } as const;
export type OverwriteMode = (typeof OVERWRITE_MODE)[keyof typeof OVERWRITE_MODE];

/** Where the Files screens read from and write to. Swapped for a fixture in tests and `npm run dev:mock`. */
export interface RepoSource {
  /** One folder and its children; hidden items only with `showHidden` (the server filters them). */
  listFolder(path: string, signal?: AbortSignal, options?: { showHidden?: boolean }): Promise<RepoFolder>;
  /** A folder and only its subfolders (filter *|FOLDERS): what the folder tree needs, without the files. */
  listSubfolders(path: string, signal?: AbortSignal, options?: { showHidden?: boolean }): Promise<RepoFolder>;
  /** The folder or file itself (GET /repo/files/{id}/properties). */
  getItem(path: string, signal?: AbortSignal): Promise<RepoItem>;
  /**
   * One page of a folder's children, folders first and then files, each by title, from
   * GET /repo/files/{id}/children?offset&limit&foldersFirst=true (CWBA-171), so subfolders are on the
   * first pages. A server without paging ignores offset and limit and returns everything; `done` is
   * then true. A server without foldersFirst sorts folders and files together; the table still
   * shows folders first, once their page has loaded.
   */
  listChildrenPage(path: string, page: { offset: number; limit: number; showHidden?: boolean }, signal?: AbortSignal): Promise<ChildrenPage>;
  listTrash(signal?: AbortSignal): Promise<RepoItem[]>;
  /** Everything inside a folder that the user can see, at any depth, hidden items included (not the folder). */
  listDescendants(path: string, signal?: AbortSignal): Promise<RepoItem[]>;
  /** The files a report or job has generated (schedules, Run in background), newest last or in any order. */
  generatedContent(path: string, signal?: AbortSignal): Promise<RepoItem[]>;
  moveToTrash(ids: string[]): Promise<void>;
  /** Without `mode`, restores to the original folder; with it, to the user's home folder. */
  restore(ids: string[], mode?: OverwriteMode): Promise<RestoreOutcome>;
  /**
   * Renames a file or folder (PUT /repo/files/{id}/rename). `name` is without the extension: the server keeps a
   * file's own. ApiError 409 when the name is taken, 400 for characters the repository refuses.
   */
  rename(path: string, name: string): Promise<void>;
  /** Copies items into a folder (PUT /repo/files/{folder}/children?mode); `mode` says what to do on a name clash. */
  copyItems(folder: string, ids: string[], mode: OverwriteMode): Promise<void>;
  /** Moves items into a folder (PUT /repo/files/{folder}/move). The server fails on a name clash: check first. */
  moveItems(folder: string, ids: string[]): Promise<void>;
  deletePermanently(ids: string[]): Promise<void>;
  getAcl(path: string, signal?: AbortSignal): Promise<FileAcl>;
  setAcl(path: string, acl: FileAcl): Promise<void>;
  getFlags(path: string, signal?: AbortSignal): Promise<FileFlags>;
  setFlags(path: string, flags: FileFlags): Promise<void>;
  /**
   * Users and roles that permissions can be granted to, whose names start with `text` (CWBA-952): the server answers
   * at most 20 of each, and nothing for fewer than 2 characters unless the caller manages security.
   */
  searchRecipients(text: string, signal?: AbortSignal): Promise<Recipients>;
  /** A per-user setting as stored (often JSON), or null when unset. */
  getUserSetting(key: string, signal?: AbortSignal): Promise<string | null>;
  setUserSetting(key: string, value: string): Promise<void>;
  /** The signed-in user. */
  getSession(signal?: AbortSignal): Promise<Session>;
  /** Which file extensions open in the console, and how. */
  getOpeners(signal?: AbortSignal): Promise<Openers>;
  /** Which file extensions have an editor, and its perspective. */
  getEditors(signal?: AbortSignal): Promise<Openers>;
  /** Extensions the scheduler can run (GET /repos/executableTypes, canSchedule). */
  getSchedulableExtensions(signal?: AbortSignal): Promise<string[]>;
  /** Files (not folders) whose name holds `text`, across folders, that the user may read (CWBA-1021): the first `limit`. */
  searchNames(text: string, limit: number, signal?: AbortSignal): Promise<{ items: RepoItem[]; more: boolean; partial?: boolean }>;
  /** Extensions an upload can store (GET /repo/files/import/extensions, CWBA-1019), as matched; null where the server can't say. */
  getImportExtensions(signal?: AbortSignal): Promise<string[] | null>;
  /** Creates a folder; ApiError 409 when the name is taken. */
  createFolder(path: string): Promise<void>;
  /** What the signed-in user may do with this file or folder. */
  getAccess(path: string, signal?: AbortSignal): Promise<FileAccess>;
  /** Uploads files into a folder (zip archives are unpacked by the server). */
  upload(folder: string, files: File[], options: UploadOptions): Promise<UploadResult>;
  /** Whether the signed-in user may download (export) this file or folder: GET /repo/files/canDownload. */
  canDownload(path: string, signal?: AbortSignal): Promise<boolean>;
  /** CWBA-480: whether these items of one folder may be downloaded together, asked before the download starts. */
  checkDownloadItems(folder: string, names: string[]): Promise<DownloadItemsCheck>;
  /** POST /repos/{id}/parameter with a form body (see api/reports.ts); the XML as text. */
  reportPrompt(file: string, body: string): Promise<string>;
}

export interface UploadOptions {
  /** Replace files that already exist (overwriteFile). */
  overwrite: boolean;
  /** 0..1 while the files are sent; at 1 the server is still importing them. */
  onProgress?: (fraction: number) => void;
  /**
   * For archives exported with a manifest: take each file's permissions from the archive
   * (applyAclPermissions + overwriteAclPermissions). Otherwise new files get the folder's
   * permissions and replaced files keep theirs.
   */
  archivePermissions: boolean;
  /**
   * For archives exported with a manifest: take each file's owner from the archive
   * (retainOwnership=false). Otherwise new files belong to the uploader and replaced files keep
   * their owner.
   */
  archiveOwner: boolean;
  /** The encoding of names and text files in the upload (charSet); the server's default is UTF-8. */
  charset?: string;
  /** How much the import log records (logLevel, a log4j level); ERROR by default. */
  logLevel?: ImportLogLevel;
}

export const IMPORT_LOG_LEVELS = ['ERROR', 'WARN', 'INFO', 'DEBUG'] as const;
export type ImportLogLevel = (typeof IMPORT_LOG_LEVELS)[number];
/** The encodings the classic import dialog offered. */
export const IMPORT_CHARSETS = ['UTF-8', 'ISO-8859-1', 'windows-1252', 'US-ASCII', 'UTF-16'] as const;

export interface UploadResult {
  ok: boolean;
  /** Why the server refused, in words. */
  problem?: string;
  /** The server's import log (HTML) when it sent one with a failure. */
  log?: string;
}

/**
 * The import endpoint answers 200 for everything and reports in the body: an HTML import log on
 * success, "INVALID_MIME_TYPE" for types it won't store, or a log containing a stack trace.
 */
export function interpretImportResponse(text: string): UploadResult {
  if (/INVALID_MIME_TYPE/.test(text)) return { ok: false, problem: t('common.errors.uploadType') };
  const log = /<html/i.test(text) ? text : undefined;
  if (/PentahoAccessControlException|UnifiedRepositoryAccessDeniedException|not authorized/i.test(text)) {
    return { ok: false, problem: t('common.errors.uploadDenied'), ...(log ? { log } : {}) };
  }
  // CWBA-1445: since CWBA-1435 the log has no stack traces, so a failed import is also told by its refusal mark or an
  // ERROR/FATAL row; an older server's log is still told by its exception text
  if (/Exception/.test(text) || (log !== undefined && importFailed(log))) {
    // CWBA-1416: a refusal the server wrote for the user (removed steps, missing plugins, a bad name) says why, in the
    // server's words; only an internal error gets the console's generic message
    const reasons = log ? importRefusals(log) : [];
    const problem = reasons.length === 0 ? t('common.errors.uploadDamaged')
      : reasons.length === 1 || new Set(reasons.map((r) => r.reason)).size === 1 ? reasons[0]!.reason
        : reasons.map((r) => (r.file ? t('common.errors.uploadRefusedFile', { file: r.file, reason: r.reason }) : r.reason)).join(' ');
    return { ok: false, problem, ...(log ? { log } : {}) };
  }
  return { ok: true };
}

/** Whether an import log records a failure: a refusal the server marked, or a row whose level is ERROR or FATAL. */
function importFailed(log: string): boolean {
  return /\bclass="import-refusal"/i.test(log)
    || /<td[^>]*\btitle="Level"[^>]*>(?:<[^>]*>)*\s*(?:ERROR|FATAL)\b/i.test(log);
}

/** At most this many refusals are listed in the message; the import log has them all. */
const MAX_REFUSALS = 5;

const decodeHtml = (html: string): string =>
  html.replace(/<br\s*\/?>/gi, ' ').replace(/<[^>]*>/g, '')
    .replace(/&lt;/g, '<').replace(/&gt;/g, '>').replace(/&quot;/g, '"').replace(/&#39;|&apos;/g, "'").replace(/&nbsp;/g, ' ')
    .replace(/&amp;/g, '&').replace(/\s+/g, ' ').trim();

/**
 * CWBA-1416: the refusals of an import log that were written for the user, each with the file it is about (the row's
 * "importFile" cell), in order and without repeats. A refusal is a message cell the server marked with the class
 * "import-refusal", or, from a server without the mark, a message whose error is a PlatformImportException caused by
 * missing Kettle plugins (the removed steps of CWBA-991/1150, or "Missing Plugins"): its message is always a sentence
 * for the user. Other errors are not refusals: the console keeps its own message for them.
 */
export function importRefusals(log: string): { file: string; reason: string }[] {
  const out: { file: string; reason: string }[] = [];
  const rows = log.split(/<tr[\s>]/i);
  rows.forEach((row, i) => {
    if (out.length === MAX_REFUSALS) return;
    const marked = /<td[^>]*\bclass="import-refusal"[^>]*>([\s\S]*?)<\/td>/i.exec(row);
    const message = marked ?? /<td[^>]*\btitle="Message"[^>]*>([\s\S]*?)<\/td>/i.exec(row);
    const path = /<td[^>]*\btitle="importFile"[^>]*>([\s\S]*?)<\/td>/i.exec(row);
    if (!message || !path) return;
    if (!marked && !missingPlugins(rows, i)) return;
    const reason = decodeHtml(message[1] ?? '');
    const file = decodeHtml(path[1] ?? '');
    const name = file === 'null' ? '' : file.slice(file.lastIndexOf('/') + 1);
    if (reason && !out.some((o) => o.file === name && o.reason === reason)) out.push({ file: name, reason });
  });
  return out;
}

/** Whether the error rows after a message row (up to the next message) are a PlatformImportException over missing plugins. */
function missingPlugins(rows: string[], at: number): boolean {
  for (let j = at + 1; j < rows.length && !/title="importFile"/i.test(rows[j]!); j++) {
    const text = rows[j]!;
    if (/PlatformImportException/.test(text) && /KettleMissingPluginsException/.test(text)) return true;
  }
  return false;
}

/**
 * The web Report Designer (studio-reporting, RD-0.4) with this .prpt open. It opens through the plugin's launcher,
 * so the reporting plugin keeps owning .prpt files and their viewer.
 */
export function webDesignerUrl(path: string): string {
  return `/pentaho/api/repos/studio-reporting/reporting.new?type=designer&path=${encodeURIComponent(path)}`;
}

/**
 * Export URL, as the GWT console's File > Export built it: a .zip with an export manifest, so the
 * archive can be uploaded again with its permissions and owners.
 */
/**
 * What Download fetches. A folder always comes as a zip. A file comes as a zip with a manifest (an
 * export another server can import), or with `{ zip: false }` as the file itself.
 */
export function downloadUrl(path: string, options: { zip?: boolean } = {}): string {
  return `/pentaho/api/repo/files/${toPathId(path)}/download?withManifest=${options.zip !== false}`;
}

/**
 * CWBA-480: several items of one folder as one zip. The folder is sent once, with the items' names only; with
 * `check` the server runs every check and the size limit and answers 204 without exporting.
 */
export function downloadItemsUrl(folder: string, names: string[], check = false): string {
  return `/pentaho/api/repo/files/${toPathId(folder)}/download-items?${names.map((n) => `name=${encodeURIComponent(n)}`).join('&')}${check ? '&check=true' : ''}`;
}

/** The longest download address offered: Tomcat takes 8 KB, a proxy in front of it may take less. */
export const MAX_DOWNLOAD_URL_LENGTH = 6000;

/** The server's answer to a download of several items, asked before it starts: 204, or 413 with the sizes. */
export type DownloadItemsCheck = { status: number; size?: number; limit?: number };

/** Saves what `url` serves (the server sends it as an attachment) without leaving the page. */
export function startDownload(url: string): void {
  const link = document.createElement('a');
  link.href = url;
  link.download = '';
  link.rel = 'noopener';
  document.body.append(link);
  link.click();
  link.remove();
}

/** Characters the repository refuses in names (GET /repo/files/reservedCharacters). */
export const RESERVED_NAME_CHARACTERS = ['/', '\\', '\t'];

/** Extension (no dot, lower case) -> the RUN perspective for /api/repos/{id}/{perspective}. */
export type Openers = Record<string, string>;

const mantleSettingsSchema = z.object({
  setting: z.pipe(z.nullish(z.union([z.object({ name: z.string(), value: z.nullish(z.string()) }), z.array(z.object({ name: z.string(), value: z.nullish(z.string()) }))])), z.transform((v) => (v == null ? [] : Array.isArray(v) ? v : [v]))),
});

/**
 * Reads the plugin content types from GET /api/mantle/settings, the same settings the GWT console
 * uses: plugin-content-type-N = ".prpt", plugin-content-type-N-command-M = "RUN",
 * plugin-content-type-N-command-perspective-M = "viewer" ("None" means generatedContent). A type without any
 * command (CDF's .xcdf) opens with generatedContent too, the server's default for a plugin's files.
 * Extensions arrive with stray dots ("..xaction"). Exported for tests.
 */
export function parseOpeners(json: unknown): Openers {
  const settings = new Map(mantleSettingsSchema.parse(json).setting.map((s) => [s.name, s.value ?? '']));
  const openers: Openers = {};
  for (let i = 0; settings.has(`plugin-content-type-${i}`); i++) {
    const ext = settings.get(`plugin-content-type-${i}`)!.replace(/^\.+/, '').toLowerCase();
    for (let c = 0; settings.has(`plugin-content-type-${i}-command-${c}`); c++) {
      if (settings.get(`plugin-content-type-${i}-command-${c}`) !== 'RUN') continue;
      const perspective = settings.get(`plugin-content-type-${i}-command-perspective-${c}`) ?? '';
      openers[ext] = !perspective || perspective === 'None' ? 'generatedContent' : perspective;
    }
    if (ext && !settings.has(`plugin-content-type-${i}-command-0`)) openers[ext] ??= 'generatedContent';
  }
  return openers;
}

/**
 * The EDIT perspective of each type that has one, from the same settings: plugin-content-type-N-command-M
 * = "EDIT" (CDE's .wcdf -> wcdf.edit, CDA's .cda -> cda.edit, Studio's .xboard -> xboard.edit). The
 * content toolbar's Edit switches the frame to it (CWBA-361). Exported for tests.
 */
export function parseEditors(json: unknown): Openers {
  const settings = new Map(mantleSettingsSchema.parse(json).setting.map((s) => [s.name, s.value ?? '']));
  const editors: Openers = {};
  for (let i = 0; settings.has(`plugin-content-type-${i}`); i++) {
    const ext = settings.get(`plugin-content-type-${i}`)!.replace(/^\.+/, '').toLowerCase();
    for (let c = 0; settings.has(`plugin-content-type-${i}-command-${c}`); c++) {
      if (settings.get(`plugin-content-type-${i}-command-${c}`) !== 'EDIT') continue;
      const perspective = settings.get(`plugin-content-type-${i}-command-perspective-${c}`) ?? '';
      if (perspective && perspective !== 'None') editors[ext] = perspective;
    }
  }
  return editors;
}

/** URL that renders a repository file with its plugin, as the GWT console opens it. */
export function openUrl(path: string, perspective: string): string {
  return `/pentaho/api/repos/${toPathId(path)}/${perspective}`;
}

export function extensionOfPath(path: string): string {
  const name = path.slice(path.lastIndexOf('/') + 1);
  const dot = name.lastIndexOf('.');
  return dot > 0 ? name.slice(dot + 1).toLowerCase() : '';
}

export type { Session } from './bootstrap';

// The file endpoints take a comma-separated list of ids as a plain-text body.
const idList = (ids: string[]) => ({ body: ids.join(','), contentType: 'text/plain' });

/**
 * A delete (to the trash or for good). 409: a scheduled report was saving its output in the folder at that moment
 * and the server's retries didn't get through (CWBA-484). Nothing was deleted, and a moment later it works.
 */
async function deleteOk(path: string, ids: string[]): Promise<void> {
  const response = await send('PUT', path, idList(ids));
  if (response.status === 409) throw new ApiError(409, response.url || path, t('files.actions.busy'));
  if (!response.ok) throw new ApiError(response.status, response.url || path, `${response.status} ${response.statusText}`.trim());
}

/**
 * CWBA-816: the server's own words for a refused report (a 403 whose data the user may not see), as plain text;
 * '' when it sent none. Its page is HTML-escaped text; only its text is kept, never as markup.
 */
async function refusal(response: Response): Promise<string> {
  const body = await response.text().catch(() => '');
  const text = new DOMParser().parseFromString(body, 'text/html').body.textContent ?? '';
  return text.replace(/\s+/g, ' ').trim().slice(0, 300);
}

export const httpRepoSource: RepoSource = {
  async listFolder(path, signal, options) {
    const query = `depth=1&showHidden=${options?.showHidden === true}&filter=*`;
    const json = await getJson(`/repo/files/${toPathId(path)}/tree?${query}`, z.unknown(), signal);
    return parseFolderResponse(json);
  },
  async listSubfolders(path, signal, options) {
    const query = `depth=1&showHidden=${options?.showHidden === true}&filter=${encodeURIComponent('*|FOLDERS')}`;
    return parseFolderResponse(await getJson(`/repo/files/${toPathId(path)}/tree?${query}`, z.unknown(), signal));
  },
  async getItem(path, signal) {
    const properties = getJson(`/repo/files/${toPathId(path)}/properties`, z.unknown(), signal).catch((e: unknown) => {
      // For a path that doesn't exist the server answers 204 with no body, not 404 (CWBA-434).
      throw e instanceof ApiError && e.status === 204 ? new ApiError(404, e.url, '404 Not Found') : e;
    });
    return parseItemResponse(await properties);
  },
  async listChildrenPage(path, { offset, limit, showHidden }, signal) {
    const query = `filter=*&showHidden=${showHidden === true}&offset=${offset}&limit=${limit}&foldersFirst=true`;
    return parseChildrenPage(await getJson(`/repo/files/${toPathId(path)}/children?${query}`, z.unknown(), signal), limit);
  },
  async generatedContent(path, signal) {
    return parseTrashResponse(await getJson(`/repo/files/${toPathId(path)}/generatedContent`, z.unknown(), signal));
  },
  async listDescendants(path, signal) {
    const json = await getJson(`/repo/files/${toPathId(path)}/tree?depth=-1&showHidden=true&filter=*`, z.unknown(), signal);
    const out: RepoItem[] = [];
    const walk = (node: TreeDto) => node.children.forEach((c) => (out.push(toItem(c.file)), walk(c)));
    walk(treeDtoSchema.parse(json));
    return out;
  },
  async listTrash(signal) {
    return parseTrashResponse(await getJson('/repo/files/deleted', z.unknown(), signal));
  },
  async moveToTrash(ids) {
    await deleteOk('/repo/files/delete', ids);
  },
  async restore(ids, mode) {
    const query = mode === undefined ? '' : `?overwriteMode=${mode}`;
    const response = await send('PUT', `/repo/files/restore${query}`, idList(ids));
    // 406 and 307 both mean "not the original folder, but home works"; 409 means clashes there.
    if (response.ok) return 'restored';
    if (response.status === 406 || response.status === 307) return 'home-available';
    if (response.status === 409) return 'home-conflict';
    throw new Error(t('common.errors.restoreFailed', { status: response.status }));
  },
  async deletePermanently(ids) {
    await deleteOk('/repo/files/deletepermanent', ids);
  },
  async getAcl(path, signal) {
    return parseAclResponse(await getJson(`/repo/files/${toPathId(path)}/acl`, z.unknown(), signal));
  },
  async setAcl(path, acl) {
    await sendOk('PUT', `/repo/files/${toPathId(path)}/acl`, { body: aclRequestBody(acl), contentType: 'application/json' });
  },
  async getFlags(path, signal) {
    return parseMetadataResponse(await getJson(`/repo/files/${toPathId(path)}/metadata`, z.unknown(), signal));
  },
  async setFlags(path, flags) {
    const body = JSON.stringify({
      stringKeyStringValueDto: [
        { key: '_PERM_HIDDEN', value: String(flags.hidden) },
        { key: '_PERM_SCHEDULABLE', value: String(flags.schedulable) },
      ],
    });
    await sendOk('PUT', `/repo/files/${toPathId(path)}/metadata`, { body, contentType: 'application/json' });
  },
  async searchRecipients(text, signal) {
    const q = encodeURIComponent(text.trim());
    const [users, roles] = await Promise.all([
      getJson(`/userrolelist/search?type=user&q=${q}`, z.object({ users: stringList }), signal),
      getJson(`/userrolelist/search?type=role&q=${q}`, z.object({ roles: stringList }), signal),
    ]);
    return { users: users.users, roles: roles.roles };
  },
  async getUserSetting(key, signal) {
    // Unset settings answer 204 with no body; set ones return the stored text verbatim.
    const text = await getText(`/user-settings/${encodeURIComponent(key)}`, signal);
    return text === '' ? null : text;
  },
  async setUserSetting(key, value) {
    await sendOk('POST', `/user-settings/${encodeURIComponent(key)}`, { body: value, contentType: 'text/plain' });
  },
  async getSchedulableExtensions(signal) {
    const schema = z.object({
      executableFileTypeDto: z.pipe(z.nullish(z.union([z.object({ extension: z.string(), canSchedule: boolish }), z.array(z.object({ extension: z.string(), canSchedule: boolish }))])), z.transform((v) => (v == null ? [] : Array.isArray(v) ? v : [v]))),
    });
    const types = (await getJson('/repos/executableTypes', schema, signal)).executableFileTypeDto;
    return [...new Set(types.filter((t) => t.canSchedule).map((t) => t.extension.toLowerCase()))];
  },
  async searchNames(text, limit, signal) {
    // One capped search on the server (CWBA-1021): it walks only what the user may read and stops at the limit
    const query = `q=${encodeURIComponent(text)}&limit=${limit}`;
    return parseNameSearch(await getJson(`/repo/files/search?${query}`, z.unknown(), signal));
  },
  async getImportExtensions(signal) {
    try {
      return (await getJson('/repo/files/import/extensions', z.object({ extensions: z.array(z.string()) }), signal)).extensions;
    } catch (e) {
      // A server from before CWBA-1019 hasn't this: the dialog then lists nothing and the server still decides.
      if (e instanceof ApiError && e.status === 404) return null;
      throw e;
    }
  },
  async upload(folder, files, options) {
    const form = new FormData();
    form.append('importDir', folder);
    for (const file of files) form.append('fileUpload', file, file.name);
    form.append('overwriteFile', String(options.overwrite));
    form.append('logLevel', options.logLevel ?? 'ERROR');
    form.append('charSet', options.charset ?? 'UTF-8');
    form.append('retainOwnership', String(!options.archiveOwner));
    form.append('applyAclPermissions', String(options.archivePermissions));
    form.append('overwriteAclPermissions', String(options.archivePermissions));
    // Names travel separately, URI-encoded: the multipart file name is only reliable in ASCII.
    form.append('fileNameOverride', files.map((f) => encodeURIComponent(f.name)).join(','));
    const response = await send('POST', '/repo/files/import/multiple', {
      body: form,
      accept: 'text/html',
      ...(options.onProgress ? { onUploadProgress: options.onProgress } : {}),
    });
    if (!response.ok) return { ok: false, problem: t('common.errors.uploadFailed', { status: response.status }) };
    return interpretImportResponse(await response.text());
  },
  async canDownload(path, signal) {
    const text = await getText(`/repo/files/canDownload?dirPath=${encodeURIComponent(path)}`, signal, 'text/plain');
    return text.trim() === 'true';
  },
  async checkDownloadItems(folder, names) {
    const response = await getResponseWithErrors(downloadItemsUrl(folder, names, true));
    return { status: response.status, ...(response.status === 413 ? await response.json().catch(() => ({})) : {}) };
  },
  async rename(path, name) {
    const response = await send('PUT', `/repo/files/${toPathId(path)}/rename?newName=${encodeURIComponent(name)}`);
    if (response.ok) return;
    const body = await response.text().catch(() => '');
    if (response.status === 403 && /IllegalCharacters/i.test(body)) throw new ApiError(400, path, t('common.errors.badName'));
    // A taken name comes back as a server error naming the destination.
    if (response.status === 500 && /ILLEGAL_DEST_PATH|0003|exist/i.test(body)) throw new ApiError(409, path, t('common.errors.nameTaken'));
    throw new ApiError(response.status, path, t('common.errors.renameFailed', { status: response.status }));
  },
  async copyItems(folder, ids, mode) {
    await sendOk('PUT', `/repo/files/${toPathId(folder)}/children?mode=${mode}`, { body: ids.join(','), contentType: 'text/plain' });
  },
  async moveItems(folder, ids) {
    await sendOk('PUT', `/repo/files/${toPathId(folder)}/move`, { body: ids.join(','), contentType: 'text/plain' });
  },
  async createFolder(path) {
    const response = await send('PUT', `/repo/dirs/${toPathId(path)}`);
    if (response.status === 409) throw new ApiError(409, path, t('common.errors.nameTaken'));
    if (!response.ok) throw new ApiError(response.status, path, t('common.errors.folderFailed', { status: response.status }));
  },
  async getAccess(path, signal) {
    const query = `permissions=${encodeURIComponent('1|2|3')}`;
    return parseAccessMap(await getJson(`/repo/files/${toPathId(path)}/canAccessMap?${query}`, z.unknown(), signal));
  },
  async getOpeners(signal) {
    return parseOpeners(await getJson('/mantle/settings', z.unknown(), signal));
  },
  async getEditors(signal) {
    return parseEditors(await getJson('/mantle/settings', z.unknown(), signal));
  },
  async reportPrompt(file, body) {
    const path = `/repos/${toPathId(file)}/parameter`;
    const response = await send('POST', path, { body, contentType: 'application/x-www-form-urlencoded', accept: 'text/xml' });
    if (!response.ok) throw new ApiError(response.status, path, (response.status === 403 && (await refusal(response))) || `${response.status} ${response.statusText}`.trim());
    return response.text();
  },
  async getSession(signal) {
    try {
      return sessionFromBootstrap(await getJson('/helix/bootstrap', z.unknown(), signal));
    } catch (e) {
      // A server from before CWBA-9 has no bootstrap endpoint: fall back to the two old calls.
      if (!(e instanceof ApiError) || e.status !== 404) throw e;
    }
    const [userName, admin] = await Promise.all([
      getText('/session/userName', signal, 'text/plain'),
      getText('/mantle/isAdministrator', signal, 'text/plain').catch(() => 'false'),
    ]);
    return legacySession(userName.trim(), admin.trim() === 'true');
  },
};
