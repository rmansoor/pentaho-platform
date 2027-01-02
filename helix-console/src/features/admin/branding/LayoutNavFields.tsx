/* SPDX-FileCopyrightText: 2027 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useId } from 'react';
import { Select } from '@helix/ui';
import { t } from '../../../i18n';
import type { BrandJson } from '../../../api/brand-admin';
import { getPath } from './brand-form';

/**
 * Where the console's areas are (CWBA-1499): the side rail, as before, or the top bar. A small component of its own so
 * the Layout section's other fields (home banner, links) can change without touching it.
 */
export function NavPositionField({ brand, change }: { brand: BrandJson; change: (path: string, value: unknown) => void }) {
  const id = useId();
  const note = `${id}-note`;
  return (
    <div className="flex flex-col gap-1.5">
      <label htmlFor={id} className="text-[13px] font-semibold text-fg-soft">
        {t('branding.layout.navPosition')}
      </label>
      <Select
        id={id}
        size="md"
        aria-describedby={note}
        value={getPath(brand, 'layout.navPosition') === 'top' ? 'top' : ''}
        // the default is left out of the pack, so the pack stays as small as it was
        onChange={(e) => change('layout.navPosition', e.target.value)}
      >
        <option value="">{t('branding.layout.navSide')}</option>
        <option value="top">{t('branding.layout.navTop')}</option>
      </Select>
      <p id={note} className="m-0 text-[12.5px] text-fg-muted">
        {t('branding.layout.navPositionHint')}
      </p>
    </div>
  );
}
