/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useId } from 'react';
import { Button, Dialog } from '@helix/ui';
import { useAppearance, useSetAppearance, type Density, type Theme } from './appearance';
import { t } from '../i18n';

/** ACC-04: theme and density, applied as they are chosen and saved for the user. */
export function AppearanceDialog({ open, onClose }: { open: boolean; onClose: () => void }) {
  const current = useAppearance();
  const set = useSetAppearance();
  const name = useId();
  const themes: { value: Theme; label: string }[] = [
    { value: 'system', label: t('shell.appearance.system') },
    { value: 'light', label: t('shell.appearance.light') },
    { value: 'dark', label: t('shell.appearance.dark') },
  ];
  const densities: { value: Density; label: string; hint: string }[] = [
    { value: 'comfortable', label: t('shell.appearance.comfortable'), hint: t('shell.appearance.comfortableHint') },
    { value: 'compact', label: t('shell.appearance.compact'), hint: t('shell.appearance.compactHint') },
  ];
  return (
    <Dialog
      open={open}
      onClose={onClose}
      title={t('shell.appearance.title')}
      description={t('shell.appearance.description')}
      actions={
        <Button size="sm" onClick={onClose}>
          {t('common.close')}
        </Button>
      }
    >
      <div className="flex flex-col gap-5">
        <fieldset className="m-0 flex flex-col gap-2 border-0 p-0">
          <legend className="mb-2 p-0 text-[13px] font-semibold text-fg-soft">{t('shell.appearance.theme')}</legend>
          {themes.map((o) => (
            <label key={o.value} className="flex items-center gap-2.5">
              <input type="radio" name={`${name}-theme`} checked={current.theme === o.value} onChange={() => set.mutate({ theme: o.value })} className="size-4 accent-[var(--hx-accent)]" />
              {o.label}
            </label>
          ))}
        </fieldset>
        <fieldset className="m-0 flex flex-col gap-2 border-0 p-0">
          <legend className="mb-2 p-0 text-[13px] font-semibold text-fg-soft">{t('shell.appearance.density')}</legend>
          {densities.map((o) => (
            <label key={o.value} className="flex items-start gap-2.5">
              <input type="radio" name={`${name}-density`} checked={current.density === o.value} onChange={() => set.mutate({ density: o.value })} className="mt-1 size-4 accent-[var(--hx-accent)]" />
              <span className="flex flex-col">
                {o.label}
                <span className="text-[12.5px] text-fg-muted">{o.hint}</span>
              </span>
            </label>
          ))}
        </fieldset>
      </div>
    </Dialog>
  );
}
