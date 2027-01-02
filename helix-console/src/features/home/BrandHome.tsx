/* SPDX-FileCopyrightText: 2027 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { Fragment, useMemo, type ReactNode } from 'react';
import { ExternalLink, Megaphone } from 'lucide-react';
import { Card } from '@helix/ui';
import { t } from '../../i18n';
import { homeLayout, type HomeLayout, type HomeLink, type SafeLink } from './homeLayout';
import type { BrandLayout } from '../../api/bootstrap';
import type { HomeSection } from './homeSections';

/*
 * CWBA-1497 (BR-19): the brand's parts of Home (the banner and the links card) and the checks of the brand's layout.
 * HomePage loads this module only for a user whose brand has a layout, so today's home page adds nothing to the
 * first download. Every text is shown as text, never as HTML; links are already checked (homeLayout.ts).
 */

/** The sections that are cards: next to each other they share one two-column grid, as on today's Home. */
const CARD_SECTIONS = new Set<HomeSection>(['favorites', 'recent', 'output', 'links']);

/** The banner and Home's sections as the brand arranges them (HomePage loads this with React.lazy). */
export default function BrandHome({ layout, nodes }: { layout: BrandLayout; nodes: Record<Exclude<HomeSection, 'links'>, ReactNode> }) {
  const l = useMemo(() => homeLayout(layout), [layout]);
  const links = l.links.length > 0 && <LinksCard title={l.linksTitle ?? t('branding.home.links')} links={l.links} />;
  return (
    <>
      {l.banner && <Banner banner={l.banner} />}
      <Sections sections={l.sections} nodes={{ ...nodes, links }} />
    </>
  );
}

/**
 * Home's sections in the brand's order. `nodes` are Home's own parts, empty where the user may not use one; a short
 * line says where to go when none is left.
 */
export function Sections({ sections, nodes }: { sections: HomeSection[]; nodes: Record<HomeSection, ReactNode> }) {
  const blocks: ReactNode[] = [];
  let cards: ReactNode[] = [];
  const flush = () => {
    if (cards.length) blocks.push(<div key={`cards-${blocks.length}`} className="grid gap-5 lg:grid-cols-2">{cards}</div>);
    cards = [];
  };
  for (const id of sections) {
    const node = nodes[id];
    if (!node) continue;
    if (CARD_SECTIONS.has(id)) cards.push(<Fragment key={id}>{node}</Fragment>);
    else {
      flush();
      blocks.push(<Fragment key={id}>{node}</Fragment>);
    }
  }
  flush();
  return blocks.length ? <>{blocks}</> : <p className="m-0 text-fg-muted">{t('branding.home.nothingHere')}</p>;
}

/** The brand's banner under the title, with its optional link. */
export function Banner({ banner }: { banner: NonNullable<HomeLayout['banner']> }) {
  return (
    <aside aria-label={t('branding.home.announcement')} className="flex flex-wrap items-center gap-x-3 gap-y-1 rounded-card bg-accent-soft px-4 py-3 text-fg">
      <Megaphone size={17} aria-hidden="true" className="shrink-0 text-accent" />
      <span className="min-w-0 flex-1 [overflow-wrap:anywhere]">{banner.text}</span>
      {banner.link && (
        <BrandLink link={banner.link} className="font-semibold text-accent">
          {banner.link.text}
        </BrandLink>
      )}
    </aside>
  );
}

/** A link of the brand's (already checked): another site opens in a new tab, without an opener or referrer. */
function BrandLink({ link, className, children }: { link: SafeLink; className?: string; children: ReactNode }) {
  return link.external ? (
    <a href={link.url} target="_blank" rel="noopener noreferrer" className={className}>
      {children}
      <span className="sr-only"> ({t('branding.home.newTab')})</span>
    </a>
  ) : (
    <a href={link.url} className={className}>
      {children}
    </a>
  );
}

/** The brand's links card. */
export function LinksCard({ title, links }: { title: string; links: HomeLink[] }) {
  return (
    <Card className="flex flex-col overflow-hidden">
      <h2 id="home-links" className="m-0 flex items-center gap-2 border-b border-divider px-[18px] py-3.5 text-[15px] font-bold">
        <span className="text-fg-muted">
          <ExternalLink size={16} aria-hidden="true" />
        </span>
        {title}
      </h2>
      <ul aria-labelledby="home-links" className="m-0 list-none p-0">
        {links.map((l) => (
          <li key={l.id} className="border-t border-divider px-[18px] py-2 first:border-t-0">
            <BrandLink link={l} className="flex items-center gap-2 rounded-[8px] py-1 font-semibold text-fg no-underline hover:text-accent">
              <span className="min-w-0 flex-1 truncate">{l.label}</span>
              {l.external && <ExternalLink size={14} aria-hidden="true" className="shrink-0 text-fg-muted" />}
            </BrandLink>
          </li>
        ))}
      </ul>
    </Card>
  );
}
