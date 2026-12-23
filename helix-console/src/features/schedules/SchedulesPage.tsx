import { useMemo, useState } from "react";
import { useMutation, useQueryClient } from "@tanstack/react-query";
import {
  AlertTriangle,
  CalendarClock,
  History,
  Pause,
  Pencil,
  Play,
  RefreshCw,
  Search,
  Trash2,
  UserRoundCog,
  Zap,
} from "lucide-react";
import { Button, Card, cn, Dialog, IconButton, toast } from "@helix/ui";
import {
  schedulerKeys,
  useJobs,
  useSchedulerSource,
  useSchedulerStatus,
} from "../../api/scheduler-context";
import { kindOf } from "../../api/repo";
import { useSession } from "../../api/repo-context";
import { ChangeOwnerDialog } from "./ScheduleOwner";
import type { JobState, ScheduledJob } from "../../api/scheduler";
import { FileKindIcon } from "../files/FileKindIcon";
import { QueryError } from "../files/QueryError";
import { formatDateTime } from "../files/format";
import { displayFolder } from "../files/columns";
import { ScheduleSheet } from "./ScheduleSheet";
import { BlockoutsCard } from "./BlockoutsCard";
import { FailedOnceCard, LastFailureMark, WaitingMark } from "./LastFailure";
import { describeNote, useScheduleNotes } from "./schedule-notes";
import { lazySheet } from "../../shell/lazy-sheet";
import { lastSkipKey, lastSkipOf } from "./schedule-events";
import { t } from "../../i18n";

// CWBA-608: opened rarely, so downloaded when first opened
const ScheduleHistorySheet = lazySheet(() =>
  import("./ScheduleHistorySheet").then((m) => m.ScheduleHistorySheet),
);

const stateLabel = (state: JobState) => t(`schedules.state.${state}`);

const STATE_TONE: Record<JobState, string> = {
  active: "bg-success-bg text-success-fg",
  paused: "bg-divider text-fg-soft",
  complete: "bg-accent-soft text-accent",
  error: "bg-danger-bg text-danger-fg",
  blocked: "bg-danger-bg text-danger-fg",
  unknown: "bg-divider text-fg-soft",
};

const fileTitle = (path?: string) => {
  if (!path) return "—";
  const name = path.slice(path.lastIndexOf("/") + 1);
  const dot = name.lastIndexOf(".");
  return dot > 0 ? name.slice(0, dot) : name;
};
const folderOf = (path?: string) =>
  path ? path.slice(0, path.lastIndexOf("/")) : undefined;

