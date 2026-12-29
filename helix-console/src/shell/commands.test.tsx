/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it, vi } from 'vitest';
import { Eye } from 'lucide-react';
import { pick, toMenuItem, type Command } from './commands';

/* CWBA-419: one command registry. */

const command = (id: string): Command => ({ id, label: id.toUpperCase(), Icon: Eye, run: vi.fn() });

describe('command registry', () => {
  it('picks commands by id, in the order asked, leaving out the missing', () => {
    const all = ['a', 'b', 'c'].map(command);
    expect(pick(all, ['c', 'x', 'a']).map((c) => c.id)).toEqual(['c', 'a']);
  });

  it('a menu item has the command’s label and runs it', () => {
    const c = command('view:tree');
    const item = toMenuItem(c);
    expect(item.label).toBe('VIEW:TREE');
    item.onSelect();
    expect(c.run).toHaveBeenCalledTimes(1);
  });
});
