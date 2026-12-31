/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

/*
 * CWBA-1030: what the core-only job puts on the server while the engines are still installed (start A, seed.setup.ts),
 * and checks once they are gone (start B, the specs next to this file).
 */
import type { EngineId } from '../../src/api/engines';

export const FOLDER = '/public/core-only';

/**
 * One file per engine, and a schedule of the report and the pipeline (saved analyses aren't scheduled on their own,
 * only through a report or a dashboard).
 */
export const CONTENT: { engine: EngineId; name: string; file: string; title: string; schedule?: string }[] = [
  { engine: 'reporting', name: 'Reporting', file: 'Top Products.prpt', title: 'Top Products', schedule: 'core-only report' },
  { engine: 'pipelines', name: 'Pipelines', file: 'e2e-customers.ktr', title: 'e2e-customers', schedule: 'core-only pipeline' },
  { engine: 'analysis', name: 'Analysis', file: 'by-channel.xview', title: 'by-channel' },
];

export const path = (file: string) => `${FOLDER}/${file}`;

/**
 * CWBA-1034: a dataset whose rows come from a pipeline (a transformation in the datasets' transformations folder, the
 * server's default setting), made at start A. Without the Pipelines plugin it keeps its data and says what it needs.
 */
export const PIPELINE_DATASET = {
  id: 'core-only-pipeline-dataset',
  name: 'core-only pipeline dataset',
  folder: '/public/datasets/transformations',
  transformation: '/public/datasets/transformations/core-only-customers.ktr',
  step: 'Columns',
};

export const DATASETS_API = '/pentaho/plugin/data-access/api/v2/datasets';
