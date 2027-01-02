/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { hiddenSchema, type Hidden } from './hidden';
import { z } from 'zod/mini';

/**
 * GET /api/helix/bootstrap (CWBA-9): who the user is and what they may do, in one call. The server
 * works every value out for the current session; nothing here is trusted for security, it only
 * decides what the console shows. The server still checks every action.
 */

/** Contract versions this console understands. The server bumps it when a field changes meaning. */
export const BOOTSTRAP_CONTRACT = 1;

const permissionsSchema = z.object({
  canRead: z.boolean(),
  canCreate: z.boolean(),
  canEdit: z.boolean(),
  canPublish: z.boolean(),
  canAdminister: z.boolean(),
  canSchedule: z.boolean(),
  canExecuteSchedules: z.boolean(),
  hasDataAccess: z.boolean(),
  /** CWBA-1231: Manage Plugins; missing from older servers (then nothing is locked for it). */
  canManagePlugins: z.optional(z.boolean()),
  /** CWBA-1482: Manage Branding; missing from older servers (then nothing is locked for it). */
  canManageBranding: z.optional(z.boolean()),
});

export type Permissions = z.infer<typeof permissionsSchema>;

/**
 * CWBA-1497: the brand's layout for this user (the bootstrap's brand.layout, docs/brand/brand-pack.md), resolved by the
 * server: `homeBanner`, `home` (the home page's sections and links card), `nav` (CWBA-1498), `navPosition` and
 * `railCollapsed` (CWBA-1499). Loosely typed: each part is checked where it is used (features/home/homeLayout.ts), and
 * a part that isn't usable is ignored there. A brand block or layout that isn't an object is no layout; it never fails
 * the bootstrap. (Plain checks rather than a schema: this is in the first download.)
 */
export interface BrandLayout {
  homeBanner?: unknown;
  home?: unknown;
  nav?: unknown;
  navPosition?: unknown;
  railCollapsed?: unknown;
}

const isObject = (v: unknown): v is Record<string, unknown> => !!v && typeof v === 'object' && !Array.isArray(v);
function brandLayout(brand: unknown): BrandLayout | undefined {
  const layout = isObject(brand) ? brand.layout : undefined;
  return isObject(layout) ? layout : undefined;
}
export type Permission = keyof Permissions;

export const bootstrapSchema = z.object({
  contract: z.number(),
  user: z.object({ name: z.string(), home: z.string(), roles: z.array(z.string()) }),
  permissions: permissionsSchema,
  authentication: z.object({ provider: z.string(), canChangePassword: z.boolean() }),
  locale: z.string(),
  productVersion: z.string(),
  executableTypes: z.array(
    z.object({
      extension: z.nullish(z.string()),
      title: z.nullish(z.string()),
      canSchedule: z.boolean(),
      canEdit: z.boolean(),
    }),
  ),
  perspectives: z.array(
    z.object({
      id: z.string(),
      title: z.nullish(z.string()),
      contentUrl: z.nullish(z.string()),
      layoutPriority: z.nullish(z.number()),
      resourceBundleUri: z.nullish(z.string()),
    }),
  ),
  /** CWBA-1032: the optional engines and what of each is installed; missing from older servers. */
  engines: z.nullish(
    z.array(z.object({ id: z.string(), runtime: z.boolean(), designer: z.boolean(), fileTypes: z.array(z.string()) })),
  ),
  /** CWBA-1131: what the console hides for this user; missing from older servers (then nothing is hidden). */
  hidden: z.nullish(hiddenSchema),
  userSettings: z.record(z.string(), z.nullish(z.string())),
  /** A few system settings (pentaho.xml): documentation-url, startup-perspective, show-only-perspective. */
  system: z.nullish(z.record(z.string(), z.nullish(z.string()))),
  /** CWBA-1497: the brand block; only its layout is read (brandLayout). Missing from older servers. */
  brand: z.optional(z.unknown()),
});

export type Bootstrap = z.infer<typeof bootstrapSchema>;

