import { z } from 'zod';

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
});

export type Permissions = z.infer<typeof permissionsSchema>;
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
      extension: z.string().nullish(),
      title: z.string().nullish(),
      canSchedule: z.boolean(),
      canEdit: z.boolean(),
    }),
  ),
  perspectives: z.array(
    z.object({ id: z.string(), title: z.string().nullish(), contentUrl: z.string().nullish(), layoutPriority: z.number().nullish() }),
  ),
  userSettings: z.record(z.string(), z.string().nullish()),
  /** A few system settings (pentaho.xml): documentation-url, startup-perspective, show-only-perspective. */
  system: z.record(z.string(), z.string().nullish()).nullish(),
});

export type Bootstrap = z.infer<typeof bootstrapSchema>;

export interface Session {
  userName: string;
  isAdministrator: boolean;
  permissions: Permissions;
  /** False for LDAP and other external user stores: their passwords are changed elsewhere. */
  canChangePassword: boolean;
  productVersion: string;
  /** Help's Documentation link (pentaho.xml documentation-url); '' for none. */
  documentationUrl: string;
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
  };
}
