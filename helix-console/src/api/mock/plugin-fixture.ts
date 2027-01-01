/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { ApiError } from '../http';
import { PluginRefusedError, PortalNotLinkedError, SCRIPT_ACCOUNT, SCRIPT_TOKEN_MAX_DAYS, type InstalledPlugins, type LegacyDashboards, type PluginActions, type PluginPreview, type PortalLink, type PortalOffers, type SamplesState, type ScriptToken } from '../plugin-manager';

const refuse = (reason: string, message: string) => new PluginRefusedError([{ reason, message }]);

/** The license portal as the fixture server sees it (CWBA-588): the link and what its catalog offers. */
export interface FixturePortal {
  link: PortalLink;
  offers: PortalOffers;
}

/** A linked server with one plugin to install, one update and a withdrawn version in use. */
export const SAMPLE_PORTAL: FixturePortal = {
  link: { linked: true, portal: 'https://licensing.example.test', linkedAt: '2026-12-24T10:00:00Z', linkedBy: 'admin', catalogKeys: 1, mirror: null, mirrorProblem: null },
  offers: {
    portal: 'https://licensing.example.test',
    generatedAt: '2026-12-24T09:00:00Z',
    ageDays: 1,
    old: false,
    available: [
      { id: 'cdc-plugin', name: 'CDC Input', installed: null, version: '1.0.0', channel: 'stable', size: 2_097_152, license: 'plugin.cdc', newerVersion: '2.0.0', newerNotHere: ['CDC Input 2.0.0 needs Helix >=2.0.0 <3.0.0; this server is Helix 1.0.0'] },
    ],
    updates: [
      { id: 'studio-reporting', name: 'Studio Reporting', installed: '0.2.0', version: '0.2.1', channel: 'stable', size: 1_048_576, license: 'helix.studio-reporting', newerVersion: null, newerNotHere: [] },
    ],
    withdrawn: [{ id: 'studio-reporting', version: '0.2.0', reason: 'Loses saved filters on restart; use 0.2.1' }],
    notOffered: [],
  },
};

function compare(a: string, b: string): number {
  const pa = a.split(/[.-]/).map((x) => Number.parseInt(x, 10) || 0);
  const pb = b.split(/[.-]/).map((x) => Number.parseInt(x, 10) || 0);
  for (let i = 0; i < Math.max(pa.length, pb.length); i++) {
    const d = (pa[i] ?? 0) - (pb[i] ?? 0);
    if (d) return d;
  }
  return 0;
}

/**
 * The Plugin Manager's actions over an in-memory list, as the server answers them: a package is named
 * <id>-<version>.hpk; "bad" in the name is refused; plugins with signIn need a ticket from the local administrator
 * check, which passes for an administrator's password in `passwords`.
 */
