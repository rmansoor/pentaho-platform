import { useEffect, useMemo, useState } from "react";
import { useMutation, useQueryClient } from "@tanstack/react-query";
import { Link, useBlocker } from "@tanstack/react-router";
import { CalendarClock, Plus, Shield, Users, User, X } from "lucide-react";
import {
  Button,
  Checkbox,
  Dialog,
  IconButton,
  Switch,
  Tabs,
  toast,
} from "@helix/ui";
import {
  repoKeys,
  useAcl,
  useFlags,
  useRecipients,
  useRepoSource,
  useSession,
} from "../../api/repo-context";
import { useJobs } from "../../api/scheduler-context";
import {
  kindLabel,
  PERMISSIONS,
  type AclEntry,
  type FileAcl,
  type FileFlags,
  type Permission,
  type RepoItem,
} from "../../api/repo";
import { displayFolder } from "./columns";
import { formatDateTime, formatSize } from "./format";
import { QueryError } from "./QueryError";
import { loadTexts, t } from "../../i18n";
import { applyRefusal } from "./apply-refusal";
import { lazySheet } from "../../shell/lazy-sheet";

/** PRP-05's dialog, downloaded the first time it opens. */
const LazyApplyToChildren = lazySheet(() =>
  Promise.all([
    import("./ApplyToChildrenDialog"),
    loadTexts("applyChildren"),
  ]).then(([m]) => m.ApplyToChildrenDialog),
);

export type PropertiesTab = "general" | "sharing";

export interface PropertiesSheetProps {
  item: RepoItem | null;
  initialTab?: PropertiesTab;
  onClose: () => void;
}

const permissionLabel = (p: Permission) => t(`files.props.permission.${p}`);

/**
 * Ticking a permission ticks the ones it needs (Manage needs Delete, Delete needs Write, Write
 * needs Read); unticking one unticks those that need it. Same rules as the GWT console.
 */
/** The role every signed-in user has, said in plain words (CWBA-785, F4); its real name stays under it. */
const everyone = (entry: AclEntry) =>
  entry.kind === "role" && entry.recipient === "Authenticated";
const recipientLabel = (entry: AclEntry) =>
  everyone(entry) ? t("files.props.everyone") : entry.recipient;

export function togglePermission(
  current: ReadonlySet<Permission>,
  permission: Permission,
  on: boolean,
): Set<Permission> {
  const index = PERMISSIONS.indexOf(permission);
  const next = new Set(current);
  if (on) PERMISSIONS.slice(0, index + 1).forEach((p) => next.add(p));
  else PERMISSIONS.slice(index).forEach((p) => next.delete(p));
  return next;
}

const cloneAcl = (acl: FileAcl): FileAcl => ({
  ...acl,
  entries: acl.entries.map((e) => ({
    ...e,
    permissions: new Set(e.permissions),
  })),
});

const sameAcl = (a: FileAcl, b: FileAcl) => {
  if (a.inheriting !== b.inheriting) return false;
  if (a.inheriting) return true;
  const key = (acl: FileAcl) =>
    acl.entries
      .filter((e) => e.modifiable)
      .map(
        (e) =>
          `${e.kind}:${e.recipient}:${PERMISSIONS.filter((p) => e.permissions.has(p)).join("")}`,
      )
      .sort()
      .join("|");
  return key(a) === key(b);
};

/** Properties and Sharing for one file or folder, in a side sheet. */
export function PropertiesSheet({
  item,
  initialTab = "general",
  onClose,
}: PropertiesSheetProps) {
  // PRP-07: closing with unsaved changes (Esc, the close button, Cancel, or leaving the page) asks first.
  const [dirty, setDirty] = useState(false);
  const [asking, setAsking] = useState(false);
  const requestClose = () => (dirty ? setAsking(true) : onClose());
  const blocker = useBlocker({
    shouldBlockFn: () => dirty,
    enableBeforeUnload: () => dirty,
    withResolver: true,
  });
  useEffect(() => {
    if (item === null) setDirty(false);
  }, [item]);
  return (
    <>
      <Dialog
        variant="sheet"
        open={item !== null}
        onClose={requestClose}
        title={item?.title ?? ""}
        description={
          item
            ? `${kindLabel(item.kind)} · ${displayFolder(item.path.slice(0, item.path.lastIndexOf("/")))}`
            : undefined
        }
        actions={null}
      >
        {item && (
          <PropertiesBody
            key={item.id}
            item={item}
            initialTab={initialTab}
            onClose={onClose}
            onCancel={requestClose}
            onDirty={setDirty}
          />
        )}
      </Dialog>
      {(asking || blocker.status === "blocked") && (
        <Dialog
          open
          onClose={() => (asking ? setAsking(false) : blocker.reset?.())}
          title={t("files.props.leaveTitle")}
          description={t("files.props.leaveDescription")}
          actions={
            <>
              <Button
                size="sm"
                onClick={() => (asking ? setAsking(false) : blocker.reset?.())}
              >
                {t("files.props.keepEditing")}
              </Button>
              <Button
                size="sm"
                variant="danger"
                onClick={() => {
                  setDirty(false);
                  if (asking) {
                    setAsking(false);
                    onClose();
                  } else blocker.proceed?.();
                }}
              >
                {t("files.props.discard")}
              </Button>
            </>
          }
        />
      )}
    </>
  );
}

