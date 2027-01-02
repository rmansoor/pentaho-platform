/* SPDX-FileCopyrightText: 2027 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { ArrowDown, ArrowUp, Trash2 } from 'lucide-react';
import { Button, Checkbox, IconButton, Input } from '@helix/ui';
import { t } from '../../../i18n';
import { DEFAULT_SECTIONS, HOME_SECTIONS, type HomeSection } from '../../home/homeSections';
import { getPath } from './brand-form';
import type { BrandJson } from '../../../api/brand-admin';

/*
 * CWBA-1497 (BR-19): the home page for everyone, in Branding › Layout: which sections show and in what order
 * (layout.homeSections), and the links card (layout.homeLinksTitle, layout.homeLinks). Sections for one role are
 * set in that role's rule (layout.roles[].homeSections), which the role rules editor will edit; until then, in
 * brand.json (Export, edit, Import). The home page still leaves out what a user may not use.
 */

const MAX_LINKS = 8;
interface Link {
  id: string;
  label: string;
  url: string;
}

const same = (a: readonly string[], b: readonly string[]) => a.length === b.length && a.every((x, i) => x === b[i]);

export function HomeLayoutEditor({
  brand,
  change,
  fieldError,
}: {
  brand: BrandJson;
  change: (path: string, value: unknown) => void;
  fieldError: (path: string) => string | undefined;
}) {
  const saved = getPath(brand, 'layout.homeSections');
  const shown: HomeSection[] = Array.isArray(saved)
    ? [...new Set(saved.filter((s): s is HomeSection => (HOME_SECTIONS as readonly unknown[]).includes(s)))]
    : DEFAULT_SECTIONS;
  // the ticked ones in their order, then the others in the usual order
  const rows = [...shown, ...HOME_SECTIONS.filter((s) => !shown.includes(s))];
  const setShown = (next: HomeSection[]) => change('layout.homeSections', same(next, DEFAULT_SECTIONS) ? undefined : next);
  const move = (id: HomeSection, by: -1 | 1) => {
    const i = shown.indexOf(id);
    const j = i + by;
    if (i < 0 || j < 0 || j >= shown.length) return;
    const next = shown.filter((s) => s !== id);
    next.splice(j, 0, id);
    setShown(next);
  };

  const links: Link[] = (Array.isArray(getPath(brand, 'layout.homeLinks')) ? (getPath(brand, 'layout.homeLinks') as Link[]) : []).map((l) => ({
    id: String(l?.id ?? ''),
    label: String(l?.label ?? ''),
    url: String(l?.url ?? ''),
  }));
  const setLinks = (next: Link[]) => change('layout.homeLinks', next.length ? next : undefined);
  const freeId = () => {
    for (let n = 1; ; n++) if (!links.some((l) => l.id === `link${n}`)) return `link${n}`;
  };
  const title = (getPath(brand, 'layout.homeLinksTitle') as string | undefined) ?? '';
  const sectionsError = fieldError('layout.homeSections');
  const linksError = fieldError('layout.homeLinks');

  return (
    <div className="flex flex-col gap-4">
      <div className="flex flex-col gap-2">
        <h3 id="branding-home-sections" className="m-0 text-[14px] font-semibold">
          {t('branding.layout.homeSections')}
        </h3>
        <p className="m-0 text-[12.5px] text-fg-muted">{t('branding.layout.homeSectionsHint')}</p>
        <ul aria-labelledby="branding-home-sections" className="m-0 flex list-none flex-col gap-1 p-0">
          {rows.map((id) => {
            const name = t(`branding.layout.sectionNames.${id}`);
            const on = shown.includes(id);
            const at = shown.indexOf(id);
            return (
              <li key={id} className="flex items-center gap-2">
                <Checkbox
                  checked={on}
                  onChange={(tick) => setShown(tick ? [...shown, id] : shown.filter((s) => s !== id))}
                  label={name}
                  className="min-w-0 flex-1"
                />
                <IconButton size="sm" variant="ghost" aria-label={t('branding.layout.moveUp', { name })} disabled={!on || at === 0} onClick={() => move(id, -1)}>
                  <ArrowUp size={15} aria-hidden="true" />
                </IconButton>
                <IconButton
                  size="sm"
                  variant="ghost"
                  aria-label={t('branding.layout.moveDown', { name })}
                  disabled={!on || at === shown.length - 1}
                  onClick={() => move(id, 1)}
                >
                  <ArrowDown size={15} aria-hidden="true" />
                </IconButton>
              </li>
            );
          })}
        </ul>
        {sectionsError && <p className="m-0 text-[12.5px] text-danger-fg">{sectionsError}</p>}
        <div className="flex flex-wrap items-center gap-3">
          <Button size="sm" variant="secondary" disabled={!Array.isArray(saved)} onClick={() => change('layout.homeSections', undefined)}>
            {t('branding.layout.usualSections')}
          </Button>
          <span className="text-[12.5px] text-fg-muted">{t('branding.layout.rolesHint')}</span>
        </div>
      </div>

      <div className="flex flex-col gap-2">
        <h3 className="m-0 text-[14px] font-semibold">{t('branding.layout.linksCard')}</h3>
        <p className="m-0 text-[12.5px] text-fg-muted">{t('branding.layout.linksHint')}</p>
        <Input
          aria-label={t('branding.layout.linksTitle')}
          placeholder={t('branding.layout.linksTitlePlaceholder')}
          maxLength={40}
          value={title}
          onChange={(e) => change('layout.homeLinksTitle', e.target.value || undefined)}
        />
        {links.map((l, i) => {
          const n = i + 1;
          const set = (p: Partial<Link>) => setLinks(links.map((x, k) => (k === i ? { ...x, ...p } : x)));
          const error = fieldError(`layout.homeLinks.${i}.url`) ?? fieldError(`layout.homeLinks.${i}.label`);
          return (
            <div key={l.id || i} className="flex flex-col gap-1">
              <div className="grid items-center gap-2 @lg:grid-cols-[1fr_2fr_auto]">
                <Input aria-label={t('branding.layout.linkText', { n })} maxLength={40} value={l.label} onChange={(e) => set({ label: e.target.value })} />
                <Input
                  aria-label={t('branding.layout.linkUrl', { n })}
                  type="url"
                  maxLength={2048}
                  value={l.url}
                  aria-invalid={error ? true : undefined}
                  onChange={(e) => set({ url: e.target.value.trim() })}
                />
                <IconButton size="sm" variant="ghost" aria-label={t('branding.layout.removeLink', { n })} onClick={() => setLinks(links.filter((_, k) => k !== i))}>
                  <Trash2 size={15} aria-hidden="true" />
                </IconButton>
              </div>
              {error && <p className="m-0 text-[12.5px] text-danger-fg">{error}</p>}
            </div>
          );
        })}
        {linksError && <p className="m-0 text-[12.5px] text-danger-fg">{linksError}</p>}
        <div>
          <Button size="sm" variant="secondary" disabled={links.length >= MAX_LINKS} onClick={() => setLinks([...links, { id: freeId(), label: '', url: '' }])}>
            {t('branding.layout.addLink')}
          </Button>
        </div>
      </div>
    </div>
  );
}
