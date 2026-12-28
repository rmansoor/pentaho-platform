/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it, vi } from 'vitest';
import { act, render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { ConfirmDialog, Input, Select, Textarea, Tooltip } from '../index';

/* CWBA-419: the form components, the tooltip and the confirmation. */

describe('Input, Textarea, Select', () => {
  it('are the native elements, labelled as usual, with the console look', async () => {
    const user = userEvent.setup();
    const onChange = vi.fn();
    render(
      <form>
        <label>
          Name <Input value="" onChange={(e) => onChange(e.target.value)} />
        </label>
        <label>
          Notes <Textarea defaultValue="" mono />
        </label>
        <label>
          Kind
          <Select defaultValue="b">
            <option value="a">A</option>
            <option value="b">B</option>
          </Select>
        </label>
      </form>,
    );
    const name = screen.getByRole('textbox', { name: 'Name' });
    expect(name).toHaveClass('h-10', 'rounded-control', 'border-border-strong');
    await user.type(name, 'x');
    expect(onChange).toHaveBeenCalledWith('x');
    expect(screen.getByRole('textbox', { name: 'Notes' })).toHaveClass('font-mono');
    expect(screen.getByRole('combobox', { name: 'Kind' })).toHaveValue('b');
    expect(screen.getByRole('combobox', { name: 'Kind' })).toHaveClass('h-9');
  });

  it('invalid: aria-invalid and a danger border', () => {
    render(<Input aria-label="Port" invalid size="xs" />);
    const port = screen.getByRole('textbox', { name: 'Port' });
    expect(port).toHaveAttribute('aria-invalid', 'true');
    expect(port).toHaveClass('border-danger-fg', 'h-8');
    expect(port).not.toHaveClass('border-border-strong');
  });

  it('passes the ref on', () => {
    let element: HTMLInputElement | null = null;
    render(<Input aria-label="R" ref={(e) => void (element = e)} />);
    expect(element).toBeInstanceOf(HTMLInputElement);
  });
});

describe('Tooltip', () => {
  it('describes its control, shows on focus and hover, hides on Escape and blur', async () => {
    vi.useFakeTimers();
    try {
      render(
        <Tooltip content="Runs at the next start">
          <button type="button">Apply</button>
        </Tooltip>,
      );
      const button = screen.getByRole('button', { name: 'Apply' });
      expect(button).toHaveAccessibleDescription('Runs at the next start');
      expect(screen.queryByRole('tooltip')).toBeNull();

      act(() => button.focus());
      expect(screen.getByRole('tooltip')).toHaveTextContent('Runs at the next start');
      act(() => document.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape' })));
      expect(screen.queryByRole('tooltip')).toBeNull();
      act(() => button.blur());

      act(() => button.dispatchEvent(new MouseEvent('mouseover', { bubbles: true })));
      expect(screen.queryByRole('tooltip'), 'not before the delay').toBeNull();
      act(() => vi.advanceTimersByTime(400));
      expect(screen.getByRole('tooltip')).toBeVisible();
      act(() => button.dispatchEvent(new MouseEvent('mouseout', { bubbles: true })));
      expect(screen.queryByRole('tooltip')).toBeNull();
    } finally {
      vi.useRealTimers();
    }
  });

  it('keeps a description the control already has', () => {
    render(
      <>
        <span id="own">Own</span>
        <Tooltip content="Tip">
          <button type="button" aria-describedby="own">
            B
          </button>
        </Tooltip>
      </>,
    );
    expect(screen.getByRole('button', { name: 'B' })).toHaveAccessibleDescription('Own Tip');
  });
});

describe('ConfirmDialog', () => {
  it('asks, with Cancel first and the action last; busy holds both', async () => {
    const user = userEvent.setup();
    const onConfirm = vi.fn();
    const onClose = vi.fn();
    const { rerender } = render(
      <ConfirmDialog open title="Delete 3 schedules?" description="They stop running." confirmLabel="Delete 3 schedules" cancelLabel="Cancel" tone="danger" onConfirm={onConfirm} onClose={onClose} />,
    );
    const dialog = screen.getByRole('dialog', { name: 'Delete 3 schedules?' });
    expect(dialog).toHaveAccessibleDescription('They stop running.');
    const buttons = screen.getAllByRole('button');
    expect(buttons.map((b) => b.textContent)).toEqual(['Cancel', 'Delete 3 schedules']);
    await user.click(buttons[1]!);
    expect(onConfirm).toHaveBeenCalledTimes(1);
    await user.click(buttons[0]!);
    expect(onClose).toHaveBeenCalledTimes(1);

    rerender(
      <ConfirmDialog open busy title="Delete 3 schedules?" confirmLabel="Delete 3 schedules" cancelLabel="Cancel" tone="danger" onConfirm={onConfirm} onClose={onClose} />,
    );
    await user.click(screen.getByRole('button', { name: 'Delete 3 schedules' }));
    await user.click(screen.getByRole('button', { name: 'Cancel' }));
    expect(onConfirm).toHaveBeenCalledTimes(1);
    expect(onClose).toHaveBeenCalledTimes(1);
  });
});
