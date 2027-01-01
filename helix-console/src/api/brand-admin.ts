/* SPDX-FileCopyrightText: 2027 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { API_ROOT, ApiError, getJson, send } from './http';

/*
 * Administration › Branding (CWBA-1489): the brand's draft, publish, revisions, export and import. Contract CWBA-1479
 * (docs/api/brand-v1.openapi.yaml). Every call needs Manage Branding; the server checks it, and the CSRF header that
 * send() adds. The brand.json itself is kept as the server sends it, so fields this page doesn't edit (texts per
 * language, the client kit) survive a save.
 */

/** brand.json (brand-pack-v1.schema.json): schema 1, every other field optional. */
export type BrandJson = { schema: 1 } & Record<string, unknown>;

export interface BrandProblem {
  /** colors.light.fg, logos.mark, zip, signin.claim */
  field: string;
  theme?: 'light' | 'dark' | null;
  rule: string;
  /** In the user's language, from the server. */
  message: string;
  /** For contrast: the two tokens. */
  tokens?: string[];
  ratio?: number;
  required?: number;
  /** For contrast: the nearest base colour that passes. */
  suggestion?: string | null;
}

export interface BrandValidation {
  ok: boolean;
  errors: BrandProblem[];
  warnings: BrandProblem[];
}

export interface BrandDraft {
  /** false: no draft yet; this is a copy of the published brand. */
  draft: boolean;
  brand: BrandJson;
  /** Pack path ("logos/mark.png") → the draft file's address, for the preview. */
  files: Record<string, string>;
  /** The worked-out --hx-* tokens per theme. */
  tokens?: { light?: Record<string, string>; dark?: Record<string, string> };
  validation: BrandValidation;
}

export interface BrandStatus {
  revision: number;
  hash: string;
  isDefault: boolean;
  draft: boolean;
  draftSavedBy?: string | null;
  draftSavedAt?: string | null;
  publishedBy?: string | null;
  publishedAt?: string | null;
  /** The published pack can't be read, so the default is served: UNREADABLE, NEWER_SCHEMA or INVALID. */
  problem?: string | null;
  problemMessage?: string | null;
}

export interface BrandRevision {
  revision: number;
  current: boolean;
  name?: string | null;
  isDefault?: boolean;
  publishedBy?: string;
  publishedAt?: string;
  action?: 'publish' | 'revert' | 'reset' | 'import-publish';
}

export interface BrandImport {
  applied: boolean;
  validation: BrandValidation;
  changes: { field: string; from?: unknown; to?: unknown }[];
}

/** A refusal the server explains (422): the problems, to show beside the fields. */
export class BrandRefused extends Error {
  constructor(readonly validation: BrandValidation) {
    super(validation.errors.map((p) => p.message).join(' ') || 'Refused');
  }
}

export interface BrandAdminSource {
  status(signal?: AbortSignal): Promise<BrandStatus>;
  draft(signal?: AbortSignal): Promise<BrandDraft>;
  saveDraft(brand: BrandJson): Promise<BrandDraft>;
  discardDraft(): Promise<void>;
  /** Uploads one file of the draft (logos/mark.png); the brand.json doesn't change until it is saved. */
  putFile(path: string, file: Blob): Promise<BrandDraft>;
  deleteFile(path: string): Promise<void>;
  publish(expectedRevision: number): Promise<BrandStatus>;
  revisions(signal?: AbortSignal): Promise<BrandRevision[]>;
  revert(revision: number, expectedRevision: number): Promise<BrandStatus>;
  reset(expectedRevision: number): Promise<BrandStatus>;
  importPack(file: Blob, dryRun: boolean): Promise<BrandImport>;
  /** The download address of the published pack, the draft, or an earlier revision. */
  exportUrl(which: 'published' | 'draft' | number): string;
}

const anyJson = { parse: <T>(v: unknown) => v as T };
const json = (body: unknown) => ({
  body: JSON.stringify(body),
  contentType: 'application/json',
  accept: 'application/json',
});

