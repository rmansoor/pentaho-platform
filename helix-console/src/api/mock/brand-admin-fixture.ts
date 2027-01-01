/* SPDX-FileCopyrightText: 2027 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { ApiError } from '../http';
import { contrastRatio, luminance } from '../../features/admin/branding/brand-form';
import {
  BrandRefused,
  setBrandAdminSource,
  type BrandAdminSource,
  type BrandDraft,
  type BrandJson,
  type BrandProblem,
  type BrandRevision,
  type BrandStatus,
} from '../brand-admin';

/*
 * The brand API of CWBA-1479 in memory, for sample data and tests: a published brand with revisions, a draft, files.
 * Tokens are only the base colours (the server works out the rest); contrast is checked for text on page and cards,
 * as the server does, with the nearest passing colour suggested.
 */

const HELIX_TOKENS = {
  light: {
    '--hx-accent': '#3451d1',
    '--hx-accent-ink': '#ffffff',
    '--hx-rail-bg': '#1c2150',
    '--hx-rail-fg': '#c3c9f2',
    '--hx-rail-fg-strong': '#ffffff',
    '--hx-rail-active-bg': '#3451d1',
    '--hx-bg': '#f7f8fc',
    '--hx-surface': '#ffffff',
    '--hx-fg': '#1a1d3a',
    '--hx-fg-muted': '#5b6183',
    '--hx-border': '#e1e4ef',
    '--hx-focus': '#3451d1',
    '--hx-highlight': '#d9542f',
  },
  dark: {
    '--hx-accent': '#7c93ff',
    '--hx-accent-ink': '#0b0e26',
    '--hx-rail-bg': '#0b0e26',
    '--hx-rail-fg': '#c3c9f2',
    '--hx-rail-fg-strong': '#ffffff',
    '--hx-rail-active-bg': '#3451d1',
    '--hx-bg': '#0f1230',
    '--hx-surface': '#171b3d',
    '--hx-fg': '#e6e8f7',
    '--hx-fg-muted': '#a3a8c8',
    '--hx-border': '#2a2f5c',
    '--hx-focus': '#7c93ff',
    '--hx-highlight': '#d9542f',
  },
};
const BASE: Record<string, string[]> = {
  accent: ['--hx-accent', '--hx-focus', '--hx-rail-active-bg'],
  rail: ['--hx-rail-bg'],
  bg: ['--hx-bg'],
  surface: ['--hx-surface'],
  fg: ['--hx-fg'],
  border: ['--hx-border'],
  highlight: ['--hx-highlight'],
};

const lum = (hex: string) => luminance(hex) ?? 0;
const ratio = (a: string, b: string) => contrastRatio(a, b) ?? 1;

function tokensOf(brand: BrandJson): NonNullable<BrandDraft['tokens']> {
  const colors = (brand.colors ?? {}) as Record<string, Record<string, string> | undefined>;
  const theme = (name: 'light' | 'dark') => {
    const out: Record<string, string> = { ...HELIX_TOKENS[name] };
    // dark without colours is worked out from light, as on the server
    const own = colors[name] ?? (name === 'dark' ? colors.light : undefined);
    for (const [base, tokens] of Object.entries(BASE)) if (own?.[base]) for (const token of tokens) out[token] = own[base]!;
    return out;
  };
  return { light: theme('light'), dark: theme('dark') };
}

function validate(brand: BrandJson) {
  const tokens = tokensOf(brand);
  const errors: BrandProblem[] = [];
  for (const theme of ['light', 'dark'] as const) {
    const t = tokens[theme]!;
    for (const [bg, field] of [
      ['--hx-bg', 'bg'],
      ['--hx-surface', 'surface'],
    ] as const) {
      const r = ratio(t['--hx-fg']!, t[bg]!);
      if (r < 4.5) {
        const dark = lum(t[bg]!) > 0.18;
        errors.push({
          field: `colors.${theme}.fg`,
          theme,
          rule: 'CONTRAST_TEXT',
          message: `Text on ${field} is ${r.toFixed(1)}:1; it needs 4.5:1.`,
          tokens: ['--hx-fg', bg],
          ratio: Math.round(r * 10) / 10,
          required: 4.5,
          suggestion: dark ? '#1a1d3a' : '#e6e8f7',
        });
      }
    }
  }
  return { ok: errors.length === 0, errors, warnings: [] };
}

const SAMPLE_PUBLISHED: BrandJson = {
  schema: 1,
  id: 'acme-analytics',
  name: 'Acme Analytics',
  shortName: 'Acme',
  colors: {
    light: { accent: '#0b6e4f', rail: '#0d2b24' },
    dark: { accent: '#4fc79b', rail: '#07140f' },
  },
  signin: {
    claim: 'Welcome to Acme Analytics',
    notice: 'Authorised users only.',
  },
};

export interface FixtureBrandAdmin extends BrandAdminSource {
  /** What the fixture holds, for tests. */
  state: {
    published: BrandJson;
    revision: number;
    draft: BrandJson | null;
    files: Record<string, string>;
    history: BrandRevision[];
    calls: string[];
  };
}

