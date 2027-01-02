/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { fixtureReportPrompt } from './report-fixture';
import {
  kindOf,
  OVERWRITE_MODE,
  parseFolderResponse,
  parseItemResponse,
  parseTrashResponse,
  pickMatches,
  type FileAcl,
  type FileFlags,
  type OverwriteMode,
  type RepoItem,
  type RepoSource,
} from '../repo';
import { ApiError } from '../http';
import { legacySession, type Permissions, type Session } from '../bootstrap';

/*
 * A small sample repository in the JSON shape the server returns, so the fixture exercises the
 * real parser. Used by tests and by `npm run dev:mock` for working on screens without a server.
 */

type Node = { name: string; owner?: string; modified: string; size?: number; hidden?: boolean; description?: string; children?: Node[] };

const day = (iso: string) => String(Date.parse(`${iso}T09:00:00Z`));

const TREE: Node = {
  name: '',
  modified: day('2026-01-05'),
  children: [
    {
      name: 'home',
      modified: day('2026-01-05'),
      children: [
        {
          name: 'admin',
          owner: 'admin',
          modified: day('2026-11-20'),
          children: [
            { name: 'Q3 review.prpt', owner: 'admin', modified: day('2026-11-20'), size: 48_213 },
            { name: 'Drafts', owner: 'admin', modified: day('2026-10-02'), children: [] },
          ],
        },
        { name: 'suzy', owner: 'suzy', modified: day('2026-09-14'), children: [] },
      ],
    },
    {
      name: 'public',
      modified: day('2026-01-05'),
      children: [
        {
          name: 'Steel Wheels',
          owner: 'admin',
          modified: day('2026-08-27'),
          children: [
            {
              name: 'Dashboards',
              owner: 'tiffany',
              modified: day('2026-06-09'),
              children: [
                { name: 'Territory Sales.wcdf', owner: 'tiffany', modified: day('2026-06-09'), size: 6_120 },
                { name: 'Customer Map.wcdf', owner: 'tiffany', modified: day('2026-06-03'), size: 5_870 },
              ],
            },
            {
              name: 'Data Integration',
              owner: 'pat',
              modified: day('2026-05-21'),
              children: [
                { name: 'Load orders.ktr', owner: 'pat', modified: day('2026-05-21'), size: 31_004 },
                { name: 'Nightly refresh.kjb', owner: 'pat', modified: day('2026-05-20'), size: 12_377 },
              ],
            },
            {
              name: 'Reports',
              owner: 'admin',
              modified: day('2026-08-27'),
              children: [
                { name: 'Buyer Report.prpt', owner: 'admin', modified: day('2026-08-27'), size: 61_442, description: 'Orders by buyer and quarter' },
                { name: 'Income Statement.prpt', owner: 'admin', modified: day('2026-08-14'), size: 54_118 },
                { name: 'Inventory List.prpt', owner: 'suzy', modified: day('2026-07-02'), size: 39_850 },
                { name: 'Top Customers.prpt', owner: 'suzy', modified: day('2026-07-02'), size: 42_731 },
                { name: 'Product Sales.prpti', owner: 'pat', modified: day('2026-06-18'), size: 18_904 },
                { name: 'Order Status.xanalyzer', owner: 'pat', modified: day('2026-06-11'), size: 9_216 },
                { name: 'Region lookup.ktr', owner: 'admin', modified: day('2026-05-30'), size: 7_120, hidden: true },
              ],
            },
          ],
        },
        { name: 'Operations', owner: 'admin', modified: day('2026-03-30'), children: [] },
      ],
    },
  ],
};

// Same shape as a Pentaho 11.1 server: native booleans, folders with fileSize -1 and an empty
// lastModifiedDate, dates as epoch-millisecond strings, and no owner in tree responses.
/** One collator for the server's title order: `localeCompare` with options builds a new one per call, which made a
 * 10,000-item folder take seconds a page. */
/** The extensions a stock server's import accepts (ImportHandlerMimeTypeDefinitions.xml), as its resolver lists them. */
const IMPORT_EXTENSIONS = ['cda', 'cfg.xml', 'css', 'gif', 'html', 'jpg', 'js', 'kjb', 'ktr', 'locale', 'mondrian.xml', 'pdf', 'png', 'properties', 'prpt', 'prpti', 'svg', 'url', 'wcdf', 'xaction', 'xanalyzer', 'xdash', 'xls', 'xmi', 'xml', 'zip'];

const serverOrder = new Intl.Collator(undefined, { sensitivity: 'base' });

