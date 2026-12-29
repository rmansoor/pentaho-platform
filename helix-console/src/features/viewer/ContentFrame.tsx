/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useEffect, useId, useRef } from 'react';
import type { MantleEvent } from '../../compat/mantle-bridge';
import { resetContentState } from '../../compat/content-state';
import { resetPluginModal, useConsoleBlocked } from '../../compat/plugin-modal';

/**
 * The single frame that shows plugin content. Gives the frame an id and, when it goes away,
 * fires the GenericEvent "tabClosing" the GWT console fired for a closing tab, which pages such as
 * the report viewer use to release resources.
 */
export function ContentFrame({ src, title, onLoad }: { src: string; title: string; /** Each time a page has loaded in the frame. */ onLoad?: (frame: HTMLIFrameElement) => void }) {
  const id = `helix-content-${useId().replace(/[^a-zA-Z0-9]/g, '')}`;
  // A new page starts with no Edit or Save until it asks for them (enableContentEdit, enableSave).
  // Nor any open dialog (CWBA-829): the console never stays blocked by a page that went away.
  useEffect(() => {
    resetContentState();
    resetPluginModal();
    return () => {
      resetContentState();
      resetPluginModal();
    };
  }, [src]);
  // CWBA-829: when the page opens a dialog, the console's chrome turns inert, so focus left there would be lost and
  // Escape wouldn't reach the dialog. Move it into the frame, where the dialog has put its own focus.
  const frame = useRef<HTMLIFrameElement>(null);
  const blocked = useConsoleBlocked();
  useEffect(() => {
    const f = frame.current;
    if (blocked && f && document.activeElement !== f) f.focus({ preventScroll: true });
  }, [blocked]);
  useEffect(
    () => () => {
      const fire = (window as unknown as { mantle_fireEvent?: (t: string, e: MantleEvent) => void }).mantle_fireEvent;
      fire?.('GenericEvent', { eventSubType: 'tabClosing', stringParam: id });
    },
    [id],
  );
  return (
    <iframe
      ref={frame}
      id={id}
      name={id}
      src={src}
      title={title}
      onLoad={onLoad && ((e) => onLoad(e.currentTarget))}
      className="block h-full w-full border-0"
      // Plugin content is same-origin and needs scripts, forms, popups (export) and downloads.
      // With allow-scripts + allow-same-origin this does not isolate the content (it is the
      // server's own); it does stop plugin pages from navigating the console window away.
      sandbox="allow-scripts allow-same-origin allow-forms allow-popups allow-downloads allow-modals"
    />
  );
}

