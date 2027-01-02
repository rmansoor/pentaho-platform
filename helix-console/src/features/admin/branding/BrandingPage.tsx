/* SPDX-FileCopyrightText: 2027 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useId, useRef, useState, type ReactNode } from 'react';
import { AlertTriangle, CheckCircle2, XCircle } from 'lucide-react';
import { Button, Card, Checkbox, ConfirmDialog, Dialog, Input, Select, toast } from '@helix/ui';
import {
  BrandRefused,
  brandAdminSource,
  useBrandChange,
  useBrandDraft,
  useBrandRevisions,
  useBrandStatus,
  type BrandDraft,
  type BrandImport,
  type BrandJson,
  type BrandProblem,
} from '../../../api/brand-admin';
import { ApiError } from '../../../api/http';
import { formatDateTime } from '../../files/format';
import { QueryError } from '../../files/QueryError';
import { t, type MessageKey } from '../../../i18n';
import { BrandPreview, previewTokens } from './BrandPreview';
import { HomeLayoutEditor } from './HomeLayoutEditor';
import { NavPositionField } from './LayoutNavFields';
import { COLOR_NAMES, CONTRAST_PAIRS, FONTS, LOGO_SLOTS, contrastRatio, getPath, isHex, packPath, setPath, slotPath, type ColorName, type LogoSlot } from './brand-form';

/*
 * Administration › Branding (CWBA-1489, white label): the brand pack as a form, with a live preview. The form edits a
 * copy of the draft's brand.json; Save draft stores it, Publish makes it everyone's. Uploading or removing an image
 * saves the draft too, since the server keeps the files with it. Problems come from the server, which checks every
 * rule again; the contrast list is worked out here from the saved draft's tokens.
 */

/** A server time (ISO) as the user reads it. */
const when = (iso: string | null | undefined) => (iso ? (formatDateTime(new Date(iso)) ?? iso) : '');
const message = (e: unknown) => (e instanceof Error ? e.message : String(e));

function Field({ label, hint, error, children }: { label: string; hint?: string; error?: string; children: (id: string, describedBy?: string) => ReactNode }) {
  const id = useId();
  const note = hint || error ? `${id}-note` : undefined;
  return (
    <div className="flex flex-col gap-1.5">
      <label htmlFor={id} className="text-[13px] font-semibold text-fg-soft">
        {label}
      </label>
      {children(id, note)}
      {(hint || error) && (
        <p id={note} className={error ? 'm-0 text-[12.5px] text-danger-fg' : 'm-0 text-[12.5px] text-fg-muted'}>
          {error ?? hint}
        </p>
      )}
    </div>
  );
}

function Section({ id, title, children, hint }: { id: string; title: string; hint?: string; children: ReactNode }) {
  return (
    <Card className="flex flex-col gap-4 p-5" aria-labelledby={`brand-${id}`}>
      <h2 id={`brand-${id}`} className="m-0 text-[18px] font-bold">
        {title}
      </h2>
      {hint && <p className="-mt-2 m-0 text-[13px] text-fg-muted">{hint}</p>}
      {children}
    </Card>
  );
}

export default function BrandingPage() {
  const status = useBrandStatus();
  const draft = useBrandDraft();
  if (draft.isPending || status.isPending) {
    return (
      <p role="status" className="m-0 text-fg-muted">
        {t('common.loading')}
      </p>
    );
  }
  if (draft.isError) return <QueryError error={draft.error} onRetry={() => void draft.refetch()} />;
  if (status.isError) return <QueryError error={status.error} onRetry={() => void status.refetch()} />;
  return <BrandingForm draft={draft.data} status={status.data} />;
}