function PropertiesBody({
  item,
  initialTab,
  onClose,
  onCancel,
  onDirty,
}: {
  item: RepoItem;
  initialTab: PropertiesTab;
  /** After saving: close without asking. */
  onClose: () => void;
  /** Cancel: asks first when there are changes. */
  onCancel: () => void;
  onDirty: (dirty: boolean) => void;
}) {
  const source = useRepoSource();
  const queryClient = useQueryClient();
  const acl = useAcl(item.path);
  const flags = useFlags(item.path);
  const [tab, setTab] = useState<PropertiesTab>(initialTab);
  const [draftFlags, setDraftFlags] = useState<FileFlags | null>(null);
  const [draftAcl, setDraftAcl] = useState<FileAcl | null>(null);

  // Start editing from what the server has, once it arrives.
  useEffect(() => {
    if (flags.data && !draftFlags) setDraftFlags({ ...flags.data });
  }, [flags.data, draftFlags]);
  useEffect(() => {
    if (acl.data && !draftAcl) setDraftAcl(cloneAcl(acl.data));
  }, [acl.data, draftAcl]);

  const flagsDirty =
    !!(draftFlags && flags.data) &&
    (draftFlags.hidden !== flags.data.hidden ||
      draftFlags.schedulable !== flags.data.schedulable);
  const aclDirty = !!(draftAcl && acl.data) && !sameAcl(draftAcl, acl.data);
  useEffect(() => {
    onDirty(flagsDirty || aclDirty);
  }, [flagsDirty, aclDirty, onDirty]);

  const save = useMutation({
    mutationFn: async () => {
      if (flagsDirty && draftFlags)
        await source.setFlags(item.path, draftFlags);
      if (aclDirty && draftAcl) await source.setAcl(item.path, draftAcl);
    },
    onSuccess: async () => {
      await Promise.all([
        queryClient.invalidateQueries({ queryKey: repoKeys.acl(item.path) }),
        queryClient.invalidateQueries({ queryKey: repoKeys.flags(item.path) }),
        queryClient.invalidateQueries({ queryKey: ["repo", "folder"] }),
      ]);
      toast(t("files.props.saved", { name: item.title }));
      onDirty(false);
      onClose();
    },
    onError: (e: Error) =>
      toast(t("files.props.saveFailed", { message: e.message }), {
        tone: "danger",
      }),
  });

  return (
    <div className="flex h-full flex-col gap-5">
      <Tabs
        label={t("files.props.label")}
        tabs={[
          { id: "general", label: t("files.props.general") },
          { id: "sharing", label: t("files.props.sharing") },
        ]}
        value={tab}
        onChange={setTab}
      >
        {(current) =>
          current === "general" ? (
            <GeneralTab
              item={item}
              owner={acl.data?.owner}
              flags={draftFlags}
              onFlags={setDraftFlags}
              error={flags.error}
              onRetry={() => void flags.refetch()}
            />
          ) : acl.isError ? (
            <QueryError error={acl.error} onRetry={() => void acl.refetch()} />
          ) : !draftAcl ? (
            <p className="m-0 text-fg-muted">
              {t("files.props.loadingPermissions")}
            </p>
          ) : (
            <SharingTab
              item={item}
              acl={draftAcl}
              inheritedFrom={acl.data}
              onChange={setDraftAcl}
              saved={aclDirty ? null : (acl.data ?? null)}
            />
          )
        }
      </Tabs>
      {/* The sheet's own footer is unused so the actions sit inside the form's state. */}
      <div className="sticky bottom-0 -mx-6 mt-auto -mb-5 flex justify-end gap-2 border-t border-divider bg-surface px-6 py-4">
        <Button size="sm" onClick={onCancel}>
          {flagsDirty || aclDirty ? t("common.cancel") : t("common.close")}
        </Button>
        <Button
          size="sm"
          variant="primary"
          aria-disabled={!(flagsDirty || aclDirty) || save.isPending}
          title={
            flagsDirty || aclDirty ? undefined : t("files.props.noChanges")
          }
          onClick={() =>
            (flagsDirty || aclDirty) && !save.isPending && save.mutate()
          }
          className="aria-disabled:cursor-not-allowed aria-disabled:opacity-50"
        >
          {save.isPending ? t("common.saving") : t("common.save")}
        </Button>
      </div>
    </div>
  );
}

