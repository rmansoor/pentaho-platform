import {
  useCallback,
  useEffect,
  useId,
  useMemo,
  useRef,
  useState,
  type FormEvent,
} from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { AlertTriangle, CalendarClock } from "lucide-react";
import {
  Button,
  Checkbox,
  Dialog,
  Input,
  Select,
  Switch,
  cn,
  toast,
} from "@helix/ui";
import {
  ReportParameters,
  type ReportParametersHandle,
} from "./ReportParameters";
import { Field, RecurrenceFields } from "./RecurrenceFields";
import { useSession } from "../../api/repo-context";
import {
  schedulerKeys,
  useBlockouts,
  useSchedulerSource,
} from "../../api/scheduler-context";
import {
  conflictsFor,
  describeConflict,
  fireTimes,
  specFromRecurrence,
  toBlockout,
} from "./blockouts";
import type { ScheduledJob } from "../../api/scheduler";
import { displayFolder } from "../files/columns";
import { FolderPickerDialog, folderItem } from "../files/FolderPickerDialog";
import { useFileAccess } from "../files/file-actions";
import { DATE_FORMATS } from "./RunInBackgroundDialog";
import { OwnerField } from "./ScheduleOwner";
import {
  CloudFolders,
  CloudTargetField,
  cloudTargetProblem,
  describeCloudOutput,
  isCloudOutput,
  OutputKindChoice,
  useCloudTargets,
  type OutputKind,
} from "./CloudOutput";
import {
  canWriteRows,
  ConnectorTargetField,
  connectorTargetProblem,
  isConnectorOutput,
  parseConnectorOutput,
  useCanReplace,
  useWritableConnections,
} from "./ConnectorOutput";
import { formatDateTime } from "../files/format";
import { currentLocale, t } from "../../i18n";
import {
  buildScheduleRequest,
  buildTrigger,
  describeForm,
  formFromJob,
  newScheduleForm,
  recurrenceProblem,
  scheduleFormProblem,
  type ScheduleEmail,
  type ScheduleForm,
  type Recurrence,
} from "./schedule-form";

export type ScheduleTarget =
  /** `parameters`: values to start from, e.g. the report viewer's current ones (RPT-10). */
  | {
      kind: "new";
      file: string;
      title?: string;
      parameters?: Record<string, string[]>;
    }
  | { kind: "edit"; job: ScheduledJob };

export interface ScheduleSheetProps {
  target: ScheduleTarget | null;
  onClose: () => void;
  onSaved?: () => void;
}

/** New schedule for a file, or edit an existing one, in a side sheet. */
export function ScheduleSheet({
  target,
  onClose,
  onSaved,
}: ScheduleSheetProps) {
  const file = target?.kind === "new" ? target.file : target?.job.inputFile;
  const title =
    target?.kind === "edit"
      ? t("schedules.sheet.edit", { name: target.job.name })
      : t("schedules.sheet.new");
  return (
    <Dialog
      variant="sheet"
      open={target !== null}
      onClose={onClose}
      title={title}
      description={
        file
          ? `${file.slice(file.lastIndexOf("/") + 1)} · ${displayFolder(file.slice(0, file.lastIndexOf("/")))}`
          : undefined
      }
      actions={null}
    >
      {target && file && (
        <ScheduleFormBody
          key={target.kind === "edit" ? target.job.id : file}
          target={target}
          file={file}
          onClose={onClose}
          onSaved={onSaved}
        />
      )}
    </Dialog>
  );
}

