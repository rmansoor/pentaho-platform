/* SPDX-FileCopyrightText: 2027 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { readFileSync } from 'node:fs';
import { join } from 'node:path';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { prefetchWhenIdle } from './lazy-pages';

/**
 * CWBA-1520: the Files page and the content page are not in the first download (the budget gate holds the numbers);
 * the Files page is fetched once the first screen has been drawn and the browser is idle, so the first click on Files
 * finds it already loaded.
 */
describe('prefetching the pages that are not in the first download (CWBA-1520)', () => {
  afterEach(() => {
    vi.useRealTimers();
    vi.unstubAllGlobals();
  });

  it('downloads nothing until the browser is idle, then each page once', async () => {
    const files = vi.fn().mockResolvedValue({});
    const content = vi.fn().mockResolvedValue({});
    let idle: (() => void) | undefined;
    prefetchWhenIdle([files, content], (run) => (idle = run));
    expect(files).not.toHaveBeenCalled();
    expect(content).not.toHaveBeenCalled();
    idle!();
    await Promise.resolve();
    expect(files).toHaveBeenCalledTimes(1);
    expect(content).toHaveBeenCalledTimes(1);
  });

  it('ignores a download that fails: the page is fetched again when it is opened', async () => {
    const failing = vi.fn().mockRejectedValue(new Error('offline'));
    const ok = vi.fn().mockResolvedValue({});
    let idle: (() => void) | undefined;
    prefetchWhenIdle([failing, ok], (run) => (idle = run));
    idle!();
    await new Promise((r) => setTimeout(r, 0));
    expect(ok).toHaveBeenCalledTimes(1);
  });

  it('waits for requestIdleCallback where the browser has it', () => {
    const request = vi.fn();
    vi.stubGlobal('requestIdleCallback', request);
    const load = vi.fn().mockResolvedValue({});
    prefetchWhenIdle([load]);
    expect(request).toHaveBeenCalledTimes(1);
    expect(load).not.toHaveBeenCalled();
    request.mock.calls[0]![0]();
    expect(load).toHaveBeenCalledTimes(1);
  });

  it('uses a timer where it does not (Safari)', () => {
    vi.useFakeTimers();
    vi.stubGlobal('requestIdleCallback', undefined);
    const load = vi.fn().mockResolvedValue({});
    prefetchWhenIdle([load]);
    expect(load).not.toHaveBeenCalled();
    vi.advanceTimersByTime(3000);
    expect(load).toHaveBeenCalledTimes(1);
  });
});

describe('what the first download imports (CWBA-1520)', () => {
  const source = (file: string) => readFileSync(join(import.meta.dirname, '..', file), 'utf8');
  const imports = (file: string, module: RegExp) => source(file).split('\n').filter((l) => /^\s*import\b[^(]*from\s/.test(l) && module.test(l));

  it('loads the Files page and the content page on demand, not with the router', () => {
    for (const file of ['app/router.tsx', 'main.tsx', 'shell/AppShell.tsx', 'app/providers.tsx']) {
      expect(imports(file, /features\/files\/FilesPage'/), `${file} imports FilesPage`).toEqual([]);
      expect(imports(file, /features\/viewer\/ContentPage'/), `${file} imports ContentPage`).toEqual([]);
    }
  });

  it('keeps the other areas on demand too', () => {
    for (const page of ['SchedulesPage', 'DataSourcesPage', 'DatasetsPage', 'AdminPage', 'TrashPage', 'ViewerPage']) {
      expect(imports('app/router.tsx', new RegExp(`/${page}'`)), page).toEqual([]);
    }
  });
});
