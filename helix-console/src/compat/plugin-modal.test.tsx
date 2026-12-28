/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { afterEach, describe, expect, it, vi } from 'vitest';
import { act, fireEvent, screen, waitFor } from '@testing-library/react';
import { renderApp } from '../test/render-app';
import { createMantleBridge, type BridgeDeps } from './mantle-bridge';
import { asConsole, resetPluginModal, usePluginModal } from './plugin-modal';

type Win = Record<string, (...args: unknown[]) => unknown> & { mantle_initialized?: boolean };
const win = () => window as unknown as Win;
const notify = (shown: boolean) => act(() => void win().mantle_notifyGlasspaneListeners!(shown));

afterEach(() => resetPluginModal());

describe('A plugin dialog blocks the console behind it (CWBA-829)', () => {
  it('counts nested plugin dialogs, but not the console’s own', () => {
    const bridge = createMantleBridge({ warn: vi.fn() } as unknown as BridgeDeps);
    const listener = { glassPaneShown: vi.fn(), glassPaneHidden: vi.fn() };
    bridge.addGlassPaneListener(listener);

    bridge.mantle_notifyGlasspaneListeners(true);
    bridge.mantle_notifyGlasspaneListeners(true);
    expect(usePluginModal.getState().open).toBe(2);
    bridge.mantle_notifyGlasspaneListeners(false);
    expect(usePluginModal.getState().open).toBe(1);
    bridge.mantle_notifyGlasspaneListeners(false);
    bridge.mantle_notifyGlasspaneListeners(false); // one too many: never below zero
    expect(usePluginModal.getState().open).toBe(0);

    // The console's own dialog: plugins still hear of it, the console isn't blocked by it.
    asConsole(() => bridge.mantle_notifyGlasspaneListeners(true));
    expect(usePluginModal.getState().open).toBe(0);
    expect(listener.glassPaneShown).toHaveBeenCalledTimes(2);
  });

  it('dims and blocks the top bar, the menu and the content header, not the plugin frame', async () => {
    await renderApp('/home');
    await waitFor(() => expect(win().mantle_initialized).toBe(true));
    act(() => void win().mantle_openTab!('cache', 'CDA cache', '/pentaho/plugin/cda/api/manageCache'));
    const frame = await screen.findByTitle('CDA cache');
    const newButton = screen.getByRole('button', { name: /^New/ });
    expect(newButton.closest('[inert]')).toBeNull();

    notify(true);
    expect(newButton.closest('[inert]')).not.toBeNull();
    expect(screen.getByRole('link', { name: 'Home' }).closest('[inert]')).not.toBeNull();
    expect(screen.getAllByTestId('console-dim').length).toBeGreaterThanOrEqual(2);
    expect(frame.closest('[inert]')).toBeNull();
    expect(document.activeElement, 'focus moves into the frame, so Escape reaches the dialog').toBe(frame);

    // Console shortcuts wait while the plugin's dialog is open.
    fireEvent.keyDown(window, { key: 'k', ctrlKey: true });
    expect(screen.queryByRole('dialog', { name: /command|go to/i })).not.toBeInTheDocument();

    notify(false);
    expect(newButton.closest('[inert]')).toBeNull();
    expect(screen.queryByTestId('console-dim')).not.toBeInTheDocument();
  });

  it('forgets the dialogs of a page that goes away', async () => {
    const { router } = await renderApp('/home');
    await waitFor(() => expect(win().mantle_initialized).toBe(true));
    act(() => void win().mantle_openTab!('cache', 'CDA cache', '/pentaho/plugin/cda/api/manageCache'));
    await screen.findByTitle('CDA cache');
    notify(true);
    expect(usePluginModal.getState().open).toBe(1);

    await act(async () => void (await router.navigate({ to: '/home' } as never)));
    await waitFor(() => expect(screen.queryByTitle('CDA cache')).not.toBeInTheDocument());
    expect(usePluginModal.getState().open).toBe(0);
    expect(screen.queryByTestId('console-dim')).not.toBeInTheDocument();
  });
});
