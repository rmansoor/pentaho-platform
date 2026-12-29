/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useState } from 'react';
import { describe, expect, it, vi } from 'vitest';
import { act, render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { Menu, placeMenu, type MenuItem } from './Menu';
import { ContextMenu } from './ContextMenu';

/* CWBA-170: checkbox and radio items. */

function Settings({ onAction }: { onAction: () => void }) {
  const [tree, setTree] = useState(true);
  const [size, setSize] = useState<'s' | 'l'>('s');
  const items: MenuItem[] = [
    { label: 'Folder tree', type: 'checkbox', checked: tree, onSelect: () => setTree((v) => !v) },
    { label: 'Small', type: 'radio', checked: size === 's', onSelect: () => setSize('s'), separatorBefore: true },
    { label: 'Large', type: 'radio', checked: size === 'l', onSelect: () => setSize('l') },
    { label: 'Refresh', onSelect: onAction, separatorBefore: true },
  ];
  return <Menu items={items} trigger={(props) => <button {...props}>View</button>} />;
}

describe('Menu choices', () => {
  it('says whether each choice is checked, and keeps the menu open when one changes', async () => {
    const user = userEvent.setup();
    render(<Settings onAction={vi.fn()} />);
    await user.click(screen.getByRole('button', { name: 'View' }));
    const tree = screen.getByRole('menuitemcheckbox', { name: 'Folder tree' });
    expect(tree).toHaveAttribute('aria-checked', 'true');
    expect(screen.getByRole('menuitemradio', { name: 'Small' })).toHaveAttribute('aria-checked', 'true');
    expect(screen.getByRole('menuitemradio', { name: 'Large' })).toHaveAttribute('aria-checked', 'false');

    await user.click(tree);
    expect(screen.getByRole('menuitemcheckbox', { name: 'Folder tree' })).toHaveAttribute('aria-checked', 'false');
    await user.click(screen.getByRole('menuitemradio', { name: 'Large' }));
    expect(screen.getByRole('menuitemradio', { name: 'Large' })).toHaveAttribute('aria-checked', 'true');
    expect(screen.getByRole('menuitemradio', { name: 'Small' })).toHaveAttribute('aria-checked', 'false');
    expect(screen.getByRole('menu')).toBeInTheDocument();
  });

  it('keyboard: arrows move over every kind of item, Space and Enter change a choice, Escape closes', async () => {
    const user = userEvent.setup();
    const onAction = vi.fn();
    render(<Settings onAction={onAction} />);
    screen.getByRole('button', { name: 'View' }).focus();
    await user.keyboard('{ArrowDown}');
    expect(screen.getByRole('menuitemcheckbox', { name: 'Folder tree' })).toHaveFocus();
    await user.keyboard(' ');
    expect(screen.getByRole('menuitemcheckbox', { name: 'Folder tree' })).toHaveAttribute('aria-checked', 'false');
    await user.keyboard('{Enter}');
    expect(screen.getByRole('menuitemcheckbox', { name: 'Folder tree' })).toHaveAttribute('aria-checked', 'true');
    await user.keyboard('{ArrowDown}{ArrowDown}');
    expect(screen.getByRole('menuitemradio', { name: 'Large' })).toHaveFocus();
    await user.keyboard(' ');
    expect(screen.getByRole('menuitemradio', { name: 'Large' })).toHaveAttribute('aria-checked', 'true');
    await user.keyboard('{ArrowDown}');
    expect(screen.getByRole('menuitem', { name: 'Refresh' })).toHaveFocus();
    await user.keyboard('{Escape}');
    expect(screen.queryByRole('menu')).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'View' })).toHaveFocus();
    expect(onAction).not.toHaveBeenCalled();
  });

  it('a plain item still closes the menu when chosen', async () => {
    const user = userEvent.setup();
    const onAction = vi.fn();
    render(<Settings onAction={onAction} />);
    await user.click(screen.getByRole('button', { name: 'View' }));
    await user.click(screen.getByRole('menuitem', { name: 'Refresh' }));
    expect(onAction).toHaveBeenCalledTimes(1);
    expect(screen.queryByRole('menu')).not.toBeInTheDocument();
  });
});

/* CWBA-775, CWBA-776: the open menu stays inside the window and isn't cut off by the box it is in. */
describe('Menu placement', () => {
  const view = { width: 1024, height: 768 };
  const menu = { width: 220, height: 300 };

  it('opens below its button when it fits, lined up with its start or end', () => {
    const button = { top: 100, bottom: 136, left: 600, right: 636 };
    expect(placeMenu(button, menu, view, 'start')).toEqual({ top: 142, left: 600 });
    expect(placeMenu(button, menu, view, 'end')).toEqual({ top: 142, left: 416 });
  });

  it('opens above a button at the foot of the window, as the account menu does', () => {
    const button = { top: 712, bottom: 752, left: 8, right: 240 };
    expect(placeMenu(button, menu, view, 'start')).toEqual({ top: 406, left: 8 });
  });

  it('keeps inside the window sideways', () => {
    expect(placeMenu({ top: 10, bottom: 40, left: 950, right: 990 }, menu, view, 'start').left).toBe(1024 - 8 - 220);
    expect(placeMenu({ top: 10, bottom: 40, left: 2, right: 40 }, menu, view, 'end').left).toBe(8);
  });

  it('scrolls inside on the roomier side when it fits on neither', () => {
    const tall = { width: 220, height: 900 };
    expect(placeMenu({ top: 200, bottom: 236, left: 10, right: 40 }, tall, view, 'start')).toEqual({ top: 242, left: 10, maxHeight: 768 - 8 - 242 });
    expect(placeMenu({ top: 600, bottom: 636, left: 10, right: 40 }, tall, view, 'start')).toEqual({ top: 8, left: 10, maxHeight: 600 - 6 - 8 });
  });

  it('is drawn outside a box that cuts off its overflow, and Tab goes on from its button', async () => {
    const user = userEvent.setup();
    render(
      <>
        <div data-testid="card" style={{ overflow: 'hidden', height: 40 }}>
          <Menu items={[{ label: 'Rename', onSelect: vi.fn() }, { label: 'Send to trash', onSelect: vi.fn() }]} trigger={(props) => <button {...props}>More</button>} />
        </div>
        <button>After</button>
      </>,
    );
    await user.click(screen.getByRole('button', { name: 'More' }));
    const menuEl = screen.getByRole('menu');
    expect(screen.getByTestId('card')).not.toContainElement(menuEl);
    expect(menuEl).toHaveClass('fixed');
    expect(menuEl.style.visibility).not.toBe('hidden');
    expect(screen.getByRole('menuitem', { name: 'Rename' })).toHaveFocus();
    await user.tab();
    expect(screen.queryByRole('menu')).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'After' })).toHaveFocus();
  });
});