function dto(node: Node, path: string, extra: Record<string, unknown> = {}) {
  const folder = node.children !== undefined;
  return {
    id: `id:${path}`,
    name: node.name,
    path: path || '/',
    folder,
    hidden: node.hidden ?? false,
    ...(node.description ? { description: node.description } : {}),
    fileSize: folder ? -1 : (node.size ?? 0),
    createdDate: node.modified,
    lastModifiedDate: folder ? '' : node.modified,
    ...extra,
  };
}

interface Trashed {
  node: Node;
  originalFolder: string;
  deleted: string;
}

export interface FixtureOptions {
  delayMs?: number;
  /** Folders the signed-in user can't write to: restoring into them is refused, as on a real server. */
  readOnlyFolders?: string[];
  /** Items already in the trash: [repository path, deleted ISO date]. */
  trash?: Array<[string, string]>;
  /** Name of the signed-in user, for their home folder. */
  user?: string;
  /** Per-user settings as stored on the server (e.g. favorites JSON). */
  settings?: Record<string, string>;
  /** Generated files by source path: [output path, created ISO date]. */
  generated?: Record<string, Array<[string, string]>>;
  /** CWBA-11: a folder /public/<name> with this many reports, for the scrolling budget. */
  largeFolder?: { name: string; files: number };
  /** Whether the signed-in user is an administrator (default true). */
  administrator?: boolean;
  /** Overrides individual permissions, e.g. { canSchedule: false } for a Business Analyst. */
  permissions?: Partial<Permissions>;
  /** What the bootstrap would add: the server's version and the documentation link. */
  about?: Partial<Pick<Session, 'productVersion' | 'documentationUrl' | 'perspectives' | 'engines' | 'hidden' | 'brandLayout'>>;
  /** Paths (and everything under them) the signed-in user may not download. */
  noDownload?: string[];
  /** CWBA-1019: what uploads may store; null is a server that can't say. Defaults to the shipped list. */
  importExtensions?: string[] | null;
  /** CWBA-480: the most bytes a download of several items may hold, with the size the fixture says they hold. */
  downloadLimit?: { size: number; limit: number };
  /** Paths the download check doesn't find any more (deleted, or the caller lost access): it answers 404 (CWBA-1063). */
  goneOnDownload?: string[];
  /** Behave like a server without paging: /children ignores offset and limit. */
  noPaging?: boolean;
}

export interface FixtureUpload {
  folder: string;
  names: string[];
  overwrite: boolean;
  archivePermissions: boolean;
  archiveOwner: boolean;
  charset?: string;
  logLevel?: string;
}

const ADMIN_ENTRY = { recipient: 'Administrator', kind: 'role' as const, modifiable: false, permissions: new Set(['read', 'write', 'delete', 'manage'] as const) };
const DEFAULT_ENTRIES = () => [{ recipient: 'Authenticated', kind: 'role' as const, modifiable: true, permissions: new Set(['read'] as const) }];

