/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { Copy } from 'lucide-react';
import { Button, toast } from '@helix/ui';
import { t } from '../i18n';

/** Copies `text`. Not shown where the browser has no clipboard (pages over http); the text can still be selected. */
export function CopyButton({ text, label }: { text: string; label: string }) {
  if (!navigator.clipboard) return null;
  return (
    <Button
      size="sm"
      variant="ghost"
      aria-label={label}
      icon={<Copy size={14} aria-hidden="true" />}
      onClick={() =>
        void navigator.clipboard.writeText(text).then(
          () => toast(t('common.copied')),
          () => toast(t('common.copyFailed'), { tone: 'danger' }),
        )
      }
    >
      {t('common.copy')}
    </Button>
  );
}
