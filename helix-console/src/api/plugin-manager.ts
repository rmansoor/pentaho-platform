import { z } from 'zod';

/** The Plugin Manager API, version 1 (CWBA-535). Administrators only until the Manage plugins permission. */
export const PLUGIN_MANAGER_INSTALLED_PATH = '/plugin-manager/v1/installed';

const pluginSchema = z.object({
  id: z.string(),
  name: z.string(),
  version: z.string().nullish(),
  vendor: z.string().nullish(),
  kind: z.string().nullish(),
  license: z.string().nullish(),
  builtIn: z.boolean(),
  status: z.enum(['running', 'failed', 'disabled', 'restart-needed']),
  reason: z.string().nullish(),
  source: z.string().nullish(),
  sha256: z.string().nullish(),
  installedAt: z.string().nullish(),
  installedBy: z.string().nullish(),
});

export const installedPluginsSchema = z.object({
  restartNeeded: z.boolean(),
  plugins: z.array(pluginSchema),
});

export type InstalledPlugin = z.infer<typeof pluginSchema>;
export type InstalledPlugins = z.infer<typeof installedPluginsSchema>;
export type PluginStatus = InstalledPlugin['status'];