function BrandingForm({ draft, status }: { draft: BrandDraft; status: NonNullable<ReturnType<typeof useBrandStatus>['data']> }) {
  // the changes since the last save; null: the form shows the draft as saved
  const [edit, setEdit] = useState<BrandJson | null>(null);
  const brand = edit ?? draft.brand;
  const dirty = edit !== null;
  const [refused, setRefused] = useState<BrandProblem[] | null>(null);
  const [dialog, setDialog] = useState<'discard' | 'reset' | 'revert' | 'import' | null>(null);
  const change = (path: string, value: unknown) => setEdit(setPath(brand, path, value));
  const text = (path: string) => (getPath(brand, path) as string | undefined) ?? '';

  const problems = refused ?? (dirty ? [] : draft.validation.errors);
  const fieldError = (path: string) => problems.find((p) => p.field === path && !p.rule.startsWith('CONTRAST'))?.message;

  const onError = (e: unknown) => {
    if (e instanceof BrandRefused) setRefused(e.validation.errors);
    else if (e instanceof ApiError && e.status === 409) toast(t('branding.done.conflict'), { tone: 'danger' });
    else toast(message(e), { tone: 'danger' });
  };
  const saved = () => {
    setEdit(null);
    setRefused(null);
  };

  const save = useBrandChange((s, b: BrandJson) => s.saveDraft(b));
  const publish = useBrandChange(async (s, b: BrandJson | null) => {
    if (b) await s.saveDraft(b);
    return s.publish(status.revision);
  });
  const discard = useBrandChange((s) => s.discardDraft());
  const reset = useBrandChange((s) => s.reset(status.revision));
  const upload = useBrandChange(async (s, { slot, file }: { slot: LogoSlot; file: File }) => {
    const path = packPath(slot, file);
    await s.putFile(path, file);
    return s.saveDraft(setPath(brand, slotPath(slot), path));
  });
  const removeImage = useBrandChange(async (s, slot: LogoSlot) => {
    const path = getPath(brand, slotPath(slot));
    if (typeof path === 'string') await s.deleteFile(path);
    return s.saveDraft(setPath(brand, slotPath(slot), undefined));
  });
  const busy = save.isPending || publish.isPending || discard.isPending || reset.isPending || upload.isPending || removeImage.isPending;

  const canPublish = !busy && (dirty || status.draft) && (dirty || draft.validation.ok);

  return (
    <div className="flex flex-col gap-5">
      <p className="m-0 max-w-[70ch] text-fg-soft">{t('branding.intro')}</p>
      {status.problem && (
        <p role="alert" className="m-0 flex items-start gap-2 rounded-control bg-danger-bg px-3 py-2 text-danger-fg">
          <AlertTriangle size={16} aria-hidden="true" className="mt-0.5 shrink-0" />
          {t('branding.status.problem', {
            problem: status.problem,
            message: status.problemMessage ?? '',
          })}
        </p>
      )}

      <div className="sticky top-0 z-10 -mx-1 flex flex-wrap items-center gap-2 bg-bg px-1 py-2">
        <Button
          variant={dirty ? 'primary' : 'secondary'}
          disabled={!dirty || busy}
          onClick={() =>
            save.mutate(brand, {
              onSuccess: () => (saved(), toast(t('branding.done.saved'))),
              onError,
            })
          }
        >
          {t('branding.actions.save')}
        </Button>
        <Button
          variant={dirty ? 'secondary' : 'primary'}
          disabled={!canPublish}
          onClick={() =>
            publish.mutate(edit, {
              onSuccess: (s) => (saved(), toast(t('branding.done.published', { revision: s.revision }))),
              onError,
            })
          }
        >
          {t('branding.actions.publish')}
        </Button>
        <Button variant="ghost" disabled={busy || (!dirty && !status.draft)} onClick={() => setDialog('discard')}>
          {t('branding.actions.discard')}
        </Button>
        <span className="mx-1 h-6 w-px bg-border" aria-hidden="true" />
        <Button variant="ghost" disabled={busy} onClick={() => setDialog('revert')}>
          {t('branding.actions.revert')}
        </Button>
        <Button variant="ghost" disabled={busy || status.isDefault} onClick={() => setDialog('reset')}>
          {t('branding.actions.reset')}
        </Button>
        <p role="status" className="m-0 ml-auto text-[13px] text-fg-muted">
          {dirty
            ? t('branding.status.unsaved')
            : status.draft && status.draftSavedBy
              ? t('branding.status.draft', {
                  user: status.draftSavedBy,
                  date: when(status.draftSavedAt),
                })
              : status.isDefault
                ? t('branding.status.standard')
                : t('branding.status.published', {
                    revision: status.revision,
                    user: status.publishedBy ?? '',
                    date: when(status.publishedAt),
                  })}
        </p>
      </div>

      {problems.length > 0 && (
        <div role="alert" className="flex flex-col gap-1 rounded-control bg-danger-bg px-3 py-2 text-danger-fg">
          <span className="font-semibold">{t('branding.blocked', { count: problems.length })}</span>
          <ul className="m-0 pl-5">
            {problems.map((p, i) => (
              <li key={i}>{p.message}</li>
            ))}
          </ul>
        </div>
      )}

      <div className="grid gap-5 xl:grid-cols-[minmax(0,1fr)_420px] xl:items-start">
        <div className="@container flex min-w-0 flex-col gap-5">
          <Section id="identity" title={t('branding.sections.identity')}>
            <div className="grid gap-4 @lg:grid-cols-2">
              <Field label={t('branding.identity.name')} hint={t('branding.identity.nameHint')} error={fieldError('name')}>
                {(id, d) => <Input id={id} aria-describedby={d} maxLength={60} value={text('name')} onChange={(e) => change('name', e.target.value)} />}
              </Field>
              <Field label={t('branding.identity.shortName')} hint={t('branding.identity.shortNameHint')} error={fieldError('shortName')}>
                {(id, d) => (
                  <Input id={id} aria-describedby={d} maxLength={24} value={text('shortName')} onChange={(e) => change('shortName', e.target.value)} />
                )}
              </Field>
            </div>
            <Field label={t('branding.identity.tagline')} error={fieldError('tagline')}>
              {(id, d) => <Input id={id} aria-describedby={d} maxLength={120} value={text('tagline')} onChange={(e) => change('tagline', e.target.value)} />}
            </Field>
          </Section>

          <Section id="logos" title={t('branding.sections.logos')} hint={t('branding.logos.rules')}>
            <ul className="m-0 grid list-none gap-3 p-0 @lg:grid-cols-2">
              {LOGO_SLOTS.map((slot) => (
                <LogoRow
                  key={slot}
                  slot={slot}
                  url={draft.files[String(getPath(brand, slotPath(slot)) ?? '')]}
                  error={fieldError(slotPath(slot))}
                  busy={busy}
                  onFile={(file) =>
                    upload.mutate(
                      { slot, file },
                      {
                        onSuccess: saved,
                        onError: (e) =>
                          toast(
                            t('branding.logos.failed', {
                              file: file.name,
                              message: message(e),
                            }),
                            { tone: 'danger' },
                          ),
                      },
                    )
                  }
                  onRemove={
                    getPath(brand, slotPath(slot))
                      ? () =>
                          removeImage.mutate(slot, {
                            onSuccess: saved,
                            onError,
                          })
                      : undefined
                  }
                />
              ))}
            </ul>
          </Section>

          <Section id="colors" title={t('branding.sections.colors')} hint={t('branding.colors.hint')}>
            <div className="grid gap-5 @2xl:grid-cols-2">
              {(['light', 'dark'] as const).map((theme) => (
                <fieldset key={theme} className="m-0 flex flex-col gap-3 border-0 p-0">
                  <legend className="mb-2 p-0 text-[14px] font-bold">{t(`branding.colors.${theme}`)}</legend>
                  {COLOR_NAMES.map((name) => (
                    <ColorRow
                      key={name}
                      theme={theme}
                      name={name}
                      value={text(`colors.${theme}.${name}`)}
                      onChange={(v) => change(`colors.${theme}.${name}`, v)}
                      error={fieldError(`colors.${theme}.${name}`)}
                    />
                  ))}
                  <div className="flex flex-wrap gap-2">
                    <Button
                      size="sm"
                      variant="ghost"
                      disabled={!getPath(brand, `colors.${theme}.accent`)}
                      onClick={() =>
                        setEdit(
                          setPath(brand, `colors.${theme}`, {
                            accent: getPath(brand, `colors.${theme}.accent`),
                          }),
                        )
                      }
                    >
                      {t('branding.colors.onlyAccent')}
                    </Button>
                    {theme === 'dark' && (
                      <Button size="sm" variant="ghost" disabled={!getPath(brand, 'colors.dark')} onClick={() => change('colors.dark', undefined)}>
                        {t('branding.colors.fromLight')}
                      </Button>
                    )}
                  </div>
                </fieldset>
              ))}
            </div>
            <ContrastList
              draft={draft}
              brand={brand}
              dirty={dirty}
              problems={refused ?? [...draft.validation.errors, ...draft.validation.warnings]}
              onUse={change}
            />
          </Section>

          <Section id="font" title={t('branding.sections.font')}>
            <Field label={t('branding.font.label')}>
              {(id) => (
                <Select
                  id={id}
                  size="md"
                  value={typeof getPath(brand, 'fonts.sans') === 'string' ? text('fonts.sans') : ''}
                  onChange={(e) => change('fonts.sans', e.target.value)}
                >
                  <option value="">{FONTS[0]}</option>
                  {FONTS.slice(1).map((f) => (
                    <option key={f} value={f}>
                      {f === 'system-ui' ? t('branding.font.system') : f}
                    </option>
                  ))}
                </Select>
              )}
            </Field>
          </Section>

          <Section id="signin" title={t('branding.sections.signin')}>
            <TextRow label={t('branding.signin.claim')} path="signin.claim" max={80} {...{ text, change, fieldError }} />
            <TextRow label={t('branding.signin.subClaim')} path="signin.subClaim" max={200} {...{ text, change, fieldError }} />
            <TextRow
              label={t('branding.signin.notice')}
              path="signin.notice"
              max={200}
              placeholder={t('branding.signin.noticePlaceholder')}
              {...{ text, change, fieldError }}
            />
          </Section>

          <Section id="links" title={t('branding.sections.links')} hint={t('branding.links.urlHint')}>
            <div className="grid gap-4 @lg:grid-cols-2">
              <TextRow label={t('branding.links.help')} path="links.help" type="url" {...{ text, change, fieldError }} />
              <TextRow label={t('branding.links.support')} path="links.support" type="url" {...{ text, change, fieldError }} />
              <TextRow label={t('branding.links.supportEmail')} path="links.supportEmail" type="email" {...{ text, change, fieldError }} />
              <TextRow label={t('branding.links.status')} path="links.status" type="url" {...{ text, change, fieldError }} />
              <TextRow label={t('branding.links.terms')} path="legal.terms" type="url" {...{ text, change, fieldError }} />
              <TextRow label={t('branding.links.privacy')} path="legal.privacy" type="url" {...{ text, change, fieldError }} />
            </div>
            <TextRow label={t('branding.links.footer')} path="legal.footer" max={200} {...{ text, change, fieldError }} />
          </Section>

          <Section id="email" title={t('branding.sections.emailReports')}>
            <div className="grid gap-4 @lg:grid-cols-2">
              <TextRow
                label={t('branding.emailReports.senderName')}
                hint={t('branding.emailReports.senderNameHint')}
                path="email.senderName"
                max={60}
                {...{ text, change, fieldError }}
              />
              <TextRow label={t('branding.emailReports.footer')} path="email.footer" max={200} {...{ text, change, fieldError }} />
              <TextRow label={t('branding.emailReports.pdfCreator')} path="reports.pdfCreator" max={60} {...{ text, change, fieldError }} />
              <Field label={t('branding.emailReports.companyLogo')}>
                {(id) => (
                  <Select id={id} size="md" value={text('reports.companyLogo')} onChange={(e) => change('reports.companyLogo', e.target.value)}>
                    <option value="">{t('branding.emailReports.companyLogoNone')}</option>
                    {(['pdf', 'mark', 'wordmarkLight'] as const).map((slot) => (
                      <option key={slot} value={slot}>
                        {t(`branding.logos.${slot}`)}
                      </option>
                    ))}
                  </Select>
                )}
              </Field>
            </div>
          </Section>

          <Section id="layout" title={t('branding.sections.layout')}>
            <NavPositionField brand={brand} change={change} />
            <div className="flex flex-col gap-1">
              <Checkbox
                checked={getPath(brand, 'layout.railCollapsed') === true}
                onChange={(on) => change('layout.railCollapsed', on || undefined)}
                label={t('branding.layout.railCollapsed')}
              />
              <p className="m-0 pl-7 text-[12.5px] text-fg-muted">{t('branding.layout.railCollapsedHint')}</p>
            </div>
            <TextRow label={t('branding.layout.banner')} path="layout.homeBanner.text" max={200} {...{ text, change, fieldError }} />
            <div className="grid gap-4 @lg:grid-cols-2">
              <TextRow label={t('branding.layout.bannerLink')} path="layout.homeBanner.linkText" max={40} {...{ text, change, fieldError }} />
              <TextRow label={t('branding.layout.bannerUrl')} path="layout.homeBanner.linkUrl" type="url" {...{ text, change, fieldError }} />
            </div>
            <HomeLayoutEditor brand={brand} change={change} fieldError={fieldError} />
          </Section>

          <Section id="packs" title={t('branding.sections.packs')} hint={t('branding.packs.hint')}>
            <div className="flex flex-wrap gap-2">
              <a
                className="inline-flex h-[42px] items-center rounded-control border border-border-strong bg-surface px-[18px] text-sm font-semibold text-fg no-underline hover:bg-accent-soft"
                href={brandAdminSource().exportUrl('published')}
                download
              >
                {t('branding.actions.exportPublished')}
              </a>
              {status.draft && (
                <a
                  className="inline-flex h-[42px] items-center rounded-control border border-border-strong bg-surface px-[18px] text-sm font-semibold text-fg no-underline hover:bg-accent-soft"
                  href={brandAdminSource().exportUrl('draft')}
                  download
                >
                  {t('branding.actions.exportDraft')}
                </a>
              )}
              <Button variant="secondary" disabled={busy} onClick={() => setDialog('import')}>
                {t('branding.actions.import')}
              </Button>
            </div>
          </Section>
        </div>

        <div className="xl:sticky xl:top-16">
          <BrandPreview draft={draft} brand={brand} />
        </div>
      </div>

      <ConfirmDialog
        open={dialog === 'discard'}
        title={t('branding.discarding.title')}
        description={t('branding.discarding.text')}
        confirmLabel={t('branding.discarding.apply')}
        cancelLabel={t('common.cancel')}
        tone="danger"
        busy={discard.isPending}
        onClose={() => setDialog(null)}
        onConfirm={() => {
          if (!status.draft) {
            saved();
            setDialog(null);
            return;
          }
          discard.mutate(undefined, {
            onSuccess: () => (saved(), setDialog(null), toast(t('branding.done.discarded'))),
            onError,
          });
        }}
      />
      <ConfirmDialog
        open={dialog === 'reset'}
        title={t('branding.resetting.title')}
        description={t('branding.resetting.text')}
        confirmLabel={t('branding.resetting.apply')}
        cancelLabel={t('common.cancel')}
        tone="danger"
        busy={reset.isPending}
        onClose={() => setDialog(null)}
        onConfirm={() =>
          reset.mutate(undefined, {
            onSuccess: () => (setDialog(null), toast(t('branding.done.reset'))),
            onError,
          })
        }
      />
      {dialog === 'revert' && <RevertDialog expected={status.revision} onClose={() => setDialog(null)} onError={onError} />}
      {dialog === 'import' && <ImportDialog onClose={() => setDialog(null)} onDone={saved} />}
    </div>
  );
}

