/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useId, useMemo, useState, type KeyboardEvent } from 'react';
import { Lock, Search } from 'lucide-react';
import { cn } from '@helix/ui';
import { GROUPS, findSettings, groupLabel, type AdminPageEntry, type Match, type PageId } from './admin-pages';
import { t } from '../../i18n';

/**
 * CWBA-786: Administration's pages, grouped. From 1024 px a side list; below, a page picker above the content. Find a
 * setting searches the names of the pages and cards listed, so it shows nothing the caller can't open.
 */
export function AdminNav({
  pages,
  current,
  attention,
  locked = [],
  onOpen,
}: {
  pages: AdminPageEntry[];
  current: PageId;
  /** Pages that need attention (a serious scheduler-cluster warning). */
  attention: PageId[];
  /** CWBA-1231: pages that need a permission the user lacks; still listed, with a lock. */
  locked?: PageId[];
  onOpen: (page: PageId, card?: string) => void;
}) {
  const pickId = useId();
  return (
    <>
      {/* narrow: the page picker and the search above the page */}
      <div className="flex flex-wrap items-center gap-3 lg:hidden">
        <label htmlFor={pickId} className="sr-only">
          {t('admin.pages.pick')}
        </label>
        <select
          id={pickId}
          value={current}
          onChange={(e) => onOpen(e.target.value as PageId)}
          className="h-10 min-w-[260px] rounded-control border border-border-strong bg-surface px-3 text-[14.5px] font-semibold text-fg"
        >
          {GROUPS.map((g) => {
            const inGroup = pages.filter((p) => p.group === g);
            return inGroup.length ? (
              <optgroup key={g} label={groupLabel(g)}>
                {inGroup.map((p) => (
                  <option key={p.id} value={p.id}>
                    {attention.includes(p.id)
                      ? `${p.label} (${t('admin.pages.attention')})`
                      : locked.includes(p.id)
                        ? `${p.label} (${t('admin.locked.navLabel')})`
                        : p.label}
                  </option>
                ))}
              </optgroup>
            ) : null;
          })}
        </select>
        <div className="w-[280px] max-w-full">
          <FindSetting pages={pages} onOpen={onOpen} />
        </div>
      </div>

      {/* wide: the side list */}
      <nav aria-label={t('admin.pages.nav')} className="w-[230px] shrink-0 max-lg:hidden">
        <FindSetting pages={pages} onOpen={onOpen} />
        {GROUPS.map((g) => {
          const inGroup = pages.filter((p) => p.group === g);
          if (!inGroup.length) return null;
          return (
            <div key={g} className="mt-3">
              <h2 className="m-0 px-2.5 pb-1 pt-2 text-[12px] font-bold uppercase tracking-[0.06em] text-fg-muted">{groupLabel(g)}</h2>
              <ul className="m-0 flex list-none flex-col gap-0.5 p-0">
                {inGroup.map((p) => (
                  <li key={p.id}>
                    <button
                      type="button"
                      aria-current={p.id === current ? 'page' : undefined}
                      onClick={() => onOpen(p.id)}
                      className={cn(
                        'flex w-full items-center gap-2 rounded-control px-2.5 py-1.5 text-left text-[14px]',
                        p.id === current ? 'bg-accent-soft font-semibold text-accent' : 'text-fg hover:bg-bg',
                      )}
                    >
                      <span className="min-w-0 flex-1 truncate">{p.label}</span>
                      {locked.includes(p.id) && (
                        <Lock size={13} className="shrink-0 text-fg-muted" role="img" aria-label={t('admin.locked.navLabel')} />
                      )}
                      {attention.includes(p.id) && (
                        <span className="h-2 w-2 shrink-0 rounded-full bg-danger-fg" role="img" aria-label={t('admin.pages.attention')} />
                      )}
                    </button>
                  </li>
                ))}
              </ul>
            </div>
          );
        })}
      </nav>
    </>
  );
}

/** Find a setting: a box with a list of the pages and cards whose names match; Enter or a click opens one. */
function FindSetting({ pages, onOpen }: { pages: AdminPageEntry[]; onOpen: (page: PageId, card?: string) => void }) {
  const [query, setQuery] = useState('');
  const [active, setActive] = useState(0);
  const listId = useId();
  const matches = useMemo(() => findSettings(pages, query), [pages, query]);
  const open = (m: Match) => {
    setQuery('');
    setActive(0);
    onOpen(m.page.id, m.card);
  };
  const onKey = (e: KeyboardEvent<HTMLInputElement>) => {
    if (e.key === 'ArrowDown' && matches.length) {
      e.preventDefault();
      setActive((a) => (a + 1) % matches.length);
    } else if (e.key === 'ArrowUp' && matches.length) {
      e.preventDefault();
      setActive((a) => (a - 1 + matches.length) % matches.length);
    } else if (e.key === 'Enter' && matches[active]) {
      e.preventDefault();
      open(matches[active]);
    } else if (e.key === 'Escape') {
      setQuery('');
    }
  };
  const showing = query.trim() !== '';
  const optionId = (i: number) => `${listId}-${i}`;
  return (
    <div className="relative">
      <div className="flex h-10 items-center gap-2 rounded-control border border-border-strong bg-surface px-2.5">
        <Search size={15} aria-hidden="true" className="shrink-0 text-fg-muted" />
        <input
          type="search"
          role="combobox"
          aria-label={t('admin.pages.find')}
          aria-expanded={showing}
          aria-controls={listId}
          aria-autocomplete="list"
          aria-activedescendant={showing && matches[active] ? optionId(active) : undefined}
          placeholder={t('admin.pages.find')}
          value={query}
          onChange={(e) => {
            setQuery(e.target.value);
            setActive(0);
          }}
          onKeyDown={onKey}
          className="min-w-0 flex-1 bg-transparent text-[13.5px] text-fg outline-none"
        />
      </div>
      {showing && (
        <ul
          id={listId}
          role="listbox"
          aria-label={t('admin.pages.found')}
          className="absolute inset-x-0 top-11 z-20 m-0 flex list-none flex-col gap-0.5 rounded-card border border-border-strong bg-surface p-1.5 shadow-lg"
        >
          {matches.length === 0 ? (
            <li role="presentation" className="px-2.5 py-2 text-[13px] text-fg-muted">
              {t('admin.pages.noMatch', { query: query.trim() })}
            </li>
          ) : (
            matches.map((m, i) => (
              <li
                key={`${m.page.id}:${m.card ?? ''}`}
                id={optionId(i)}
                role="option"
                aria-selected={i === active}
                onMouseDown={(e) => e.preventDefault()}
                onClick={() => open(m)}
                onMouseEnter={() => setActive(i)}
                className={cn('cursor-pointer rounded-control px-2.5 py-1.5', i === active && 'bg-accent-soft')}
              >
                <span className="block text-[13.5px] font-semibold text-fg">{m.card ?? m.page.label}</span>
                <span className="block text-[12px] text-fg-muted">
                  {m.card ? `${groupLabel(m.page.group)} › ${m.page.label}` : groupLabel(m.page.group)}
                </span>
              </li>
            ))
          )}
        </ul>
      )}
    </div>
  );
}