function ScheduleFormBody({
  target,
  file,
  onClose,
  onSaved,
}: {
  target: ScheduleTarget;
  file: string;
  onClose: () => void;
  onSaved?: () => void;
}) {
  const session = useSession();
  const scheduler = useSchedulerSource();
  const queryClient = useQueryClient();
  const formId = useId();
  const user = session.data?.userName ?? "admin";
  // Who it runs as (CWBA-373): administrators may choose; everyone else's schedules run as themselves.
  const isAdmin = session.data?.isAdministrator === true;
  const currentOwner = target.kind === "edit" ? target.job.owner : user;
  const [owner, setOwner] = useState(currentOwner);
  const home = `/home/${user}`;
  const [form, setForm] = useState<ScheduleForm>(() =>
    target.kind === "edit"
      ? formFromJob(target.job, home)
      : {
          ...newScheduleForm(file, home, new Date(), target.title),
          savedParameters: target.parameters ?? {},
        },
  );
  // The home folder becomes known once the session loads.
  useEffect(() => {
    if (target.kind === "new" && session.data)
      setForm((f) =>
        f.outputFolder.startsWith("/home/") ? { ...f, outputFolder: home } : f,
      );
  }, [session.data, home, target.kind]);

  const set = <K extends keyof ScheduleForm>(key: K, value: ScheduleForm[K]) =>
    setForm((f) => ({ ...f, [key]: value }));
  const setEmail = <K extends keyof ScheduleEmail>(
    key: K,
    value: ScheduleEmail[K],
  ) => setForm((f) => ({ ...f, email: { ...f.email, [key]: value } }));
  // Where the output goes (CWBA-374): a folder the user may write to; the server checks again on save.
  const [picking, setPicking] = useState(false);
  // or a cloud connection (CWBA-377), checked by the server for the schedule's owner
  const cloud = isCloudOutput(form.outputFolder);
  // or, for a report, a connector table its rows are written to (CWBA-729)
  const connector = isConnectorOutput(form.outputFolder);
  const kind: OutputKind = cloud
    ? "cloud"
    : connector
      ? "connector"
      : "repository";
  const repository = kind === "repository";
  const [repositoryFolder, setRepositoryFolder] = useState(
    repository ? form.outputFolder : home,
  );
  const outputAccess = useFileAccess(
    folderItem(repository ? form.outputFolder : home),
    repository,
  );
  const outputReadOnly =
    repository && (outputAccess.isError || outputAccess.data?.write === false);
  const cloudOwner = isAdmin && owner !== user ? owner : undefined;
  const cloudTargets = useCloudTargets(cloudOwner, cloud || picking);
  const writable = useWritableConnections(connector);
  const canReplace = useCanReplace(
    parseConnectorOutput(form.outputFolder)?.connection ?? "",
    writable.data,
  );
  const chooseKind = (next: OutputKind) => {
    if (next === kind) return;
    if (repository) setRepositoryFolder(form.outputFolder);
    set(
      "outputFolder",
      next === "cloud"
        ? "cloud:"
        : next === "connector"
          ? "connector:"
          : repositoryFolder,
    );
  };

  const hasParameters = useQuery({
    queryKey: ["scheduler", "has-parameters", file],
    queryFn: ({ signal }) => scheduler.hasParameters(file, signal),
    staleTime: 60_000,
  });
  const emailReady = useQuery({
    queryKey: ["scheduler", "email-configured"],
    queryFn: ({ signal }) => scheduler.emailConfigured(signal),
    staleTime: 60_000,
  });
  const prompt = useRef<ReportParametersHandle>(null);
  const [parametersComplete, setParametersComplete] = useState(true);
  const onCompleteChange = useCallback(
    (complete: boolean) => setParametersComplete(complete),
    [],
  );

  /*
   * Blockout conflicts. Administrators can list blockouts, so we count the blocked runs here; for
   * everyone else we ask the server, whose answer is only trusted when it says every run is blocked.
   */
  const admin = session.data?.isAdministrator === true;
  const blockouts = useBlockouts(admin);
  const {
    repeat,
    interval,
    weekdays,
    dayOfMonth,
    monthlyBy,
    monthWeek,
    monthWeekday,
    month,
    cron,
    startDate,
    startTime,
    endDate,
    timeZone,
  } = form;
  const recurrence = useMemo(
    () => ({
      repeat,
      interval,
      weekdays,
      dayOfMonth,
      monthlyBy,
      monthWeek,
      monthWeekday,
      month,
      cron,
      startDate,
      startTime,
      endDate,
      timeZone,
    }),
    [
      repeat,
      interval,
      weekdays,
      dayOfMonth,
      monthlyBy,
      monthWeek,
      monthWeekday,
      month,
      cron,
      startDate,
      startTime,
      endDate,
      timeZone,
    ],
  );
  const conflict = useMemo(() => {
    const spec = blockouts.data?.length ? specFromRecurrence(recurrence) : null;
    return spec
      ? conflictsFor(
          spec,
          blockouts.data!.flatMap((j) => toBlockout(j) ?? []),
        )
      : null;
  }, [recurrence, blockouts.data]);
  const serverStatus = useQuery({
    queryKey: ["scheduler", "block-status", recurrence],
    queryFn: () =>
      scheduler.blockStatus({
        jobName: "check",
        inputFile: file,
        timeZone: recurrence.timeZone,
        ...buildTrigger(recurrence),
        jobParameters: [],
      }),
    enabled:
      session.data?.isAdministrator === false && !recurrenceProblem(recurrence),
    retry: false,
    staleTime: 30_000,
  });
  const neverRuns = conflict
    ? conflict.runs > 0 && conflict.blocked === conflict.runs
    : serverStatus.data?.totallyBlocked === true;
  const conflictText = conflict
    ? describeConflict(conflict)
    : neverRuns
      ? t("schedules.blockouts.conflict.never")
      : null;

  const problem =
    scheduleFormProblem(form) ??
    (hasParameters.data && !parametersComplete
      ? t("schedules.sheet.fillParameters")
      : null) ??
    (neverRuns ? t("schedules.blockouts.conflict.blocked") : null) ??
    (outputReadOnly
      ? t("schedules.sheet.outputReadOnly", {
          folder: displayFolder(form.outputFolder),
        })
      : null) ??
    (cloud ? cloudTargetProblem(form.outputFolder, cloudTargets.data) : null) ??
    (connector
      ? connectorTargetProblem(form.outputFolder, writable.data, canReplace)
      : null);

  const save = useMutation({
    mutationFn: async () => {
      let reportParameters: ReturnType<ReportParametersHandle["collect"]> = [];
      if (hasParameters.data) {
        reportParameters = prompt.current?.collect() ?? null;
        if (!reportParameters)
          throw new Error(t("schedules.sheet.parametersNotLoaded"));
      }
      if (target.kind !== "edit") {
        // a new schedule runs as the chosen owner (the server lets only administrators choose another)
        return scheduler.createJob(
          buildScheduleRequest(
            form,
            file,
            isAdmin ? owner : user,
            undefined,
            reportParameters,
          ),
        );
      }
      // an update keeps the schedule's owner, whatever it says; handing it over is a change of its own
      const id = await scheduler.updateJob(
        buildScheduleRequest(form, file, user, target.job.id, reportParameters),
      );
      if (isAdmin && owner !== currentOwner) {
        const [result] = await scheduler.changeOwner([id], owner);
        if (result && !result.ok)
          throw new Error(
            t("schedules.sheet.ownerNotChanged", { problem: result.problem }),
          );
      }
      return id;
    },
    onSuccess: async () => {
      await queryClient.invalidateQueries({ queryKey: schedulerKeys.all });
      toast(
        target.kind === "edit"
          ? t("schedules.sheet.saved", { name: form.name.trim() })
          : t("schedules.sheet.created", {
              name: form.name.trim(),
              when: describeForm(form),
            }),
      );
      onSaved?.();
      onClose();
    },
    onError: (e: Error) =>
      toast(t("schedules.sheet.saveFailed", { message: e.message }), {
        tone: "danger",
      }),
  });

  // The name's problem shows at the field once Create/Save was pressed, or at once for characters it can't hold (CWBA-785, S2).
  const [tried, setTried] = useState(false);
  const nameInput = useRef<HTMLInputElement>(null);
  const nameProblem = !form.name.trim()
    ? t("schedules.form.problems.name")
    : /[\\/\t]/.test(form.name)
      ? t("schedules.form.problems.nameCharacters")
      : null;
  const nameError =
    nameProblem && (tried || form.name.trim() !== "") ? nameProblem : null;

  const submit = (e: FormEvent) => {
    e.preventDefault();
    if (problem) {
      setTried(true);
      if (nameProblem) nameInput.current?.focus();
      return;
    }
    if (!save.isPending) save.mutate();
  };

  return (
    <div className="flex h-full flex-col">
      <form id={formId} onSubmit={submit} className="flex flex-col gap-5">
        <Field
          label={t("schedules.sheet.name")}
          hint={t("schedules.sheet.nameHint")}
          error={nameError}
        >
          {(id, errorId) => (
            <Input
              id={id}
              ref={nameInput}
              value={form.name}
              onChange={(e) => set("name", e.target.value)}
              invalid={!!nameError}
              aria-describedby={nameError ? errorId : undefined}
              className="w-full"
            />
          )}
        </Field>
        {!connector && (
          <div className="flex flex-col gap-2">
            <Checkbox
              checked={form.dateFormat !== ""}
              onChange={(on) => set("dateFormat", on ? DATE_FORMATS[0] : "")}
              label={t("schedules.sheet.timestamp")}
            />
            {form.dateFormat !== "" && (
              <Field label={t("schedules.sheet.timestampFormat")}>
                {(id) => (
                  <Select
                    id={id}
                    value={form.dateFormat}
                    onChange={(e) => set("dateFormat", e.target.value)}
                    size="md"
                    className="w-full"
                  >
                    {DATE_FORMATS.map((f) => (
                      <option key={f} value={f}>
                        {f}
                      </option>
                    ))}
                  </Select>
                )}
              </Field>
            )}
          </div>
        )}
        <OutputKindChoice
          kind={kind}
          onChange={chooseKind}
          connector={connector || canWriteRows(file)}
        />
        {cloud ? (
          <CloudTargetField
            value={form.outputFolder}
            onChange={(output) => set("outputFolder", output)}
            owner={cloudOwner}
            onBrowse={() => setPicking(true)}
          />
        ) : connector ? (
          <ConnectorTargetField
            value={form.outputFolder}
            onChange={(output) => set("outputFolder", output)}
            otherOwner={cloudOwner}
          />
        ) : (
          <Field
            label={t("schedules.sheet.output")}
            hint={outputReadOnly ? undefined : t("schedules.sheet.outputHint")}
          >
            {(id) => (
              <div className="flex gap-2">
                <Input
                  id={id}
                  value={displayFolder(form.outputFolder)}
                  readOnly
                  className="w-full flex-1"
                />
                <Button size="sm" onClick={() => setPicking(true)}>
                  {t("schedules.sheet.browse")}
                </Button>
              </div>
            )}
          </Field>
        )}
        {outputReadOnly && (
          <p role="alert" className="-mt-3 m-0 text-[13px] text-danger-fg">
            {t("schedules.sheet.outputReadOnly", {
              folder: displayFolder(form.outputFolder),
            })}
          </p>
        )}
        {!connector && (
          <div className="flex flex-col gap-1">
            <Checkbox
              checked={form.overwrite}
              onChange={(on) => set("overwrite", on)}
              label={t("schedules.sheet.overwrite")}
            />
            <p className="m-0 pl-6 text-[12.5px] text-fg-muted">
              {t("schedules.sheet.overwriteHint")}
            </p>
          </div>
        )}

        {isAdmin && <OwnerField value={owner} onChange={setOwner} />}

        <RecurrenceFields
          value={form}
          onChange={(patch) => setForm((f) => ({ ...f, ...patch }))}
        />
        <NextRuns recurrence={recurrence} />

        {conflictText && (
          <div
            role="status"
            className={cn(
              "flex items-start gap-3 rounded-card px-4 py-3",
              neverRuns
                ? "bg-danger-bg text-danger-fg"
                : "bg-warning-bg text-warning-fg",
            )}
          >
            <AlertTriangle
              size={18}
              className="mt-0.5 shrink-0"
              aria-hidden="true"
            />
            <span>
              {conflictText}
              {conflict?.firstBlocked && !neverRuns
                ? ` ${t("schedules.blockouts.conflict.first", { when: formatDateTime(conflict.firstBlocked) })}`
                : ""}
              {admin ? ` ${t("schedules.blockouts.conflict.listed")}` : ""}
            </span>
          </div>
        )}

        {hasParameters.data && (
          <section
            aria-labelledby={`${formId}-params`}
            className="flex flex-col gap-2"
          >
            <h3
              id={`${formId}-params`}
              className="m-0 text-[13px] font-semibold text-fg-soft"
            >
              {t("schedules.sheet.reportParameters")}
            </h3>
            <ReportParameters
              ref={prompt}
              file={file}
              saved={form.savedParameters}
              onCompleteChange={onCompleteChange}
            />
          </section>
        )}

        {!connector && (
          <section
            aria-label={t("schedules.sheet.email")}
            className="flex flex-col gap-4 border-t border-divider pt-5"
          >
            <Switch
              checked={form.email.enabled}
              onChange={(on) => setEmail("enabled", on)}
              disabled={emailReady.data === false && !form.email.enabled}
              label={t("schedules.sheet.emailOutput")}
              description={
                emailReady.data === false
                  ? t("schedules.sheet.emailNotConfigured")
                  : t("schedules.sheet.emailHint")
              }
            />
            {form.email.enabled && (
              <>
                <Field
                  label={t("schedules.sheet.to")}
                  hint={t("schedules.sheet.toHint")}
                >
                  {(id) => (
                    <Input
                      id={id}
                      type="text"
                      inputMode="email"
                      value={form.email.to}
                      onChange={(e) => setEmail("to", e.target.value)}
                      className="w-full"
                    />
                  )}
                </Field>
                <div className="grid grid-cols-2 gap-3">
                  <Field label={t("schedules.sheet.cc")}>
                    {(id) => (
                      <Input
                        id={id}
                        type="text"
                        inputMode="email"
                        value={form.email.cc}
                        onChange={(e) => setEmail("cc", e.target.value)}
                        className="w-full"
                      />
                    )}
                  </Field>
                  <Field label={t("schedules.sheet.bcc")}>
                    {(id) => (
                      <Input
                        id={id}
                        type="text"
                        inputMode="email"
                        value={form.email.bcc}
                        onChange={(e) => setEmail("bcc", e.target.value)}
                        className="w-full"
                      />
                    )}
                  </Field>
                </div>
                <Field label={t("schedules.sheet.subject")}>
                  {(id) => (
                    <Input
                      id={id}
                      value={form.email.subject}
                      onChange={(e) => setEmail("subject", e.target.value)}
                      className="w-full"
                    />
                  )}
                </Field>
                <Field label={t("schedules.sheet.message")}>
                  {(id) => (
                    <textarea
                      id={id}
                      rows={3}
                      value={form.email.message}
                      onChange={(e) => setEmail("message", e.target.value)}
                      className="w-full rounded-control border border-border-strong bg-surface px-3 py-2 text-fg"
                    />
                  )}
                </Field>
                <Field label={t("schedules.sheet.attachment")}>
                  {(id) => (
                    <Input
                      id={id}
                      value={form.email.attachmentName}
                      onChange={(e) =>
                        setEmail("attachmentName", e.target.value)
                      }
                      className="w-full"
                    />
                  )}
                </Field>
              </>
            )}
          </section>
        )}

        <div
          role="status"
          className="flex items-center gap-3 rounded-card bg-accent-soft px-4 py-3"
        >
          <CalendarClock
            size={18}
            className="shrink-0 text-accent"
            aria-hidden="true"
          />
          <span>
            <strong>{describeForm(form)}</strong>
            <span className="text-fg-soft">
              {" "}
              · {form.timeZone.replace(/_/g, " ")}
              {form.endDate && form.repeat !== "once"
                ? ` · ${t("schedules.sheet.until", { date: form.endDate })}`
                : ""}
            </span>
          </span>
        </div>
      </form>
      {/* outside the schedule form: the picker has a form of its own ("Go to folder") */}
      <FolderPickerDialog
        open={picking}
        title={t("schedules.sheet.chooseFolder")}
        initial={form.outputFolder}
        onClose={() => setPicking(false)}
        onChoose={(folder) => {
          // a folder of a VFS connection sets the target too (CWBA-519); the repository's is kept to go back to
          if (isCloudOutput(folder) && !cloud)
            setRepositoryFolder(form.outputFolder);
          set("outputFolder", folder);
          setPicking(false);
        }}
        more={{
          roots: (tree) => <CloudFolders tree={tree} owner={cloudOwner} />,
          describe: (path) => describeCloudOutput(path, cloudTargets.data),
        }}
      />

      <div className="sticky bottom-0 -mx-6 mt-auto -mb-5 flex items-center justify-end gap-2 border-t border-divider bg-surface px-6 py-4">
        {problem && (
          <span className="mr-auto text-[13px] text-fg-muted">{problem}</span>
        )}
        <Button size="sm" onClick={onClose}>
          {t("common.cancel")}
        </Button>
        <Button
          size="sm"
          variant="primary"
          type="submit"
          form={formId}
          aria-disabled={!!problem || save.isPending}
          title={problem ?? undefined}
        >
          {save.isPending
            ? t("common.saving")
            : target.kind === "edit"
              ? t("common.saveChanges")
              : t("schedules.sheet.create")}
        </Button>
      </div>
    </div>
  );
}