function TextRow({
  label,
  hint,
  path,
  max,
  type = 'text',
  placeholder,
  text,
  change,
  fieldError,
}: {
  label: string;
  hint?: string;
  path: string;
  max?: number;
  type?: 'text' | 'url' | 'email';
  placeholder?: string;
  text: (path: string) => string;
  change: (path: string, value: unknown) => void;
  fieldError: (path: string) => string | undefined;
}) {
  const error = fieldError(path);
  return (
    <Field label={label} hint={hint} error={error}>
      {(id, d) => (
        <Input
          id={id}
          type={type}
          aria-describedby={d}
          aria-invalid={error ? true : undefined}
          maxLength={max ?? 2048}
          placeholder={placeholder}
          value={text(path)}
          onChange={(e) => change(path, e.target.value)}
        />
      )}
    </Field>
  );
}

function LogoRow({
  slot,
  url,
  error,
  busy,
  onFile,
  onRemove,
}: {
  slot: LogoSlot;
  url?: string;
  error?: string;
  busy: boolean;
  onFile: (file: File) => void;
  onRemove?: () => void;
}) {
  const input = useRef<HTMLInputElement>(null);
  const label = t(`branding.logos.${slot}`);
  return (
    <li className="flex items-center gap-3 rounded-control border border-border p-3">
      <span className="flex size-14 shrink-0 items-center justify-center rounded-control bg-bg">
        {url ? (
          <img src={url} alt="" className="max-h-12 max-w-12 object-contain" />
        ) : (
          <span className="px-1 text-center text-[12px] text-fg-muted">{t('branding.logos.none')}</span>
        )}
      </span>
      <div className="flex min-w-0 flex-1 flex-col gap-1.5">
        <span className="text-[13px] font-semibold text-fg-soft">{label}</span>
        {error && <span className="text-[12.5px] text-danger-fg">{error}</span>}
        <div className="flex gap-2">
          <Button
            size="sm"
            variant="secondary"
            disabled={busy}
            aria-label={t('branding.logos.uploadLabel', { slot: label })}
            onClick={() => input.current?.click()}
          >
            {url ? t('branding.logos.replace') : t('branding.logos.upload')}
          </Button>
          {onRemove && (
            <Button size="sm" variant="ghost" disabled={busy} aria-label={t('branding.logos.removeLabel', { slot: label })} onClick={onRemove}>
              {t('branding.logos.remove')}
            </Button>
          )}
        </div>
        <input
          ref={input}
          type="file"
          accept="image/png,image/jpeg"
          hidden
          aria-label={t('branding.logos.uploadLabel', { slot: label })}
          onChange={(e) => {
            const file = e.target.files?.[0];
            e.target.value = '';
            if (file) onFile(file);
          }}
        />
      </div>
    </li>
  );
}

