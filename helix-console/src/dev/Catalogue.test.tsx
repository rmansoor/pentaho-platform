/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { afterEach, describe, expect, it } from 'vitest';
import { render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { Catalogue } from './Catalogue';

/* CWBA-419: the development-only component catalogue. */

afterEach(() => {
  delete document.documentElement.dataset.theme;
  delete document.documentElement.dataset.density;
});

describe('component catalogue', () => {
  it('shows every component group and switches theme and density on the page', async () => {
    const user = userEvent.setup();
    const { unmount } = render(<Catalogue />);
    for (const group of ['Button', 'Input, Textarea, Select', 'Checkbox, Switch', 'Tooltip', 'Menu, Tabs, Toast', 'Dialog, ConfirmDialog']) {
      expect(screen.getByRole('heading', { name: group })).toBeInTheDocument();
    }
    await user.selectOptions(screen.getByRole('combobox', { name: 'Theme' }), 'dark');
    await user.selectOptions(screen.getByRole('combobox', { name: 'Density' }), 'compact');
    expect(document.documentElement.dataset.theme).toBe('dark');
    expect(document.documentElement.dataset.density).toBe('compact');

    await user.click(screen.getByRole('button', { name: 'Confirm' }));
    expect(screen.getByRole('dialog', { name: 'Delete 3 schedules?' })).toBeInTheDocument();

    unmount();
    expect(document.documentElement.dataset.theme, 'the user’s own theme comes back').toBeUndefined();
    expect(document.documentElement.dataset.density).toBeUndefined();
  });
});
