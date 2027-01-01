/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { afterEach, describe, expect, it, vi } from 'vitest';
import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderApp, adminPageLink } from '../../test/render-app';
import { createFixtureRepoSource } from '../../api/mock/repo-fixture';
import { createFixtureSchedulerSource } from '../../api/mock/scheduler-fixture';
import { createFixtureDataSourceSource } from '../../api/mock/datasource-fixture';
import { createFixtureAdminSource } from '../../api/mock/admin-fixture';
import { SAMPLE_PORTAL } from '../../api/mock/plugin-fixture';
import { errorText } from './PluginsTab';
import { httpPluginActions, MirrorProblemError, PortalNotLinkedError, PortalRefusedError } from '../../api/plugin-manager';
import * as http from '../../api/http';

afterEach(() => vi.restoreAllMocks());

async function open(admin = createFixtureAdminSource(), page = 'Plugins from the portal') {
  const user = userEvent.setup();
  await renderApp('/admin', createFixtureRepoSource(), createFixtureSchedulerSource({ jobs: [] }), createFixtureDataSourceSource(), admin);
  await user.click(await adminPageLink(page));
  return { user, admin };
}

describe('Plugins from the portal', () => {
  it('links the server with a server link token, then lists the catalog', async () => {
    const { user, admin } = await open();
    expect(await screen.findByText("This server isn't linked to the portal.")).toBeInTheDocument();
    const link = screen.getByRole('button', { name: 'Link' });
    expect(link).toHaveAttribute('aria-disabled', 'true');

    await user.type(screen.getByLabelText('Portal address'), 'http://licensing.example.test');
    await user.type(screen.getByLabelText('Server link token'), 'pdil_abc');
    expect(link).toHaveAttribute('title', expect.stringContaining('https://'));
    await user.clear(screen.getByLabelText('Portal address'));
    await user.type(screen.getByLabelText('Portal address'), 'https://licensing.example.test');
    expect(screen.getByLabelText('Server link token')).toHaveAttribute('type', 'password');
    await user.click(link);

    expect(await screen.findByText(/Linked to https:\/\/licensing\.example\.test by admin on 2026-12-24\./)).toBeInTheDocument();
    expect(admin.pluginActions.calls).toContain('link-portal https://licensing.example.test');
    expect(await screen.findByText('Nothing new this server can run.')).toBeInTheDocument();
    // the token isn't shown again
    expect(document.body).not.toHaveTextContent('pdil_abc');
  });

  it('a token that is not a portal token is refused with the reason', async () => {
    const { user } = await open();
    await user.type(await screen.findByLabelText('Portal address'), 'https://licensing.example.test');
    await user.type(screen.getByLabelText('Server link token'), 'ghp_personal');
    await user.click(screen.getByRole('button', { name: 'Link' }));
    expect(await screen.findByText(/isn't a portal API token/)).toBeInTheDocument();
  });

  it('shows updates, plugins to install, what cannot run here and withdrawn versions; installs one', async () => {
    const { user, admin } = await open(createFixtureAdminSource({ portal: SAMPLE_PORTAL }));
    const withdrawn = await screen.findByRole('alert', { name: 'A version in use has been withdrawn' });
    expect(withdrawn).toHaveTextContent('studio-reporting 0.2.0: Loses saved filters on restart; use 0.2.1');

    const updates = screen.getByRole('list', { name: 'Updates' });
    expect(updates).toHaveTextContent('Studio Reporting');
    expect(updates).toHaveTextContent('0.2.0 → 0.2.1');
    const available = screen.getByRole('list', { name: 'Not installed yet' });
    expect(available).toHaveTextContent('CDC Input');
    expect(available).toHaveTextContent('Version 1.0.0');
    expect(available).toHaveTextContent("2.0.0 can't run here: CDC Input 2.0.0 needs Helix >=2.0.0 <3.0.0");

    await user.click(within(available).getByRole('button', { name: 'Install CDC Input 1.0.0' }));
    expect(await screen.findByText('CDC Input 1.0.0 is staged. It is installed at the next start of the server.')).toBeInTheDocument();
    expect(admin.pluginActions.calls).toContain('install-from-portal cdc-plugin@1.0.0');

    await user.click(within(updates).getByRole('button', { name: 'Update Studio Reporting to 0.2.1' }));
    expect(await screen.findByText('Studio Reporting 0.2.1 is staged. It is updated at the next start of the server.')).toBeInTheDocument();

    await user.click(screen.getByRole('checkbox', { name: 'Include pre-releases (beta)' }));
    expect(admin.pluginActions.calls).toContain('portal-offers beta');
  });

  it('warns on Installed plugins about a withdrawn version in use, with a way to the catalog', async () => {
    const { user } = await open(createFixtureAdminSource({ portal: SAMPLE_PORTAL }), 'Installed plugins');
    const warning = await screen.findByRole('alert', { name: 'A version in use has been withdrawn' });
    expect(warning).toHaveTextContent('Studio Reporting 0.2.0: Loses saved filters on restart; use 0.2.1');
    await user.click(within(warning).getByRole('button', { name: 'See updates from the portal' }));
    expect(await screen.findByRole('heading', { name: "In the portal's catalog" })).toBeInTheDocument();
  });

  it('a server with a catalog mirror lists the catalog without a link, and can still be linked', async () => {
    const mirror = 'https://intranet.example.test/helix-mirror';
    const link = { linked: false, portal: null, linkedAt: null, linkedBy: null, catalogKeys: 1, mirror, mirrorProblem: null };
    const { admin } = await open(createFixtureAdminSource({ portal: { ...SAMPLE_PORTAL, link } }));
    expect(await screen.findByText(`This server reads the plugin catalog from the mirror ${mirror} (catalog-mirror in plugin-manager.properties). Packages are checked as from the portal.`)).toBeInTheDocument();
    expect(screen.getByText("This server isn't linked to the portal.")).toBeInTheDocument();
    expect(await screen.findByRole('list', { name: 'Not installed yet' })).toHaveTextContent('CDC Input');
    expect(admin.pluginActions.calls).toContain('portal-offers');
  });

  it('shows the catalog age, and warns when the catalog is older than 7 days', async () => {
    await open(createFixtureAdminSource({ portal: { ...SAMPLE_PORTAL, offers: { ...SAMPLE_PORTAL.offers, ageDays: 9, old: true } } }));
    expect(await screen.findByText('Catalog generated on 2026-12-24 (9 days ago).')).toBeInTheDocument();
    expect(screen.getByText("The catalog is 9 days old. Withdrawals made since then aren't in it. If it comes from a mirror, update the mirror.")).toBeInTheDocument();
  });

  it('unlinks', async () => {
    const { user, admin } = await open(createFixtureAdminSource({ portal: SAMPLE_PORTAL }));
    await user.click(await screen.findByRole('button', { name: 'Unlink' }));
    expect(await screen.findByText("This server isn't linked to the portal.")).toBeInTheDocument();
    expect(admin.pluginActions.calls).toContain('unlink-portal');
  });
});

describe('httpPluginActions portal', () => {
  it('posts the link, reads the offers and installs from the portal', async () => {
    const send = vi.spyOn(http, 'send').mockResolvedValueOnce(
      new Response(JSON.stringify({ linked: true, portal: 'https://p.test', linkedAt: null, linkedBy: 'admin', catalogKeys: 1, mirror: null }), { status: 200 }),
    );
    const linked = await httpPluginActions.linkPortal('https://p.test', 'pdil_x');
    expect(linked.linked).toBe(true);
    expect(send.mock.calls[0]!.slice(0, 2)).toEqual(['POST', '/plugin-manager/v1/portal']);
    expect(JSON.parse(send.mock.calls[0]![2]!.body as string)).toEqual({ portal: 'https://p.test', token: 'pdil_x' });

    send.mockResolvedValueOnce(new Response(JSON.stringify({ appliedNow: false }), { status: 200 }));
    await httpPluginActions.installFromPortal('cdc-plugin', '1.0.0', false, 'ticket-1');
    expect(send.mock.calls[1]!.slice(0, 2)).toEqual(['POST', '/plugin-manager/v1/install-from-portal']);
    expect(JSON.parse(send.mock.calls[1]![2]!.body as string)).toEqual({ id: 'cdc-plugin', version: '1.0.0', beta: false });
    expect(send.mock.calls[1]![2]!.headers).toEqual({ 'X-Helix-Sign-In-Check': 'ticket-1' });

    const get = vi.spyOn(http, 'getResponseWithErrors').mockResolvedValueOnce(
      new Response(JSON.stringify({ error: "This server isn't linked to the license portal." }), { status: 409 }),
    );
    await expect(httpPluginActions.portalOffers(false)).rejects.toBeInstanceOf(PortalNotLinkedError);
    get.mockResolvedValueOnce(new Response(JSON.stringify({ error: 'the portal refused the link token: link again' }), { status: 502 }));
    await expect(httpPluginActions.portalOffers(true)).rejects.toThrow('link again');
    expect(get.mock.calls[1]![0]).toBe('/plugin-manager/v1/available?beta=true');

    // CWBA-1233: a refusal with its code is a PortalRefusedError
    get.mockResolvedValueOnce(new Response(JSON.stringify({ error: 'the portal refused this token', code: 'portal-forbidden', portalStatus: 403 }), { status: 502 }));
    const refused = await httpPluginActions.portalOffers(false).catch((e: unknown) => e);
    expect(refused).toBeInstanceOf(PortalRefusedError);
    expect(refused).toMatchObject({ status: 502, code: 'portal-forbidden', portalStatus: 403 });
    expect((refused as PortalRefusedError).portalText).toBeUndefined();

    // CWBA-1434: the reason a 403 comes with is kept
    get.mockResolvedValueOnce(new Response(JSON.stringify({ error: 'the portal refused this token', code: 'portal-forbidden', portalStatus: 403, portalText: 'Your portal account is not linked to an organization yet.' }), { status: 502 }));
    const withReason = await httpPluginActions.portalOffers(false).catch((e: unknown) => e);
    expect(withReason).toMatchObject({ code: 'portal-forbidden', portalText: 'Your portal account is not linked to an organization yet.' });

    // CWBA-1432: the catalog mirror's problems come with their own code and the mirror's address
    get.mockResolvedValueOnce(new Response(JSON.stringify({ error: 'The catalog mirror http://127.0.0.1:8549/m can\'t be read: ConnectException', code: 'MIRROR_UNREACHABLE', mirror: 'http://127.0.0.1:8549/m' }), { status: 502 }));
    const down = await httpPluginActions.portalOffers(false).catch((e: unknown) => e);
    expect(down).toBeInstanceOf(MirrorProblemError);
    expect(down).toMatchObject({ status: 502, code: 'MIRROR_UNREACHABLE', mirror: 'http://127.0.0.1:8549/m' });
    vi.spyOn(http, 'getJson').mockImplementationOnce(async (_path, schema) => schema.parse({ linked: false, catalogKeys: 1, mirror: 'http://mirror.example.test/m', mirrorProblem: 'NOT_ALLOWED' }));
    expect(await httpPluginActions.portalLink()).toMatchObject({ mirror: 'http://mirror.example.test/m', mirrorProblem: 'NOT_ALLOWED' });
  });

  it('says the catalog mirror can\'t be reached, naming it and catalog-mirror, not the portal (CWBA-1432)', async () => {
    const mirror = 'http://127.0.0.1:8549/helix-mirror';
    const link = { linked: false, portal: null, linkedAt: null, linkedBy: null, catalogKeys: 1, mirror, mirrorProblem: null };
    const admin = createFixtureAdminSource({ portal: { ...SAMPLE_PORTAL, link } });
    vi.spyOn(admin.pluginActions, 'portalOffers').mockRejectedValue(
      new MirrorProblemError(502, '/plugin-manager/v1/available', `The catalog mirror ${mirror} can't be read: ConnectException`, 'MIRROR_UNREACHABLE', mirror),
    );
    await open(admin);
    const alert = await screen.findByText(`The catalog mirror ${mirror} can't be reached. Check that it is running and that this server can reach it, or change catalog-mirror in plugin-manager.properties.`);
    expect(alert).toHaveAttribute('role', 'alert');
    expect(alert.textContent).not.toContain("portal's catalog");
    expect(document.body.textContent).not.toContain('ConnectException');
  });

  it('says a catalog mirror address isn\'t allowed, and asks for no catalog (CWBA-1432)', async () => {
    const mirror = 'http://mirror.example.test/helix-mirror';
    const link = { linked: false, portal: null, linkedAt: null, linkedBy: null, catalogKeys: 1, mirror, mirrorProblem: 'NOT_ALLOWED' as const };
    const { admin } = await open(createFixtureAdminSource({ portal: { ...SAMPLE_PORTAL, link } }));
    const alert = await screen.findByText(`The catalog mirror address ${mirror} isn't allowed: it must be https://host[/path], or http only to this computer. Change catalog-mirror in plugin-manager.properties.`);
    expect(alert).toHaveAttribute('role', 'alert');
    expect(screen.queryByText(/This server reads the plugin catalog from the mirror/)).toBeNull();
    expect(screen.queryByRole('heading', { name: "In the portal's catalog" })).toBeNull();
    expect(admin.pluginActions.calls).not.toContain('portal-offers');
  });

  it("says why the portal refused the link token in the page's own words, never the portal's API text (CWBA-1233)", async () => {
    const admin = createFixtureAdminSource({ portal: SAMPLE_PORTAL });
    vi.spyOn(admin.pluginActions, 'portalOffers').mockRejectedValue(
      new PortalRefusedError(502, '/plugin-manager/v1/available', 'the portal refused the link token (revoked, expired or wrong): link again with a new server link token', 'portal-token-refused', 401),
    );
    await open(admin);
    const alert = await screen.findByText(/The portal refused this server's link token: it was revoked, has expired or is wrong\. Link again with a new server link token\./);
    expect(alert.textContent).toContain("The portal's catalog can't be read:");
    expect(document.body.textContent).not.toMatch(/Bearer|API token:/);
  });

  it("adds the portal's own reason to a 403, and only to a 403 (CWBA-1434)", async () => {
    const admin = createFixtureAdminSource({ portal: SAMPLE_PORTAL });
    vi.spyOn(admin.pluginActions, 'portalOffers').mockRejectedValue(
      new PortalRefusedError(502, '/plugin-manager/v1/available', 'the portal refused this token', 'portal-forbidden', 403, 'Your portal account is not linked to an organization yet.'),
    );
    await open(admin);
    const alert = await screen.findByText(/The portal refused this server's link token for this request\./);
    expect(alert.textContent).toContain('The portal says: Your portal account is not linked to an organization yet.');
    expect(errorText(new PortalRefusedError(502, '/x', 'm', 'portal-forbidden', 403))).toBe("The portal refused this server's link token for this request.");
    expect(errorText(new PortalRefusedError(502, '/x', 'm', 'portal-token-refused', 401))).not.toContain('The portal says');
  });

  it('names the HTTP status for a refusal it has no words of its own for (CWBA-1233)', async () => {
    const admin = createFixtureAdminSource({ portal: SAMPLE_PORTAL });
    vi.spyOn(admin.pluginActions, 'portalOffers').mockRejectedValue(
      new PortalRefusedError(502, '/plugin-manager/v1/available', 'the portal answered HTTP 500', 'portal-error', 500),
    );
    await open(admin);
    expect(await screen.findByText(/The portal answered with an error \(HTTP 500\)\. Try again later\./)).toBeInTheDocument();
  });
  it('says a new connector from the portal is in use at once, and anything else waits for the next start (CWBA-1236)', async () => {
    const portal = structuredClone(SAMPLE_PORTAL);
    portal.offers.available.push({
      ...portal.offers.available[0]!,
      id: 'connector-duckdb',
      name: 'DuckDB connector',
      version: '1.0.0',
      license: null,
      newerVersion: null,
      newerNotHere: [],
    });
    const admin = createFixtureAdminSource({ portal });
    const { user } = await open(admin);
    const available = await screen.findByRole('list', { name: 'Not installed yet' });

    await user.click(within(available).getByRole('button', { name: 'Install DuckDB connector 1.0.0' }));
    expect(await screen.findByText('DuckDB connector 1.0.0 is installed and in use.')).toBeInTheDocument();
    expect(screen.queryByText(/DuckDB connector 1.0.0 is staged/)).not.toBeInTheDocument();

    await user.click(within(available).getByRole('button', { name: 'Install CDC Input 1.0.0' }));
    expect(await screen.findByText('CDC Input 1.0.0 is staged. It is installed at the next start of the server.')).toBeInTheDocument();
  });

  it('names the connectors a portal install can’t use (CWBA-1236)', async () => {
    const admin = createFixtureAdminSource({ portal: structuredClone(SAMPLE_PORTAL) });
    vi.spyOn(admin.pluginActions, 'installFromPortal').mockResolvedValue({ appliedNow: true, connectors: ['cdc'], connectorProblems: ['cdc: its driver is missing'] });
    const { user } = await open(admin);
    const available = await screen.findByRole('list', { name: 'Not installed yet' });
    await user.click(within(available).getByRole('button', { name: 'Install CDC Input 1.0.0' }));
    expect(await screen.findByText("CDC Input 1.0.0 is installed, but some of its connectors can't be used: cdc: its driver is missing")).toBeInTheDocument();
  });
});
