import { useId, useMemo, type ReactNode } from "react";
import { Input, Select, cn } from "@helix/ui";
import {
  LAST_WEEK,
  WEEKDAYS,
  type Recurrence,
  type Repeat,
} from "./schedule-form";
import { currentLocale, t } from "../../i18n";

/** The "when" fields shared by the schedule and blockout sheets. */

const REPEATS: Repeat[] = [
  "once",
  "seconds",
  "minutes",
  "hours",
  "daily",
  "weekly",
  "monthly",
  "yearly",
  "cron",
];
const WEEKS = [1, 2, 3, 4, LAST_WEEK];
const MONTHS = Array.from({ length: 12 }, (_, i) => i + 1);
const monthName = (m: number) =>
  new Intl.DateTimeFormat(currentLocale(), {
    month: "long",
    timeZone: "UTC",
  }).format(Date.UTC(2024, m - 1, 1));

const supportedZones = (() => {
  try {
    return (
      (
        Intl as unknown as { supportedValuesOf?: (k: string) => string[] }
      ).supportedValuesOf?.("timeZone") ?? []
    );
  } catch {
    return [];
  }
})();

export function RecurrenceFields({
  value,
  onChange,
  labels,
  repeats = REPEATS,
  timeOnly = false,
}: {
  value: Recurrence;
  onChange: (patch: Partial<Recurrence>) => void;
  labels?: { starting: string; at: string };
  /** The recurrences offered; all by default. */
  repeats?: Repeat[];
  /** Only a time of day (no start or end date), for schedules that are a cron expression alone. */
  timeOnly?: boolean;
}) {
  const name = useId();
  const { starting, at } = labels ?? {
    starting: t("schedules.form.starting"),
    at: t("schedules.form.at"),
  };
  const zones = useMemo(
    () =>
      supportedZones.includes(value.timeZone)
        ? supportedZones
        : [value.timeZone, ...supportedZones],
    [value.timeZone],
  );
  return (
    <>
      <fieldset className="m-0 flex flex-col gap-2 border-0 p-0">
        <legend className="mb-2 p-0 text-[13px] font-semibold text-fg-soft">
          {t("schedules.form.repeat")}
        </legend>
        <div className="flex flex-wrap gap-1.5">
          {repeats.map((r) => (
            <label
              key={r}
              className={cn(
                "inline-flex h-9 cursor-pointer items-center rounded-full border px-3.5 text-[13px] font-semibold has-focus-visible:outline-2 has-focus-visible:outline-focus",
                value.repeat === r
                  ? "border-accent bg-accent text-accent-ink"
                  : "border-border-strong bg-surface text-fg-soft hover:bg-accent-soft",
              )}
            >
              <input
                type="radio"
                name={`${name}-repeat`}
                value={r}
                checked={value.repeat === r}
                onChange={() => onChange({ repeat: r })}
                className="sr-only"
              />
              {t(`schedules.form.repeats.${r}`)}
            </label>
          ))}
        </div>
      </fieldset>

      {(value.repeat === "seconds" ||
        value.repeat === "minutes" ||
        value.repeat === "hours") && (
        <Field
          label={
            value.repeat === "seconds"
              ? t("schedules.form.everySeconds")
              : value.repeat === "minutes"
                ? t("schedules.form.everyMinutes")
                : t("schedules.form.everyHours")
          }
        >
          {(id) => (
            <Input
              id={id}
              type="number"
              min={1}
              max={value.repeat === "hours" ? 23 : 59}
              value={value.interval}
              onChange={(e) => onChange({ interval: Number(e.target.value) })}
              className="w-28"
            />
          )}
        </Field>
      )}

      {value.repeat === "weekly" && (
        <fieldset className="m-0 flex flex-col gap-2 border-0 p-0">
          <legend className="mb-2 p-0 text-[13px] font-semibold text-fg-soft">
            {t("schedules.form.on")}
          </legend>
          <div className="flex flex-wrap items-center gap-1.5">
            {WEEKDAYS.map((d) => {
              const on = value.weekdays.includes(d.value);
              return (
                <label
                  key={d.value}
                  className={cn(
                    "inline-flex size-11 cursor-pointer items-center justify-center rounded-full border text-[13px] font-semibold has-focus-visible:outline-2 has-focus-visible:outline-focus",
                    on
                      ? "border-accent bg-accent-soft text-accent"
                      : "border-border-strong text-fg-soft hover:bg-accent-soft",
                  )}
                >
                  <input
                    type="checkbox"
                    aria-label={d.long}
                    checked={on}
                    onChange={(e) =>
                      onChange({
                        weekdays: e.target.checked
                          ? [...value.weekdays, d.value]
                          : value.weekdays.filter((x) => x !== d.value),
                      })
                    }
                    className="sr-only"
                  />
                  {d.short}
                </label>
              );
            })}
            <button
              type="button"
              onClick={() => onChange({ weekdays: [2, 3, 4, 5, 6] })}
              className="ml-1 h-9 rounded-control border border-border-strong px-3 text-[13px] font-semibold text-fg-soft hover:bg-accent-soft"
            >
              {t("schedules.form.weekdaysPreset")}
            </button>
          </div>
        </fieldset>
      )}

      {value.repeat === "monthly" && (
        <fieldset className="m-0 flex flex-col gap-2.5 border-0 p-0">
          <legend className="mb-1 p-0 text-[13px] font-semibold text-fg-soft">
            {t("schedules.form.on")}
          </legend>
          <label className="flex flex-wrap items-center gap-2">
            <input
              type="radio"
              name={`${name}-monthly`}
              checked={value.monthlyBy !== "weekday"}
              onChange={() => onChange({ monthlyBy: "day" })}
              className="accent-[var(--hx-accent)]"
            />
            <span>{t("schedules.form.dayNumber")}</span>
            <Input
              type="number"
              min={1}
              max={31}
              aria-label={t("schedules.form.dayOfMonth")}
              value={value.dayOfMonth}
              onFocus={() => onChange({ monthlyBy: "day" })}
              onChange={(e) =>
                onChange({
                  monthlyBy: "day",
                  dayOfMonth: Number(e.target.value),
                })
              }
              className="w-24"
            />
          </label>
          <label className="flex flex-wrap items-center gap-2">
            <input
              type="radio"
              name={`${name}-monthly`}
              checked={value.monthlyBy === "weekday"}
              onChange={() => onChange({ monthlyBy: "weekday" })}
              className="accent-[var(--hx-accent)]"
            />
            <span>{t("schedules.form.the")}</span>
            <Select
              aria-label={t("schedules.form.whichWeek")}
              value={value.monthWeek ?? 1}
              onChange={(e) =>
                onChange({
                  monthlyBy: "weekday",
                  monthWeek: Number(e.target.value),
                })
              }
              size="md"
              className="w-auto"
            >
              {WEEKS.map((w) => (
                <option key={w} value={w}>
                  {t("schedules.form.week", { week: w })}
                </option>
              ))}
            </Select>
            <Select
              aria-label={t("schedules.form.whichDay")}
              value={value.monthWeekday ?? 2}
              onChange={(e) =>
                onChange({
                  monthlyBy: "weekday",
                  monthWeekday: Number(e.target.value),
                })
              }
              size="md"
              className="w-auto"
            >
              {WEEKDAYS.map((d) => (
                <option key={d.value} value={d.value}>
                  {d.long}
                </option>
              ))}
            </Select>
          </label>
        </fieldset>
      )}

      {value.repeat === "yearly" && (
        <div className="flex flex-wrap gap-3">
          <Field label={t("schedules.form.month")}>
            {(id) => (
              <Select
                id={id}
                value={value.month ?? 1}
                onChange={(e) => onChange({ month: Number(e.target.value) })}
                size="md"
                className="w-44"
              >
                {MONTHS.map((m) => (
                  <option key={m} value={m}>
                    {monthName(m)}
                  </option>
                ))}
              </Select>
            )}
          </Field>
          <Field label={t("schedules.form.dayOfMonth")}>
            {(id) => (
              <Input
                id={id}
                type="number"
                min={1}
                max={31}
                value={value.dayOfMonth}
                onChange={(e) =>
                  onChange({ dayOfMonth: Number(e.target.value) })
                }
                className="w-24"
              />
            )}
          </Field>
        </div>
      )}

      {value.repeat === "cron" && (
        <Field
          label={t("schedules.form.cron")}
          hint={t("schedules.form.cronHint")}
        >
          {(id) => (
            <Input
              id={id}
              value={value.cron}
              onChange={(e) => onChange({ cron: e.target.value })}
              className="w-full font-mono text-[13px]"
            />
          )}
        </Field>
      )}

      {timeOnly ? (
        value.repeat !== "cron" && (
          <Field label={at}>
            {(id) => (
              <Input
                id={id}
                type="time"
                value={value.startTime}
                onChange={(e) => onChange({ startTime: e.target.value })}
                className="w-36"
              />
            )}
          </Field>
        )
      ) : (
        <div className="grid grid-cols-2 gap-3">
          <Field
            label={
              value.repeat === "once" ? t("schedules.form.date") : starting
            }
          >
            {(id) => (
              <Input
                id={id}
                type="date"
                value={value.startDate}
                onChange={(e) => onChange({ startDate: e.target.value })}
                className="w-full"
              />
            )}
          </Field>
          <Field
            label={
              value.repeat === "seconds" ||
              value.repeat === "minutes" ||
              value.repeat === "hours"
                ? t("schedules.form.from")
                : at
            }
          >
            {(id) => (
              <Input
                id={id}
                type="time"
                value={value.startTime}
                onChange={(e) => onChange({ startTime: e.target.value })}
                className="w-full"
              />
            )}
          </Field>
        </div>
      )}

      {value.repeat !== "once" && !timeOnly && (
        <Field label={t("schedules.form.ending")}>
          {(id) => (
            <Input
              id={id}
              type="date"
              value={value.endDate}
              min={value.startDate}
              onChange={(e) => onChange({ endDate: e.target.value })}
              className="w-48"
            />
          )}
        </Field>
      )}

      <Field label={t("schedules.form.timeZone")}>
        {(id) => (
          <Select
            id={id}
            value={value.timeZone}
            onChange={(e) => onChange({ timeZone: e.target.value })}
            size="md"
            className="w-full"
          >
            {zones.map((z) => (
              <option key={z} value={z}>
                {z.replace(/_/g, " ")}
              </option>
            ))}
          </Select>
        )}
      </Field>
    </>
  );
}

export function Field({
  label,
  hint,
  error,
  children,
}: {
  label: string;
  hint?: string;
  /** shown under the field in the error colour; the control gets aria-invalid and aria-describedby from the caller (CWBA-785) */
  error?: string | null;
  children: (id: string, errorId: string) => ReactNode;
}) {
  const id = useId();
  const hintId = `${id}-hint`;
  const errorId = `${id}-error`;
  return (
    <div
      className="flex flex-col gap-1.5"
      aria-describedby={hint ? hintId : undefined}
    >
      <label htmlFor={id} className="text-[13px] font-semibold text-fg-soft">
        {label}
      </label>
      {children(id, errorId)}
      {error && (
        <p
          id={errorId}
          className="m-0 text-[12.5px] font-semibold text-danger-fg"
        >
          {error}
        </p>
      )}
      {hint && (
        <p id={hintId} className="m-0 text-[12.5px] text-fg-muted">
          {hint}
        </p>
      )}
    </div>
  );
}
