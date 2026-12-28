/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { Button, Dialog } from '@helix/ui';
import { t } from '../i18n';
import type { MessageKey } from '../i18n';

/** ⌘ on a Mac, Ctrl elsewhere. */
export const MOD = typeof navigator !== 'undefined' && /Mac|iPhone|iPad/.test(navigator.platform || navigator.userAgent) ? '⌘' : 'Ctrl';

/** Every shortcut the console has (G-04): the `?` sheet lists them all. */
export const SHORTCUTS: { group: MessageKey; items: { keys: string[]; what: MessageKey }[] }[] = [
  {
    group: 'shell.shortcuts.everywhere',
    items: [
      { keys: [`${MOD}+K`], what: 'shell.shortcuts.palette' },
      { keys: ['/'], what: 'shell.shortcuts.filter' },
      { keys: ['?'], what: 'shell.shortcuts.sheet' },
      { keys: [`${MOD}+B`], what: 'shell.shortcuts.rail' },
      { keys: ['Esc'], what: 'shell.shortcuts.close' },
    ],
  },
  {
    group: 'shell.shortcuts.files',
    items: [
      { keys: ['↑', '↓', 'Home', 'End'], what: 'shell.shortcuts.move' },
      { keys: ['Shift+↑', 'Shift+↓'], what: 'shell.shortcuts.extend' },
      { keys: ['Space'], what: 'shell.shortcuts.toggle' },
      { keys: [`${MOD}+A`], what: 'shell.shortcuts.selectAll' },
      { keys: ['Enter'], what: 'shell.shortcuts.open' },
      { keys: ['F2'], what: 'shell.shortcuts.rename' },
      { keys: ['Del'], what: 'shell.shortcuts.trash' },
      { keys: [`${MOD}+C`], what: 'shell.shortcuts.copy' },
      { keys: [`${MOD}+X`], what: 'shell.shortcuts.cut' },
      { keys: [`${MOD}+V`], what: 'shell.shortcuts.paste' },
      { keys: ['Shift+F10'], what: 'shell.shortcuts.menu' },
    ],
  },
  {
    group: 'shell.shortcuts.tabs',
    items: [
      { keys: ['←', '→'], what: 'shell.shortcuts.nextTab' },
      { keys: ['Alt+Shift+←', 'Alt+Shift+→'], what: 'shell.shortcuts.moveTab' },
      { keys: ['Del'], what: 'shell.shortcuts.closeTab' },
    ],
  },
];

export function ShortcutsSheet({ open, onClose }: { open: boolean; onClose: () => void }) {
  return (
    <Dialog
      open={open}
      onClose={onClose}
      title={t('shell.shortcuts.title')}
      actions={
        <Button size="sm" onClick={onClose}>
          {t('common.close')}
        </Button>
      }
    >
      <div className="flex max-h-[60vh] flex-col gap-5 overflow-auto">
        {SHORTCUTS.map((g) => (
          <section key={g.group} aria-label={t(g.group)}>
            <h3 className="m-0 mb-2 text-[12px] font-semibold tracking-[0.06em] text-fg-muted uppercase">{t(g.group)}</h3>
            <dl className="m-0 grid grid-cols-[auto_1fr] items-center gap-x-5 gap-y-2">
              {g.items.map((s) => (
                <div key={s.what + s.keys.join()} className="contents">
                  <dt className="flex flex-wrap gap-1">
                    {s.keys.map((k) => (
                      <kbd key={k} className="rounded-[6px] border border-border-strong bg-bg px-1.5 py-0.5 font-mono text-[12px]">
                        {k}
                      </kbd>
                    ))}
                  </dt>
                  <dd className="m-0 text-[14px]">{t(s.what)}</dd>
                </div>
              ))}
            </dl>
          </section>
        ))}
      </div>
    </Dialog>
  );
}