function ColorRow({
  theme,
  name,
  value,
  error,
  onChange,
}: {
  theme: 'light' | 'dark';
  name: ColorName;
  value: string;
  error?: string;
  onChange: (v: string) => void;
}) {
  const id = useId();
  const label = t(`branding.colors.${name}`);
  const bad = value !== '' && !isHex(value);
  const note = error ?? (bad ? t('branding.colors.invalid') : undefined);
  return (
    <div className="grid grid-cols-[auto_minmax(0,1fr)] items-center gap-x-2 gap-y-1">
      <label htmlFor={id} className="col-span-2 text-[13px] font-semibold text-fg-soft">
        {label}
      </label>
      <input
        type="color"
        aria-label={t('branding.colors.pick', {
          name: `${label} (${t(`branding.colors.${theme}`)})`,
        })}
        value={isHex(value) ? value.toLowerCase() : '#000000'}
        onChange={(e) => onChange(e.target.value)}
        className="h-9 w-11 cursor-pointer rounded-control border border-border-strong bg-surface p-0.5"
      />
      <Input
        id={id}
        mono
        size="sm"
        className="w-full min-w-0"
        value={value}
        placeholder={t('branding.colors.notSet')}
        invalid={!!note}
        aria-describedby={note ? `${id}-note` : undefined}
        onChange={(e) => onChange(e.target.value.trim())}
      />
      {note && (
        <p id={`${id}-note`} className="col-span-2 m-0 text-[12.5px] text-danger-fg">
          {note}
        </p>
      )}
    </div>
  );
}

