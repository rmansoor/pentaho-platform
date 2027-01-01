/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useCallback, useEffect, useRef, useState, type ReactNode } from 'react';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { Info, Lock } from 'lucide-react';
import { Card, Checkbox, Tooltip, cn, toast } from '@helix/ui';
import { adminKeys, useAdminSource, useRolePermissions, type RolePermissions } from '../../api/admin';
import { QueryError } from '../files/QueryError';
import { t } from '../../i18n';
import { useRefreshHidden } from '../../api/hidden';

type Group = 'content' | 'data' | 'administration' | 'other';
type Help =
  | 'read'
  | 'create'
  | 'execute'
  | 'schedule'
  | 'publish'
  | 'executeSchedules'
  | 'administerSecurity'
  | 'managePlugins'
  | 'manageBranding'
  | 'sharedConnections'
  | 'manageDataSources'
  | 'certifyDatasets'
  | 'writeQueries';

/**
 * The permissions the platform and its plugins define (IAuthorizationAction names), with their column group and
 * a plain explanation (CWBA-785 AD2). A permission not listed here goes under Other, explained by the server's
 * description when it sends one (CWBA-852). The console's own texts come first: they are written for this page and
 * translated in every console language, while a server text falls back to English where its plugin has no translation.
 */
const KNOWN: Record<string, [Group, Help]> = {
  'org.pentaho.repository.read': ['content', 'read'],
  'org.pentaho.repository.create': ['content', 'create'],
  'org.pentaho.repository.execute': ['content', 'execute'],
  'org.pentaho.scheduler.manage': ['content', 'schedule'],
  'org.pentaho.security.publish': ['content', 'publish'],
  'org.pentaho.platform.dataaccess.datasource.security.manage': ['data', 'manageDataSources'],
  'org.pentaho.platform.dataaccess.dataset.security.certify': ['data', 'certifyDatasets'],
  'org.pentaho.studio.reporting.writeQueries': ['data', 'writeQueries'],
  'org.pentaho.repository.use-shared-connections': ['data', 'sharedConnections'],
  'org.pentaho.scheduler.execute': ['administration', 'executeSchedules'],
  'org.pentaho.helix.plugins.manage': ['administration', 'managePlugins'],
  'org.pentaho.helix.branding.manage': ['administration', 'manageBranding'],
  'org.pentaho.security.administerSecurity': ['administration', 'administerSecurity'],
};
const GROUPS: Group[] = ['content', 'data', 'administration', 'other'];

type Permission = RolePermissions['permissions'][number];

export interface PermissionGroup {
  /** content, data, administration, other, or plugin:<id> */
  group: string;
  /** The heading: translated for the server's groups, the plugin's name (a product name) for a plugin's. */
  label: string;
  permissions: (Permission & { help?: string })[];
}

/**
 * The columns in their groups, in the server's order within a group; empty groups are left out. A permission a plugin
 * declares (CWBA-1114) goes in its plugin's group, headed by the plugin's name; those groups come after the server's
 * own, by name, and before Other. Their help is the plugin's description, in the user's language.
 */
export function groupPermissions(permissions: Permission[]): PermissionGroup[] {
  const help = (p: Permission) => {
    const own = KNOWN[p.id]?.[1];
    return { ...p, help: own ? t(`admin.permissions.help.${own}`) : p.description };
  };
  const builtIn = (group: Group): PermissionGroup => ({
    group,
    label: t(`admin.permissions.groups.${group}`),
    permissions: permissions.filter((p) => !p.plugin && (KNOWN[p.id]?.[0] ?? 'other') === group).map(help),
  });
  const plugins = new Map<string, PermissionGroup>();
  for (const p of permissions) {
    if (!p.plugin) continue;
    const key = `plugin:${p.plugin.id}`;
    const g = plugins.get(key) ?? { group: key, label: p.plugin.name, permissions: [] };
    g.permissions.push(help(p));
    plugins.set(key, g);
  }
  const byName = [...plugins.values()].sort((a, b) => a.label.localeCompare(b.label));
  return [...GROUPS.filter((g) => g !== 'other').map(builtIn), ...byName, builtIn('other')].filter(
    (g) => g.permissions.length > 0,
  );
}

/** Whether the table can still scroll towards its start and towards its end (for the scroll shadows). */
function useScrollEdges() {
  const ref = useRef<HTMLDivElement>(null);
  const [edges, setEdges] = useState({ start: false, end: false });
  const measure = useCallback(() => {
    const el = ref.current;
    if (!el) return;
    const start = el.scrollLeft > 0;
    const end = el.scrollLeft + el.clientWidth < el.scrollWidth - 1;
    setEdges((e) => (e.start === start && e.end === end ? e : { start, end }));
  }, []);
  useEffect(() => {
    const el = ref.current;
    if (!el) return;
    measure();
    if (typeof ResizeObserver === 'undefined') {
      window.addEventListener('resize', measure);
      return () => window.removeEventListener('resize', measure);
    }
    const observer = new ResizeObserver(measure);
    observer.observe(el);
    if (el.firstElementChild) observer.observe(el.firstElementChild);
    return () => observer.disconnect();
  });
  return { ref, edges, measure };
}

/**
 * What each role may do in the platform (the GWT "System Roles" panel): a roles × permissions
 * matrix. Each tick saves that one role. Roles the server marks immutable are read-only.
 * Columns come in groups with an explanation each; the role column stays put while the table scrolls sideways,
 * and a shadow shows there is more to the right (CWBA-785 AD2).
 */