/** The answer as JSON; a 422 is BrandRefused, a 409 stays an ApiError (someone else published), anything else fails. */
async function answer<T>(response: Response): Promise<T> {
  if (response.status === 422) throw new BrandRefused((await response.json()) as BrandValidation);
  if (!response.ok) throw new ApiError(response.status, response.url, `${response.status} ${response.statusText}`.trim());
  return (response.status === 204 ? undefined : await response.json()) as T;
}

const BRAND = '/helix/brand';
/**
 * A draft file's address: the pack path keeps its slashes and each segment is encoded. Tomcat refuses an encoded
 * slash (%2F), so encoding the whole path made every upload fail (CWBA-1489 follow-up; brand-v1.openapi.yaml).
 */
export const draftFilePath = (path: string) => `${BRAND}/draft/files/${path.split('/').map(encodeURIComponent).join('/')}`;
const file = draftFilePath;

export const httpBrandAdminSource: BrandAdminSource = {
  status: (signal) => getJson(`${BRAND}/status`, anyJson, signal) as Promise<BrandStatus>,
  draft: (signal) => getJson(`${BRAND}/draft`, anyJson, signal) as Promise<BrandDraft>,
  saveDraft: async (brand) => answer(await send('PUT', `${BRAND}/draft`, json(brand))),
  discardDraft: async () => answer(await send('DELETE', `${BRAND}/draft`)),
  putFile: async (path, blob) =>
    answer(
      await send('PUT', file(path), {
        body: blob,
        contentType: blob.type || 'application/octet-stream',
        accept: 'application/json',
      }),
    ),
  deleteFile: async (path) => answer(await send('DELETE', file(path))),
  publish: async (expectedRevision) => answer(await send('POST', `${BRAND}/publish`, json({ expectedRevision }))),
  revisions: (signal) => getJson(`${BRAND}/revisions`, anyJson, signal) as Promise<BrandRevision[]>,
  revert: async (revision, expectedRevision) => answer(await send('POST', `${BRAND}/revert`, json({ revision, expectedRevision }))),
  reset: async (expectedRevision) => answer(await send('POST', `${BRAND}/reset`, json({ expectedRevision }))),
  importPack: async (blob, dryRun) => {
    const form = new FormData();
    form.append('file', blob, 'brand-pack.zip');
    return answer(
      await send('POST', `${BRAND}/import?dryRun=${dryRun}`, {
        body: form,
        accept: 'application/json',
      }),
    );
  },
  exportUrl: (which) => `${API_ROOT}${BRAND}/export?${typeof which === 'number' ? `revision=${which}` : `which=${which}`}`,
};

let source: BrandAdminSource = httpBrandAdminSource;
/** Sample data (`npm run dev:mock`) and tests put their own in place of the server. */
export function setBrandAdminSource(next: BrandAdminSource) {
  source = next;
}
export const brandAdminSource = (): BrandAdminSource => source;

export const brandKeys = {
  all: ['brand-admin'] as const,
  status: ['brand-admin', 'status'] as const,
  draft: ['brand-admin', 'draft'] as const,
  revisions: ['brand-admin', 'revisions'] as const,
};

export const useBrandStatus = () =>
  useQuery({
    queryKey: brandKeys.status,
    queryFn: ({ signal }) => source.status(signal),
  });
export const useBrandDraft = () =>
  useQuery({
    queryKey: brandKeys.draft,
    queryFn: ({ signal }) => source.draft(signal),
    staleTime: Infinity,
  });
export const useBrandRevisions = (enabled: boolean) =>
  useQuery({
    queryKey: brandKeys.revisions,
    queryFn: ({ signal }) => source.revisions(signal),
    enabled,
  });

/** A change to the brand: afterwards the status, draft and revisions are read again. */
export function useBrandChange<V, R>(fn: (source: BrandAdminSource, vars: V) => Promise<R>) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: (vars: V) => fn(source, vars),
    onSuccess: (result) => {
      // a draft the server answers is the draft now: no need to read it again
      if (result && typeof result === 'object' && 'brand' in result && 'validation' in result) queryClient.setQueryData(brandKeys.draft, result);
    },
    onSettled: () => queryClient.invalidateQueries({ queryKey: brandKeys.all }),
  });
}
