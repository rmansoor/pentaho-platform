/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useEffect, useRef, useState } from 'react';
import type { PluginAdminPanel } from '../../api/plugin-menu';
import { activateAdminPanel, onAdminPanelRegistered } from '../../compat/plugin-state';
import { ContentFrame } from '../viewer/ContentFrame';

/**
 * An Administration panel a plugin declares (an "admin.perspective.overlay.*" overlay, as for PUC): the plugin's
 * own page, in the console's content frame. It fills the rest of the window and scrolls inside. A page that
 * registers itself (mantle_registerSysAdminPanel, CWBA-41 PLG-02) is told when it is shown: activate().
 *
 * A page that keeps its place after the "#" of its address (the open worker or run in Tray, CWDI-246) gets it back
 * through `at`, and `onAt` hears when it changes. The page makes the browser's history steps itself, so Back works
 * inside the frame, and the console only repeats the place in its own address.
 */
export function PluginPanelTab({ panel, at = '', onAt }: { panel: PluginAdminPanel; at?: string; onAt?: (at: string) => void }) {
  // Only the place it starts at: a new src would load the page again.
  const [src] = useState(at && !panel.url.includes('#') ? `${panel.url}#${at}` : panel.url);
  const report = useRef(onAt);
  useEffect(() => {
    report.current = onAt;
  });
  const follow = (frame: HTMLIFrameElement) => {
    const page = frame.contentWindow;
    const tell = () => {
      try {
        report.current?.(page!.location.hash.slice(1));
      } catch {
        // The frame shows a page of another origin: its address isn't ours to read.
      }
    };
    try {
      page?.addEventListener('hashchange', tell);
      tell();
    } catch {
      // As above.
    }
  };
  useEffect(() => {
    // Shown again with the page already registered, or the page registering as it loads.
    activateAdminPanel(panel.id);
    return onAdminPanelRegistered((id) => id === panel.id && activateAdminPanel(id));
  }, [panel.id]);
  return (
    <div className="h-[calc(100dvh-200px)] min-h-[420px] overflow-hidden rounded-card">
      <ContentFrame src={src} title={panel.label} onLoad={follow} />
    </div>
  );
}
