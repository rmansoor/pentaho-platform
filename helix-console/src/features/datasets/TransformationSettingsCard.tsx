/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { useEffect, useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { Button, Card, toast } from "@helix/ui";
import {
  datasetKeys,
  describeError,
  useDatasetSource,
  type TransformationSettings,
} from "../../api/datasets";
import { QueryError } from "../files/QueryError";
import { t } from "../../i18n";

const inputClass =
  "h-9 rounded-control border border-border-strong bg-surface px-2 text-fg";

/**
 * Administration: where the transformations datasets run come from, and whether steps that run code are allowed
 * (review of #31). Whoever can write that folder decides what the server runs, so it must be administrator-only.
 */
export function TransformationSettingsCard() {
  const api = useDatasetSource();
  const queryClient = useQueryClient();
  const state = useQuery({
    queryKey: datasetKeys.transformationSettings,
    queryFn: ({ signal }) => api.transformationSettings(signal),
  });
  const [form, setForm] = useState<TransformationSettings | null>(null);

  useEffect(() => {
    if (state.data) setForm(state.data);
  }, [state.data]);

  const save = useMutation({
    mutationFn: () =>
      api.setTransformationSettings({
        folder: form!.folder.trim(),
        allowCodeSteps: form!.allowCodeSteps,
      }),
    onSuccess: (next) => {
      queryClient.setQueryData(datasetKeys.transformationSettings, next);
      toast(t("datasets.ktrSettings.saved"));
    },
    onError: (e: Error) =>
      toast(
        t("datasets.ktrSettings.saveFailed", { message: describeError(e) }),
        { tone: "danger" },
      ),
  });

  return (
    <Card className="flex flex-col gap-4 p-6">
      <div>
        <h2 className="m-0 text-[17px] font-extrabold">
          {t("datasets.ktrSettings.title")}
        </h2>
        <p className="m-0 mt-1 text-fg-muted">
          {t("datasets.ktrSettings.intro")}
        </p>
      </div>
      {state.isPending || !form ? (
        state.isError ? (
          <QueryError
            error={state.error}
            onRetry={() => void state.refetch()}
          />
        ) : (
          <p className="m-0 text-fg-muted">
            {t("datasets.ktrSettings.loading")}
          </p>
        )
      ) : (
        <>
          <label className="flex flex-col gap-1 text-[13px] font-semibold">
            {t("datasets.ktrSettings.folder")}
            <input
              value={form.folder}
              onChange={(e) => setForm({ ...form, folder: e.target.value })}
              className={`${inputClass} font-mono font-normal`}
            />
            <span className="text-[12.5px] font-normal text-fg-muted">
              {t("datasets.ktrSettings.folderHint")}
            </span>
          </label>
          <label className="flex items-start gap-2">
            <input
              type="checkbox"
              className="mt-1"
              checked={form.allowCodeSteps}
              onChange={(e) =>
                setForm({ ...form, allowCodeSteps: e.target.checked })
              }
            />
            <span>
              <span className="font-semibold">
                {t("datasets.ktrSettings.allowCodeSteps")}
              </span>
              <span className="block text-[12.5px] text-fg-muted">
                {t("datasets.ktrSettings.allowCodeStepsHint")}
              </span>
            </span>
          </label>
          <div>
            <Button
              size="sm"
              variant="primary"
              disabled={save.isPending}
              onClick={() => save.mutate()}
            >
              {save.isPending
                ? t("datasets.ktrSettings.saving")
                : t("common.save")}
            </Button>
          </div>
        </>
      )}
    </Card>
  );
}
