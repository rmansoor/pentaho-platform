/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useEffect, useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { Button, Card, toast } from "@helix/ui";
import {
  datasetKeys,
  describeError,
  useDatasetSource,
  type FileConnectionAccess,
} from "../../api/datasets";
import { QueryError } from "../files/QueryError";
import { t } from "../../i18n";

const inputClass =
  "h-9 rounded-control border border-border-strong bg-surface px-2 text-fg";

/**
 * Administration: which of the server's VFS connections datasets may read, each optionally limited to a folder
 * (review of #30). PDI's connections are server-wide and often set up for ETL; none is offered until allowed here.
 */
export function FileConnectionAccessCard() {
  const api = useDatasetSource();
  const queryClient = useQueryClient();
  const state = useQuery({
    queryKey: datasetKeys.fileConnectionAccess,
    queryFn: ({ signal }) => api.fileConnectionAccess(signal),
  });
  const [rows, setRows] = useState<FileConnectionAccess[]>([]);

  useEffect(() => {
    if (state.data) setRows(state.data);
  }, [state.data]);

  const save = useMutation({
    mutationFn: () =>
      api.setFileConnectionAccess(
        rows
          .filter((r) => r.allowed)
          .map((r) => ({
            name: r.name,
            ...(r.root?.trim() ? { root: r.root.trim() } : {}),
          })),
      ),
    onSuccess: (next) => {
      queryClient.setQueryData(datasetKeys.fileConnectionAccess, next);
      void queryClient.invalidateQueries({
        queryKey: datasetKeys.fileConnections,
      });
      toast(t("datasets.fileAccess.saved"));
    },
    onError: (e: Error) =>
      toast(
        t("datasets.fileAccess.saveFailed", { message: describeError(e) }),
        { tone: "danger" },
      ),
  });

  const set = (i: number, patch: Partial<FileConnectionAccess>) =>
    setRows(rows.map((r, j) => (j === i ? { ...r, ...patch } : r)));

  return (
    <Card className="flex flex-col gap-4 p-6">
      <div>
        <h2 className="m-0 text-[17px] font-extrabold">
          {t("datasets.fileAccess.title")}
        </h2>
        <p className="m-0 mt-1 text-fg-muted">
          {t("datasets.fileAccess.intro")}
        </p>
      </div>
      {state.isPending ? (
        <p className="m-0 text-fg-muted">{t("datasets.fileAccess.loading")}</p>
      ) : state.isError ? (
        <QueryError error={state.error} onRetry={() => void state.refetch()} />
      ) : rows.length === 0 ? (
        <p className="m-0 text-[13.5px] text-fg-muted">
          {t("datasets.fileAccess.none")}
        </p>
      ) : (
        <>
          <ul
            aria-label={t("datasets.fileAccess.title")}
            className="m-0 flex list-none flex-col gap-2 p-0"
          >
            {rows.map((r, i) => (
              <li key={r.name} className="flex flex-wrap items-center gap-3">
                <label className="flex w-56 items-center gap-2">
                  <input
                    type="checkbox"
                    checked={r.allowed}
                    onChange={(e) => set(i, { allowed: e.target.checked })}
                  />
                  <span className="font-semibold">{r.name}</span>
                  <span className="text-[12px] text-fg-muted">{r.type}</span>
                </label>
                <input
                  aria-label={t("datasets.fileAccess.rootNamed", {
                    name: r.name,
                  })}
                  value={r.root ?? ""}
                  disabled={!r.allowed}
                  placeholder={t("datasets.fileAccess.anyFolder")}
                  onChange={(e) => set(i, { root: e.target.value })}
                  className={`${inputClass} min-w-[220px] flex-1 font-mono text-[12.5px]`}
                />
              </li>
            ))}
          </ul>
          <div>
            <Button
              size="sm"
              variant="primary"
              disabled={save.isPending}
              onClick={() => save.mutate()}
            >
              {save.isPending
                ? t("datasets.fileAccess.saving")
                : t("common.save")}
            </Button>
          </div>
        </>
      )}
    </Card>
  );
}