/** The contrast the server checks, worked out from the saved draft's tokens, with the server's nearest passing colour. */
function ContrastList({
  draft,
  brand,
  dirty,
  problems,
  onUse,
}: {
  draft: BrandDraft;
  brand: BrandJson;
  dirty: boolean;
  problems: BrandProblem[];
  onUse: (path: string, value: string) => void;
}) {
  if (!draft.tokens) return null;
  return (
    <section aria-labelledby="brand-contrast" className="flex flex-col gap-2 border-t border-border pt-4">
      <h3 id="brand-contrast" className="m-0 text-[15px] font-bold">
        {t('branding.colors.contrast')}
      </h3>
      <p className="m-0 text-[13px] text-fg-muted">{dirty ? t('branding.colors.saveToCheck') : t('branding.colors.contrastHint')}</p>
      <div className="grid gap-4 @2xl:grid-cols-2">
        {(['light', 'dark'] as const).map((theme) => {
          const tokens = previewTokens(draft, brand, theme);
          return (
            <div key={theme} className="flex flex-col gap-1.5">
              <h4 id={`brand-contrast-${theme}`} className="m-0 text-[13px] font-semibold text-fg-soft">
                {t(`branding.colors.${theme}`)}
              </h4>
              <ul aria-labelledby={`brand-contrast-${theme}`} className="m-0 flex list-none flex-col gap-1.5 p-0">
                {CONTRAST_PAIRS.map((pair) => {
                  const ratio = contrastRatio(tokens[pair.fg], tokens[pair.bg]);
                  if (ratio === null) return null;
                  const pass = ratio >= pair.required;
                  const fix = problems.find((p) => p.theme === theme && p.suggestion && p.tokens?.includes(pair.fg) && p.tokens.includes(pair.bg));
                  const Icon = pass ? CheckCircle2 : pair.required < 4.5 ? AlertTriangle : XCircle;
                  return (
                    <li key={pair.id} className="flex flex-wrap items-center gap-x-2 gap-y-1 text-[13px]">
                      <span
                        className="flex size-6 items-center justify-center rounded-control border border-border text-[12px] font-bold"
                        style={{
                          background: tokens[pair.bg],
                          color: tokens[pair.fg],
                        }}
                        aria-hidden="true"
                      >
                        {t('branding.colors.sample')}
                      </span>
                      <span className="min-w-0 flex-1">{t(`branding.colors.pairs.${pair.id}` as MessageKey)}</span>
                      <span
                        className={
                          pass
                            ? 'inline-flex items-center gap-1 text-success-fg'
                            : pair.required < 4.5
                              ? 'inline-flex items-center gap-1 text-warning-fg'
                              : 'inline-flex items-center gap-1 text-danger-fg'
                        }
                      >
                        <Icon size={14} aria-hidden="true" />
                        {pass ? t('branding.colors.pass') : pair.required < 4.5 ? t('branding.colors.low') : t('branding.colors.fail')}
                        <span className="tabular-nums text-fg-muted">
                          {t('branding.colors.ratio', {
                            ratio: ratio.toFixed(1),
                            required: pair.required,
                          })}
                        </span>
                      </span>
                      {!pass && fix?.suggestion && !dirty && (
                        <Button size="sm" variant="ghost" onClick={() => onUse(fix.field, fix.suggestion!)}>
                          {t('branding.colors.use', { color: fix.suggestion })}
                        </Button>
                      )}
                    </li>
                  );
                })}
              </ul>
            </div>
          );
        })}
      </div>
    </section>
  );
}