function GeneralTab({
  item,
  owner,
  flags,
  onFlags,
  error,
  onRetry,
}: {
  item: RepoItem;
  owner?: string;
  flags: FileFlags | null;
  onFlags: (f: FileFlags) => void;
  error: Error | null;
  onRetry: () => void;
}) {
  const rows: [string, string | undefined][] = [
    [t("files.props.name"), item.name],
    [t("files.props.type"), kindLabel(item.kind)],
    [t("files.props.location"), item.path],
    [t("files.props.owner"), owner],
    [t("files.props.size"), item.folder ? undefined : formatSize(item.size)],
    [t("files.props.created"), formatDateTime(item.created)],
    [t("files.props.modified"), formatDateTime(item.modified)],
  ];
  return (
    <div className="flex flex-col gap-6">
      <dl className="m-0 grid grid-cols-[120px_minmax(0,1fr)] gap-x-4 gap-y-3">
        {rows
          .filter(([, value]) => value)
          .map(([label, value]) => (
            <div key={label} className="contents">
              <dt className="text-fg-muted">{label}</dt>
              <dd className="m-0 break-words">{value}</dd>
            </div>
          ))}
        {item.description && (
          <div className="contents">
            <dt className="text-fg-muted">{t("files.props.description")}</dt>
            <dd className="m-0 leading-relaxed">{item.description}</dd>
          </div>
        )}
      </dl>
      <fieldset className="m-0 flex flex-col gap-3 border-0 border-t border-divider p-0 pt-5">
        <legend className="sr-only">{t("files.props.options")}</legend>
        {error ? (
          <QueryError error={error} onRetry={onRetry} />
        ) : !flags ? (
          <p className="m-0 text-fg-muted">{t("files.props.loadingOptions")}</p>
        ) : (
          <>
            <Checkbox
              label={t("files.props.hidden")}
              checked={flags.hidden}
              onChange={(hidden) => onFlags({ ...flags, hidden })}
            />
            {!item.folder && (
              <Checkbox
                label={t("files.props.allowScheduling")}
                checked={flags.schedulable}
                onChange={(schedulable) => onFlags({ ...flags, schedulable })}
              />
            )}
          </>
        )}
      </fieldset>
      {!item.folder && (
        <FileSchedules
          path={item.path}
          schedulingOff={flags?.schedulable === false}
        />
      )}
    </div>
  );
}

/** PRP-06: the schedules that run this file, as far as the user can see them (their own; everyone's for an administrator). */
function FileSchedules({
  path,
  schedulingOff,
}: {
  path: string;
  schedulingOff: boolean;
}) {
  const canSchedule = useSession().data?.permissions.canSchedule === true;
  // Only asked for people who can schedule: for anyone else the server may refuse.
  const jobs = useJobs(canSchedule);
  if (!canSchedule) return null;
  const mine = (jobs.data ?? []).filter((j) => j.inputFile === path);
  return (
    <section
      aria-labelledby="props-schedules"
      className="flex flex-col gap-3 border-t border-divider pt-5"
    >
      <h3
        id="props-schedules"
        className="m-0 flex items-center gap-2 text-[14px] font-bold"
      >
        <CalendarClock size={15} aria-hidden="true" className="text-fg-muted" />
        {t("files.props.schedules.title")}
      </h3>
      {jobs.isPending ? (
        <p className="m-0 text-fg-muted">{t("common.loading")}</p>
      ) : jobs.isError ? (
        <QueryError error={jobs.error} onRetry={() => void jobs.refetch()} />
      ) : mine.length === 0 ? (
        <p className="m-0 text-fg-muted">{t("files.props.schedules.none")}</p>
      ) : (
        <>
          {schedulingOff && (
            <p className="m-0 rounded-[8px] bg-bg px-3 py-2 text-[13px] text-fg-soft">
              {t("files.props.schedules.offNote", { count: mine.length })}
            </p>
          )}
          <ul
            aria-labelledby="props-schedules"
            className="m-0 flex list-none flex-col gap-1.5 p-0"
          >
            {mine.map((j) => (
              <li
                key={j.id}
                className="flex flex-col rounded-[8px] bg-bg px-3 py-2 text-[13.5px]"
              >
                <span className="font-semibold">{j.name}</span>
                <span className="text-fg-muted">
                  {[
                    j.recurrence,
                    j.state === "paused"
                      ? t("files.props.schedules.paused")
                      : j.nextRun
                        ? t("files.props.schedules.next", {
                            when: formatDateTime(j.nextRun) ?? "",
                          })
                        : null,
                    j.owner,
                  ]
                    .filter(Boolean)
                    .join(" · ")}
                </span>
              </li>
            ))}
          </ul>
          <Link
            to="/schedules"
            className="text-[13px] font-semibold text-accent"
          >
            {t("files.props.schedules.open")}
          </Link>
        </>
      )}
    </section>
  );
}

