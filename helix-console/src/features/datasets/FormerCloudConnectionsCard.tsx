/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { Button, Card, Dialog, toast } from "@helix/ui";
import {
  datasetKeys,
  describeError,
  useDatasetSource,
} from "../../api/datasets";
import { formatDateTime } from "../files/format";
import { t } from "../../i18n";

/**
 * Administration › Connections and models (CWBA-542): the former cloud connections file that the upgrade to VFS
 * connections left, so the previous version could be put back. Shown only while it is there. It lists what the file
 * holds (name, type, whether each is still a VFS connection; never a secret), and removes it permanently after a
 * confirmation. The server refuses while the connections haven't been copied or a file can't be read.
 */
export function FormerCloudConnectionsCard() {
  const api = useDatasetSource();
  const queryClient = useQueryClient();
  const state = useQuery({
    queryKey: datasetKeys.formerCloudConnections,
    queryFn: ({ signal }) => api.formerCloudConnections(signal),
    retry: false,
  });
  const [confirming, setConfirming] = useState(false);
  const remove = useMutation({
    mutationFn: () => api.removeFormerCloudConnections(),
    onSuccess: (next) => {
      queryClient.setQueryData(datasetKeys.formerCloudConnections, next);
      setConfirming(false);
      toast(t("datasets.formerCloud.removed"));
    },
    onError: (e: Error) =>
      toast(
        t("datasets.formerCloud.removeFailed", { message: describeError(e) }),
        { tone: "danger" },
      ),
  });

  const f = state.data;
  // nothing to show on a new server, or while it can't be asked
  if (!f?.present) return null;

  return (
    <Card className="flex flex-col gap-4 p-6">
      <div>
        <h2 className="m-0 text-[17px] font-extrabold">
          {t("datasets.formerCloud.title")}
        </h2>
        <p className="m-0 mt-1 text-fg-muted">
          {t("datasets.formerCloud.intro")}
        </p>
      </div>
      <p className="m-0 text-[13.5px]">
        {f.changed !== null
          ? t("datasets.formerCloud.changed", {
              when: formatDateTime(new Date(f.changed)),
            })
          : null}
        {f.versions > 0
          ? ` ${t("datasets.formerCloud.versions", { count: f.versions })}`
          : null}
      </p>
      {f.connections.length === 0 ? (
        <p className="m-0 text-[13.5px] text-fg-muted">
          {t("datasets.formerCloud.empty")}
        </p>
      ) : (
        <ul className="m-0 flex list-none flex-col gap-1 p-0 text-[13.5px]">
          {f.connections.map((c) => (
            <li key={`${c.type} ${c.name}`}>
              <span className="font-semibold">{c.name}</span>{" "}
              <span className="text-fg-muted">({c.type})</span>{" "}
              {c.stillThere
                ? t("datasets.formerCloud.stillThere")
                : t("datasets.formerCloud.gone")}
            </li>
          ))}
        </ul>
      )}
      {f.removable ? (
        <div>
          <Button
            size="sm"
            variant="danger"
            onClick={() => setConfirming(true)}
          >
            {t("datasets.formerCloud.remove")}
          </Button>
        </div>
      ) : (
        <p role="status" className="m-0 text-[13.5px] text-fg-muted">
          {t("datasets.formerCloud.cantRemove", { reason: f.refusal ?? "" })}
        </p>
      )}
      <Dialog
        open={confirming}
        onClose={() => !remove.isPending && setConfirming(false)}
        title={t("datasets.formerCloud.confirmTitle")}
        actions={
          <>
            <Button size="sm" onClick={() => setConfirming(false)}>
              {t("common.cancel")}
            </Button>
            <Button
              size="sm"
              variant="danger"
              aria-disabled={remove.isPending}
              onClick={() => !remove.isPending && remove.mutate()}
            >
              {remove.isPending
                ? t("datasets.formerCloud.removing")
                : t("datasets.formerCloud.confirmRemove")}
            </Button>
          </>
        }
      >
        <p className="m-0">
          {t("datasets.formerCloud.confirmText", {
            count: f.connections.length,
          })}
        </p>
        <p className="m-0 mt-2">{t("datasets.formerCloud.confirmPermanent")}</p>
      </Dialog>
    </Card>
  );
}