export function createFixturePluginActions(
  state: { current: InstalledPlugins; legacy?: LegacyDashboards; portal?: FixturePortal; samples?: Record<string, SamplesState> },
  passwords: Map<string, string>,
): PluginActions & {
  calls: string[];
} {
  const calls: string[] = [];
  const tickets = new Set<string>();
  let ticketSeq = 0;
  const tokens: ScriptToken[] = [];
  let tokenSeq = 0;
  const pending = () => (state.current.pending ??= []);
  const find = (id: string) => state.current.plugins.find((p) => p.id === id);
  const samplesOf = (id: string): SamplesState => {
    const s = state.samples?.[id];
    if (!s) throw new ApiError(404, `/plugin-manager/v1/plugins/${id}/samples`, '404 Not Found');
    return s;
  };
  const waiting = (id: string) => pending().some((c) => c.id === id);
  const update = () => {
    state.current.restartNeeded = pending().length > 0;
  };
  const mark = (id: string, action: string, version?: string | null) => {
    pending().push({ id, action, version: version ?? null, stagedBy: 'admin', stagedAt: '2026-12-22T10:00:00Z' });
    const p = find(id);
    if (p) p.status = 'restart-needed';
    update();
  };
  const guard = (id: string, ticket?: string) => {
    if (!find(id)?.signIn) return;
    if (ticket && tickets.delete(ticket)) return;
    throw refuse('SIGN_IN_SAFETY', `${id} takes part in signing in. Show that a local administrator can sign in without it first.`);
  };
  const parse = (file: File) => {
    const m = /^([a-z][a-z0-9-]{1,63})-(\d+(?:\.\d+)*)\.hpk$/.exec(file.name);
    if (!m || file.name.includes('bad')) throw refuse('NOT_A_PACKAGE', `${file.name} is not a plugin package`);
    return { id: m[1]!, version: m[2]! };
  };

  const actions: PluginActions = {
    async check(file) {
      calls.push(`check ${file.name}`);
      const { id, version } = parse(file);
      const installed = find(id);
      if (waiting(id)) throw refuse('CLASH', `${id} already has a change waiting for the next start of the server`);
      if (installed?.version && compare(version, installed.version) <= 0) {
        throw refuse('CLASH', `${id} ${version} is not newer than the installed ${installed.version}`);
      }
      const preview: PluginPreview = {
        id, name: installed?.name ?? id, version, action: installed ? 'upgrade' : 'install', from: installed?.version ?? null,
        sha256: 'ab'.repeat(32), signedBy: 'helix-release', requires: ['Helix >=1.0.0 <2.0.0'], data: [`solution:${id}`],
        signIn: !!installed?.signIn, warnings: [],
        // like the server: a new connector-only plugin is added at once (CWBA-633)
        appliesNow: !installed && id.startsWith('connector-'),
      };
      return preview;
    },
    async stage(file, action, ticket) {
      calls.push(`${action} ${file.name}`);
      const { id, version } = parse(file);
      if (action === 'upgrade') guard(id, ticket);
      if (action === 'install' && id.startsWith('connector-')) {
        state.current.plugins.push({ id, name: id, version, builtIn: false, status: 'running' });
        return { appliedNow: true, connectors: [id.replace(/^connector-/, '')], connectorProblems: [] };
      }
      if (action === 'install') {
        state.current.plugins.push({ id, name: id, version, builtIn: false, status: 'restart-needed' });
      }
      mark(id, action, version);
      return { appliedNow: false, connectors: [], connectorProblems: [] };
    },
    async rollback(id, ticket) {
      calls.push(`rollback ${id}`);
      if (!find(id)?.canRollBack) throw refuse('MISSING_PLUGIN', `${id} has no kept previous version`);
      if (waiting(id)) throw refuse('CLASH', `${id} already has a change waiting`);
      guard(id, ticket);
      mark(id, 'rollback');
    },
    async cancel(id) {
      calls.push(`cancel ${id}`);
      const list = pending();
      const i = list.findIndex((c) => c.id === id);
      if (i < 0) throw new ApiError(404, `/plugin-manager/v1/pending/${id}`, '404');
      const [gone] = list.splice(i, 1);
      if (gone?.action === 'install') state.current.plugins = state.current.plugins.filter((p) => p.id !== id);
      else {
        const p = find(id);
        if (p) p.status = 'running';
      }
      update();
    },
    async dismissFailed(id) {
      calls.push(`dismissFailed ${id}`);
      const list = state.current.failedChanges ?? [];
      if (!list.some((f) => f.id === id)) throw new ApiError(404, `/plugin-manager/v1/failed-changes/${id}`, '404');
      state.current.failedChanges = list.filter((f) => f.id !== id);
    },
    async clearRefusals() {
      calls.push('clearRefusals');
      if (!(state.current.refusals ?? []).length) throw new ApiError(404, '/plugin-manager/v1/refusals', '404');
      state.current.refusals = [];
    },
    async setEnabled(id, enabled, ticket) {
      calls.push(`${enabled ? 'enable' : 'disable'} ${id}`);
      if (!enabled) guard(id, ticket);
      mark(id, enabled ? 'enable' : 'disable');
    },
    async remove(id, removeData, ticket) {
      calls.push(`remove ${id}${removeData ? ' with data' : ''}`);
      if (waiting(id)) throw refuse('CLASH', `${id} already has a change waiting`);
      guard(id, ticket);
      mark(id, 'remove', find(id)?.version);
    },
    async signInCheck(user, password) {
      calls.push(`sign-in-check ${user}`);
      if (user !== 'admin' || passwords.get(user) !== password) {
        throw refuse('SIGN_IN_CHECK', `${user} could not sign in without SSO as an administrator`);
      }
      const ticket = `ticket-${++ticketSeq}`;
      tickets.add(ticket);
      return ticket;
    },
    async listTokens() {
      return tokens.map((x) => ({ ...x })).reverse();
    },
    async createToken(account, name, days) {
      calls.push(`create-token ${account} ${name} ${days}`);
      if (!SCRIPT_ACCOUNT.test(account) || !name.trim() || days < 1 || days > SCRIPT_TOKEN_MAX_DAYS) {
        throw refuse('TOKEN', 'A token needs a script account, a name and 1 to 366 days.');
      }
      const created = new Date(Date.UTC(2026, 11, 22, 10, tokens.length));
      const token: ScriptToken = {
        id: `pm-${++tokenSeq}`, account, name: name.trim(), created: created.toISOString(),
        expires: new Date(created.getTime() + days * 86_400_000).toISOString(), lastUsed: null,
      };
      tokens.push(token);
      return { token: { ...token }, secret: `hpm_fixture-${tokenSeq}` };
    },
    async revokeToken(id) {
      calls.push(`revoke-token ${id}`);
      const i = tokens.findIndex((x) => x.id === id);
      if (i < 0) throw new ApiError(404, id, '404 Not Found');
      tokens.splice(i, 1);
    },
    async legacyDashboards() {
      return structuredClone(state.legacy ?? { installed: false, files: [] });
    },
    async portalLink() {
      return structuredClone(state.portal?.link ?? { linked: false, portal: null, linkedAt: null, linkedBy: null, catalogKeys: 1, mirror: null, mirrorProblem: null });
    },
    async linkPortal(portal, token) {
      calls.push(`link-portal ${portal}`);
      if (!/^https:\/\/[^/\s]+/.test(portal)) throw new ApiError(400, portal, 'The portal address must be https://host[/path] (http only to this computer)');
      if (!/^pdil_[A-Za-z0-9_-]+$/.test(token)) {
        throw new ApiError(400, portal, "That isn't a portal API token (they start with pdil_); create a server link token under API tokens in the portal");
      }
      const link = { linked: true, portal, linkedAt: '2026-12-24T10:00:00Z', linkedBy: 'admin', catalogKeys: 1, mirror: null, mirrorProblem: null };
      state.portal = { link, offers: state.portal?.offers ?? { portal, generatedAt: null, ageDays: null, old: false, available: [], updates: [], withdrawn: [], notOffered: [] } };
      return structuredClone(link);
    },
    async unlinkPortal() {
      calls.push('unlink-portal');
      if (!state.portal?.link.linked) throw new ApiError(404, 'portal', '404 Not Found');
      state.portal.link = { linked: false, portal: null, linkedAt: null, linkedBy: null, catalogKeys: 1, mirror: null, mirrorProblem: null };
    },
    async portalOffers(beta) {
      calls.push(`portal-offers${beta ? ' beta' : ''}`);
      if (!state.portal?.link.linked && !state.portal?.link.mirror) {
        throw new PortalNotLinkedError("This server isn't linked to the license portal. Link it with a server link token from the portal, or install from package files.");
      }
      return structuredClone(state.portal.offers);
    },
    async installFromPortal(id, version, beta, ticket) {
      calls.push(`install-from-portal ${id}${version ? `@${version}` : ''}${beta ? ' beta' : ''}`);
      const offers = state.portal?.offers;
      const offer = [...(offers?.available ?? []), ...(offers?.updates ?? [])].find((o) => o.id === id && o.version);
      if (!offer) throw refuse('NOT_A_PACKAGE', `${id} isn't in the portal's catalog`);
      if (waiting(id)) throw refuse('CLASH', `${id} already has a change waiting for the next start of the server`);
      if (find(id)) guard(id, ticket);
      // like the server: a new connector-only plugin is added at once, also from the portal (CWBA-1236)
      if (!find(id) && id.startsWith('connector-')) {
        state.current.plugins.push({ id, name: offer.name, version: version ?? offer.version ?? '', builtIn: false, status: 'running' });
        return { appliedNow: true, connectors: [id.replace(/^connector-/, '')], connectorProblems: [] };
      }
      mark(id, find(id) ? 'upgrade' : 'install', version ?? offer.version);
      return { appliedNow: false, connectors: [], connectorProblems: [] };
    },
    // CWBA-1127: a samples package's state, as the server keeps it in the package's record
    async samplesState(id) {
      calls.push(`samples ${id}`);
      return structuredClone(samplesOf(id));
    },
    async restoreSamples(id) {
      calls.push(`restore-samples ${id}`);
      const s = samplesOf(id);
      if (!s.lastStart) throw refuse('NOTHING_IMPORTED', `${id} has no samples imported yet: they come at the next start`);
      s.restore = { requestedAt: '2026-12-29T17:00:00Z', by: 'admin' };
      return structuredClone(s);
    },
    async cancelRestoreSamples(id) {
      calls.push(`cancel-restore-samples ${id}`);
      const s = samplesOf(id);
      s.restore = null;
      return structuredClone(s);
    },
    // CWBA-1193: the record goes (the fixture keeps no datasets or pipelines), a pending restore and a stop with it
    async clearSamplesRecord(id) {
      calls.push(`clear-samples-record ${id}`);
      const s = samplesOf(id);
      if (!s.canClear) throw new ApiError(403, `/plugin-manager/v1/plugins/${id}/samples/record`, '403 Forbidden');
      if (s.recordState === 'none') throw refuse('NOTHING_TO_CLEAR', `${id} has no record to clear`);
      s.restore = null;
      s.stopped = false;
      s.failedStarts = 0;
      s.lastFailure = null;
      s.lastStart = null;
      s.lastChange = null;
      s.recordState = 'none';
      return structuredClone(s);
    },
  };
  return Object.assign(actions, { calls });
}
