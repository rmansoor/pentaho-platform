/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { ExternalLink, Info, X } from 'lucide-react';
import { Button, IconButton } from '@helix/ui';
import { useAcl } from '../../api/repo-context';
import { kindLabel, type RepoItem } from '../../api/repo';
import { displayFolder } from './columns';
import { FileKindIcon } from './FileKindIcon';
import { formatDateTime, formatSize } from './format';
import { t } from '../../i18n';

export interface DetailsTarget {
  /** The folder shown, for when nothing is selected. */
  folder: RepoItem | null;
  selected: RepoItem[];
  /** How many items the folder holds (when nothing is selected). */
  count?: number;
}

const parentOf = (path: string) => path.slice(0, path.lastIndexOf('/')) || '/';

/** FIL-10: the selected item's details beside the table; several selected, a summary; none, the folder. */
export function DetailsPanel({ target, onClose, onOpen, onProperties }: { target: DetailsTarget | null; onClose: () => void; onOpen: (item: RepoItem) => void; onProperties: (item: RepoItem) => void }) {
  if (!target) return null;
  const { selected, folder } = target;
  const one = selected.length === 1 ? selected[0]! : selected.length === 0 ? folder : null;
  return (
    <aside aria-label={t('fileDialogs.details.label')} className="flex flex-col gap-4 p-4">
      <div className="flex items-center gap-2">
        <h2 className="m-0 flex flex-1 items-center gap-2 text-[14px] font-bold">
          <Info size={15} aria-hidden="true" className="text-fg-muted" />
          {t('fileDialogs.details.title')}
        </h2>
        <IconButton size="sm" variant="ghost" aria-label={t('fileDialogs.details.close')} title={t('fileDialogs.details.close')} onClick={onClose}>
          <X size={15} aria-hidden="true" />
        </IconButton>
      </div>
      {one ? (
        <ItemDetails item={one} isFolderShown={selected.length === 0} count={target.count} onOpen={onOpen} onProperties={onProperties} />
      ) : (
        <div className="flex flex-col gap-1">
          <p className="m-0 font-semibold">{t('files.selected', { count: selected.length })}</p>
          {/* Folders have no size here: count the files only, and say nothing when there are none. */}
          {selected.some((i) => !i.folder) && (
            <p className="m-0 text-[13px] text-fg-muted">
              {t('fileDialogs.details.totalSize', { size: formatSize(selected.reduce((n, i) => n + (i.folder ? 0 : (i.size ?? 0)), 0)) ?? '0 B' })}
            </p>
          )}
        </div>
      )}
    </aside>
  );
}

function ItemDetails({
  item,
  isFolderShown,
  count,
  onOpen,
  onProperties,
}: {
  item: RepoItem;
  isFolderShown: boolean;
  count?: number;
  onOpen: (item: RepoItem) => void;
  onProperties: (item: RepoItem) => void;
}) {
  const acl = useAcl(item.path);
  const rows: [string, string | undefined][] = [
    [t('files.props.type'), kindLabel(item.kind)],
    [t('files.props.location'), displayFolder(parentOf(item.path))],
    [t('files.props.owner'), acl.data?.owner],
    [t('files.props.size'), item.folder ? undefined : formatSize(item.size)],
    [t('fileDialogs.details.items'), isFolderShown && count !== undefined ? String(count) : undefined],
    [t('files.props.modified'), formatDateTime(item.modified)],
    [t('files.props.created'), formatDateTime(item.created)],
  ];
  return (
    <div className="flex flex-col gap-4">
      <div className="flex items-start gap-2.5">
        <FileKindIcon kind={item.kind} />
        <span className="min-w-0 font-semibold break-words">{item.title}</span>
      </div>
      {item.description && <p className="m-0 text-[13.5px] leading-relaxed text-fg-soft">{item.description}</p>}
      <dl className="m-0 grid grid-cols-[88px_minmax(0,1fr)] gap-x-3 gap-y-2 text-[13px]">
        {rows
          .filter(([, v]) => v)
          .map(([label, value]) => (
            <div key={label} className="contents">
              <dt className="text-fg-muted">{label}</dt>
              <dd className="m-0 break-words">{value}</dd>
            </div>
          ))}
      </dl>
      <div className="flex flex-wrap gap-2">
        {!isFolderShown && (
          <Button size="sm" icon={<ExternalLink size={14} aria-hidden="true" />} onClick={() => onOpen(item)}>
            {t('fileDialogs.details.open')}
          </Button>
        )}
        <Button size="sm" onClick={() => onProperties(item)}>
          {t('fileDialogs.details.properties')}
        </Button>
      </div>
    </div>
  );
}