export function PermissionsTab() {
  const source = useAdminSource();
  const queryClient = useQueryClient();
  const refreshHidden = useRefreshHidden();
  const data = useRolePermissions();
  const scroll = useScrollEdges();

  const save = useMutation({
    mutationFn: ({ role, granted }: { role: string; granted: string[] }) => source.setRolePermissions(role, granted),
    onMutate: async ({ role, granted }) => {
      await queryClient.cancelQueries({ queryKey: adminKeys.permissions });
      const previous = queryClient.getQueryData<RolePermissions>(adminKeys.permissions);
      if (previous) {
        queryClient.setQueryData<RolePermissions>(adminKeys.permissions, {
          ...previous,
          roles: previous.roles.map((r) => (r.name === role ? { ...r, granted } : r)),
        });
      }
      return { previous };
    },
    // CWBA-1131: a role's permissions may change what the console hides for the signed-in user
    onSuccess: (_, { role }) => {
      toast(t('admin.permissions.saved', { role }));
      void refreshHidden();
    },
    onError: (e: Error, _vars, context) => {
      if (context?.previous) queryClient.setQueryData(adminKeys.permissions, context.previous);
      toast(t('admin.permissions.saveFailed', { message: e.message }), { tone: 'danger' });
    },
    onSettled: () => queryClient.invalidateQueries({ queryKey: adminKeys.permissions }),
  });

  if (data.isError) return <QueryError error={data.error} onRetry={() => void data.refetch()} />;
  if (data.isPending) return <p className="m-0 text-fg-muted">{t('admin.permissions.loading')}</p>;
  const { permissions, roles } = data.data;
  const groups = groupPermissions(permissions);
  const systemRoles = roles.filter((r) => r.system);
  // the first column of each group after the first gets a dividing line
  const groupStart = new Set(groups.slice(1).map((g) => g.permissions[0]!.id));
  const roleCell = cn('sticky left-0 z-10 bg-surface px-[18px] text-left', scroll.edges.start && 'shadow-[6px_0_6px_-6px_rgb(0_0_0/0.3)]');

  return (
    <Card className="overflow-hidden">
      <p className="m-0 border-b border-divider px-[18px] py-3.5 text-fg-muted">
        {t('admin.permissions.intro')}
      </p>
      <div className="relative">
        <div ref={scroll.ref} onScroll={scroll.measure} className="overflow-x-auto" data-testid="permissions-scroll">
          <table className="w-full min-w-[760px] border-collapse text-left">
            <caption className="sr-only">{t('admin.permissions.caption')}</caption>
            <thead>
              <tr className="text-[12px] text-fg-muted">
                <th scope="col" rowSpan={2} className={cn(roleCell, 'py-2.5 align-bottom font-semibold')}>
                  {t('admin.permissions.role')}
                </th>
                {groups.map((g, i) => (
                  <th
                    key={g.group}
                    scope="colgroup"
                    colSpan={g.permissions.length}
                    className={cn('px-2 pt-2.5 pb-1 text-center font-semibold uppercase tracking-wide', i > 0 && 'border-l border-divider')}
                  >
                    {g.label}
                  </th>
                ))}
              </tr>
              <tr className="text-[12px] text-fg-muted">
                {groups.flatMap((g) =>
                  g.permissions.map((p) => (
                    <th
                      key={p.id}
                      scope="col"
                      className={cn('px-2 pb-2.5 text-center align-bottom font-semibold', groupStart.has(p.id) && 'border-l border-divider')}
                    >
                      {p.help ? (
                        <Tooltip content={p.help} side="bottom" delay={200}>
                          <button type="button" className="inline-flex items-center gap-1 rounded-control font-semibold text-fg-muted hover:text-fg">
                            {p.label}
                            <Info size={12} aria-hidden="true" className="shrink-0" />
                          </button>
                        </Tooltip>
                      ) : (
                        p.label
                      )}
                    </th>
                  )),
                )}
              </tr>
            </thead>
            <tbody>
              {roles.map((role) => (
                <tr key={role.name} className="group border-t border-divider">
                  <th scope="row" className={cn(roleCell, 'py-2.5 font-semibold group-hover:bg-bg')}>
                    <span className="flex items-center gap-2">
                      {role.immutable && <Lock size={13} className="text-fg-muted" aria-label={t('admin.permissions.locked')} />}
                      {role.name}
                    </span>
                    {role.system && <span className="block text-[12px] font-normal text-fg-muted">{t('admin.permissions.systemRoleShort')}</span>}
                  </th>
                  {groups.flatMap((g) =>
                    g.permissions.map((p) => {
                      const on = role.granted.includes(p.id);
                      return (
                        <td key={p.id} className={cn('px-2 py-2.5 text-center group-hover:bg-bg', groupStart.has(p.id) && 'border-l border-divider')}>
                          <Checkbox
                            aria-label={t('admin.permissions.permissionFor', { permission: p.label, role: role.name })}
                            checked={on}
                            disabled={role.immutable || save.isPending}
                            onChange={(checked) =>
                              save.mutate({
                                role: role.name,
                                granted: checked ? [...role.granted, p.id] : role.granted.filter((g) => g !== p.id),
                              })
                            }
                          />
                        </td>
                      );
                    }),
                  )}
                </tr>
              ))}
            </tbody>
          </table>
        </div>
        {scroll.edges.end && (
          <div
            aria-hidden="true"
            data-testid="permissions-more"
            className="pointer-events-none absolute inset-y-0 right-0 w-8 bg-linear-to-l from-black/15 to-transparent"
          />
        )}
      </div>
      {systemRoles.length > 0 && (
        <Footnote>
          {systemRoles.map((r) => (
            <span key={r.name} className="block">
              {t('admin.permissions.systemRole', { role: r.name })}
            </span>
          ))}
        </Footnote>
      )}
    </Card>
  );
}

function Footnote({ children }: { children: ReactNode }) {
  return <p className="m-0 border-t border-divider px-[18px] py-3 text-[12.5px] text-fg-muted">{children}</p>;
}
