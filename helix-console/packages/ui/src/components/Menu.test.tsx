import { useState } from 'react';
import { describe, expect, it, vi } from 'vitest';
import { render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { Menu, type MenuItem } from './Menu';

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
