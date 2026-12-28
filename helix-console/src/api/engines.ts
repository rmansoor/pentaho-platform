/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

/*
 * The optional engines (engine-plugins design rule 8, CWBA-1032): Reporting, Pipelines and Analysis come as plugins,
 * and the server says in its bootstrap which are installed. Every screen asks here instead of deciding on its own:
 * making something new for a missing engine is hidden; content that already exists stays and says what it needs.
 */
import { ApiError } from './http';
import { useSession } from './repo-context';
import type { EngineState, Session } from './bootstrap';

export type EngineId = 'reporting' | 'pipelines' | 'analysis';

export interface EngineNeed {
  engine: EngineId;
  /** Runs, views, schedules and exports. */
  runtime: boolean;
  /** Creates and edits; never without the runtime. */
  designer: boolean;
}

/** The engine a file needs ("a.prpt", "prpt", "/public/a.prpt"), with what of it is installed; null for none. */
export function engineFor(session: Pick<Session, 'engines'> | undefined, nameOrExtension: string | undefined): EngineNeed | null {
  const engines = session?.engines;
  if (!engines || !nameOrExtension) return null;
  const last = nameOrExtension.split('/').pop() ?? '';
  const ext = (last.includes('.') ? last.slice(last.lastIndexOf('.') + 1) : last).toLowerCase();
  const found = engines.find((e) => e.fileTypes.includes(ext));
  return found ? need(found) : null;
}

/** An engine by id, with what of it is installed; every part installed when the server doesn't say. */
export function engineState(session: Pick<Session, 'engines'> | undefined, id: EngineId): EngineNeed {
  const found = session?.engines?.find((e) => e.id === id);
  return found ? need(found) : { engine: id, runtime: true, designer: true };
}

function need(e: EngineState): EngineNeed {
  return { engine: e.id as EngineId, runtime: e.runtime, designer: e.runtime && e.designer };
}

/** The engines and helpers for the signed-in user. Until the bootstrap has loaded, nothing counts as missing. */
export function useEngines() {
  const session = useSession().data;
  return {
    engines: session?.engines,
    isAdministrator: !!session?.isAdministrator,
    engineFor: (nameOrExtension: string | undefined) => engineFor(session, nameOrExtension),
    state: (id: EngineId) => engineState(session, id),
    /** A file whose engine runtime is missing: it can't be run, viewed, scheduled or exported here. */
    missingRuntime: (nameOrExtension: string | undefined) => {
      const n = engineFor(session, nameOrExtension);
      return n && !n.runtime ? n : null;
    },
    /** Whether a file can be edited here as far as engines go (other rules, like permissions, still apply). */
    canEdit: (nameOrExtension: string | undefined) => {
      const n = engineFor(session, nameOrExtension);
      return !n || n.designer;
    },
  };
}

/** The server's answer for a missing engine's address (EngineNotInstalledFilter): the engine, or null. */
export function engineNotInstalled(error: unknown): { engine: EngineId; part: 'runtime' | 'designer' } | null {
  return error instanceof ApiError && error.engine ? error.engine : null;
}
