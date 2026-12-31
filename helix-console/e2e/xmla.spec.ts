/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { expect, test, write } from './studio-support';

/*
 * XMLA discovery (CWBA-1189): a catalog with XMLA turned off (as every sample ships) is left out of discovery instead
 * of failing it for all.
 */

const discover = (type: string, properties = '') => `<SOAP-ENV:Envelope xmlns:SOAP-ENV="http://schemas.xmlsoap.org/soap/envelope/"><SOAP-ENV:Body>
<Discover xmlns="urn:schemas-microsoft-com:xml-analysis"><RequestType>${type}</RequestType><Restrictions><RestrictionList/></Restrictions>
<Properties><PropertyList>${properties}<Format>Tabular</Format></PropertyList></Properties></Discover></SOAP-ENV:Body></SOAP-ENV:Envelope>`;

test('XMLA discovery answers although catalogs have XMLA turned off, and lists only the ones that have it on', { tag: ['@XMLA-01', '@CWBA-1189'] }, async ({ page }) => {
  const post = async (body: string) => {
    const r = await write(page.request, 'post', '/pentaho/Xmla', { data: body, headers: { 'Content-Type': 'text/xml' } });
    expect(r.status()).toBe(200);
    return r.text();
  };
  const sources = await post(discover('DISCOVER_DATASOURCES'));
  // a catalog with XMLA off never fails discovery for the others
  expect(sources).not.toMatch(/XMLA is not enabled|datasource not found/i);
  if (sources.includes('No analysis catalog on this server has XMLA turned on')) {
    // none has XMLA on (a new server: every sample ships with it off): the clear fault, nothing else to read
    return;
  }
  expect(sources).not.toMatch(/faultstring/);
  const name = sources.match(/<DataSourceName>([^<]+)<\/DataSourceName>/)?.[1];
  expect(name, 'a data source is listed').toBeTruthy();

  const catalogs = await post(discover('DBSCHEMA_CATALOGS', `<DataSourceInfo>${name}</DataSourceInfo>`));
  const listed = [...catalogs.matchAll(/<CATALOG_NAME>([^<]+)<\/CATALOG_NAME>/g)].map((m) => m[1]!);
  if (listed.length === 0) {
    // none has XMLA on: a clear fault, not "datasource not found"
    expect(catalogs).toContain('No analysis catalog on this server has XMLA turned on');
    return;
  }
  expect(catalogs).not.toMatch(/faultstring/);
  // every catalog listed can be read through XMLA
  for (const catalog of listed) {
    const cubes = await post(discover('MDSCHEMA_CUBES', `<DataSourceInfo>${name}</DataSourceInfo><Catalog>${catalog}</Catalog>`));
    expect(cubes, catalog).not.toMatch(/faultstring|XMLA is not enabled/);
  }
});
