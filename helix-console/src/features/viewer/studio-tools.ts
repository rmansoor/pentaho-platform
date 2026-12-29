/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

/**
 * Studio tools (Analysis, Report, Dashboard, Model, Pipeline) draw their own title bar with Save,
 * Save as, View/Edit and Refresh. Around them the console shows no second set (CWBA-780): one Save set.
 */

/** The Studio plugins, by the id in their address. */
const STUDIO_PLUGIN = /^\/pentaho\/(?:api\/repos|content|plugin)\/(?:analytics-studio|studio-[a-z-]+)\//;

/** The file types a Studio tool opens, with the `<type>.view` and `<type>.edit` perspectives they declare. */
const STUDIO_TYPES = new Set(['xview', 'xtable', 'xboard', 'ktr', 'kjb']);

/** Whether a plugin page's address (as the console frames it) belongs to a Studio tool. */
export function isStudioToolUrl(url: string | null | undefined): boolean {
  if (!url) return false;
  try {
    const pathname = new URL(url, window.location.origin).pathname;
    if (STUDIO_PLUGIN.test(pathname)) return true;
    // a file opened by its perspective, e.g. /pentaho/api/repos/:public:Sales.xview/xview.edit
    const file = /^\/pentaho\/api\/repos\/[^/]+\.([a-z]+)\/([a-z]+\.(?:view|edit))$/.exec(pathname);
    return !!file && isStudioPerspective(file[1]!, file[2]);
  } catch {
    return false;
  }
}

/** Whether a file of this type opens in a Studio tool: its perspective is the tool's own `<type>.view` or `<type>.edit`. */
export function isStudioPerspective(ext: string, perspective: string | undefined): boolean {
  return STUDIO_TYPES.has(ext) && (perspective === `${ext}.view` || perspective === `${ext}.edit`);
}
