/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { Component, type ErrorInfo, type ReactNode } from 'react';
import { Link, useRouterState } from '@tanstack/react-router';
import { useQueryClient, type QueryClient } from '@tanstack/react-query';
import { Bug, FolderClosed, House, Lock } from 'lucide-react';
import { Button } from '@helix/ui';
import { useSession } from '../api/repo-context';
import { NAV_ITEMS } from './nav-items';
import { SystemState } from './SystemState';
import { DEFAULT_FOLDER } from '../features/files/paths';
import { t } from '../i18n';

const linkClass =
  'inline-flex h-9 items-center gap-2 rounded-control border border-border-strong bg-surface px-3.5 text-[13px] font-semibold text-fg no-underline hover:bg-accent-soft';

/** Links back to safe ground, for the state pages. */
export function SafeLinks() {
  return (
    <>
      <Link to="/home" className={linkClass}>
        <House size={15} aria-hidden="true" />
        {t('shell.nav.home')}
      </Link>
      <Link to="/files" search={{ path: DEFAULT_FOLDER }} className={linkClass}>
        <FolderClosed size={15} aria-hidden="true" />
        {t('shell.nav.files')}
      </Link>
    </>
  );
}

/** The console area a path belongs to (its first segment), from the router's path without the base path. */
export function areaOf(pathname: string): string {
  const segment = pathname.replace(/^\/+/, '').split('/');
  // The router may report the path with the console's base path ("/pentaho/console/admin").
  const i = segment.indexOf('console');
  return `/${(i >= 0 ? segment[i + 1] : segment[0]) ?? ''}`;
}

/**
 * Around every area (CWBA-42): a user without the permission an area needs gets the no-permission page,
 * never the area itself (SYS-S3); an area that throws shows its own error with an ID and Reload area,
 * and the rest of the console keeps working (SYS-S5).
 */
export function AreaGuard({ children }: { children: ReactNode }) {
  const pathname = useRouterState({ select: (s) => s.location.pathname });
  const session = useSession();
  const queryClient = useQueryClient();
  const area = areaOf(pathname);
  const item = NAV_ITEMS.find((n) => n.to === area);
  if (item?.requires && session.data && !session.data.permissions[item.requires]) {
    return (
      <SystemState icon={Lock} title={t('shell.states.noPermissionTitle')} actions={<SafeLinks />}>
        {t('shell.states.noPermission', { area: t(item.label) })}
      </SystemState>
    );
  }
  return (
    <AreaErrorBoundary key={area} queryClient={queryClient}>
      {children}
    </AreaErrorBoundary>
  );
}

/** A short ID to quote when reporting the error; the same ID is in the browser log with the details. */
const newErrorId = () => Math.random().toString(36).slice(2, 8).toUpperCase();

interface BoundaryState {
  error: Error | null;
  id: string;
}

class AreaErrorBoundary extends Component<{ children: ReactNode; queryClient: QueryClient }, BoundaryState> {
  state: BoundaryState = { error: null, id: '' };

  static getDerivedStateFromError(error: Error): BoundaryState {
    return { error, id: newErrorId() };
  }

  componentDidCatch(error: Error, info: ErrorInfo) {
    console.error(`[helix] error ${this.state.id || '?'} in an area of the console:`, error, info.componentStack);
  }

  reload = () => {
    // Fetch the area's data again, then render it again.
    void this.props.queryClient.resetQueries();
    this.setState({ error: null, id: '' });
  };

  render() {
    if (!this.state.error) return this.props.children;
    return (
      <SystemState
        icon={Bug}
        title={t('shell.states.areaFailedTitle')}
        actions={
          <>
            <Button size="sm" variant="primary" onClick={this.reload}>
              {t('shell.states.reloadArea')}
            </Button>
            <SafeLinks />
          </>
        }
      >
        <p className="m-0">{t('shell.states.areaFailed')}</p>
        <p className="m-0 mt-2 text-[13px]">
          {t('shell.states.errorId')} <code className="font-mono font-semibold text-fg">{this.state.id}</code>
        </p>
      </SystemState>
    );
  }
}