/** `published`: the brand to start with (the Helix default when null). */
export function createFixtureBrandAdminSource(published: BrandJson | null = SAMPLE_PUBLISHED): FixtureBrandAdmin {
  const at = '2026-12-30T10:00:00Z';
  const state: FixtureBrandAdmin['state'] = {
    published: published ?? { schema: 1 },
    revision: published ? 3 : 0,
    draft: null,
    files: {},
    history: published
      ? [
          {
            revision: 3,
            current: true,
            name: String(published.name ?? ''),
            isDefault: false,
            publishedBy: 'admin',
            publishedAt: at,
            action: 'publish',
          },
          {
            revision: 2,
            current: false,
            name: 'Acme',
            isDefault: false,
            publishedBy: 'admin',
            publishedAt: '2026-12-20T09:00:00Z',
            action: 'publish',
          },
          {
            revision: 1,
            current: false,
            name: null,
            isDefault: true,
            publishedBy: 'admin',
            publishedAt: '2026-12-10T09:00:00Z',
            action: 'reset',
          },
        ]
      : [],
    calls: [],
  };
  const copy = (b: BrandJson) => structuredClone(b);
  const draftOf = (): BrandDraft => {
    const brand = copy(state.draft ?? state.published);
    return {
      draft: !!state.draft,
      brand,
      files: { ...state.files },
      tokens: tokensOf(brand),
      validation: validate(brand),
    };
  };
  const status = (): BrandStatus => ({
    revision: state.revision,
    hash: `h${state.revision}`,
    isDefault: !state.published.name,
    draft: !!state.draft,
    draftSavedBy: state.draft ? 'admin' : null,
    draftSavedAt: state.draft ? '2027-01-01T09:30:00Z' : null,
    publishedBy: 'admin',
    publishedAt: at,
    problem: null,
  });
  const guard = (expected: number) => {
    if (expected !== state.revision) throw new ApiError(409, '/pentaho/api/helix/brand/publish', '409 Conflict');
  };
  const publishAs = (brand: BrandJson, action: BrandRevision['action']) => {
    state.history = [
      {
        revision: state.revision + 1,
        current: true,
        name: (brand.name as string | undefined) ?? null,
        isDefault: !brand.name,
        publishedBy: 'admin',
        publishedAt: '2027-01-01T10:00:00Z',
        action,
      },
      ...state.history.map((r) => ({ ...r, current: false })),
    ].slice(0, 11);
    state.published = copy(brand);
    state.revision += 1;
    return status();
  };
  return {
    state,
    status: async () => status(),
    draft: async () => draftOf(),
    saveDraft: async (brand) => {
      state.calls.push('saveDraft');
      state.draft = copy(brand);
      return draftOf();
    },
    discardDraft: async () => {
      state.calls.push('discardDraft');
      state.draft = null;
    },
    putFile: async (path, blob) => {
      state.calls.push(`putFile ${path}`);
      if (blob.size > 512 * 1024)
        throw new BrandRefused({
          ok: false,
          errors: [
            {
              field: path,
              rule: 'IMAGE_SIZE',
              message: 'The image is larger than 512 KB.',
            },
          ],
          warnings: [],
        });
      state.files[path] = typeof URL.createObjectURL === 'function' ? URL.createObjectURL(blob) : `blob:${path}`;
      state.draft ??= copy(state.published);
      return draftOf();
    },
    deleteFile: async (path) => {
      state.calls.push(`deleteFile ${path}`);
      delete state.files[path];
    },
    publish: async (expected) => {
      state.calls.push('publish');
      guard(expected);
      const brand = state.draft ?? state.published;
      const v = validate(brand);
      if (!v.ok) throw new BrandRefused(v);
      state.draft = null;
      return publishAs(brand, 'publish');
    },
    revisions: async () => state.history,
    revert: async (revision, expected) => {
      state.calls.push(`revert ${revision}`);
      guard(expected);
      const r = state.history.find((h) => h.revision === revision);
      return publishAs(r?.isDefault ? { schema: 1 } : { ...state.published, name: r?.name ?? undefined }, 'revert');
    },
    reset: async (expected) => {
      state.calls.push('reset');
      guard(expected);
      return publishAs({ schema: 1 }, 'reset');
    },
    importPack: async (blob, dryRun) => {
      state.calls.push(`import dryRun=${dryRun}`);
      const text = await blob.text().catch(() => '');
      if (!text.startsWith('PK'))
        throw new BrandRefused({
          ok: false,
          errors: [
            {
              field: 'zip',
              rule: 'ZIP_PATH',
              message: 'This is not a brand pack (.zip).',
            },
          ],
          warnings: [],
        });
      const next: BrandJson = {
        ...copy(state.draft ?? state.published),
        name: 'Lakeside Health Insights',
        shortName: 'Lakeside',
      };
      const before = state.draft ?? state.published;
      if (!dryRun) state.draft = next;
      return {
        applied: !dryRun,
        validation: validate(next),
        changes: [
          {
            field: 'name',
            from: before.name ?? null,
            to: 'Lakeside Health Insights',
          },
          {
            field: 'shortName',
            from: before.shortName ?? null,
            to: 'Lakeside',
          },
        ],
      };
    },
    exportUrl: (which) => `/pentaho/api/helix/brand/export?${typeof which === 'number' ? `revision=${which}` : `which=${which}`}`,
  };
}

/** Sample data (`npm run dev:mock`): Administration › Branding works on the fixture. */
export function installFixtureBrandAdmin() {
  setBrandAdminSource(createFixtureBrandAdminSource());
}
