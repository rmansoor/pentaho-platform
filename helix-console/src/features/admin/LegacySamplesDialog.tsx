/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { Button, Dialog, toast } from "@helix/ui";
import {
  fetchLegacySamples,
  removeLegacySamples,
  splitLegacy,
  type LegacyItem,
  type LegacySet,
} from "../../api/legacy-samples";
import { t, type MessageKey } from "../../i18n";

export const legacyKeys = {
  preview: (set?: LegacySet) => ["legacy-samples", set ?? "old"] as const,
};

/** The preview, for the Maintenance page's card (shown only while something of that set is left). */
export const useLegacySamples = (enabled: boolean, set?: LegacySet) =>
  useQuery({
    queryKey: legacyKeys.preview(set),
    queryFn: ({ signal }) => fetchLegacySamples(signal, set),
    enabled,
    retry: false,
  });

/** The set's own texts: the old samples' (admin.legacy.*) or the 1.0 business samples' (admin.legacy.business.*). */
const own = (
  set: LegacySet | undefined,
  key: "title" | "short" | "description" | "nothing" | "removed" | "restart",
): MessageKey =>
  set ? `admin.legacy.business.${key}` : `admin.legacy.${key}`;

function ItemList({ items }: { items: LegacyItem[] }) {
  return (
    <ul className="m-0 flex max-h-56 list-none flex-col gap-1 overflow-auto p-0 text-[13px]">
      {items.map((i) => (
        <li key={`${i.kind} ${i.name}`} className="flex flex-col">
          <span>
            <span className="font-semibold">
              {t(`admin.legacy.kind.${i.kind}`)}
            </span>{" "}
            {i.name}
          </span>
          <span className="text-fg-muted">{i.reason}</span>
        </li>
      ))}
    </ul>
  );
}

/**
 * Administration > Server > Maintenance > Old samples (CWBA-525 step 5): the Steel Wheels samples and the SampleData
 * database on a server updated from a version that had them. With `set` (CWBA-1124), the 1.0 business samples instead,
 * each set in its own card and dialog, so one Remove never takes both. The server's preview says what goes and what
 * stays, with the reason for each; nothing is removed until the administrator presses Remove here.
 */
export function LegacySamplesDialog({
  open,
  onClose,
  set,
}: {
  open: boolean;
  onClose: () => void;
  set?: LegacySet;
}) {
  const queryClient = useQueryClient();
  const preview = useLegacySamples(open, set);
  const [done, setDone] = useState<number | null>(null);
  const remove = useMutation({
    mutationFn: () => removeLegacySamples(false, set),
    onSuccess: (r) => {
      const count = r.items.filter((i) => i.remove).length;
      setDone(count);
      toast(t(own(set, "removed"), { count }));
      void queryClient.invalidateQueries({ queryKey: legacyKeys.preview(set) });
    },
    onError: (e: Error) =>
      toast(t("admin.legacy.failed", { message: e.message }), {
        tone: "danger",
      }),
  });
  const { going, staying } = splitLegacy(preview.data?.items ?? []);
  const close = () => {
    if (remove.isPending) return;
    setDone(null);
    onClose();
  };

  return (
    <Dialog
      open={open}
      onClose={close}
      title={t(own(set, "title"))}
      description={t(own(set, "short"))}
      wide
      actions={
        <>
          <Button size="sm" onClick={close}>
            {done === null ? t("common.cancel") : t("common.close")}
          </Button>
          {done === null && going.length > 0 && (
            <Button
              size="sm"
              variant="danger"
              aria-disabled={remove.isPending}
              onClick={() => !remove.isPending && remove.mutate()}
            >
              {remove.isPending
                ? t("admin.legacy.removing")
                : t("admin.legacy.remove", { count: going.length })}
            </Button>
          )}
        </>
      }
    >
      <p className="m-0 mb-3">{t(own(set, "description"))}</p>
      {preview.isPending && (
        <p className="m-0 text-fg-muted">{t("admin.legacy.checking")}</p>
      )}
      {preview.isError && (
        <p className="m-0 text-danger-fg">
          {t("admin.legacy.failed", { message: preview.error.message })}
        </p>
      )}
      {done !== null && <p className="m-0">{t(own(set, "restart"))}</p>}
      {preview.data && going.length === 0 && staying.length === 0 && (
        <p className="m-0 text-fg-muted">{t(own(set, "nothing"))}</p>
      )}
      {done === null && going.length > 0 && (
        <section className="flex flex-col gap-2">
          <h3 className="m-0 text-[14px] font-bold">
            {t("admin.legacy.going", { count: going.length })}
          </h3>
          <ItemList items={going} />
        </section>
      )}
      {staying.length > 0 && (
        <section className="mt-3 flex flex-col gap-2">
          <h3 className="m-0 text-[14px] font-bold">
            {t("admin.legacy.staying", { count: staying.length })}
          </h3>
          <ItemList items={staying} />
        </section>
      )}
    </Dialog>
  );
}
