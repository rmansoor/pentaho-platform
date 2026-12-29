/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useRef, useState } from 'react';
import { Blockable } from '../../shell/Blockable';
import { ExternalLink } from 'lucide-react';
import { ContentFrame } from './ContentFrame';
import { ContentActions } from './ContentActions';
import { isStudioToolUrl } from './studio-tools';
import type { SaveAsTarget } from './SaveAsDialog';
import { t } from '../../i18n';

/** Only same-origin content under /pentaho/ is shown; anything else is refused. */
export function safeContentUrl(url: string): string | null {
  try {
    const parsed = new URL(url, window.location.origin);
    if (parsed.origin !== window.location.origin) return null;
    if (!parsed.pathname.startsWith('/pentaho/')) return null;
    return parsed.pathname + parsed.search + parsed.hash;
  } catch {
    return null;
  }
}

/** A plugin page opened by URL (mantle_openTab, openURL, urlCommand). */
export function ContentPage({ url, title }: { url: string; title: string }) {
  const src = safeContentUrl(url);
  const frameHost = useRef<HTMLDivElement>(null);
  const [reloads, setReloads] = useState(0);
  // New content (File › New) has no file until Save as gives it one; then Save writes there.
  const [saved, setSaved] = useState<{ target: SaveAsTarget; path: string } | null>(null);
  const heading = saved ? saved.target.name : title || t('files.viewer.content');
  // A Studio tool has its own title bar with Save, Save as and Refresh; the tab names it (CWBA-780).
  const studioTool = isStudioToolUrl(src);
  return (
    <div className="-mx-4 -mb-6 flex h-[calc(100dvh-var(--hx-topbar-h)-var(--hx-tabs-h,0px))] flex-col md:-mx-8">
      {studioTool && <h1 className="sr-only">{heading}</h1>}
      {!studioTool && <Blockable><header className="flex flex-wrap items-center gap-3 px-4 pb-3 md:px-8">
        <h1 className="m-0 min-w-0 flex-1 truncate text-[22px] font-extrabold tracking-[-0.02em]">{heading}</h1>
        {src && (
          <div role="toolbar" aria-label={t('files.viewer.toolbar')} className="flex flex-wrap items-center gap-2">
            <ContentActions
              frameHost={frameHost}
              onRefresh={() => setReloads((n) => n + 1)}
              saveTarget={saved?.target ?? null}
              onSaved={(target, path) => setSaved({ target, path })}
            />
            <a
              href={src}
              target="_blank"
              rel="noopener"
              className="inline-flex h-9 items-center gap-2 rounded-control border border-border-strong bg-surface px-3.5 text-[13px] font-semibold text-fg no-underline hover:bg-accent-soft"
            >
              <ExternalLink size={15} aria-hidden="true" />
              {t('files.viewer.newWindow')}
            </a>
          </div>
        )}
      </header></Blockable>}
      <div ref={frameHost} className="min-h-0 flex-1 border-t border-divider bg-surface">
        {src ? (
          <ContentFrame key={`${src}#${reloads}`} src={src} title={title || t('files.viewer.content')} />
        ) : (
          <p role="alert" className="m-0 p-8 text-fg-muted">
            {t('files.viewer.outside')}
          </p>
        )}
      </div>
    </div>
  );
}
