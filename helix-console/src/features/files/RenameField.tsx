/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useEffect, useRef, useState } from 'react';
import type { RepoItem } from '../../api/repo';
import { folderNameProblem } from './folder-name';
import { nameTaken } from './use-file-mutations';
import { baseName } from './use-file-actions';
import { t } from '../../i18n';

/**
 * Rename in place (CWBA-370, F2 from CWBA-24): the item's name without its extension (the server keeps
 * the extension, and sets the title to the new name), selected. Enter or leaving the field renames when
 * the name changed and is allowed; Escape leaves it as it was. A taken or refused name is explained
 * on the field and not sent.
 */
export function RenameField({
  item,
  siblings,
  onRename,
  onCancel,
}: {
  item: RepoItem;
  /** The other items in the folder, to refuse a name already there. */
  siblings: RepoItem[];
  onRename: (name: string) => void;
  onCancel: () => void;
}) {
  const original = baseName(item);
  const [name, setName] = useState(original);
  const input = useRef<HTMLInputElement>(null);
  const done = useRef(false);
  useEffect(() => {
    input.current?.focus();
    input.current?.select();
  }, []);

  const trimmed = name.trim();
  const problem = folderNameProblem(name) ?? (nameTaken(trimmed, item, siblings) ? t('files.rename.taken', { name: trimmed }) : null);
  const finish = (commit: boolean) => {
    if (done.current) return;
    if (commit && trimmed !== original && !problem) {
      done.current = true;
      onRename(trimmed);
    } else if (!commit || trimmed === original) {
      done.current = true;
      onCancel();
    }
  };

  return (
    <span className="flex min-w-0 flex-1 flex-col">
      <input
        ref={input}
        value={name}
        aria-label={t('files.rename.label', { name: item.title })}
        aria-invalid={!!problem}
        aria-describedby={problem ? `${item.id}-rename-problem` : undefined}
        onChange={(e) => setName(e.target.value)}
        onKeyDown={(e) => {
          if (e.key === 'Enter') {
            e.preventDefault();
            finish(true);
          } else if (e.key === 'Escape') {
            e.preventDefault();
            finish(false);
          }
        }}
        // leaving with a problem keeps nothing: the old name stays
        onBlur={() => (problem ? finish(false) : finish(true))}
        className="h-8 min-w-0 rounded-control border border-border-strong bg-surface px-2 text-fg aria-invalid:border-danger"
      />
      {problem && (
        <span id={`${item.id}-rename-problem`} role="alert" className="mt-0.5 truncate text-[12px] text-danger" title={problem}>
          {problem}
        </span>
      )}
    </span>
  );
}