function SharingTab({
  item,
  acl,
  inheritedFrom,
  onChange,
  saved,
}: {
  item: RepoItem;
  acl: FileAcl;
  inheritedFrom?: FileAcl;
  onChange: (acl: FileAcl) => void;
  /** The folder's saved permissions when there are no unsaved changes; null while there are. */
  saved: FileAcl | null;
}) {
  const [applying, setApplying] = useState(false);
  const refusal = item.folder ? applyRefusal(item.path) : null;
  const recipients = useRecipients(!acl.inheriting);
  const [adding, setAdding] = useState("");
  const present = new Set(acl.entries.map((e) => `${e.kind}:${e.recipient}`));
  const options = useMemo(
    () =>
      [
        ...(recipients.data?.users ?? []).map((name) => ({
          value: `user:${name}`,
          label: name,
          group: "users",
        })),
        ...(recipients.data?.roles ?? []).map((name) => ({
          value: `role:${name}`,
          label: name,
          group: "roles",
        })),
      ].filter((o) => !present.has(o.value)),
    [recipients.data, acl.entries],
  );

  function setInheriting(inheriting: boolean) {
    // Turning inheritance off starts from what was inherited, as the GWT console does.
    const entries = inheriting
      ? (inheritedFrom?.entries ?? acl.entries)
      : acl.entries;
    onChange({
      ...acl,
      inheriting,
      entries: entries.map((e) => ({
        ...e,
        permissions: new Set(e.permissions),
      })),
    });
  }

  function updateEntry(entry: AclEntry, permissions: Set<Permission>) {
    onChange({
      ...acl,
      entries: acl.entries.map((e) =>
        e === entry ? { ...e, permissions } : e,
      ),
    });
  }

  function add() {
    const [kind, ...rest] = adding.split(":");
    const recipient = rest.join(":");
    if (!recipient) return;
    const entry: AclEntry = {
      recipient,
      kind: kind === "role" ? "role" : "user",
      modifiable: true,
      permissions: new Set(["read"]),
    };
    // Keep display-only entries (Administrator) last.
    const editable = acl.entries.filter((e) => e.modifiable);
    const fixed = acl.entries.filter((e) => !e.modifiable);
    onChange({ ...acl, entries: [...editable, entry, ...fixed] });
    setAdding("");
  }

  const locked = acl.inheriting;

  return (
    <div className="flex flex-col gap-5">
      <Switch
        checked={acl.inheriting}
        onChange={setInheriting}
        label={t("files.props.inherit")}
        description={
          acl.inheriting
            ? t(
                item.folder
                  ? "files.props.inheritingFolder"
                  : "files.props.inheritingFile",
              )
            : t("files.props.explicit")
        }
      />

      <div
        role="table"
        aria-label={t("files.props.whoHasAccess")}
        className="flex flex-col"
      >
        <div
          role="row"
          className="grid grid-cols-[minmax(0,1fr)_repeat(4,56px)_36px] items-end gap-1 pb-2 text-[12px] font-semibold text-fg-muted"
        >
          <span role="columnheader">{t("files.props.who")}</span>
          {PERMISSIONS.map((p) => (
            <span key={p} role="columnheader" className="text-center">
              {permissionLabel(p)}
            </span>
          ))}
          <span role="columnheader" className="sr-only">
            {t("common.remove")}
          </span>
        </div>
        {acl.entries.map((entry) => {
          const disabled = locked || !entry.modifiable;
          return (
            <div
              key={`${entry.kind}:${entry.recipient}`}
              role="row"
              className="grid grid-cols-[minmax(0,1fr)_repeat(4,56px)_36px] items-center gap-1 border-t border-divider py-2"
            >
              <span role="cell" className="flex min-w-0 items-center gap-2">
                <span
                  aria-hidden="true"
                  className="grid size-7 shrink-0 place-items-center rounded-full bg-accent-soft text-accent"
                >
                  {entry.modifiable ? (
                    entry.kind === "role" ? (
                      <Users size={14} />
                    ) : (
                      <User size={14} />
                    )
                  ) : (
                    <Shield size={14} />
                  )}
                </span>
                <span className="flex min-w-0 flex-col">
                  <span className="truncate font-semibold">
                    {recipientLabel(entry)}
                  </span>
                  <span className="text-[12px] text-fg-muted">
                    {!entry.modifiable
                      ? t("files.props.fullAccess")
                      : everyone(entry)
                        ? t("files.props.roleNamed", { name: entry.recipient })
                        : t(
                            entry.kind === "role"
                              ? "files.props.role"
                              : "files.props.user",
                          )}
                  </span>
                </span>
              </span>
              {PERMISSIONS.map((p) => (
                <span key={p} role="cell" className="flex justify-center">
                  <Checkbox
                    aria-label={t("files.props.permissionFor", {
                      permission: permissionLabel(p),
                      recipient: recipientLabel(entry),
                    })}
                    checked={entry.permissions.has(p)}
                    disabled={disabled}
                    onChange={(on) =>
                      updateEntry(
                        entry,
                        togglePermission(entry.permissions, p, on),
                      )
                    }
                  />
                </span>
              ))}
              <span role="cell" className="flex justify-center">
                {!disabled && (
                  <IconButton
                    size="sm"
                    variant="ghost"
                    aria-label={t("files.props.removeRecipient", {
                      recipient: recipientLabel(entry),
                    })}
                    onClick={() =>
                      onChange({
                        ...acl,
                        entries: acl.entries.filter((e) => e !== entry),
                      })
                    }
                    className="size-8"
                  >
                    <X size={15} aria-hidden="true" />
                  </IconButton>
                )}
              </span>
            </div>
          );
        })}
      </div>

      {!locked && (
        <div className="flex items-end gap-2">
          <label className="flex min-w-0 flex-1 flex-col gap-1.5">
            <span className="text-[12.5px] font-semibold text-fg-muted">
              {t("files.props.addRecipient")}
            </span>
            <select
              value={adding}
              onChange={(e) => setAdding(e.target.value)}
              disabled={!recipients.data}
              className="h-9 rounded-control border border-border-strong bg-surface px-2.5 text-fg"
            >
              <option value="">
                {recipients.isPending
                  ? t("common.loading")
                  : t("files.props.choose")}
              </option>
              {(["users", "roles"] as const).map((group) => (
                <optgroup key={group} label={t(`files.props.${group}`)}>
                  {options
                    .filter((o) => o.group === group)
                    .map((o) => (
                      <option key={o.value} value={o.value}>
                        {o.label}
                      </option>
                    ))}
                </optgroup>
              ))}
            </select>
          </label>
          <Button
            size="sm"
            icon={<Plus size={15} aria-hidden="true" />}
            aria-disabled={!adding}
            onClick={add}
            className="aria-disabled:opacity-50"
          >
            {t("files.props.add")}
          </Button>
        </div>
      )}
      {item.folder && (
        <section className="flex flex-col gap-2 border-t border-divider pt-4">
          <Button
            size="sm"
            className="self-start"
            aria-disabled={!saved || !!refusal}
            title={
              refusal
                ? t(refusal)
                : !saved
                  ? t("files.applyChildren.saveFirst")
                  : undefined
            }
            onClick={() => saved && !refusal && setApplying(true)}
          >
            {t("files.applyChildren.action")}
          </Button>
          <p className="m-0 text-[12.5px] text-fg-muted">
            {refusal ? t(refusal) : t("files.applyChildren.hint")}
          </p>
          <LazyApplyToChildren
            target={applying && saved ? { folder: item, acl: saved } : null}
            onClose={() => setApplying(false)}
          />
        </section>
      )}
    </div>
  );
}
