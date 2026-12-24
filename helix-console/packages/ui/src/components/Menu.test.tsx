import { useState } from 'react';
import { describe, expect, it, vi } from 'vitest';
import { render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { Menu, placeMenu, type MenuItem } from './Menu';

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
