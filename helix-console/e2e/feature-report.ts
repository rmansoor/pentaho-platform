/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { appendFileSync } from 'node:fs';
import type { FullConfig, FullResult, Reporter, Suite, TestCase } from '@playwright/test/reporter';

/*
 * Says which features of the Helix Console design document passed. A test names its features as tags
 * (`{ tag: ['@FIL-04'] }`). In GitHub Actions the table goes into the run's summary, and every failure
 * becomes an annotation that starts with the feature IDs. Elsewhere only the totals are printed.
 */

/** A feature ID of the design document, as a tag: an area and a number, e.g. @SCH-03 or @G-01. */
const FEATURE = /^@([A-Z]+-\d{2})$/;

type Result = 'passed' | 'failed' | 'not run';

const ids = (test: TestCase) => test.tags.flatMap((tag) => FEATURE.exec(tag)?.[1] ?? []);

function result(test: TestCase): Result {
  if (test.results.length === 0 || test.outcome() === 'skipped') return 'not run';
  return test.outcome() === 'expected' ? 'passed' : 'failed';
}

/** A feature with several tests passes only if all of them passed. */
function combine(results: Result[]): Result {
  if (results.includes('failed')) return 'failed';
  return results.includes('not run') ? 'not run' : 'passed';
}

/** One line, safe in a Markdown table. */
const line = (text: string) => text.replace(/\u001b\[[0-9;]*m/g, '').split('\n')[0]!.replace(/([|<>`])/g, '\\$1').trim();

/** The escapes GitHub's workflow commands need: https://docs.github.com/actions/reference/workflow-commands */
const data = (text: string) => text.replace(/%/g, '%25').replace(/\r/g, '%0D').replace(/\n/g, '%0A');
const property = (text: string) => data(text).replace(/:/g, '%3A').replace(/,/g, '%2C');

export default class FeatureReport implements Reporter {
  private tests: TestCase[] = [];
  private errors: string[] = [];

  onBegin(_config: FullConfig, suite: Suite) {
    this.tests = suite.allTests();
    const untagged = this.tests.filter((test) => ids(test).length === 0);
    if (untagged.length > 0) {
      this.errors.push(`Tests without a feature ID (add a tag such as @FIL-04): ${untagged.map((test) => test.title).join('; ')}`);
    }
  }

  onError(error: { message?: string }) {
    this.errors.push(error.message ?? 'Unknown error');
  }

  onEnd(run: FullResult) {
    const features = new Map<string, TestCase[]>();
    for (const test of this.tests) for (const id of ids(test)) features.set(id, [...(features.get(id) ?? []), test]);
    const rows = [...features].sort(([a], [b]) => a.localeCompare(b)).map(([id, tests]) => ({ id, tests, result: combine(tests.map(result)) }));
    const count = (wanted: Result) => rows.filter((row) => row.result === wanted).length;
    const totals = `${rows.length} features have a test: ${count('passed')} passed, ${count('failed')} failed, ${count('not run')} not run`;
    console.log(`\n${totals}`);

    // A test without an ID would be missing from the report, so the run says so instead of passing.
    const status = run.status === 'passed' && this.errors.length > 0 ? ('failed' as const) : run.status;

    const failures = this.tests.filter((test) => result(test) === 'failed');
    if (process.env.GITHUB_ACTIONS) {
      for (const test of failures) {
        const why = test.results.at(-1)?.error?.message ?? test.results.at(-1)?.status ?? '';
        console.log(`::error title=${property(`${ids(test).join(' ') || 'No feature ID'} failed`)}::${data(`${test.title}: ${line(why)}`)}`);
      }
      for (const error of this.errors) console.log(`::error title=Console e2e::${data(error)}`);
    }

    const summary = process.env.GITHUB_STEP_SUMMARY;
    if (summary) {
      const failed = rows.filter((row) => row.result === 'failed').map((row) => row.id);
      appendFileSync(
        summary,
        [
          status === 'passed' ? '### Console e2e passed' : `### Console e2e failed${failed.length > 0 ? `: ${failed.join(', ')}` : ''}`,
          '',
          `${totals}.`,
          '',
          ...this.errors.map((error) => `- ${line(error)}`),
          '',
          '| Feature | Result | Tests |',
          '|---|---|---|',
          ...rows.map((row) => `| ${row.id} | ${row.result === 'failed' ? '**failed**' : row.result} | ${row.tests.map((test) => line(test.title)).join('<br>')} |`),
          '',
          '',
        ].join('\n'),
      );
    }
    return Promise.resolve({ status });
  }
}
