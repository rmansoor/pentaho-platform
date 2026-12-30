/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { createContext, useContext, useEffect, useMemo, useState, type ReactNode } from 'react';
import { keepPreviousData, useInfiniteQuery, useQuery } from '@tanstack/react-query';
import { httpRepoSource, type RepoSource } from './repo';
import { withoutCsrfLegacyEditors } from './csrf-legacy';
import { useViewSettings } from './view-settings';

const RepoSourceContext = createContext<RepoSource>(httpRepoSource);

export function RepoSourceProvider({ source, children }: { source: RepoSource; children: ReactNode }) {
  return <RepoSourceContext.Provider value={source}>{children}</RepoSourceContext.Provider>;
}

export const repoKeys = {
  all: ['repo'] as const,
  folder: (path: string) => ['repo', 'folder', path] as const,
  trash: ['repo', 'trash'] as const,
  acl: (path: string) => ['repo', 'acl', path] as const,
  flags: (path: string) => ['repo', 'flags', path] as const,
  recipients: ['repo', 'recipients'] as const,
  session: ['session'] as const,
  openers: ['openers'] as const,
  editors: ['editors'] as const,
  schedulable: ['schedulable'] as const,
  canDownload: (path: string) => ['repo', 'can-download', path] as const,
};

export function useRepoSource(): RepoSource {
  return useContext(RepoSourceContext);
}

export function useTrash() {
  const source = useContext(RepoSourceContext);
  return useQuery({ queryKey: repoKeys.trash, queryFn: ({ signal }) => source.listTrash(signal) });
}

/** One folder and its direct children. Shared by the folder tree and the file table. */
export function useFolder(path: string, enabled = true) {
  const source = useContext(RepoSourceContext);
  const { settings } = useViewSettings();
  const showHidden = settings.showHiddenFiles;
  return useQuery({
    // Under repoKeys.folder(path), so invalidating the folder refreshes both variants.
    queryKey: [...repoKeys.folder(path), { showHidden }],
    queryFn: ({ signal }) => source.listFolder(path, signal, { showHidden }),
    enabled,
  });
}

/** A folder's subfolders only, for the folder tree: cheap even when the folder holds thousands of files. */
export function useSubfolders(path: string, enabled = true) {
  const source = useContext(RepoSourceContext);
  const { settings } = useViewSettings();
  const showHidden = settings.showHiddenFiles;
  return useQuery({
    queryKey: [...repoKeys.folder(path), 'subfolders', { showHidden }],
    queryFn: ({ signal }) => source.listSubfolders(path, signal, { showHidden }),
    enabled,
  });
}

/** Children per page in the file table. Mutable so tests can use small pages. */
export const listingConfig = { pageSize: 200 };

/**
 * A folder for the file table: the folder itself, then its children a page at a time (by title).
 * `data.children` holds what has loaded so far; `hasMore` says whether the server has more.
 */
export function useFolderListing(path: string) {
  const source = useContext(RepoSourceContext);
  const { settings } = useViewSettings();
  const showHidden = settings.showHiddenFiles;
  const limit = listingConfig.pageSize;
  const item = useQuery({
    queryKey: [...repoKeys.folder(path), 'item'],
    queryFn: ({ signal }) => source.getItem(path, signal),
  });
  const pages = useInfiniteQuery({
    queryKey: [...repoKeys.folder(path), 'pages', { showHidden, limit }],
    queryFn: ({ pageParam, signal }) => source.listChildrenPage(path, { offset: pageParam, limit, showHidden }, signal),
    initialPageParam: 0,
    getNextPageParam: (last, all) => (last.done ? undefined : all.reduce((n, p) => n + p.items.length, 0)),
  });
  // If the folder changes between pages, an item can arrive twice at a page boundary: keep the first.
  const children = useMemo(() => {
    if (!pages.data) return undefined;
    const seen = new Set<string>();
    return pages.data.pages.flatMap((p) => p.items).filter((i) => !seen.has(i.id) && !!seen.add(i.id));
  }, [pages.data]);
  const error = item.error ?? pages.error;
  return {
    data: item.data && children ? { folder: item.data, children } : undefined,
    isPending: item.isPending || pages.isPending,
    isError: !!error,
    error: error as Error | null,
    isFetching: item.isFetching || pages.isFetching,
    hasMore: pages.hasNextPage,
    loadingMore: pages.isFetchingNextPage,
    loadMore: () => {
      if (pages.hasNextPage && !pages.isFetchingNextPage) void pages.fetchNextPage();
    },
    refetch: () => Promise.all([item.refetch(), pages.refetch()]),
  };
}

export function useAcl(path: string) {
  const source = useContext(RepoSourceContext);
  return useQuery({ queryKey: repoKeys.acl(path), queryFn: ({ signal }) => source.getAcl(path, signal) });
}

export function useFlags(path: string) {
  const source = useContext(RepoSourceContext);
  return useQuery({ queryKey: repoKeys.flags(path), queryFn: ({ signal }) => source.getFlags(path, signal) });
}

/** Characters a name search needs before it asks the server (CWBA-952). */
export const RECIPIENT_SEARCH_MIN = 2;

/** `value`, once it has stayed the same for `ms`. */
export function useDebounced<T>(value: T, ms: number): T {
  const [settled, setSettled] = useState(value);
  useEffect(() => {
    const timer = setTimeout(() => setSettled(value), ms);
    return () => clearTimeout(timer);
  }, [value, ms]);
  return settled;
}

/**
 * Users and roles whose names start with `text`, for a picker (CWBA-952): nobody but those who manage security gets
 * the whole list, so pickers search as the person types.
 */
export function useRecipientSearch(text: string, enabled = true) {
  const source = useContext(RepoSourceContext);
  const q = useDebounced(text.trim(), 250);
  return useQuery({
    queryKey: [...repoKeys.recipients, q],
    queryFn: ({ signal }) => source.searchRecipients(q, signal),
    enabled: enabled && q.length >= RECIPIENT_SEARCH_MIN,
    staleTime: 60_000,
    placeholderData: keepPreviousData,
  });
}

export function useSession() {
  const source = useContext(RepoSourceContext);
  return useQuery({ queryKey: repoKeys.session, queryFn: ({ signal }) => source.getSession(signal), staleTime: Infinity });
}

export function useOpeners() {
  const source = useContext(RepoSourceContext);
  return useQuery({ queryKey: repoKeys.openers, queryFn: ({ signal }) => source.getOpeners(signal), staleTime: Infinity });
}

/** Extension -> EDIT perspective, for the types that have an editor. */
export function useEditors() {
  const source = useContext(RepoSourceContext);
  // CWBA-746: while the server checks for the CSRF token, editors that can't send it have no Edit action.
  const enforced = !!useSession().data?.csrfEnforced;
  return useQuery({
    queryKey: repoKeys.editors,
    queryFn: ({ signal }) => source.getEditors(signal),
    staleTime: Infinity,
    select: enforced ? withoutCsrfLegacyEditors : undefined,
  });
}

/** Whether the user may download `path`; the server decides (download role, admin, own home folder). */
export function useCanDownload(path: string | undefined) {
  const source = useContext(RepoSourceContext);
  return useQuery({
    queryKey: repoKeys.canDownload(path ?? ''),
    queryFn: ({ signal }) => source.canDownload(path!, signal),
    enabled: !!path,
    staleTime: 5 * 60_000,
  });
}

export function useSchedulableExtensions() {
  const source = useContext(RepoSourceContext);
  return useQuery({ queryKey: repoKeys.schedulable, queryFn: ({ signal }) => source.getSchedulableExtensions(signal), staleTime: Infinity });
}
