/* SPDX-FileCopyrightText: 2027 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useState, type CSSProperties, type ReactNode } from 'react';
import { Search } from 'lucide-react';
import { cn, HelixMark } from '@helix/ui';
import type { BrandDraft, BrandJson } from '../../../api/brand-admin';
import { COLOR_NAMES, COLOR_TOKENS, getPath, isHex, isLight } from './brand-form';
import { currentLocale, DEFAULT_PRODUCT, t, type MessageKey } from '../../../i18n';

/** The rail in the preview: three areas, Files current; the shell's own names (icons would pull the rail's chunk in). */
const PREVIEW_AREAS: readonly MessageKey[] = ['shell.nav.home', 'shell.nav.files', 'shell.nav.schedules'];

type View = 'console' | 'signin' | 'email' | 'pdf';
type Theme = 'light' | 'dark';

/** The tokens for one theme: the saved draft's, then the colours typed since (their direct tokens only). */
export function previewTokens(draft: BrandDraft | undefined, brand: BrandJson, theme: Theme): Record<string, string> {
  const out: Record<string, string> = { ...(draft?.tokens?.[theme] ?? {}) };
  const own = (getPath(brand, `colors.${theme}`) ?? (theme === 'dark' ? getPath(brand, 'colors.light') : undefined)) as Record<string, unknown> | undefined;
  for (const name of COLOR_NAMES) if (isHex(own?.[name])) for (const token of COLOR_TOKENS[name]) out[token] = own[name] as string;
  return out;
}

function Segmented<T extends string>({ label, value, options, onChange }: { label: string; value: T; options: [T, string][]; onChange: (v: T) => void }) {
  return (
    <div role="radiogroup" aria-label={label} className="inline-flex rounded-control border border-border bg-bg p-0.5">
      {options.map(([id, text]) => (
        <button
          key={id}
          type="button"
          role="radio"
          aria-checked={value === id}
          onClick={() => onChange(id)}
          className={cn('rounded-[6px] px-2.5 py-1 text-[13px]', value === id ? 'bg-surface font-semibold text-fg shadow-card' : 'text-fg-muted hover:text-fg')}
        >
          {text}
        </button>
      ))}
    </div>
  );
}

/**
 * The live preview (CWBA-1489): a small console, the sign-in page, an e-mail and a PDF header, in light or dark, made
 * from the draft and the changes not saved yet. Only a picture: nothing in it can be focused or used.
 */
