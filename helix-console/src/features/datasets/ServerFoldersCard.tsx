/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useId, useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { Button, Card, toast } from "@helix/ui";
import {
  datasetKeys,
  describeError,
  useDatasetSource,
} from "../../api/datasets";
import { t } from "../../i18n";

/**
 * Administration › Connections and models (CWBA-1080): the folders of this server that VFS connections of type
 * "Local folder" may use. The server's operator allows folders (system property vfs.local.roots); administrators
 * choose among them, or folders inside them. The server refuses its own folders and anything outside the allowed ones.
 */
export function ServerFoldersCard() {
  const api = useDatasetSource();
  const queryClient = useQueryClient();
  const ids = useId();
  const state = useQuery({
    queryKey: datasetKeys.serverFolders,
    queryFn: ({ signal }) => api.serverFolders(signal),
    retry: false,
  });
  const [adding, setAdding] = useState("");
  const save = useMutation({
    mutationFn: (folders: string[]) => api.chooseServerFolders(folders),
    onSuccess: (next) => {
      queryClient.setQueryData(datasetKeys.serverFolders, next);
      // the connection types change with the choice: "Local folder" is offered only with a folder chosen
      void queryClient.invalidateQueries({
        queryKey: datasetKeys.vfsConnectionTypes,
      });
      setAdding("");
      toast(t("datasets.serverFolders.saved"));
    },
    onError: (e: Error) =>
      toast(
        t("datasets.serverFolders.saveFailed", { message: describeError(e) }),
        { tone: "danger" },
      ),
  });

  const f = state.data;
  // a server without the cloud storage plugin, or not asked yet: nothing to show
  if (!f) return null;

  return (
    <Card className="flex flex-col gap-4 p-6">
      <div>
        <h2 className="m-0 text-[17px] font-extrabold">
          {t("datasets.serverFolders.title")}
        </h2>
        <p className="m-0 mt-1 text-fg-muted">
          {t("datasets.serverFolders.intro")}
        </p>
      </div>
      {f.allowed.length === 0 ? (
        <p className="m-0 text-[13.5px]">
          {t("datasets.serverFolders.noneAllowed")}
        </p>
      ) : (
        <>
          <div className="flex flex-col gap-1">
            <h3 className="m-0 text-[14px] font-bold">
              {t("datasets.serverFolders.allowedTitle")}
            </h3>
            <ul
              aria-label={t("datasets.serverFolders.allowedTitle")}
              className="m-0 flex list-disc flex-col gap-0.5 pl-5"
            >
              {f.allowed.map((a) => (
                <li key={a} className="font-mono text-[12.5px]">
                  {a}
                </li>
              ))}
            </ul>
          </div>
          <div className="flex flex-col gap-2">
            <h3 className="m-0 text-[14px] font-bold">
              {t("datasets.serverFolders.chosenTitle")}
            </h3>
            {f.chosen.length === 0 ? (
              <p className="m-0 text-[13.5px] text-fg-muted">
                {t("datasets.serverFolders.noneChosen")}
              </p>
            ) : (
              <ul
                aria-label={t("datasets.serverFolders.chosenTitle")}
                className="m-0 flex list-none flex-col gap-2 p-0"
              >
                {f.chosen.map((c) => (
                  <li
                    key={c}
                    aria-label={c}
                    className="flex flex-wrap items-center gap-3 rounded-card border border-border px-3 py-2"
                  >
                    <span className="font-mono text-[12.5px]">{c}</span>
                    {f.network.includes(c) && (
                      <span className="text-[12px] text-fg-muted">
                        {t("datasets.serverFolders.network")}
                      </span>
                    )}
                    <span className="flex-1" />
                    <Button
                      size="sm"
                      variant="ghost"
                      aria-label={t("datasets.serverFolders.removeNamed", {
                        folder: c,
                      })}
                      disabled={save.isPending}
                      onClick={() =>
                        save.mutate(f.chosen.filter((x) => x !== c))
                      }
                    >
                      {t("datasets.serverFolders.remove")}
                    </Button>
                  </li>
                ))}
              </ul>
            )}
          </div>
          <form
            className="flex flex-wrap items-end gap-2"
            onSubmit={(e) => {
              e.preventDefault();
              if (adding.trim()) save.mutate([...f.chosen, adding.trim()]);
            }}
          >
            <label
              htmlFor={`${ids}-add`}
              className="flex min-w-[260px] flex-1 flex-col gap-1"
            >
              <span className="text-[13px] font-semibold text-fg-soft">
                {t("datasets.serverFolders.add")}
              </span>
              <input
                id={`${ids}-add`}
                value={adding}
                onChange={(e) => setAdding(e.target.value)}
                placeholder={f.allowed[0]}
                className="h-9 rounded-control border border-border-strong bg-surface px-2 font-mono text-[13px] text-fg"
              />
              <span className="text-[12px] text-fg-muted">
                {t("datasets.serverFolders.addHint")}
              </span>
            </label>
            <Button type="submit" disabled={save.isPending || !adding.trim()}>
              {t("datasets.serverFolders.addButton")}
            </Button>
          </form>
        </>
      )}
    </Card>
  );
}
