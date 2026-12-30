/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import type { ReactNode } from 'react';
import { Lock } from 'lucide-react';
import { Card } from '@helix/ui';
import type { Permission } from '../../api/bootstrap';
import { useRolePermissions } from '../../api/admin';
import { currentLocale, t } from '../../i18n';
import { useSession } from '../../api/repo-context';
import { PERMISSION_IDS, missingForCard, type CardId } from './admin-permissions';

/**
 * CWBA-1231: in place of a page or card the user lacks a permission for, which permission it needs, by the name the
 * Permissions page shows in the user's language. Asks the server nothing but those names (which Administration may
 * read); without them, the permission's id.
 */
export function NeedsPermission({ missing, card, title }: { missing: Permission[]; card?: boolean; title?: string }) {
  const names = usePermissionNames(missing);
  const permissions = new Intl.ListFormat(currentLocale(), { type: 'conjunction' }).format(names);
  const text = t(card ? 'admin.locked.card' : 'admin.locked.page', { permissions, count: names.length });
  const body = (
    <p role="note" className="m-0 flex items-start gap-2 text-[14px] text-fg-muted">
      <Lock size={16} aria-hidden="true" className="mt-0.5 shrink-0" />
      <span>{text}</span>
    </p>
  );
  if (!card) return body;
  return (
    <Card className="flex flex-col gap-4 p-6">
      {title && <h2 className="m-0 text-[17px] font-extrabold">{title}</h2>}
      {body}
    </Card>
  );
}

function usePermissionNames(missing: Permission[]): string[] {
  // The labels come with the role list, which only those who manage security may read (CWBA-952); others see the ids'
  // own names
  const listed = useRolePermissions(!!useSession().data?.permissions.canAdminister);
  return missing.map((p) => {
    const id = PERMISSION_IDS[p] ?? p;
    return listed.data?.permissions.find((x) => x.id === id)?.label ?? id;
  });
}

/** A card from {@link CARD_REQUIRES}: the card itself, or which permission it needs (then it asks the server nothing). */
export function GuardedCard({ card, title, children }: { card: CardId; title: string; children: ReactNode }) {
  const missing = missingForCard(useSession().data?.permissions, card);
  return missing.length ? <NeedsPermission missing={missing} card title={title} /> : <>{children}</>;
}