function RevertDialog({ expected, onClose, onError }: { expected: number; onClose: () => void; onError: (e: unknown) => void }) {
  const revisions = useBrandRevisions(true);
  const [pick, setPick] = useState<number | null>(null);
  const revert = useBrandChange((s, revision: number) => s.revert(revision, expected));
  const earlier = (revisions.data ?? []).filter((r) => !r.current);
  const actionText = (a?: string) => t(`branding.reverting.actions.${a === 'import-publish' ? 'importPublish' : (a ?? 'publish')}` as MessageKey);
  return (
    <Dialog
      open
      onClose={onClose}
      title={t('branding.reverting.title')}
      actions={
        <>
          <Button variant="ghost" onClick={onClose}>
            {t('common.cancel')}
          </Button>
          <Button
            variant="primary"
            disabled={pick === null || revert.isPending}
            onClick={() =>
              revert.mutate(pick!, {
                onSuccess: (s) => (onClose(), toast(t('branding.done.reverted', { revision: s.revision }))),
                onError,
              })
            }
          >
            {t('branding.reverting.apply')}
          </Button>
        </>
      }
    >
      <p className="m-0 mb-3 text-fg-soft">{t('branding.reverting.intro')}</p>
      {revisions.isPending ? (
        <p role="status" className="m-0 text-fg-muted">
          {t('common.loading')}
        </p>
      ) : revisions.isError ? (
        <QueryError error={revisions.error} onRetry={() => void revisions.refetch()} />
      ) : earlier.length === 0 ? (
        <p className="m-0 text-fg-muted">{t('branding.reverting.none')}</p>
      ) : (
        <fieldset className="m-0 flex flex-col gap-2 border-0 p-0">
          <legend className="sr-only">{t('branding.reverting.title')}</legend>
          {earlier.map((r) => (
            <label key={r.revision} className="flex cursor-pointer items-start gap-2.5 rounded-control border border-border p-2.5 has-[:checked]:border-accent">
              <input type="radio" name="brand-revision" className="mt-1" checked={pick === r.revision} onChange={() => setPick(r.revision)} />
              <span className="flex flex-col">
                <span className="font-semibold">
                  {t('branding.reverting.revision', { revision: r.revision })} · {r.isDefault ? t('branding.reverting.standard') : (r.name ?? '')}
                </span>
                <span className="text-[13px] text-fg-muted">
                  {t('branding.reverting.by', {
                    action: actionText(r.action),
                    user: r.publishedBy ?? '',
                    date: when(r.publishedAt),
                  })}
                </span>
              </span>
            </label>
          ))}
        </fieldset>
      )}
    </Dialog>
  );
}

