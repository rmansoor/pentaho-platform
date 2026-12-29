/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { beforeAll, describe, expect, it, vi } from 'vitest';
import { DIAGRAM_LABELS_DE, RunDiagram, type DiagramHop, type DiagramNode } from './index';

const node = (key: string, more: Partial<DiagramNode> = {}): DiagramNode => ({ key, name: key, type: 'Dummy', category: 'Flow', x: 0, y: 0, ...more });
const hop = (from: string, to: string, more: Partial<DiagramHop> = {}): DiagramHop => ({ key: `${from}>${to}`, from, to, kind: 'normal', enabled: true, ...more });

// jsdom has no layout, so nothing ever changes size.
beforeAll(() => {
  vi.stubGlobal(
    'ResizeObserver',
    class {
      observe() {}
      unobserve() {}
      disconnect() {}
    },
  );
});

describe('RunDiagram', () => {
  it('says what each step is and does in one sentence', () => {
    const { container } = render(
      <RunDiagram
        label="Diagram of load_dw"
        hops={[]}
        nodes={[
          node('Read', { category: 'Input', copies: 4, badge: { state: 'running', written: 12_400 } }),
          node('Write', { badge: { state: 'error', written: 1 }, mark: { type: 'warning', text: 'Slow' } }),
          node('Odd', { pluginMissing: true }),
        ]}
      />,
    );
    expect(screen.getByRole('group', { name: 'Diagram of load_dw' })).toBeInTheDocument();
    expect(screen.getByRole('img', { name: 'Read, Input, 4 copies run in parallel, Running, 12,400 rows written' })).toBeInTheDocument();
    expect([...container.querySelectorAll('.hxd-badge')].map((b) => b.textContent)).toEqual(['12k', '!']);
    expect(screen.getByRole('img', { name: 'Write, Flow, Failed, 1 row written, Warning: Slow' })).toHaveAttribute('data-tone', 'error');
    expect(screen.getByRole('img', { name: 'Odd, Missing plugin' })).toBeInTheDocument();
  });

  it('tells two entries with the same name apart by key', async () => {
    const onOpen = vi.fn();
    render(<RunDiagram label="d" hops={[]} nodes={[node('a', { name: 'Load' }), node('b', { name: 'Load' })]} onOpen={onOpen} />);
    const buttons = screen.getAllByRole('button', { name: /^Open Load/ });
    expect(buttons).toHaveLength(2);
    buttons[1]!.focus();
    await userEvent.keyboard('{Enter}');
    expect(onOpen).toHaveBeenCalledExactlyOnceWith(expect.objectContaining({ key: 'b' }));
  });

  it('draws each kind of hop, and leaves out one that leads nowhere', () => {
    const { container } = render(
      <RunDiagram
        label="d"
        nodes={[node('a'), node('b', { x: 300 }), node('c', { x: 600 })]}
        hops={[hop('a', 'b', { kind: 'success' }), hop('b', 'c', { kind: 'error', enabled: false }), hop('a', 'gone')]}
      />,
    );
    expect([...container.querySelectorAll('.react-flow__edge-path')].map((p) => p.getAttribute('marker-end')?.replace(/^.*-/, ''))).toEqual(['success)', 'off)']);
  });

  it('is compact where cards would overlap, stays so while figures arrive, and can be switched', async () => {
    const tight = [node('a'), node('b', { x: 110 })];
    const { container, rerender } = render(<RunDiagram label="d" hops={[]} nodes={[]} />);
    rerender(<RunDiagram label="d" hops={[]} nodes={tight} />);
    const looks = () => [...container.querySelectorAll('.hxd-node')].map((n) => n.getAttribute('data-density'));
    expect(looks()).toEqual(['compact', 'compact']);
    rerender(<RunDiagram label="d" hops={[]} nodes={[node('a'), node('b', { x: 900 })]} />);
    expect(looks()).toEqual(['compact', 'compact']);
    await userEvent.click(screen.getByRole('button', { name: 'Show steps as cards' }));
    expect(looks()).toEqual(['card', 'card']);
    expect(screen.getByRole('button', { name: 'Show steps compact' })).toBeInTheDocument();
  });

  it('can be read in German', () => {
    render(<RunDiagram label="d" labels={DIAGRAM_LABELS_DE} hops={[]} nodes={[node('Lesen', { badge: { state: 'done', written: 12_400 } })]} onOpen={() => {}} />);
    expect(screen.getByRole('button', { name: 'Lesen öffnen: Lesen, Flow, Beendet, 12.400 Zeilen geschrieben' })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Alles zeigen' })).toBeInTheDocument();
  });

  it('shows notes as text and changes nothing', () => {
    const { container } = render(<RunDiagram label="d" hops={[]} nodes={[node('a')]} notes={[{ key: 'n', text: 'Runs at <b>six</b>', x: 0, y: 100 }]} />);
    expect(screen.getByText('Runs at <b>six</b>')).toBeInTheDocument();
    expect(container.querySelector('textarea, input, .react-flow__resize-control')).toBeNull();
  });

  it("shows how long an entry took instead of rows, and makes a button only of what can be opened", async () => {
    const onOpen = vi.fn();
    const { container } = render(
      <RunDiagram
        label="Diagram of load_dw"
        hops={[]}
        onOpen={onOpen}
        nodes={[
          node('Start', { category: 'General', opens: false, badge: { state: 'done', took: '2 s' } }),
          node('Load', { category: 'General', opens: true, badge: { state: 'running', took: '28 s' } }),
          node('Mail', { category: 'Mail', opens: false, badge: { state: 'paused' } }),
        ]}
      />,
    );
    expect(screen.getByRole('img', { name: 'Start, General, Finished, 2 s' })).toBeInTheDocument();
    expect(screen.getByRole('img', { name: 'Mail, Mail, Paused' })).toBeInTheDocument();
    expect([...container.querySelectorAll('.hxd-badge')].map((b) => b.textContent)).toEqual(['2 s', '28 s', 'Ⅱ']);
    expect(container.querySelectorAll('button.hxd-node')).toHaveLength(1);
    // The mouse works through diagram.css, which jsdom doesn't load.
    screen.getByRole('button', { name: /^Open Load/ }).focus();
    await userEvent.keyboard('{Enter}');
    expect(onOpen.mock.calls[0]![0].key).toBe('Load');
  });
  it('lets what does not open be chosen, and outlines the chosen one', async () => {
    const onOpen = vi.fn();
    const onSelect = vi.fn();
    const { rerender } = render(
      <RunDiagram label="d" hops={[]} onOpen={onOpen} onSelect={onSelect} nodes={[node('Start', { opens: false }), node('Load', { opens: true })]} />,
    );
    const start = screen.getByRole('button', { name: /^Choose Start/ });
    expect(start).toHaveAttribute('aria-pressed', 'false');
    expect(start).not.toHaveAttribute('data-focus');
    start.focus();
    await userEvent.keyboard('{Enter}');
    expect(onSelect).toHaveBeenCalledExactlyOnceWith(expect.objectContaining({ key: 'Start' }));
    expect(onOpen).not.toHaveBeenCalled();
    // What opens still opens.
    expect(screen.getByRole('button', { name: /^Open Load/ })).not.toHaveAttribute('aria-pressed');

    rerender(<RunDiagram label="d" hops={[]} onOpen={onOpen} onSelect={onSelect} selected="Start" nodes={[node('Start', { opens: false }), node('Load', { opens: true })]} />);
    expect(screen.getByRole('button', { name: /^Choose Start/ })).toHaveAttribute('aria-pressed', 'true');
    expect(screen.getByRole('button', { name: /^Choose Start/ })).toHaveAttribute('data-focus', 'true');
  });
});