/** An in-memory repository. Each call gets its own copy, so tests don't affect each other. */
export function createFixtureRepoSource(
  options: FixtureOptions = {},
): RepoSource & {
  reportRequests: { file: string; body: string }[];
  uploads: FixtureUpload[];
  pageRequests: { path: string; offset: number; limit: number }[];
  copies: Array<{ folder: string; ids: string[]; mode: OverwriteMode }>;
  moves: Array<{ folder: string; ids: string[] }>;
} {
  const root: Node = structuredClone(TREE);
  if (options.largeFolder) {
    const { name, files } = options.largeFolder;
    const pad = String(files).length;
    root.children!.find((n) => n.name === 'public')!.children!.push({
      name,
      owner: 'admin',
      modified: day('2026-10-01'),
      children: Array.from({ length: files }, (_, i) => ({
        name: `Report ${String(i + 1).padStart(pad, '0')}.prpt`,
        owner: ['admin', 'suzy', 'pat'][i % 3]!,
        modified: String(Date.parse('2026-10-01T09:00:00Z') - i * 3_600_000),
        size: 1_000 + ((i * 7_919) % 90_000),
      })),
    });
  }
  const reportRequests: { file: string; body: string }[] = [];
  const uploads: FixtureUpload[] = [];
  const pageRequests: { path: string; offset: number; limit: number }[] = [];
  const trash: Trashed[] = [];
  const user = options.user ?? 'admin';
  // Explicit ACLs by path; anything absent inherits (effectively Authenticated: read).
  const acls = new Map<string, { owner: string; entries: FileAcl['entries'] }>();
  const flags = new Map<string, FileFlags>();
  const settings = new Map(Object.entries(options.settings ?? {}));
  const effectiveEntries = (path: string): FileAcl['entries'] => {
    for (let p: string | null = path; p; p = p === '/' ? null : p.slice(0, p.lastIndexOf('/')) || '/') {
      const explicit = acls.get(p);
      if (explicit) return explicit.entries;
    }
    return DEFAULT_ENTRIES();
  };
  const wait = () => (options.delayMs ? new Promise((r) => setTimeout(r, options.delayMs)) : Promise.resolve());

  const find = (path: string): Node | undefined => {
    let node: Node | undefined = root;
    for (const part of path.split('/').filter(Boolean)) node = node?.children?.find((c) => c.name === part);
    return node;
  };
  const split = (path: string) => {
    const at = path.lastIndexOf('/');
    return { parent: path.slice(0, at) || '/', name: path.slice(at + 1) };
  };
  const pathOfId = (id: string) => id.replace(/^id:/, '');
  /** What copyItems and moveItems were asked, for tests. */
  const copies: Array<{ folder: string; ids: string[]; mode: OverwriteMode }> = [];
  const moves: Array<{ folder: string; ids: string[] }> = [];
  const detach = (path: string): Node => {
    const { parent, name } = split(path);
    const folder = find(parent);
    const index = folder?.children?.findIndex((c) => c.name === name) ?? -1;
    if (!folder?.children || index < 0) throw new Error(`Nothing at ${path}`);
    return folder.children.splice(index, 1)[0]!;
  };
  const attach = (folderPath: string, node: Node, mode: OverwriteMode) => {
    const folder = find(folderPath);
    if (!folder?.children) throw new Error(`No folder at ${folderPath}`);
    const clash = folder.children.findIndex((c) => c.name === node.name);
    if (clash >= 0) {
      if (mode === OVERWRITE_MODE.skip) return;
      if (mode === OVERWRITE_MODE.replace) folder.children.splice(clash, 1);
      else {
        // as the server's MODE_RENAME: "<name>-Copy", then "<name>-Copy(1)"...
        const [base, ext] = [node.name.replace(/\.[^.]+$/, ''), node.name.match(/\.[^.]+$/)?.[0] ?? ''];
        let name = `${base}-Copy${ext}`;
        for (let n = 1; folder.children.some((c) => c.name === name); n++) name = `${base}-Copy(${n})${ext}`;
        node.name = name;
      }
    }
    folder.children.push(node);
  };
  const trashedById = (id: string) => trash.findIndex((t) => `id:trash:${t.originalFolder}/${t.node.name}` === id);

  for (const [path, deleted] of options.trash ?? []) {
    trash.push({ node: detach(path), originalFolder: split(path).parent, deleted: day(deleted) });
  }

  return {
    copies,
    moves,
    reportRequests,
    uploads,
    pageRequests,
    async listFolder(path, _signal, listOptions) {
      await wait();
      const node = find(path);
      if (!node || node.children === undefined) throw new Error(`No folder at ${path}`);
      const base = path === '/' ? '' : path;
      const children = node.children
        .filter((c) => listOptions?.showHidden || !c.hidden)
        .map((c) => ({ file: dto(c, `${base}/${c.name}`) }));
      return parseFolderResponse({ file: dto(node, path), children });
    },
    async listDescendants(path, signal) {
      const out: RepoItem[] = [];
      const walk = async (p: string) => {
        for (const child of (await this.listFolder(p, signal, { showHidden: true })).children) {
          out.push(child);
          if (child.folder) await walk(child.path);
        }
      };
      await walk(path);
      return out;
    },
    async searchNames(text, limit, signal) {
      // As the server: what the user may read, without hidden files (listFolder leaves those out)
      const found: RepoItem[] = [];
      const walk = async (p: string) => {
        for (const child of (await this.listFolder(p, signal)).children) {
          if (child.folder) await walk(child.path);
          else found.push(child);
        }
      };
      await walk('/');
      return pickMatches(found, text, limit);
    },
    async listSubfolders(path, signal, listOptions) {
      const all = await this.listFolder(path, signal, listOptions);
      return { ...all, children: all.children.filter((c) => c.folder) };
    },
    async getItem(path) {
      await wait();
      const node = find(path);
      if (!node) throw new ApiError(404, path, 'Not found');
      return parseItemResponse(dto(node, path));
    },
    async listChildrenPage(path, { offset, limit, showHidden }, signal) {
      pageRequests.push({ path, offset, limit });
      const all = (await this.listFolder(path, signal, { showHidden })).children;
      // Server order with foldersFirst=true (CWBA-171): folders, then files, each by title.
      const ordered = [...all].sort((a, b) => Number(b.folder) - Number(a.folder) || serverOrder.compare(a.title, b.title));
      if (options.noPaging) return { items: ordered, done: true };
      const items = ordered.slice(offset, offset + limit);
      return { items, done: items.length !== limit || offset + limit >= ordered.length };
    },
    async generatedContent(path) {
      await wait();
      return (options.generated?.[path] ?? []).map(([out, when]) => {
        const name = out.slice(out.lastIndexOf('/') + 1);
        return {
          id: `id:${out}`,
          path: out,
          name,
          title: name.replace(/\.[^.]+$/, ''),
          folder: false,
          hidden: false,
          kind: kindOf(out),
          created: new Date(when),
          modified: new Date(when),
        };
      });
    },
    async listTrash() {
      await wait();
      const files = trash.map((t) =>
        dto(t.node, `/home/${user}/.trash/pho:x/${t.node.name}`, {
          id: `id:trash:${t.originalFolder}/${t.node.name}`,
          originalParentFolderPath: t.originalFolder,
          deletedDate: t.deleted,
        }),
      );
      return parseTrashResponse({ repositoryFileDto: files.length ? files : null });
    },
    async moveToTrash(ids) {
      await wait();
      for (const id of ids) {
        const path = pathOfId(id);
        trash.push({ node: detach(path), originalFolder: split(path).parent, deleted: String(Date.now()) });
      }
    },
    async restore(ids, mode) {
      await wait();
      const items = ids.map((id) => trash[trashedById(id)]).filter((t): t is Trashed => !!t);
      if (mode === undefined) {
        if (items.some((t) => options.readOnlyFolders?.includes(t.originalFolder))) {
          const home = find(`/home/${user}`);
          const clash = items.some((t) => home?.children?.some((c) => c.name === t.node.name));
          return clash ? 'home-conflict' : 'home-available';
        }
      }
      for (const t of items) {
        trash.splice(trash.indexOf(t), 1);
        attach(mode === undefined ? t.originalFolder : `/home/${user}`, t.node, mode ?? OVERWRITE_MODE.keepBoth);
      }
      return 'restored';
    },
    async deletePermanently(ids) {
      await wait();
      for (const id of ids) {
        const index = trashedById(id);
        if (index >= 0) trash.splice(index, 1);
      }
    },
    async getAcl(path) {
      await wait();
      if (!find(path)) throw new Error(`Nothing at ${path}`);
      const explicit = acls.get(path);
      const entries = (explicit?.entries ?? effectiveEntries(split(path).parent)).map((e) => ({ ...e, permissions: new Set(e.permissions) }));
      return { owner: explicit?.owner ?? 'admin', ownerKind: 'user', inheriting: !explicit, entries: [...entries, ADMIN_ENTRY] };
    },
    async setAcl(path, acl) {
      await wait();
      if (acl.inheriting) acls.delete(path);
      else acls.set(path, { owner: acl.owner, entries: acl.entries.filter((e) => e.modifiable && e.permissions.size) });
    },
    async getFlags(path) {
      await wait();
      return { ...(flags.get(path) ?? { hidden: false, schedulable: true }) };
    },
    async setFlags(path, next) {
      await wait();
      flags.set(path, { ...next });
    },
    async searchRecipients(text) {
      await wait();
      const q = text.trim().toLowerCase();
      const match = (names: string[]) => (q.length < 2 ? [] : names.filter((n) => n.toLowerCase().startsWith(q)).slice(0, 20));
      return {
        users: match(['admin', 'bob', 'pat', 'suzy', 'tiffany']),
        roles: match(['Anonymous', 'Authenticated', 'Business Analyst', 'Power User', 'Report Author']),
      };
    },
    async getUserSetting(key) {
      await wait();
      return settings.get(key) ?? null;
    },
    async setUserSetting(key, value) {
      await wait();
      settings.set(key, value);
    },
    async upload(folderPath, files, { overwrite, archivePermissions, archiveOwner, charset, logLevel, onProgress }) {
      // Report progress the way the real upload does: part-way, then sent (server still working).
      onProgress?.(0.5);
      await wait();
      onProgress?.(1);
      uploads.push({ folder: folderPath, names: files.map((f) => f.name), overwrite, archivePermissions, archiveOwner, charset, logLevel });
      await wait();
      const folder = find(folderPath);
      if (!folder?.children) return { ok: false, problem: 'No such folder.' };
      if (files.some((f) => f.name.endsWith('.txt'))) return { ok: false, problem: "That type of file can't be stored in the repository." };
      if (files.some((f) => f.name.startsWith('broken'))) {
        return {
          ok: false,
          problem: 'The server could not import the file. It may be damaged or not a valid file of its type.',
          log: '<html><body><table><tr><td>ERROR</td><td>java.util.zip.ZipException: invalid entry size</td></tr></table></body></html>',
        };
      }
      for (const file of files) {
        const existing = folder.children.findIndex((c) => c.name === file.name);
        if (existing >= 0 && !overwrite) continue;
        if (existing >= 0) folder.children.splice(existing, 1);
        folder.children.push({ name: file.name, owner: user, modified: String(Date.now()), size: file.size });
      }
      return { ok: true };
    },
    async getSchedulableExtensions() {
      return ['kjb', 'ktr', 'prpt', 'xaction'];
    },
    async getImportExtensions() {
      await wait();
      return options.importExtensions === undefined ? IMPORT_EXTENSIONS : options.importExtensions;
    },
    async canDownload(path) {
      await wait();
      return !options.noDownload?.some((p) => path === p || path.startsWith(`${p}/`));
    },
    async checkDownloadItems(folder, names) {
      await wait();
      const paths = names.map((n) => (folder === '/' ? `/${n}` : `${folder}/${n}`));
      if (paths.some((path) => options.noDownload?.some((p) => path === p || path.startsWith(`${p}/`)))) return { status: 403 };
      if (paths.some((path) => options.goneOnDownload?.includes(path))) return { status: 404 };
      if (options.downloadLimit && options.downloadLimit.size > options.downloadLimit.limit) return { status: 413, ...options.downloadLimit };
      return { status: 204 };
    },
    async rename(path, name) {
      await wait();
      if (/[/\\\t]/.test(name) || !name.trim()) throw new ApiError(400, path, 'That name has characters the repository refuses.');
      const { parent, name: old } = split(path);
      const folder = find(parent);
      const node = folder?.children?.find((c) => c.name === old);
      if (!folder?.children || !node) throw new ApiError(404, path, `Nothing at ${path}`);
      const ext = node.children ? '' : (old.match(/\.[^.]+$/)?.[0] ?? '');
      const next = `${name}${ext}`;
      if (folder.children.some((c) => c !== node && c.name === next)) throw new ApiError(409, path, 'A file or folder with that name already exists here.');
      node.name = next;
    },
    async copyItems(folderPath, ids, mode) {
      await wait();
      for (const id of ids) attach(folderPath, structuredClone(find(pathOfId(id))!), mode);
      copies.push({ folder: folderPath, ids, mode });
    },
    async moveItems(folderPath, ids) {
      await wait();
      const target = find(folderPath);
      for (const id of ids) {
        const { name } = split(pathOfId(id));
        if (target?.children?.some((c) => c.name === name)) throw new ApiError(500, folderPath, 'Destination already has an item with that name');
      }
      for (const id of ids) attach(folderPath, detach(pathOfId(id)), OVERWRITE_MODE.skip);
      moves.push({ folder: folderPath, ids });
    },
    async createFolder(path) {
      await wait();
      const { parent, name } = split(path);
      const folder = find(parent);
      if (!folder?.children) throw new Error(`No folder at ${parent}`);
      if (folder.children.some((c) => c.name === name)) {
        throw new ApiError(409, path, 'A file or folder with that name already exists here.');
      }
      folder.children.push({ name, owner: user, modified: String(Date.now()), children: [] });
    },
    async getAccess(path) {
      await wait();
      if (!find(path)) throw new ApiError(404, path, 'Not found');
      const readOnly = options.readOnlyFolders?.some((p) => path === p || path.startsWith(`${p}/`)) ?? false;
      return { write: !readOnly, delete: !readOnly, manage: !readOnly && (options.administrator ?? true) };
    },
    /** Records each prompt request so tests can check what was sent. */
    async reportPrompt(file, body) {
      reportRequests.push({ file, body });
      return fixtureReportPrompt(file, body);
    },
    async getEditors() {
      // as the Studio plugins register them (CWBA-372): Analysis, Report, Dashboard, Pipelines
      return { wcdf: 'wcdf.edit', cda: 'cda.edit', xboard: 'xboard.edit', xview: 'xview.edit', xtable: 'xtable.edit', ktr: 'ktr.edit', kjb: 'kjb.edit' };
    },
    async getOpeners() {
      return { prpt: 'viewer', prpti: 'viewer', xanalyzer: 'viewer', wcdf: 'generatedContent', ktr: 'viewer', kjb: 'viewer', xaction: 'generatedContent', xview: 'xview.view', xtable: 'xtable.view', xboard: 'xboard.view' };
    },
    async getSession() {
      const session = { ...legacySession(user, options.administrator ?? true), ...options.about };
      return options.permissions ? { ...session, permissions: { ...session.permissions, ...options.permissions } } : session;
    },
  };
}