export function BrandPreview({ draft, brand }: { draft: BrandDraft | undefined; brand: BrandJson }) {
  const [view, setView] = useState<View>('console');
  const [theme, setTheme] = useState<Theme>('light');
  const text = (path: string) => (getPath(brand, path) as string | undefined) || undefined;
  const file = (path: string) => {
    const p = getPath(brand, path);
    return typeof p === 'string' ? draft?.files[p] : undefined;
  };
  const name = text('name') ?? DEFAULT_PRODUCT;
  const day = new Intl.DateTimeFormat(currentLocale(), {
    month: 'short',
    day: 'numeric',
  });
  const shortName = text('shortName') ?? name;
  const tokens = previewTokens(draft, brand, theme);
  const font = getPath(brand, 'fonts.sans');
  const style = {
    ...tokens,
    fontFamily: typeof font === 'string' ? font : undefined,
  } as CSSProperties;
  const railLight = isLight(tokens['--hx-rail-bg']);
  const wordmark = file(railLight ? 'logos.wordmarkLight' : 'logos.wordmarkDark');
  const mark = file('logos.mark');
  const markImage = (size: string) => (mark ? <img src={mark} alt="" className={cn(size, 'rounded-control object-contain')} /> : <HelixMark size={24} />);

  const topNav = getPath(brand, 'layout.navPosition') === 'top';
  let body: ReactNode;
  if (view === 'console' && topNav) {
    body = (
      <div data-nav="top" className="flex h-[300px] flex-col text-[12px]">
        <div className="flex h-10 shrink-0 items-center gap-3 bg-rail px-3 text-rail-fg">
          <span className="flex items-center gap-1.5 text-rail-fg-strong">
            {wordmark ? (
              <img src={wordmark} alt="" className="h-5 w-auto max-w-[96px] object-contain object-left" />
            ) : (
              <>
                {markImage('size-5')}
                <span className="truncate text-[13px] font-extrabold">{shortName}</span>
              </>
            )}
          </span>
          {PREVIEW_AREAS.map((label) => (
            <span key={label} className={cn('rounded-control px-2 py-1', label === 'shell.nav.files' && 'bg-rail-active font-semibold text-rail-fg-strong')}>
              {t(label)}
            </span>
          ))}
          <span className="flex-1" />
          <Search size={12} aria-hidden />
          <span className="grid size-5 place-items-center rounded-full bg-rail-active text-[9px] font-bold text-rail-fg-strong" aria-hidden>
            A
          </span>
        </div>
        <div className="flex min-w-0 flex-1 flex-col gap-2.5 bg-bg p-3 text-fg">
          <div className="flex items-center justify-end">
            <span className="rounded-control bg-accent px-2.5 py-1.5 font-semibold text-accent-ink">{t('branding.preview.new')}</span>
          </div>
          <div className="flex flex-col gap-2 rounded-card border border-border bg-surface p-3">
            <div className="flex items-center justify-between">
              <span className="text-[14px] font-bold">{t('branding.preview.card')}</span>
              <span className="rounded-control border-2 border-focus px-2 py-1 text-accent">{t('branding.preview.open')}</span>
            </div>
            <span className="h-1.5 w-1/3 rounded-full bg-highlight" />
          </div>
        </div>
      </div>
    );
  } else if (view === 'console') {
    body = (
      <div data-nav="side" className="flex h-[300px] text-[12px]">
        <div className="flex w-[132px] shrink-0 flex-col gap-1 bg-rail p-2.5 text-rail-fg">
          <div className="flex h-8 items-center gap-1.5 pb-2 text-rail-fg-strong">
            {wordmark ? (
              <img src={wordmark} alt="" className="h-6 w-auto max-w-full object-contain object-left" />
            ) : (
              <>
                {markImage('size-6')}
                <span className="truncate text-[14px] font-extrabold">{shortName}</span>
              </>
            )}
          </div>
          {PREVIEW_AREAS.map((label) => (
            <span
              key={label}
              className={cn('flex items-center gap-1.5 rounded-control px-2 py-1.5', label === 'shell.nav.files' && 'bg-rail-active font-semibold text-rail-fg-strong')}
            >
              <span className="size-2.5 shrink-0 rounded-[3px] border-[1.5px] border-current" aria-hidden />
              {t(label)}
            </span>
          ))}
        </div>
        <div className="flex min-w-0 flex-1 flex-col gap-2.5 bg-bg p-3 text-fg">
          <div className="flex items-center justify-end gap-2">
            <span className="flex h-7 flex-1 items-center gap-1.5 rounded-control border border-border bg-surface px-2 text-fg-muted">
              <Search size={12} aria-hidden />
              {t('branding.preview.search')}
            </span>
            <span className="rounded-control bg-accent px-2.5 py-1.5 font-semibold text-accent-ink">{t('branding.preview.new')}</span>
          </div>
          <div className="flex flex-col gap-2 rounded-card border border-border bg-surface p-3">
            <div className="flex items-center justify-between">
              <span className="text-[14px] font-bold">{t('branding.preview.card')}</span>
              <span className="rounded-control border-2 border-focus px-2 py-1 text-accent">{t('branding.preview.open')}</span>
            </div>
            {[t('branding.preview.report'), t('branding.preview.dashboard')].map((row, i) => (
              <div key={row} className={cn('flex justify-between border-t border-border pt-1.5', i === 0 && 'font-semibold')}>
                <span>{row}</span>
                <span className="text-fg-muted">{day.format(new Date(2027, 0, i + 2))}</span>
              </div>
            ))}
            <span className="h-1.5 w-1/3 rounded-full bg-highlight" />
          </div>
        </div>
      </div>
    );
  } else if (view === 'signin') {
    const panel = file('signin.panel');
    body = (
      <div className="flex h-[300px] bg-bg text-[12px] text-fg">
        <div
          className="flex w-1/2 flex-col justify-end gap-1.5 bg-rail bg-cover bg-center p-4 text-rail-fg-strong"
          style={panel ? { backgroundImage: `url("${panel}")` } : undefined}
        >
          {markImage('size-8')}
          <span className="text-[16px] font-extrabold">{text('signin.claim') ?? name}</span>
          {text('signin.subClaim') && <span className="text-rail-fg">{text('signin.subClaim')}</span>}
        </div>
        <div className="flex flex-1 flex-col justify-center gap-2 p-4">
          <span className="text-[15px] font-bold">{t('branding.preview.signIn')}</span>
          <span className="rounded-control border border-border bg-surface px-2 py-1.5 text-fg-muted">{t('branding.preview.user')}</span>
          <span className="rounded-control border border-border bg-surface px-2 py-1.5 text-fg-muted">{t('branding.preview.password')}</span>
          <span className="rounded-control bg-accent px-2 py-1.5 text-center font-semibold text-accent-ink">{t('branding.preview.signIn')}</span>
          {text('signin.notice') && <span className="text-fg-muted">{text('signin.notice')}</span>}
          {text('legal.footer') && <span className="text-[12px] text-fg-muted">{text('legal.footer')}</span>}
        </div>
      </div>
    );
  } else if (view === 'email') {
    const logo = file('logos.email') ?? mark;
    body = (
      <div className="flex h-[300px] flex-col gap-2 bg-bg p-4 text-[12px] text-fg">
        <span className="text-fg-muted">
          {t('branding.preview.from', {
            name: text('email.senderName') ?? name,
          })}
        </span>
        <span className="font-bold">{t('branding.preview.subject')}</span>
        <div className="flex flex-col gap-2 rounded-card border border-border bg-surface p-3">
          {logo ? <img src={logo} alt="" className="h-8 w-auto self-start object-contain" /> : <span className="font-extrabold">{name}</span>}
          <span>{t('branding.preview.body')}</span>
          {text('email.footer') && <span className="border-t border-border pt-2 text-fg-muted">{text('email.footer')}</span>}
        </div>
      </div>
    );
  } else {
    const logo = file('logos.pdf') ?? mark;
    body = (
      <div className="flex h-[300px] flex-col gap-2 bg-white p-4 text-[12px] text-black">
        <div className="flex items-center justify-between border-b-2 border-accent pb-2">
          {logo ? <img src={logo} alt="" className="h-9 w-auto object-contain" /> : <span className="font-extrabold">{name}</span>}
          <span className="text-[14px] font-bold">{t('branding.preview.card')}</span>
        </div>
        <span className="text-[12px] text-neutral-600">
          {t('branding.preview.creator', {
            creator: text('reports.pdfCreator') ?? name,
          })}
        </span>
      </div>
    );
  }

  return (
    <section aria-labelledby="brand-preview-title" className="flex flex-col gap-3">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <h2 id="brand-preview-title" className="m-0 text-[18px] font-bold">
          {t('branding.preview.title')}
        </h2>
        <Segmented
          label={t('branding.preview.theme')}
          value={theme}
          onChange={setTheme}
          options={[
            ['light', t('branding.preview.light')],
            ['dark', t('branding.preview.dark')],
          ]}
        />
      </div>
      <Segmented
        label={t('branding.preview.show')}
        value={view}
        onChange={setView}
        options={[
          ['console', t('branding.preview.console')],
          ['signin', t('branding.preview.signin')],
          ['email', t('branding.preview.email')],
          ['pdf', t('branding.preview.pdf')],
        ]}
      />
      <div
        data-testid="brand-preview"
        data-theme-preview={theme}
        aria-hidden="true"
        inert
        style={style}
        className="overflow-hidden rounded-card border border-border shadow-card"
      >
        {body}
      </div>
      <p className="m-0 text-[12.5px] text-fg-muted">{t('branding.preview.hint')}</p>
    </section>
  );
}
