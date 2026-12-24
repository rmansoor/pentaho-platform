import { useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { Button, Dialog, toast } from "@helix/ui";
import {
  fetchLegacySamples,
  removeLegacySamples,
  splitLegacy,
  type LegacyItem,
} from "../../api/legacy-samples";
import { t } from "../../i18n";

export const legacyKeys = { preview: ["legacy-samples"] as const };

/** The preview, for the Maintenance page's card (shown only while something of the old samples is left). */
export const useLegacySamples = (enabled: boolean) =>
  useQuery({
    queryKey: legacyKeys.preview,
    queryFn: ({ signal }) => fetchLegacySamples(signal),
    enabled,
    retry: false,
  });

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
 * database on a server updated from a version that had them. The server's preview says what goes and what stays, with
 * the reason for each; nothing is removed until the administrator presses Remove here.
 */
export function LegacySamplesDialog({
  open,
  onClose,
}: {
  open: boolean;
  onClose: () => void;
}) {
  const queryClient = useQueryClient();
  const preview = useLegacySamples(open);
  const [done, setDone] = useState<number | null>(null);
  const remove = useMutation({
    mutationFn: () => removeLegacySamples(false),
    onSuccess: (r) => {
      const count = r.items.filter((i) => i.remove).length;
      setDone(count);
      toast(t("admin.legacy.removed", { count }));
      void queryClient.invalidateQueries({ queryKey: legacyKeys.preview });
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
      title={t("admin.legacy.title")}
      description={t("admin.legacy.short")}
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
      <p className="m-0 mb-3">{t("admin.legacy.description")}</p>
      {preview.isPending && (
        <p className="m-0 text-fg-muted">{t("admin.legacy.checking")}</p>
      )}
      {preview.isError && (
        <p className="m-0 text-danger-fg">
          {t("admin.legacy.failed", { message: preview.error.message })}
        </p>
      )}
      {done !== null && <p className="m-0">{t("admin.legacy.restart")}</p>}
      {preview.data && going.length === 0 && staying.length === 0 && (
        <p className="m-0 text-fg-muted">{t("admin.legacy.nothing")}</p>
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