const shown = (v: unknown) => (v === null || v === undefined || v === '' ? t('branding.importing.empty') : typeof v === 'string' ? v : JSON.stringify(v));

function ImportDialog({ onClose, onDone }: { onClose: () => void; onDone: () => void }) {
  const id = useId();
  const [file, setFile] = useState<File | null>(null);
  const [check, setCheck] = useState<BrandImport | null>(null);
  const [refused, setRefused] = useState<BrandProblem[] | null>(null);
  const dryRun = useBrandChange((s, f: File) => s.importPack(f, true));
  const apply = useBrandChange((s, f: File) => s.importPack(f, false));
  const choose = (f: File | null) => {
    setFile(f);
    setCheck(null);
    setRefused(null);
    if (!f) return;
    dryRun.mutate(f, {
      onSuccess: setCheck,
      onError: (e) => (e instanceof BrandRefused ? setRefused(e.validation.errors) : toast(message(e), { tone: 'danger' })),
    });
  };
  return (
    <Dialog
      open
      onClose={onClose}
      title={t('branding.importing.title')}
      actions={
        <>
          <Button variant="ghost" onClick={onClose}>
            {t('common.cancel')}
          </Button>
          <Button
            variant="primary"
            disabled={!file || !check || apply.isPending}
            onClick={() =>
              apply.mutate(file!, {
                onSuccess: () => (onDone(), onClose(), toast(t('branding.done.imported'))),
                onError: (e) => toast(message(e), { tone: 'danger' }),
              })
            }
          >
            {t('branding.importing.apply')}
          </Button>
        </>
      }
    >
      <div className="flex flex-col gap-3">
        <div className="flex flex-col gap-1.5">
          <label htmlFor={id} className="text-[13px] font-semibold text-fg-soft">
            {t('branding.importing.choose')}
          </label>
          <input id={id} type="file" accept=".zip,application/zip" onChange={(e) => choose(e.target.files?.[0] ?? null)} />
        </div>
        {dryRun.isPending && file && (
          <p role="status" className="m-0 text-fg-muted">
            {t('branding.importing.checking', { file: file.name })}
          </p>
        )}
        {refused && (
          <div role="alert" className="rounded-control bg-danger-bg px-3 py-2 text-danger-fg">
            <span className="font-semibold">{t('branding.importing.refused')}</span>
            <ul className="m-0 pl-5">
              {refused.map((p, i) => (
                <li key={i}>{p.message}</li>
              ))}
            </ul>
          </div>
        )}
        {check && (
          <>
            <h3 className="m-0 text-[15px] font-bold">{t('branding.importing.changes')}</h3>
            {check.changes.length === 0 ? (
              <p className="m-0 text-fg-muted">{t('branding.importing.noChanges')}</p>
            ) : (
              <table className="w-full border-collapse text-[13px]">
                <thead>
                  <tr className="text-left text-fg-muted">
                    <th className="py-1 pr-3 font-semibold">{t('branding.importing.setting')}</th>
                    <th className="py-1 pr-3 font-semibold">{t('branding.importing.from')}</th>
                    <th className="py-1 font-semibold">{t('branding.importing.to')}</th>
                  </tr>
                </thead>
                <tbody>
                  {check.changes.map((c) => (
                    <tr key={c.field} className="border-t border-border align-top">
                      <td className="py-1 pr-3 font-mono">{c.field}</td>
                      <td className="py-1 pr-3">{shown(c.from)}</td>
                      <td className="py-1">{shown(c.to)}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
            )}
            {check.validation.errors.length > 0 && (
              <div role="alert" className="rounded-control bg-danger-bg px-3 py-2 text-danger-fg">
                <span className="font-semibold">
                  {t('branding.blocked', {
                    count: check.validation.errors.length,
                  })}
                </span>
                <ul className="m-0 pl-5">
                  {check.validation.errors.map((p, i) => (
                    <li key={i}>{p.message}</li>
                  ))}
                </ul>
              </div>
            )}
          </>
        )}
      </div>
    </Dialog>
  );
}
