/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { appendFileSync } from 'node:fs';
import type { FullResult, Reporter, Suite, TestCase } from '@playwright/test/reporter';

/*
 * The suite's summary by Jira story (CWBA-973): every test names its story as a tag (`{ tag: ['@CWBA-975'] }`).
 * A test marked as an expected failure (test.fail) names its bug in an annotation { type: 'bug', description: 'CWBA-…' }
 * and is listed as a known bug, not as passed. In GitHub Actions the table goes into the run's summary.
 */

const STORY = /^@(CWBA-\d+)$/;
type Row = { story: string; passed: number; failed: number; skipped: number; bugs: string[] };

export default class StoryReport implements Reporter {
  private tests: TestCase[] = [];
  private untagged: string[] = [];

  onBegin(_config: unknown, suite: Suite) {
    this.tests = suite.allTests();
    this.untagged = this.tests.filter((t) => !t.tags.some((tag) => STORY.test(tag))).map((t) => t.title);
  }

  onEnd(run: FullResult) {
    const rows = new Map<string, Row>();
    for (const test of this.tests) {
      for (const tag of test.tags) {
        const story = STORY.exec(tag)?.[1];
        if (!story) continue;
        const row = rows.get(story) ?? { story, passed: 0, failed: 0, skipped: 0, bugs: [] };
        const bugs = test.annotations.filter((a) => a.type === 'bug').map((a) => a.description ?? '?');
        const outcome = test.outcome();
        if (test.results.length === 0 || outcome === 'skipped') row.skipped++;
        else if (outcome === 'expected' || outcome === 'flaky') row.passed++;
        else row.failed++;
        row.bugs.push(...bugs);
        rows.set(story, row);
      }
    }
    const sorted = [...rows.values()].sort((a, b) => a.story.localeCompare(b.story));
    const status = run.status === 'passed' && this.untagged.length > 0 ? ('failed' as const) : run.status;
    const lines = [
      `### Helix e2e suite ${status === 'passed' ? 'passed' : 'failed'} (${Math.round(run.duration / 1000)} s)`,
      '',
      ...(this.untagged.length > 0 ? [`Tests without a story tag (add one such as @CWBA-975): ${this.untagged.join('; ')}`, ''] : []),
      '| Story | Passed | Failed | Skipped/quarantined | Known bugs |',
      '|---|---|---|---|---|',
      ...sorted.map((r) => `| ${r.story} | ${r.passed} | ${r.failed ? `**${r.failed}**` : 0} | ${r.skipped} | ${[...new Set(r.bugs)].join(', ')} |`),
      '',
    ];
    console.log(`\n${lines.join('\n')}`);
    if (process.env.GITHUB_STEP_SUMMARY) appendFileSync(process.env.GITHUB_STEP_SUMMARY, `${lines.join('\n')}\n`);
    return Promise.resolve({ status });
  }
}