/** Schedules: every job the user can see, with run now, pause/resume and delete. */
export function SchedulesPage() {
  const jobs = useJobs();
  // still loading or failed: keep the toolbar; loaded and empty: none of its filters can do anything
  const hasAny = !jobs.isSuccess || jobs.data.length > 0;
  const status = useSchedulerStatus();
  const source = useSchedulerSource();
  const noteOn = useScheduleNotes();
  const queryClient = useQueryClient();
  const [query, setQuery] = useState("");
  const [owner, setOwner] = useState("");
  const [state, setState] = useState<"" | JobState>("");
  const [deleting, setDeleting] = useState<ScheduledJob | null>(null);
  const [editing, setEditing] = useState<ScheduledJob | null>(null);
  const [history, setHistory] = useState<ScheduledJob | null>(null);
  // Administrators hand schedules to another user (CWBA-373): one or several, chosen with the boxes.
  const admin = useSession().data?.isAdministrator === true;
  const [picked, setPicked] = useState<Set<string>>(new Set());
  const [reowning, setReowning] = useState<ScheduledJob[] | null>(null);
  // SCH-02: next run between two dates (either end may be open); SCH-06: delete the ticked ones.
  const [from, setFrom] = useState("");
  const [to, setTo] = useState("");
  const [bulk, setBulk] = useState<ScheduledJob[] | null>(null);

  const refresh = () =>
    queryClient.invalidateQueries({ queryKey: schedulerKeys.all });
  const act = useMutation({
    mutationFn: async ({
      job,
      action,
    }: {
      job: ScheduledJob;
      action: "pause" | "resume" | "run" | "delete";
    }) => {
      if (action === "pause") await source.pauseJob(job.id);
      else if (action === "resume") await source.resumeJob(job.id);
      else if (action === "run") await source.runNow(job.id);
      else await source.removeJob(job.id);
    },
    onSuccess: (_, { job, action }) => {
      toast(t(`schedules.done.${action}`, { name: job.name }));
      if (action === "delete") setDeleting(null);
    },
    onSettled: refresh,
    onError: (e: Error) =>
      toast(t("schedules.updateFailed", { message: e.message }), {
        tone: "danger",
      }),
  });

  const setScheduler = useMutation({
    mutationFn: (running: boolean) => source.setStatus(running),
    onSuccess: (_, running) =>
      toast(
        running
          ? t("schedules.scheduler.started")
          : t("schedules.scheduler.pausedToast"),
      ),
    onSettled: refresh,
    onError: (e: Error) =>
      toast(t("schedules.scheduler.failed", { message: e.message }), {
        tone: "danger",
      }),
  });

  const owners = useMemo(
    () => [...new Set(jobs.data?.map((j) => j.owner))].sort(),
    [jobs.data],
  );
  const visible = useMemo(() => {
    const q = query.trim().toLowerCase();
    return (
      (jobs.data ?? [])
        .filter(
          (j) => (!owner || j.owner === owner) && (!state || j.state === state),
        )
        .filter(
          (j) =>
            !q ||
            j.name.toLowerCase().includes(q) ||
            (j.inputFile ?? "").toLowerCase().includes(q),
        )
        // A paused schedule has no next run on screen, so it isn't in any range.
        .filter((j) =>
          inRange(j.state === "paused" ? null : j.nextRun, from, to),
        )
        .sort(
          (a, b) =>
            (a.nextRun?.getTime() ?? Infinity) -
            (b.nextRun?.getTime() ?? Infinity),
        )
    );
  }, [jobs.data, query, owner, state, from, to]);

  // still listed and shown: the boxes' choice
  const chosen = visible.filter((j) => picked.has(j.id));

  const paused = status.data === "paused" || status.data === "stopped";
  const busy = act.isPending ? act.variables?.job.id : undefined;

  return (
    <div className="flex flex-col gap-5 pt-1">
      <header className="flex flex-wrap items-end gap-3">
        <div className="min-w-0 flex-1">
          <h1 className="m-0 text-[28px] font-extrabold tracking-[-0.02em]">
            {t("schedules.title")}
          </h1>
        </div>
        {status.data && (
          <div className="flex items-center gap-2">
            <span
              className={cn(
                "inline-flex h-7 items-center gap-1.5 rounded-full px-3 text-[12px] font-bold",
                paused
                  ? "bg-danger-bg text-danger-fg"
                  : "bg-success-bg text-success-fg",
              )}
            >
              <span
                aria-hidden="true"
                className={cn(
                  "size-1.5 rounded-full",
                  paused ? "bg-danger-fg" : "bg-success-fg",
                )}
              />
              {paused
                ? t("schedules.scheduler.paused")
                : t("schedules.scheduler.running")}
            </span>
            {/* CWBA-397: pausing or starting the scheduler is an administrator's action; others only see its state */}
            {admin && (
              <Button
                size="sm"
                icon={
                  paused ? (
                    <Play size={15} aria-hidden="true" />
                  ) : (
                    <Pause size={15} aria-hidden="true" />
                  )
                }
                onClick={() => setScheduler.mutate(paused)}
                aria-disabled={setScheduler.isPending}
              >
                {paused
                  ? t("schedules.scheduler.start")
                  : t("schedules.scheduler.pause")}
              </Button>
            )}
          </div>
        )}
      </header>

      {paused && (
        <div
          role="status"
          className="rounded-card bg-danger-bg px-[18px] py-3 text-danger-fg"
        >
          <strong>{t("schedules.scheduler.pausedBanner")}</strong>{" "}
          {t("schedules.scheduler.pausedBannerDetail")}
        </div>
      )}

      <Card className="overflow-hidden">
        <div className="flex flex-wrap items-center gap-2 border-b border-divider px-[18px] py-3.5">
          {/* With no schedule at all, nothing to search, filter or hand over: only Refresh (CWBA-785, S4). */}
          {hasAny && (
            <>
              <label className="flex h-9 min-w-[200px] flex-1 items-center gap-2 rounded-control border border-border bg-surface px-3 sm:max-w-[320px]">
                <Search
                  size={15}
                  className="text-fg-muted"
                  aria-hidden="true"
                />
                <span className="sr-only">{t("schedules.search")}</span>
                <input
                  type="search"
                  data-shortcut="filter"
                  value={query}
                  onChange={(e) => setQuery(e.target.value)}
                  placeholder={t("schedules.searchPlaceholder")}
                  className="min-w-0 flex-1 bg-transparent text-fg outline-none placeholder:text-fg-muted"
                />
              </label>
              <label className="flex items-center gap-2 text-[13px] text-fg-muted">
                {t("schedules.owner")}
                <select
                  value={owner}
                  onChange={(e) => setOwner(e.target.value)}
                  className="h-9 rounded-control border border-border-strong bg-surface px-2 text-fg"
                >
                  <option value="">{t("schedules.anyone")}</option>
                  {owners.map((o) => (
                    <option key={o} value={o}>
                      {o}
                    </option>
                  ))}
                </select>
              </label>
              <label className="flex items-center gap-2 text-[13px] text-fg-muted">
                {t("schedules.stateFilter")}
                <select
                  value={state}
                  onChange={(e) => setState(e.target.value as "" | JobState)}
                  className="h-9 rounded-control border border-border-strong bg-surface px-2 text-fg"
                >
                  <option value="">{t("schedules.any")}</option>
                  {(["active", "paused", "complete", "error"] as const).map(
                    (s) => (
                      <option key={s} value={s}>
                        {stateLabel(s)}
                      </option>
                    ),
                  )}
                </select>
              </label>
              <fieldset className="m-0 flex items-center gap-2 border-0 p-0 text-[13px] text-fg-muted">
                <legend className="float-left mr-2 p-0">
                  {t("schedules.nextRunFilter.label")}
                </legend>
                <input
                  type="date"
                  aria-label={t("schedules.nextRunFilter.from")}
                  value={from}
                  max={to || undefined}
                  onChange={(e) => setFrom(e.target.value)}
                  className="h-9 rounded-control border border-border-strong bg-surface px-2 text-fg"
                />
                <span aria-hidden="true">–</span>
                <input
                  type="date"
                  aria-label={t("schedules.nextRunFilter.to")}
                  value={to}
                  min={from || undefined}
                  onChange={(e) => setTo(e.target.value)}
                  className="h-9 rounded-control border border-border-strong bg-surface px-2 text-fg"
                />
                {(from || to) && (
                  <Button
                    size="sm"
                    variant="ghost"
                    onClick={() => (setFrom(""), setTo(""))}
                  >
                    {t("schedules.nextRunFilter.clear")}
                  </Button>
                )}
              </fieldset>
              <div className="flex-1" />
              {chosen.length > 0 && (
                <Button
                  size="sm"
                  variant="danger-outline"
                  icon={<Trash2 size={15} aria-hidden="true" />}
                  onClick={() => setBulk(chosen)}
                >
                  {t("schedules.bulk.action", { count: chosen.length })}
                </Button>
              )}
              {admin && (
                <Button
                  size="sm"
                  icon={<UserRoundCog size={15} aria-hidden="true" />}
                  aria-disabled={chosen.length === 0}
                  title={
                    chosen.length === 0
                      ? t("schedules.ownership.actionHint")
                      : undefined
                  }
                  onClick={() => chosen.length > 0 && setReowning(chosen)}
                >
                  {t("schedules.ownership.action")}
                </Button>
              )}
            </>
          )}
          {!hasAny && <div className="flex-1" />}
          <IconButton
            size="sm"
            variant="ghost"
            aria-label={t("common.refresh")}
            title={t("common.refresh")}
            onClick={() => void refresh()}
          >
            <RefreshCw
              size={16}
              aria-hidden="true"
              className={
                jobs.isFetching
                  ? "animate-spin motion-reduce:animate-none"
                  : undefined
              }
            />
          </IconButton>
        </div>

        {jobs.isPending ? (
          <p className="m-0 px-[18px] py-10 text-fg-muted">
            {t("schedules.loading")}
          </p>
        ) : jobs.isError ? (
          <QueryError error={jobs.error} onRetry={() => void jobs.refetch()} />
        ) : visible.length === 0 ? (
          <div className="flex flex-col items-center gap-2 px-[18px] py-14 text-center">
            <CalendarClock
              size={28}
              className="text-fg-muted"
              aria-hidden="true"
            />
            <p className="m-0 font-bold">
              {jobs.data.length ? t("schedules.noMatch") : t("schedules.none")}
            </p>
            <p className="m-0 text-fg-muted">
              {jobs.data.length
                ? t("schedules.noMatchHint")
                : t("schedules.noneHint")}
            </p>
          </div>
        ) : (
          <div className="overflow-x-auto">
            <table className="w-full min-w-[880px] border-collapse text-left">
              <caption className="sr-only">{t("schedules.title")}</caption>
              <thead>
                <tr className="text-[12.5px] font-semibold text-fg-muted">
                  {/* Anyone can tick schedules: to delete several, or (administrators) to change their owner. */}
                  {
                    <th scope="col" className="w-10 pl-[18px]">
                      <input
                        type="checkbox"
                        aria-label={t("schedules.ownership.selectAll")}
                        checked={
                          visible.length > 0 &&
                          visible.every((j) => picked.has(j.id))
                        }
                        onChange={(e) =>
                          setPicked(
                            e.target.checked
                              ? new Set(visible.map((j) => j.id))
                              : new Set(),
                          )
                        }
                        className="size-4 accent-[var(--hx-accent)]"
                      />
                    </th>
                  }
                  <th scope="col" className="px-[18px] py-2.5 font-semibold">
                    {t("schedules.columns.schedule")}
                  </th>
                  <th scope="col" className="px-3 py-2.5 font-semibold">
                    {t("schedules.columns.repeats")}
                  </th>
                  <th scope="col" className="px-3 py-2.5 font-semibold">
                    {t("schedules.columns.nextRun")}
                  </th>
                  <th scope="col" className="px-3 py-2.5 font-semibold">
                    {t("schedules.columns.lastRun")}
                  </th>
                  <th scope="col" className="px-3 py-2.5 font-semibold">
                    {t("schedules.columns.owner")}
                  </th>
                  <th scope="col" className="px-3 py-2.5 font-semibold">
                    {t("schedules.columns.state")}
                  </th>
                  <th
                    scope="col"
                    className="px-[18px] py-2.5 text-right font-semibold"
                  >
                    <span className="sr-only">
                      {t("schedules.columns.actions")}
                    </span>
                  </th>
                </tr>
              </thead>
              <tbody>
                {visible.map((job) => (
                  <tr
                    key={job.id}
                    className="border-t border-divider align-middle hover:bg-bg"
                  >
                    {
                      <td className="w-10 pl-[18px]">
                        <input
                          type="checkbox"
                          aria-label={t("schedules.ownership.select", {
                            name: job.name,
                          })}
                          checked={picked.has(job.id)}
                          onChange={(e) =>
                            setPicked((was) => {
                              const next = new Set(was);
                              if (e.target.checked) next.add(job.id);
                              else next.delete(job.id);
                              return next;
                            })
                          }
                          className="size-4 accent-[var(--hx-accent)]"
                        />
                      </td>
                    }
                    <th scope="row" className="px-[18px] py-2.5 font-normal">
                      <span className="flex min-w-0 items-center gap-3">
                        <FileKindIcon
                          kind={job.inputFile ? kindOf(job.inputFile) : "file"}
                        />
                        <span className="flex min-w-0 flex-col">
                          <span className="truncate font-semibold">
                            {job.name}
                          </span>
                          <span
                            className="truncate text-[12.5px] text-fg-muted"
                            title={job.inputFile}
                          >
                            {fileTitle(job.inputFile)} ·{" "}
                            {displayFolder(folderOf(job.inputFile))}
                          </span>
                          {noteOn(job) && (
                            <span className="mt-1 flex max-w-[420px] items-start gap-1.5 rounded-control bg-warning-bg px-2 py-1 text-[12.5px] text-warning-fg">
                              <AlertTriangle
                                size={14}
                                aria-hidden="true"
                                className="mt-0.5 shrink-0"
                              />
                              {describeNote(noteOn(job)!)}
                            </span>
                          )}
                        </span>
                      </span>
                    </th>
                    <td className="px-3 py-2.5">{job.recurrence}</td>
                    <td className="px-3 py-2.5 whitespace-nowrap text-fg-soft">
                      {job.state === "paused"
                        ? "—"
                        : (formatDateTime(job.nextRun) ?? "—")}
                      <WaitingMark job={job} />
                    </td>
                    <td className="px-3 py-2.5 whitespace-nowrap text-fg-muted">
                      {formatDateTime(job.lastRun) ?? t("schedules.notYet")}
                      <LastSkip job={job} />
                      <LastFailureMark job={job} />
                    </td>
                    <td className="px-3 py-2.5 text-fg-soft">{job.owner}</td>
                    <td className="px-3 py-2.5">
                      <span
                        className={cn(
                          "inline-flex h-6 items-center rounded-full px-2.5 text-[12px] font-bold",
                          STATE_TONE[job.state],
                        )}
                      >
                        {stateLabel(job.state)}
                      </span>
                    </td>
                    <td className="px-[18px] py-2.5">
                      <span className="flex justify-end gap-1">
                        <IconButton
                          size="sm"
                          variant="ghost"
                          aria-label={t("schedules.runNamed", {
                            name: job.name,
                          })}
                          title={t("schedules.runNow")}
                          aria-disabled={busy === job.id}
                          onClick={() =>
                            busy !== job.id &&
                            act.mutate({ job, action: "run" })
                          }
                        >
                          <Zap size={16} aria-hidden="true" />
                        </IconButton>
                        {job.state === "paused" ? (
                          <IconButton
                            size="sm"
                            variant="ghost"
                            aria-label={t("schedules.resumeNamed", {
                              name: job.name,
                            })}
                            title={t("schedules.resume")}
                            aria-disabled={busy === job.id}
                            onClick={() =>
                              busy !== job.id &&
                              act.mutate({ job, action: "resume" })
                            }
                          >
                            <Play size={16} aria-hidden="true" />
                          </IconButton>
                        ) : (
                          <IconButton
                            size="sm"
                            variant="ghost"
                            aria-label={t("schedules.pauseNamed", {
                              name: job.name,
                            })}
                            title={t("schedules.pause")}
                            aria-disabled={
                              busy === job.id || job.state === "complete"
                            }
                            onClick={() =>
                              busy !== job.id &&
                              job.state !== "complete" &&
                              act.mutate({ job, action: "pause" })
                            }
                          >
                            <Pause size={16} aria-hidden="true" />
                          </IconButton>
                        )}
                        <IconButton
                          size="sm"
                          variant="ghost"
                          aria-label={t("schedules.history.openNamed", {
                            name: job.name,
                          })}
                          title={t("schedules.history.open")}
                          onClick={() => setHistory(job)}
                        >
                          <History size={16} aria-hidden="true" />
                        </IconButton>
                        <IconButton
                          size="sm"
                          variant="ghost"
                          aria-label={t("schedules.editNamed", {
                            name: job.name,
                          })}
                          title={
                            job.inputFile
                              ? t("common.edit")
                              : t("schedules.unknownFile")
                          }
                          aria-disabled={!job.inputFile}
                          onClick={() => job.inputFile && setEditing(job)}
                        >
                          <Pencil size={16} aria-hidden="true" />
                        </IconButton>
                        <IconButton
                          size="sm"
                          variant="ghost"
                          aria-label={t("schedules.deleteNamed", {
                            name: job.name,
                          })}
                          title={t("common.delete")}
                          onClick={() => setDeleting(job)}
                          className="text-danger-fg"
                        >
                          <Trash2 size={16} aria-hidden="true" />
                        </IconButton>
                      </span>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
      </Card>

      <FailedOnceCard />

      <BlockoutsCard />

      <ScheduleSheet
        target={editing ? { kind: "edit", job: editing } : null}
        onClose={() => setEditing(null)}
      />
      <ScheduleHistorySheet target={history} onClose={() => setHistory(null)} />
      <BulkDeleteDialog
        jobs={bulk}
        onClose={(deleted) => {
          setBulk(null);
          if (deleted.length)
            setPicked(
              (was) => new Set([...was].filter((id) => !deleted.includes(id))),
            );
        }}
      />
      {admin && (
        <ChangeOwnerDialog
          jobs={reowning}
          onClose={() => {
            setReowning(null);
            setPicked(new Set());
          }}
        />
      )}
      <Dialog
        open={deleting !== null}
        onClose={() => !act.isPending && setDeleting(null)}
        title={t("schedules.deleteTitle", { name: deleting?.name ?? "" })}
        description={t("schedules.deleteDescription")}
        actions={
          <>
            <Button size="sm" onClick={() => setDeleting(null)}>
              {t("common.cancel")}
            </Button>
            <Button
              size="sm"
              variant="danger"
              onClick={() =>
                deleting && act.mutate({ job: deleting, action: "delete" })
              }
            >
              {t("schedules.deleteSchedule")}
            </Button>
          </>
        }
      />
    </div>
  );
}

/** "2026-12-16" → that day's start (from) or end (to), in the browser's time zone. */
function inRange(next: Date | null, from: string, to: string): boolean {
  if (!from && !to) return true;
  if (!next) return false;
  const t = next.getTime();
  if (from && t < new Date(`${from}T00:00:00`).getTime()) return false;
  if (to && t > new Date(`${to}T23:59:59.999`).getTime()) return false;
  return true;
}

/**
 * SCH-06: deletes the ticked schedules after asking, naming how many. Each is deleted on its own, so one failure
 * doesn't stop the rest; the dialog then says which couldn't be deleted and why.
 */
function BulkDeleteDialog({
  jobs,
  onClose,
}: {
  jobs: ScheduledJob[] | null;
  onClose: (deleted: string[]) => void;
}) {
  const source = useSchedulerSource();
  const queryClient = useQueryClient();
  const [failed, setFailed] = useState<
    { job: ScheduledJob; reason: string }[] | null
  >(null);
  const [deleted, setDeleted] = useState<string[]>([]);
  const remove = useMutation({
    mutationFn: async (list: ScheduledJob[]) => {
      const results = await Promise.allSettled(
        list.map((j) => source.removeJob(j.id)),
      );
      return list.map((job, i) => ({ job, result: results[i]! }));
    },
    onSuccess: (outcome) => {
      const ok = outcome
        .filter((o) => o.result.status === "fulfilled")
        .map((o) => o.job.id);
      const bad = outcome.flatMap((o) =>
        o.result.status === "rejected"
          ? [
              {
                job: o.job,
                reason: String(
                  (o.result.reason as Error)?.message ?? o.result.reason,
                ),
              },
            ]
          : [],
      );
      setDeleted(ok);
      if (ok.length) toast(t("schedules.bulk.deleted", { count: ok.length }));
      if (bad.length) setFailed(bad);
      else close(ok);
    },
    onSettled: () =>
      queryClient.invalidateQueries({ queryKey: schedulerKeys.all }),
  });
  const close = (ids: string[] = deleted) => {
    setFailed(null);
    setDeleted([]);
    onClose(ids);
  };
  if (!jobs) return null;
  return (
    <Dialog
      open
      onClose={() => !remove.isPending && close()}
      title={
        failed
          ? t("schedules.bulk.failedTitle", { count: failed.length })
          : t("schedules.bulk.title", { count: jobs.length })
      }
      description={failed ? undefined : t("schedules.bulk.description")}
      actions={
        failed ? (
          <Button size="sm" onClick={() => close()}>
            {t("common.close")}
          </Button>
        ) : (
          <>
            <Button size="sm" onClick={() => close([])}>
              {t("common.cancel")}
            </Button>
            <Button
              size="sm"
              variant="danger"
              aria-disabled={remove.isPending}
              onClick={() => !remove.isPending && remove.mutate(jobs)}
            >
              {remove.isPending
                ? t("schedules.bulk.deleting")
                : t("schedules.bulk.action", { count: jobs.length })}
            </Button>
          </>
        )
      }
    >
      {failed ? (
        <ul
          aria-label={t("schedules.bulk.failedList")}
          className="m-0 flex max-h-56 list-none flex-col gap-2 overflow-auto p-0"
        >
          {failed.map(({ job, reason }) => (
            <li
              key={job.id}
              className="rounded-[8px] bg-danger-bg px-3 py-2 text-[13.5px] text-danger-fg"
            >
              <strong>{job.name}</strong>: {reason}
            </li>
          ))}
        </ul>
      ) : (
        <p className="m-0 max-h-40 overflow-auto text-[14px] text-fg-soft">
          {jobs.map((j) => j.name).join(", ")}
        </p>
      )}
    </Dialog>
  );
}

/** CWBA-608: a due time no server ran since the last run (skipped or missed), under "Last run". */
function LastSkip({ job }: { job: ScheduledJob }) {
  const skip = lastSkipOf(job);
  if (!skip) return null;
  return (
    <span className="mt-1 flex items-center gap-1.5 text-[12.5px] text-warning-fg">
      <AlertTriangle size={13} aria-hidden="true" className="shrink-0" />
      {t("schedules.lastSkipped.when", {
        label: t(`schedules.lastSkipped.${lastSkipKey(skip.kind)}`),
        when: formatDateTime(skip.at) ?? "",
      })}
    </span>
  );
}