/** A perspective a plugin registers (plugin.xml <perspective content-url>). */
export interface PluginPerspective {
  id: string;
  /** As declared: "${key}" labels come from the resource bundle. */
  title: string;
  /** Relative to /pentaho/ (e.g. content/test-plugin-perspective/resources/html/index.html). */
  contentUrl: string;
  resourceBundleUri?: string;
  priority: number;
}

export interface Session {
  userName: string;
  isAdministrator: boolean;
  permissions: Permissions;
  /** False for LDAP and other external user stores: their passwords are changed elsewhere. */
  canChangePassword: boolean;
  productVersion: string;
  /**
   * Plugin perspectives with a page of their own (CWBA-41, PLG-01), by layout priority: each is an area
   * of the console. The classic console's built-in perspectives (Home, Browse, Opened, Schedules,
   * Administration) have no content URL and are not among them.
   */
  perspectives: PluginPerspective[];
  /** Help's Documentation link (pentaho.xml documentation-url); '' for none. */
  documentationUrl: string;
  /**
   * Whether the server checks state-changing requests for the CSRF token (system.properties csrf-enforce, CWBA-746).
   * While it does, editors that can't send the token are hidden (see csrf-legacy.ts). Unknown counts as off.
   */
  csrfEnforced?: boolean;
  /**
   * The optional engines (CWBA-1032): Reporting, Pipelines and Analysis, and what of each is installed. Absent when
   * the server doesn't say (one before CWBA-1032): then every engine counts as installed, as before.
   */
  engines?: EngineState[];
  /** What the console hides for this user (CWBA-1131); absent from older servers: then nothing is hidden. */
  hidden?: Hidden;
  /** The brand's layout for this user (CWBA-1497); absent without a brand and from older servers. */
  brandLayout?: BrandLayout;
}

export interface EngineState {
  id: string;
  runtime: boolean;
  designer: boolean;
  fileTypes: string[];
}

export function sessionFromBootstrap(json: unknown): Session {
  const b = bootstrapSchema.parse(json);
  if (b.contract !== BOOTSTRAP_CONTRACT) {
    // A newer server may have changed a field's meaning; the parse above still guards the shape.
    console.warn(`helix-console: bootstrap contract ${b.contract}, expected ${BOOTSTRAP_CONTRACT}`);
  }
  return {
    userName: b.user.name,
    isAdministrator: b.permissions.canAdminister,
    permissions: b.permissions,
    canChangePassword: b.authentication.canChangePassword,
    productVersion: b.productVersion,
    documentationUrl: b.system?.['documentation-url'] ?? '',
    csrfEnforced: b.system?.['csrf-enforce'] === 'true',
    ...(b.hidden ? { hidden: b.hidden } : {}),
    ...(brandLayout(b.brand) ? { brandLayout: brandLayout(b.brand) } : {}),
    ...(b.engines ? { engines: b.engines.map((e) => ({ ...e, designer: e.runtime && e.designer, fileTypes: e.fileTypes.map((x) => x.toLowerCase()) })) } : {}),
    perspectives: b.perspectives
      .filter((p) => !!p.contentUrl?.trim())
      .map((p) => ({ id: p.id, title: p.title ?? p.id, contentUrl: p.contentUrl!.trim(), resourceBundleUri: p.resourceBundleUri ?? undefined, priority: p.layoutPriority ?? 0 }))
      .sort((a, b) => a.priority - b.priority),
  };
}

/**
 * For a server without the bootstrap endpoint: the two old calls. Areas aren't filtered (every
 * permission but Administer reads as granted), as before the endpoint existed.
 */
export function legacySession(userName: string, isAdministrator: boolean): Session {
  return {
    userName,
    isAdministrator,
    permissions: {
      canRead: true,
      canCreate: true,
      canEdit: true,
      canPublish: true,
      canAdminister: isAdministrator,
      canSchedule: true,
      canExecuteSchedules: true,
      hasDataAccess: true,
    },
    canChangePassword: true,
    productVersion: '',
    documentationUrl: '',
    perspectives: [],
  };
}
