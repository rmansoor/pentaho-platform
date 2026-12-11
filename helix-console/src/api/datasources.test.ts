import { afterEach, describe, expect, it, vi } from 'vitest';
import { httpDataSourceSource } from './datasources';

/** Answers by URL: the connection list as given, the other lists with one item each. */
function serve(connections: Response) {
  vi.stubGlobal(
    'fetch',
    vi.fn(async (url: string) => {
      const json = (body: unknown) => new Response(JSON.stringify(body), { status: 200, headers: { 'Content-Type': 'application/json' } });
      if (url.endsWith('/jdbc/connection')) return connections;
      if (url.endsWith('/analysis/catalog')) return json({ Item: ['SteelWheels'] });
      if (url.endsWith('/metadata/domain')) return json({ Item: ['steel-wheels.xmi', 'Sample_CSV.xmi'] });
      if (url.endsWith('/dsw/domain')) return json({ Item: ['Sample_CSV.xmi'] });
      return new Response(null, { status: 404 });
    }),
  );
}

describe('the data sources API client', () => {
  afterEach(() => vi.unstubAllGlobals());

  it("still lists the models when data-access refuses this user the connections (CWBA-360)", async () => {
    serve(new Response('<html>Permission is denied</html>', { status: 500 }));
    const list = await httpDataSourceSource.list();
    expect(list.map((s) => `${s.kind}:${s.id}`)).toEqual(['analysis:SteelWheels', 'metadata:steel-wheels.xmi', 'dsw:Sample_CSV.xmi']);
  });
});
