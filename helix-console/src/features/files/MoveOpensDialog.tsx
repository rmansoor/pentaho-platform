import { AlertTriangle } from 'lucide-react';
import { Button, Dialog } from '@helix/ui';
import type { Opening } from './move-visibility';
import { displayFolder } from './columns';
import { t } from '../../i18n';

/** Asks before a move that lets more people see what moves (FIL-03). */
export function MoveOpensDialog({ target, onAnswer }: { target: { opening: Opening; dest: string; copy: boolean } | null; onAnswer: (go: boolean) => void }) {
  if (!target) return null;
  const { opening, dest, copy } = target;
  return (
    <Dialog
      open
      onClose={() => onAnswer(false)}
      title={t(copy ? 'fileDialogs.moveOpens.copyTitle' : 'fileDialogs.moveOpens.title', { count: opening.items.length })}
      actions={
        <>
          <Button size="sm" onClick={() => onAnswer(false)}>
            {t('common.cancel')}
          </Button>
          <Button size="sm" variant="danger" onClick={() => onAnswer(true)}>
            {t(copy ? 'fileDialogs.moveOpens.copy' : 'fileDialogs.moveOpens.move')}
          </Button>
        </>
      }
    >
      <div className="flex flex-col gap-3">
        <p className="m-0 flex items-start gap-2 rounded-[10px] bg-danger-bg px-3 py-2.5 text-danger-fg">
          <AlertTriangle size={16} aria-hidden="true" className="mt-0.5 shrink-0" />
          {t(copy ? 'fileDialogs.moveOpens.copyWhy' : 'fileDialogs.moveOpens.why', { folder: displayFolder(dest), who: opening.newReaders.join(', ') })}
        </p>
        <p className="m-0 max-h-32 overflow-auto text-[13.5px] text-fg-soft">{opening.items.map((i) => i.title).join(', ')}</p>
      </div>
    </Dialog>
  );
}