/** SWZ-03: the next 5 runs, worked out in the console from what the form says (as the server will run them). */
function NextRuns({ recurrence }: { recurrence: Recurrence }) {
  const runs = useMemo(() => {
    const spec = specFromRecurrence(recurrence);
    if (!spec) return null;
    const now = Date.now();
    return fireTimes(spec, now, now + 5 * 366 * 86_400_000, 5);
  }, [recurrence]);
  if (runs === null) return null;
  return (
    <section
      aria-label={t("schedules.sheet.nextRuns")}
      className="flex flex-col gap-1.5"
    >
      <h3 className="m-0 text-[13px] font-semibold text-fg-soft">
        {t("schedules.sheet.nextRuns")}
      </h3>
      {runs.length ? (
        <ol className="m-0 flex list-none flex-col gap-1 p-0 text-[13.5px] tabular-nums">
          {runs.map((r) => (
            <li key={r} className="rounded-[8px] bg-bg px-3 py-1.5">
              {formatInZone(r, recurrence.timeZone)}
            </li>
          ))}
        </ol>
      ) : (
        <p className="m-0 text-[13px] text-fg-muted">
          {t("schedules.sheet.noMoreRuns")}
        </p>
      )}
    </section>
  );
}

/** A run time as the schedule's own time zone shows it, in the console's language. */
function formatInZone(t: number, timeZone: string): string {
  try {
    return new Intl.DateTimeFormat(currentLocale(), {
      dateStyle: "full",
      timeStyle: "short",
      timeZone,
    }).format(t);
  } catch {
    return new Date(t).toLocaleString();
  }
}