/* CWBA-1095: closing when the focus goes into a frame (a Studio editor), and on Escape anywhere in the page.
   CWBA-1091: a menu whose items can't be used yet still takes the keys. */
describe('Menu closing', () => {
  const plain = (onAction = vi.fn()): MenuItem[] => [
    { label: 'Open', onSelect: onAction },
    { label: 'Rename', onSelect: onAction },
  ];

  it('closes when the window loses the focus, as to a Studio editor frame, without taking the focus back', async () => {
    const user = userEvent.setup();
    render(<Menu items={plain()} trigger={(props) => <button {...props}>Tabs</button>} />);
    await user.click(screen.getByRole('button', { name: 'Tabs' }));
    expect(screen.getByRole('menu')).toBeInTheDocument();
    act(() => {
      window.dispatchEvent(new FocusEvent('blur'));
    });
    expect(screen.queryByRole('menu')).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Tabs' })).toHaveAttribute('aria-expanded', 'false');
    expect(screen.getByRole('button', { name: 'Tabs' })).not.toHaveFocus();
  });

  it('stays open while the focus moves between its items, and on hover-out', async () => {
    const user = userEvent.setup();
    render(<Menu items={plain()} trigger={(props) => <button {...props}>Tabs</button>} />);
    await user.click(screen.getByRole('button', { name: 'Tabs' }));
    await user.keyboard('{ArrowDown}');
    expect(screen.getByRole('menuitem', { name: 'Rename' })).toHaveFocus();
    await user.unhover(screen.getByRole('menu'));
    expect(screen.getByRole('menu')).toBeInTheDocument();
  });

  it('closes on Escape with the focus outside it, and gives the focus to its button', async () => {
    const user = userEvent.setup();
    render(
      <>
        <Menu items={plain()} trigger={(props) => <button {...props}>Tabs</button>} />
        <input aria-label="Filter" />
      </>,
    );
    await user.click(screen.getByRole('button', { name: 'Tabs' }));
    screen.getByRole('button', { name: 'Tabs' }).focus();
    await user.keyboard('{Escape}');
    expect(screen.queryByRole('menu')).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Tabs' })).toHaveFocus();
  });

  it('Escape is taken once: the page around it (a dialog) sees it handled', async () => {
    const user = userEvent.setup();
    const seen: boolean[] = [];
    const listen = (e: KeyboardEvent) => e.key === 'Escape' && seen.push(e.defaultPrevented);
    render(<Menu items={plain()} trigger={(props) => <button {...props}>Tabs</button>} />);
    await user.click(screen.getByRole('button', { name: 'Tabs' }));
    window.addEventListener('keydown', listen);
    try {
      await user.keyboard('{Escape}');
    } finally {
      window.removeEventListener('keydown', listen);
    }
    expect(screen.queryByRole('menu')).not.toBeInTheDocument();
    expect(seen).toEqual([true]);
  });

  it('with no item usable yet, the menu takes the focus, Escape closes it, and the first usable item takes the focus over', async () => {
    const user = userEvent.setup();
    function Loading() {
      const [ready, setReady] = useState(false);
      const items: MenuItem[] = [
        { label: 'Paste', onSelect: vi.fn(), disabled: true },
        { label: 'Download this folder', onSelect: vi.fn(), disabled: !ready },
      ];
      return (
        <>
          <Menu items={items} trigger={(props) => <button {...props}>More actions</button>} />
          <button onClick={() => setReady(true)}>loaded</button>
        </>
      );
    }
    render(<Loading />);
    screen.getByRole('button', { name: 'More actions' }).focus();
    await user.keyboard('{Enter}');
    expect(screen.getByRole('menu')).toHaveFocus();
    await user.keyboard('{Escape}');
    expect(screen.queryByRole('menu')).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'More actions' })).toHaveFocus();

    await user.keyboard('{Enter}');
    expect(screen.getByRole('menu')).toHaveFocus();
    act(() => {
      screen.getByRole('button', { name: 'loaded' }).click();
    });
    expect(screen.getByRole('menuitem', { name: 'Download this folder' })).toHaveFocus();
  });
});

describe('ContextMenu closing (CWBA-1095)', () => {
  it('closes when the window loses the focus, and on Escape with the focus outside it', () => {
    const onClose = vi.fn();
    render(<ContextMenu at={{ x: 10, y: 10 }} label="Actions" items={[{ label: 'Open', onSelect: vi.fn() }]} onClose={onClose} />);
    act(() => {
      window.dispatchEvent(new FocusEvent('blur'));
    });
    expect(onClose).toHaveBeenCalledTimes(1);
    act(() => {
      document.body.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true }));
    });
    expect(onClose).toHaveBeenCalledTimes(2);
  });
});
