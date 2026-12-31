/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import {
  useEffect,
  useId,
  useState,
  type FormEvent,
  type ReactNode,
} from "react";
import { useMutation, useQueryClient } from "@tanstack/react-query";
import { Check, ChevronRight, Pencil, Plug, Plus, Trash2, X } from "lucide-react";
import { Button, Card, Checkbox, Dialog, Switch, toast } from "@helix/ui";
import {
  adminKeys,
  useAdminSource,
  useRoles,
  useSsoSettings,
  type SsoIssuerCheck,
  type SsoProviderEdit,
  type SsoTestRequest,
  type SsoSecretChoice,
  type SsoSettings,
  type SsoSettingsEdit,
} from "../../api/admin";
import {
  EMPTY_PRESET,
  PRESET_CLAIMS,
  PRESET_FIELDS,
  REQUIRED_FIELDS,
  SSO_PROVIDER_KINDS,
  isEntraMultiTenant,
  presetFieldProblem,
  presetIssuer,
  type SsoPreset,
  type SsoProviderKind,
} from "../../api/sso-providers";
import { QueryError } from "../files/QueryError";
import { t } from "../../i18n";

const inputClass =
  "h-10 w-full rounded-control border border-border-strong bg-surface px-3 text-fg disabled:opacity-60";
const ID = /^[A-Za-z0-9_-]{1,64}$/;
const ENV = /^[A-Za-z_][A-Za-z0-9_]{0,127}$/;
const GUID = /^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$/i;

function Field({
  label,
  hint,
  children,
}: {
  label: string;
  hint?: ReactNode;
  children: (id: string) => ReactNode;
}) {
  const id = useId();
  return (
    <div className="flex flex-col gap-1.5">
      <label htmlFor={id} className="text-[13px] font-semibold text-fg-soft">
        {label}
      </label>
      {children(id)}
      {hint && <p className="m-0 text-[12.5px] text-fg-muted">{hint}</p>}
    </div>
  );
}

/** The saved settings as a form: every secret starts as "keep". */
function toEdit(s: SsoSettings): SsoSettingsEdit {
  return {
    version: s.version,
    registrations: s.registrations.map(
      // eslint-disable-next-line @typescript-eslint/no-unused-vars
      ({ secret, serviceAccounts, roleMap, ...r }) => ({
        ...r,
        secret: { kind: "keep" },
        current: secret,
        serviceAccounts,
      }),
    ),
    // one table: the rows for all providers, then each provider's own
    roleMap: [
      ...s.roleMap.map((m) => ({ ...structuredClone(m), scope: null })),
      ...s.registrations.flatMap((r) =>
        r.roleMap.map((m) => ({ ...structuredClone(m), scope: r.id })),
      ),
    ],
    defaultRole: s.defaultRole,
    autoRedirect: s.autoRedirect,
  };
}

/** A comma-separated field as a list, and back. */
const splitList = (text: string) =>
  text
    .split(",")
    .map((s) => s.trim())
    .filter(Boolean);

const kindLabel = (k: SsoProviderKind) => t(`admin.sso.provider.kinds.${k}`);
const fieldLabel = (f: keyof SsoPreset) => t(`admin.sso.provider.fields.${f}`);

function secretText(p: SsoProviderEdit): string {
  const s = p.secret;
  if (s.kind === "env") return t("admin.sso.secret.fromEnv", { name: s.env });
  if (s.kind === "value") return t("admin.sso.secret.newValue");
  if (s.kind === "none") return t("admin.sso.secret.none");
  const c = p.current;
  return !c || c.kind === "none"
    ? t("admin.sso.secret.none")
    : c.kind === "env"
      ? t("admin.sso.secret.fromEnv", { name: c.env })
      : c.kind === "key"
        ? t("admin.sso.secret.key")
        : t("admin.sso.secret.stored");
}

/**
 * Administration > Single sign-on (shown when the Helix SSO plugin is installed): identity
 * providers, the group-to-role map, the default role and automatic redirect. Saved settings apply
 * at once; the plugin keeps the rest of sso.properties as written.
 */
export function SsoTab() {
  const source = useAdminSource();
  const queryClient = useQueryClient();
  const saved = useSsoSettings();
  const roles = useRoles();
  const [form, setForm] = useState<SsoSettingsEdit | null>(null);
  const [problem, setProblem] = useState<string | null>(null);
  const [editing, setEditing] = useState<{
    provider: SsoProviderEdit;
    isNew: boolean;
  } | null>(null);
  const [removing, setRemoving] = useState<string | null>(null);
  const [open, setOpen] = useState({ providers: true, roles: false, signIn: false });
  const ids = useId();

  useEffect(() => {
    if (saved.data && !form) setForm(toEdit(saved.data));
  }, [saved.data, form]);

  const save = useMutation({
    mutationFn: (edit: SsoSettingsEdit) => source.saveSsoSettings(edit),
    onSuccess: (result) => {
      if (!result.saved) {
        setProblem(result.problem);
        return;
      }
      setProblem(null);
      queryClient.setQueryData(adminKeys.ssoSettings, result.settings);
      setForm(toEdit(result.settings));
      toast(t("admin.sso.saved"));
    },
    onError: (e: Error) => toast(e.message, { tone: "danger" }),
  });

  if (saved.isError)
    return (
      <QueryError error={saved.error} onRetry={() => void saved.refetch()} />
    );
  if (!form || !saved.data)
    return <p className="m-0 text-fg-muted">{t("admin.sso.loading")}</p>;

  const update = (next: Partial<SsoSettingsEdit>) =>
    setForm({ ...form, ...next });
  const dirty = JSON.stringify(form) !== JSON.stringify(toEdit(saved.data));
  const roleNames = [
    ...new Set([
      ...(roles.data ?? []),
      "Authenticated",
      form.defaultRole,
      ...form.roleMap.flatMap((m) => m.roles),
    ]),
  ]
    .filter(Boolean)
    .sort();
  // a group may appear once for all providers and once per provider
  const groups = form.roleMap.map((m) => `${m.scope ?? ""}\u0000${m.group.trim()}`);
  const scoped =
    form.registrations.length > 1 || form.roleMap.some((m) => m.scope != null);
  // providers without rows of their own use the rows for all providers: with two or more, any can grant them
  const sharing =
    form.registrations.length > 1 && form.roleMap.some((m) => m.scope == null)
      ? form.registrations.filter((r) => !form.roleMap.some((m) => m.scope === r.id))
      : [];
  // only providers shown on the sign-in page count for going straight to one
  const shownCount = form.registrations.filter((r) => r.showOnSignIn !== false).length;
  const localProblem = form.roleMap.some((m) => !m.group.trim())
    ? t("admin.sso.problems.group")
    : groups.some((g, i) => groups.indexOf(g) !== i)
      ? t("admin.sso.problems.groupTwice")
      : form.roleMap.some((m) => m.roles.length === 0)
        ? t("admin.sso.problems.roles")
        : form.autoRedirect && shownCount !== 1
          ? t("admin.sso.problems.autoRedirect")
          : null;
  const blocker = localProblem;
  // CWBA-786: Providers starts open, the others show a one-line summary; a section with a problem opens
  const rolesProblem = !!localProblem && localProblem !== t("admin.sso.problems.autoRedirect");
  const shown = {
    providers: open.providers,
    roles: open.roles || rolesProblem,
    signIn: open.signIn || (!!localProblem && !rolesProblem),
  };
  const toggle = (k: keyof typeof open) => setOpen({ ...open, [k]: !shown[k] });

  const submit = (e: FormEvent) => {
    e.preventDefault();
    if (!blocker && dirty && !save.isPending) save.mutate(form);
  };

  const putProvider = (p: SsoProviderEdit, isNew: boolean) => {
    const registrations = isNew
      ? [...form.registrations, p]
      : form.registrations.map((r) => (r.id === p.id ? p : r));
    update({
      registrations,
      autoRedirect: shownIn(registrations) === 1 && form.autoRedirect,
    });
  };
  const showOnSignIn = (id: string, show: boolean) => {
    const registrations = form.registrations.map((r) => (r.id === id ? { ...r, showOnSignIn: show } : r));
    update({ registrations, autoRedirect: shownIn(registrations) === 1 && form.autoRedirect });
  };

  return (
    <>
      <form
        onSubmit={submit}
        className="flex max-w-[860px] flex-col gap-5"
        aria-label={t("admin.tabs.sso")}
      >
        <Card className="flex flex-col gap-4 p-6">
          <div className="flex items-start justify-between gap-3">
            <div>
              <SectionTitle open={shown.providers} onToggle={() => toggle("providers")} controls={`${ids}-providers`}>
                {t("admin.sso.providers.title")}
              </SectionTitle>
              <p className="m-0 mt-1 text-[13px] text-fg-muted">
                {shown.providers ? t("admin.sso.providers.hint") : t("admin.pages.providersSummary", { count: form.registrations.length })}
              </p>
            </div>
            <Button
              size="sm"
              icon={<Plus size={15} aria-hidden="true" />}
              onClick={() =>
                setEditing({
                  isNew: true,
                  provider: {
                    id: "",
                    displayName: "",
                    issuerUri: "",
                    provider: "oidc",
                    issuerUriOverride: null,
                    preset: EMPTY_PRESET,
                    userNameClaim: null,
                    groupsClaim: null,
                    effectiveUserNameClaim: null,
                    effectiveGroupsClaim: null,
                    allowedDomains: [],
                    allowedTenants: [],
                    tenantDomains: [],
                    allowUnlistedDomains: false,
                    trustUnverifiedEmail: false,
                    requireMappedGroup: false,
                    clientId: "",
                    scopes: ["openid", "profile", "email"],
                    bearerAudience: null,
                    secret: { kind: "env", env: "" },
                  },
                })
              }
            >
              {t("admin.sso.providers.add")}
            </Button>
          </div>
          <div id={`${ids}-providers`} className={shown.providers ? "contents" : "hidden"}>
          {form.registrations.length === 0 ? (
            <p className="m-0 rounded-control border border-dashed border-border-strong p-4 text-[13.5px] text-fg-muted">
              {t("admin.sso.providers.none")}
            </p>
          ) : (
            <ul className="m-0 flex list-none flex-col gap-2 p-0">
              {form.registrations.map((p) => (
                <li
                  key={p.id}
                  className="flex items-start gap-3 rounded-control border border-divider p-3"
                >
                  <div className="min-w-0 flex-1">
                    <p className="m-0 font-semibold">
                      {p.displayName || p.id}{" "}
                      <span className="font-normal text-fg-muted">
                        · {p.id}
                      </span>
                      {p.showOnSignIn === false && (
                        <span className="ml-2 rounded-full bg-bg px-2 py-0.5 text-[12px] font-semibold text-fg-muted">
                          {t("admin.sso.providers.hiddenOnSignIn")}
                        </span>
                      )}
                    </p>
                    <dl className="m-0 mt-1.5 grid grid-cols-[max-content_minmax(0,1fr)] gap-x-3 gap-y-0.5 text-[13px]">
                      <dt className="text-fg-muted">
                        {t("admin.sso.provider.kind")}
                      </dt>
                      <dd className="m-0">{kindLabel(p.provider)}</dd>
                      <dt className="text-fg-muted">
                        {t("admin.sso.provider.issuer")}
                      </dt>
                      <dd className="m-0 truncate">{p.issuerUri}</dd>
                      <dt className="text-fg-muted">
                        {t("admin.sso.provider.clientId")}
                      </dt>
                      <dd className="m-0 truncate">{p.clientId}</dd>
                      <dt className="text-fg-muted">
                        {t("admin.sso.provider.secret")}
                      </dt>
                      <dd className="m-0">{secretText(p)}</dd>
                      {p.bearerAudience && (
                        <>
                          <dt className="text-fg-muted">
                            {t("admin.sso.provider.bearer")}
                          </dt>
                          <dd className="m-0 truncate">{p.bearerAudience}</dd>
                        </>
                      )}
                    </dl>
                    <div className="mt-2.5">
                      <Switch
                        checked={p.showOnSignIn !== false}
                        onChange={(v) => showOnSignIn(p.id, v)}
                        label={t("admin.sso.providers.showOnSignIn")}
                        description={t("admin.sso.providers.showOnSignInHint")}
                      />
                    </div>
                  </div>
                  <Button
                    size="sm"
                    variant="ghost"
                    icon={<Pencil size={15} aria-hidden="true" />}
                    onClick={() =>
                      setEditing({ isNew: false, provider: structuredClone(p) })
                    }
                  >
                    {t("admin.sso.providers.edit", {
                      name: p.displayName || p.id,
                    })}
                  </Button>
                  <Button
                    size="sm"
                    variant="ghost"
                    icon={<Trash2 size={15} aria-hidden="true" />}
                    onClick={() => setRemoving(p.id)}
                    aria-label={t("admin.sso.providers.removeLabel", {
                      name: p.displayName || p.id,
                    })}
                  >
                    {t("admin.sso.providers.remove")}
                  </Button>
                </li>
              ))}
            </ul>
          )}
          </div>
        </Card>

        <Card className="flex flex-col gap-4 p-6">
          <div>
            <SectionTitle open={shown.roles} onToggle={() => toggle("roles")} controls={`${ids}-roles`}>
              {t("admin.sso.roles.title")}
            </SectionTitle>
            <p className="m-0 mt-1 text-[13px] text-fg-muted">
              {shown.roles ? t("admin.sso.roles.hint") : t("admin.pages.rolesSummary", { count: form.roleMap.length, role: form.defaultRole || "Authenticated" })}
            </p>
          </div>
          <div id={`${ids}-roles`} className={shown.roles ? "contents" : "hidden"}>
          <Field
            label={t("admin.sso.roles.default")}
            hint={t("admin.sso.roles.defaultHint")}
          >
            {(id) => (
              <select
                id={id}
                value={form.defaultRole}
                onChange={(e) => update({ defaultRole: e.target.value })}
                className={`${inputClass.replace('w-full', 'w-64')}`}
              >
                {roleNames.map((r) => (
                  <option key={r} value={r}>
                    {r}
                  </option>
                ))}
              </select>
            )}
          </Field>
          <table className="w-full border-collapse text-[13.5px]">
            <thead>
              <tr className="text-left text-[12.5px] text-fg-muted">
                <th className={`${scoped ? "w-[30%]" : "w-[40%]"} pb-1.5 font-semibold`}>
                  {t("admin.sso.roles.group")}
                </th>
                {scoped && (
                  <th className="w-[22%] pb-1.5 font-semibold">
                    {t("admin.sso.roles.scope")}
                  </th>
                )}
                <th className="pb-1.5 font-semibold">
                  {t("admin.sso.roles.mappedRoles")}
                </th>
                <th className="w-10" />
              </tr>
            </thead>
            <tbody>
              {form.roleMap.map((m, i) => (
                <tr key={i} className="border-t border-divider align-top">
                  <td className="py-2 pr-3">
                    <input
                      aria-label={t("admin.sso.roles.groupLabel", {
                        row: i + 1,
                      })}
                      value={m.group}
                      placeholder="helix-analysts"
                      onChange={(e) =>
                        update({
                          roleMap: form.roleMap.map((x, j) =>
                            j === i ? { ...x, group: e.target.value } : x,
                          ),
                        })
                      }
                      className={inputClass}
                    />
                  </td>
                  {scoped && (
                    <td className="py-2 pr-3">
                      <select
                        aria-label={t("admin.sso.roles.scopeLabel", {
                          group: m.group || "?",
                        })}
                        value={m.scope ?? ""}
                        onChange={(e) =>
                          update({
                            roleMap: form.roleMap.map((x, j) =>
                              j === i ? { ...x, scope: e.target.value || null } : x,
                            ),
                          })
                        }
                        className={inputClass}
                      >
                        <option value="">{t("admin.sso.roles.allProviders")}</option>
                        {form.registrations.map((r) => (
                          <option key={r.id} value={r.id}>
                            {r.displayName || r.id}
                          </option>
                        ))}
                      </select>
                    </td>
                  )}
                  <td className="py-2">
                    <div className="flex flex-wrap items-center gap-1.5">
                      {m.roles.map((r) => (
                        <span
                          key={r}
                          className="inline-flex h-8 items-center gap-1 rounded-full bg-bg pr-1 pl-3 text-[13px]"
                        >
                          {r}
                          <button
                            type="button"
                            className="grid size-6 place-items-center rounded-full text-fg-muted hover:bg-surface hover:text-fg"
                            aria-label={t("admin.sso.roles.removeRole", {
                              role: r,
                              group: m.group || "?",
                            })}
                            onClick={() =>
                              update({
                                roleMap: form.roleMap.map((x, j) =>
                                  j === i
                                    ? {
                                        ...x,
                                        roles: x.roles.filter((y) => y !== r),
                                      }
                                    : x,
                                ),
                              })
                            }
                          >
                            <X size={13} aria-hidden="true" />
                          </button>
                        </span>
                      ))}
                      <select
                        aria-label={t("admin.sso.roles.addRole", {
                          group: m.group || "?",
                        })}
                        value=""
                        onChange={(e) =>
                          e.target.value &&
                          update({
                            roleMap: form.roleMap.map((x, j) =>
                              j === i
                                ? { ...x, roles: [...x.roles, e.target.value] }
                                : x,
                            ),
                          })
                        }
                        className="h-8 rounded-control border border-border-strong bg-surface px-2 text-[13px] text-fg"
                      >
                        <option value="">
                          {t("admin.sso.roles.addRoleOption")}
                        </option>
                        {roleNames
                          .filter((r) => !m.roles.includes(r))
                          .map((r) => (
                            <option key={r} value={r}>
                              {r}
                            </option>
                          ))}
                      </select>
                    </div>
                  </td>
                  <td className="py-2 text-right">
                    <Button
                      size="sm"
                      variant="ghost"
                      icon={<Trash2 size={15} aria-hidden="true" />}
                      aria-label={t("admin.sso.roles.removeMapping", {
                        group: m.group || "?",
                      })}
                      onClick={() =>
                        update({
                          roleMap: form.roleMap.filter((_, j) => j !== i),
                        })
                      }
                    />
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
          <div>
            <Button
              size="sm"
              icon={<Plus size={15} aria-hidden="true" />}
              onClick={() =>
                update({
                  roleMap: [...form.roleMap, { group: "", roles: [], scope: null }],
                })
              }
            >
              {t("admin.sso.roles.add")}
            </Button>
          </div>
          {scoped && (
            <p className="m-0 text-[12.5px] text-fg-muted">
              {t("admin.sso.roles.scopeHint")}
            </p>
          )}
          {sharing.length > 1 && (
            <p
              role="note"
              className="m-0 rounded-control border border-warning-border bg-warning-bg p-3 text-[13px] text-warning-fg"
            >
              {t("admin.sso.roles.shared", {
                names: sharing.map((r) => r.displayName || r.id).join(", "),
              })}
            </p>
          )}
          </div>
        </Card>

        <Card className="flex flex-col gap-2 p-6">
          <SectionTitle open={shown.signIn} onToggle={() => toggle("signIn")} controls={`${ids}-sign-in`}>
            {t("admin.sso.signIn.title")}
          </SectionTitle>
          {!shown.signIn && <p className="m-0 text-[13px] text-fg-muted">{form.autoRedirect ? t("admin.pages.signInOn") : t("admin.pages.signInOff")}</p>}
          <div id={`${ids}-sign-in`} className={shown.signIn ? "contents" : "hidden"}>
          <Checkbox
            label={t("admin.sso.signIn.autoRedirect")}
            checked={form.autoRedirect}
            disabled={shownCount !== 1}
            onChange={(v) => update({ autoRedirect: v })}
          />
          <p className="m-0 text-[12.5px] text-fg-muted">
            {shownCount === 1
              ? t("admin.sso.signIn.autoRedirectHint")
              : t("admin.sso.signIn.autoRedirectNeedsOne")}
          </p>
          </div>
        </Card>

        <div className="flex flex-wrap items-center justify-end gap-3">
          {(problem || blocker) && (
            <p
              role="alert"
              className="m-0 mr-auto max-w-[560px] text-[13px] text-danger-fg"
            >
              {blocker ?? t("admin.sso.notSaved", { problem: problem ?? "" })}
            </p>
          )}
          {dirty && (
            <Button
              size="sm"
              onClick={() => {
                setForm(toEdit(saved.data!));
                setProblem(null);
              }}
            >
              {t("admin.sso.discard")}
            </Button>
          )}
          <Button
            size="sm"
            variant="primary"
            type="submit"
            aria-disabled={!!blocker || !dirty || save.isPending}
            title={blocker ?? (dirty ? undefined : t("files.props.noChanges"))}
          >
            {save.isPending ? t("common.saving") : t("common.save")}
          </Button>
        </div>
      </form>

      {/* outside the page's form: a form inside a form is not valid HTML, and its submit would reach the page */}
      {editing && (
        <ProviderDialog
          initial={editing.provider}
          isNew={editing.isNew}
          takenIds={form.registrations.map((r) => r.id)}
          onClose={() => setEditing(null)}
          onDone={(p) => {
            putProvider(p, editing.isNew);
            setEditing(null);
          }}
        />
      )}
      <Dialog
        open={removing != null}
        onClose={() => setRemoving(null)}
        title={t("admin.sso.providers.removeTitle", { name: removing ?? "" })}
        description={t("admin.sso.providers.removeDescription")}
        actions={
          <>
            <Button size="sm" onClick={() => setRemoving(null)}>
              {t("common.cancel")}
            </Button>
            <Button
              size="sm"
              variant="danger"
              onClick={() => {
                const registrations = form.registrations.filter(
                  (r) => r.id !== removing,
                );
                update({
                  registrations,
                  roleMap: form.roleMap.filter((m) => m.scope !== removing),
                  autoRedirect: shownIn(registrations) === 1 && form.autoRedirect,
                });
                setRemoving(null);
              }}
            >
              {t("admin.sso.providers.remove")}
            </Button>
          </>
        }
      />
    </>
  );
}

function ProviderDialog({
  initial,
  isNew,
  takenIds,
  onClose,
  onDone,
}: {
  initial: SsoProviderEdit;
  isNew: boolean;
  takenIds: string[];
  onClose: () => void;
  onDone: (p: SsoProviderEdit) => void;
}) {
  const source = useAdminSource();
  const formId = useId();
  const [p, setP] = useState<SsoProviderEdit>(initial);
  const [scopes, setScopes] = useState(initial.scopes.join(", "));
  const [domains, setDomains] = useState(initial.allowedDomains.join(", "));
  const [tenants, setTenants] = useState(initial.allowedTenants.join(", "));
  // domains as typed, one row for each tenant
  const [owners, setOwners] = useState(
    (initial.tenantDomains ?? []).map((o) => ({ tenant: o.tenant, domains: o.domains.join(", ") })),
  );
  const setOwner = (row: number, next: Partial<(typeof owners)[number]>) =>
    setOwners(owners.map((o, i) => (i === row ? { ...o, ...next } : o)));
  const [checks, setChecks] = useState<SsoIssuerCheck[] | null>(null);
  const hasCurrent =
    !isNew && initial.current != null && initial.current.kind !== "none";
  const set = (next: Partial<SsoProviderEdit>) => {
    setP({ ...p, ...next });
    setChecks(null);
  };
  const setSecret = (secret: SsoSecretChoice) => setP({ ...p, secret });
  const kind = p.provider;
  const isPreset = kind !== "oidc";
  const setField = (f: keyof SsoPreset, value: string) =>
    set({ preset: { ...p.preset, [f]: value } });

  const test = useMutation({
    mutationFn: (request: SsoTestRequest) => source.testSsoIssuer(request),
    onSuccess: (r) => setChecks(r.checks),
    onError: (e: Error) => toast(e.message, { tone: "danger" }),
  });

  const scopeList = splitList(scopes);
  const domainList = splitList(domains);
  const tenantList = splitList(tenants);
  const override = p.issuerUriOverride?.trim() ?? "";
  const issuerOk = /^https?:\/\/[^/\s]+/.test(p.issuerUri ?? "");
  const overrideOk = !override || /^https?:\/\/[^/\s]+/.test(override);
  const fields = PRESET_FIELDS[kind];
  const missing = REQUIRED_FIELDS[kind].find((f) => !p.preset[f]?.trim());
  const invalid = fields.find((f) => {
    const v = p.preset[f]?.trim();
    return !!v && !!presetFieldProblem(f, v);
  });
  const workedOut = isPreset ? presetIssuer(kind, p.preset) : null;
  const multiTenant = isEntraMultiTenant(kind, p.preset);
  // undefined: an older plugin, which would not save them
  const ownersShown = multiTenant && initial.tenantDomains !== undefined;
  const ownersProblem = !ownersShown
    ? null
    : owners.some((o) => !GUID.test(o.tenant.trim()) || splitList(o.domains).length === 0)
      ? t("admin.sso.problems.tenantDomains")
      : new Set(owners.map((o) => o.tenant.trim().toLowerCase())).size < owners.length
        ? t("admin.sso.problems.tenantTwice")
        : null;
  const testable = isPreset ? (override ? overrideOk : !!workedOut) : issuerOk;
  const sameKind = kind === initial.provider;
  const defaultUserNameClaim =
    (sameKind && !initial.userNameClaim && initial.effectiveUserNameClaim) ||
    PRESET_CLAIMS[kind]?.userName ||
    "preferred_username";
  const defaultGroupsClaim =
    (sameKind && !initial.groupsClaim && initial.effectiveGroupsClaim) ||
    PRESET_CLAIMS[kind]?.groups ||
    "groups";

  const invalidWhy = invalid
    ? presetFieldProblem(invalid, p.preset[invalid]?.trim() ?? "")
    : null;
  const problem =
    isNew && !ID.test(p.id)
      ? t("admin.sso.problems.id")
      : isNew && takenIds.includes(p.id)
        ? t("admin.sso.problems.idTaken")
        : !isPreset && !issuerOk
          ? t("admin.sso.problems.issuer")
          : missing
            ? t("admin.sso.problems.presetField", { field: fieldLabel(missing) })
            : invalid && invalidWhy
              ? t("admin.sso.problems.presetInvalid", {
                  field: fieldLabel(invalid),
                  why: t(`admin.sso.problems.why.${invalidWhy}`),
                })
              : !overrideOk
                ? t("admin.sso.problems.issuer")
                : !p.clientId?.trim()
                  ? t("admin.sso.problems.clientId")
                  : !scopeList.includes("openid")
                    ? t("admin.sso.problems.openid")
                    : kind === "google" && domainList.length === 0
                      ? t("admin.sso.problems.googleDomains")
                      : multiTenant && tenantList.length === 0
                        ? t("admin.sso.problems.entraTenants")
                        : p.secret.kind === "env" && !ENV.test(p.secret.env)
                          ? t("admin.sso.problems.env")
                          : p.secret.kind === "value" && !p.secret.value.trim()
                            ? t("admin.sso.problems.secret")
                            : ownersProblem;

  const submit = (e: FormEvent) => {
    e.preventDefault();
    e.stopPropagation();
    if (problem) return;
    const trimmed = (v: string | null | undefined) => v?.trim() || null;
    // only the fields this provider uses: the server drops the rest too
    const preset = { ...EMPTY_PRESET };
    for (const f of fields) preset[f] = trimmed(p.preset[f]);
    onDone({
      ...p,
      id: p.id.trim(),
      displayName: trimmed(p.displayName),
      issuerUri: isPreset ? override || workedOut : (p.issuerUri?.trim() ?? null),
      issuerUriOverride: isPreset ? override || null : (p.issuerUri?.trim() ?? null),
      preset,
      userNameClaim: trimmed(p.userNameClaim),
      groupsClaim: trimmed(p.groupsClaim),
      allowedDomains: domainList,
      allowedTenants: kind === "entra" ? tenantList : [],
      tenantDomains: ownersShown
        ? owners.map((o) => ({ tenant: o.tenant.trim(), domains: splitList(o.domains) }))
        : initial.tenantDomains,
      clientId: trimmed(p.clientId),
      bearerAudience: trimmed(p.bearerAudience),
      scopes: scopeList,
    });
  };

  const runTest = () => {
    if (!testable || test.isPending) return;
    test.mutate(
      isPreset && !override
        ? { provider: kind, preset: p.preset }
        : { issuerUri: isPreset ? override : (p.issuerUri ?? "").trim() },
    );
  };

  const choice = (
    kind: SsoSecretChoice["kind"],
    label: string,
    extra?: ReactNode,
  ) => (
    <label className="flex flex-col gap-1.5 rounded-control border border-divider p-2.5 has-[:checked]:border-accent">
      <span className="flex items-center gap-2 text-[13.5px]">
        <input
          type="radio"
          name={`${formId}-secret`}
          checked={p.secret.kind === kind}
          onChange={() =>
            setSecret(
              kind === "env"
                ? {
                    kind,
                    env:
                      initial.current?.kind === "env"
                        ? initial.current.env
                        : "",
                  }
                : kind === "value"
                  ? { kind, value: "" }
                  : { kind },
            )
          }
        />
        {label}
      </span>
      {p.secret.kind === kind && extra}
    </label>
  );

  const callback = `${window.location.origin}/pentaho/login/oauth2/code/${p.id || "<id>"}`;

  return (
    <Dialog
      open
      variant="sheet"
      onClose={onClose}
      title={
        isNew
          ? t("admin.sso.provider.addTitle")
          : t("admin.sso.provider.editTitle", {
              name: initial.displayName || initial.id,
            })
      }
      actions={
        <>
          <Button size="sm" onClick={onClose}>
            {t("common.cancel")}
          </Button>
          <Button
            size="sm"
            variant="primary"
            type="submit"
            form={formId}
            aria-disabled={!!problem}
            title={problem ?? undefined}
          >
            {t("admin.sso.provider.done")}
          </Button>
        </>
      }
    >
      <form id={formId} onSubmit={submit} className="flex flex-col gap-4">
        <Field label={t("admin.sso.provider.kind")} hint={t(`admin.sso.provider.kindHints.${kind}`)}>
          {(id) => (
            <select
              id={id}
              value={kind}
              onChange={(e) => {
                const next = e.target.value as SsoProviderKind;
                // a plain provider's issuer is not an override for a preset: the preset works its own out
                set({
                  provider: next,
                  issuerUriOverride: kind === "oidc" && next !== "oidc" ? null : p.issuerUriOverride,
                });
              }}
              className={inputClass}
            >
              {SSO_PROVIDER_KINDS.map((k) => (
                <option key={k} value={k}>
                  {kindLabel(k)}
                </option>
              ))}
            </select>
          )}
        </Field>
        <Field
          label={t("admin.sso.provider.id")}
          hint={
            isNew
              ? t("admin.sso.provider.idHint", { url: callback })
              : t("admin.sso.provider.idFixed", { url: callback })
          }
        >
          {(id) => (
            <input
              id={id}
              value={p.id}
              disabled={!isNew}
              autoComplete="off"
              onChange={(e) => set({ id: e.target.value })}
              className={inputClass}
            />
          )}
        </Field>
        <Field
          label={t("admin.sso.provider.displayName")}
          hint={t("admin.sso.provider.displayNameHint")}
        >
          {(id) => (
            <input
              id={id}
              value={p.displayName ?? ""}
              onChange={(e) => set({ displayName: e.target.value })}
              className={inputClass}
            />
          )}
        </Field>
        {!isPreset && (
          <Field
            label={t("admin.sso.provider.issuer")}
            hint={t("admin.sso.provider.issuerHint")}
          >
            {(id) => (
              <div className="flex gap-2">
                <input
                  id={id}
                  value={p.issuerUri ?? ""}
                  placeholder="https://idp.example.com/realms/helix"
                  onChange={(e) => set({ issuerUri: e.target.value })}
                  className={inputClass}
                />
                <Button
                  size="sm"
                  icon={<Plug size={15} aria-hidden="true" />}
                  aria-disabled={!testable || test.isPending}
                  onClick={runTest}
                >
                  {test.isPending
                    ? t("admin.sso.test.testing")
                    : t("admin.sso.test.button")}
                </Button>
              </div>
            )}
          </Field>
        )}
        {isPreset &&
          fields.map((f) => (
            <Field key={f} label={fieldLabel(f)} hint={t(`admin.sso.provider.fieldHints.${f}`)}>
              {(id) => (
                <input
                  id={id}
                  value={p.preset[f] ?? ""}
                  autoComplete="off"
                  onChange={(e) => setField(f, e.target.value)}
                  className={inputClass}
                />
              )}
            </Field>
          ))}
        {isPreset && (
          <div className="flex flex-wrap items-center justify-between gap-2 rounded-control bg-bg p-3 text-[13px]">
            <span className="min-w-0 break-all text-fg-soft">
              {override || workedOut
                ? t("admin.sso.provider.workedOut", { issuer: override || workedOut || "" })
                : t("admin.sso.provider.workedOutPending")}
            </span>
            <Button
              size="sm"
              icon={<Plug size={15} aria-hidden="true" />}
              aria-disabled={!testable || test.isPending}
              onClick={runTest}
            >
              {test.isPending
                ? t("admin.sso.test.testing")
                : t("admin.sso.test.button")}
            </Button>
          </div>
        )}
        {checks && (
          <ul
            aria-label={t("admin.sso.test.results")}
            className="m-0 flex list-none flex-col gap-1 rounded-control bg-bg p-3 text-[13px]"
          >
            {checks.map((c) => (
              <li key={c.id} className="flex items-start gap-2">
                {c.ok ? (
                  <Check
                    size={15}
                    className="mt-0.5 shrink-0 text-success-fg"
                    aria-hidden="true"
                  />
                ) : (
                  <X
                    size={15}
                    className="mt-0.5 shrink-0 text-danger-fg"
                    aria-hidden="true"
                  />
                )}
                <span>
                  <span className="font-semibold">{checkLabel(c.id)}</span>
                  <span className="sr-only">
                    :{" "}
                    {c.ok
                      ? t("admin.sso.test.passed")
                      : t("admin.sso.test.failed")}
                  </span>
                  <span className="block break-all text-fg-muted">
                    {c.detail}
                  </span>
                </span>
              </li>
            ))}
            {checks.every((c) => c.ok) && (
              <li className="mt-1 text-fg-muted">
                {t("admin.sso.test.allPassed")}
              </li>
            )}
          </ul>
        )}
        <Field label={t("admin.sso.provider.clientId")}>
          {(id) => (
            <input
              id={id}
              value={p.clientId ?? ""}
              autoComplete="off"
              onChange={(e) => set({ clientId: e.target.value })}
              className={inputClass}
            />
          )}
        </Field>
        <fieldset className="m-0 flex flex-col gap-2 border-0 p-0">
          <legend className="mb-1.5 text-[13px] font-semibold text-fg-soft">
            {t("admin.sso.provider.secret")}
          </legend>
          {hasCurrent &&
            choice(
              "keep",
              initial.current?.kind === "key"
                ? t("admin.sso.secret.key")
                : t("admin.sso.secret.keep", {
                    current: secretText({
                      ...initial,
                      secret: { kind: "keep" },
                    }),
                  }),
              initial.current?.kind === "key" && (
                <span className="text-[12.5px] text-fg-muted">
                  {t("admin.sso.secret.keyHint")}
                </span>
              ),
            )}
          {choice(
            "env",
            t("admin.sso.secret.env"),
            p.secret.kind === "env" && (
              <input
                aria-label={t("admin.sso.secret.envName")}
                value={p.secret.env}
                placeholder="HELIX_SSO_SECRET"
                autoComplete="off"
                onChange={(e) =>
                  setSecret({ kind: "env", env: e.target.value })
                }
                className={inputClass}
              />
            ),
          )}
          {choice(
            "value",
            t("admin.sso.secret.value"),
            p.secret.kind === "value" && (
              <>
                <input
                  aria-label={t("admin.sso.secret.valueLabel")}
                  type="password"
                  value={p.secret.value}
                  autoComplete="new-password"
                  onChange={(e) =>
                    setSecret({ kind: "value", value: e.target.value })
                  }
                  className={inputClass}
                />
                <span className="text-[12.5px] text-fg-muted">
                  {t("admin.sso.secret.valueHint")}
                </span>
              </>
            ),
          )}
          {choice("none", t("admin.sso.secret.publicClient"))}
          <p className="m-0 text-[12.5px] text-fg-muted">
            {t("admin.sso.secret.hint")}
          </p>
        </fieldset>
        <Field
          label={t("admin.sso.provider.scopes")}
          hint={t("admin.sso.provider.scopesHint")}
        >
          {(id) => (
            <input
              id={id}
              value={scopes}
              onChange={(e) => setScopes(e.target.value)}
              className={inputClass}
            />
          )}
        </Field>
        <Field
          label={t("admin.sso.provider.bearer")}
          hint={t("admin.sso.provider.bearerHint")}
        >
          {(id) => (
            <input
              id={id}
              value={p.bearerAudience ?? ""}
              autoComplete="off"
              onChange={(e) => set({ bearerAudience: e.target.value })}
              className={inputClass}
            />
          )}
        </Field>
        <fieldset className="m-0 flex flex-col gap-3 border-0 p-0">
          <legend className="mb-1.5 text-[13px] font-semibold text-fg-soft">
            {t("admin.sso.provider.restrictions")}
          </legend>
          <Field
            label={t("admin.sso.provider.allowedDomains")}
            hint={
              kind === "google"
                ? t("admin.sso.provider.allowedDomainsGoogleHint")
                : t("admin.sso.provider.allowedDomainsHint")
            }
          >
            {(id) => (
              <input
                id={id}
                value={domains}
                placeholder="example.com"
                autoComplete="off"
                onChange={(e) => setDomains(e.target.value)}
                className={inputClass}
              />
            )}
          </Field>
          {kind === "entra" && (
            <Field
              label={t("admin.sso.provider.allowedTenants")}
              hint={t("admin.sso.provider.allowedTenantsHint")}
            >
              {(id) => (
                <input
                  id={id}
                  value={tenants}
                  autoComplete="off"
                  onChange={(e) => setTenants(e.target.value)}
                  className={inputClass}
                />
              )}
            </Field>
          )}
          {ownersShown && (
            <div role="group" aria-label={t("admin.sso.provider.tenantDomains")} className="flex flex-col gap-2">
              <p className="m-0 text-[13px] font-semibold text-fg-soft">{t("admin.sso.provider.tenantDomains")}</p>
              <p className="m-0 text-[12.5px] text-fg-muted">{t("admin.sso.provider.tenantDomainsHint")}</p>
              {owners.map((o, i) => (
                // rows have no identity of their own
                <div key={i} className="flex flex-wrap items-center gap-2">
                  <input
                    aria-label={t("admin.sso.provider.tenantRow", { row: i + 1 })}
                    value={o.tenant}
                    placeholder={t("admin.sso.provider.fields.tenant")}
                    autoComplete="off"
                    onChange={(e) => setOwner(i, { tenant: e.target.value })}
                    className={`${inputClass} min-w-0 flex-[1_1_220px]`}
                  />
                  <input
                    aria-label={t("admin.sso.provider.tenantDomainsRow", { row: i + 1 })}
                    value={o.domains}
                    placeholder="example.com, example.de"
                    autoComplete="off"
                    onChange={(e) => setOwner(i, { domains: e.target.value })}
                    className={`${inputClass} min-w-0 flex-[1_1_180px]`}
                  />
                  <Button
                    size="sm"
                    variant="ghost"
                    aria-label={t("admin.sso.provider.removeTenant", { row: i + 1 })}
                    icon={<Trash2 size={15} aria-hidden="true" />}
                    onClick={() => setOwners(owners.filter((_, k) => k !== i))}
                  />
                </div>
              ))}
              <div>
                <Button
                  size="sm"
                  icon={<Plus size={15} aria-hidden="true" />}
                  onClick={() => setOwners([...owners, { tenant: "", domains: "" }])}
                >
                  {t("admin.sso.provider.addTenant")}
                </Button>
              </div>
              <Checkbox
                label={t("admin.sso.provider.allowUnlisted")}
                checked={p.allowUnlistedDomains ?? false}
                onChange={(v) => set({ allowUnlistedDomains: v })}
              />
              <p className="m-0 text-[12.5px] text-fg-muted">{t("admin.sso.provider.allowUnlistedHint")}</p>
            </div>
          )}
          {multiTenant && !!initial.tenantRoleMaps && (
            <p className="m-0 rounded-control border border-divider p-2.5 text-[12.5px] text-fg-muted">
              {t("admin.sso.provider.tenantRoleMaps", { count: initial.tenantRoleMaps })}
            </p>
          )}
        </fieldset>
        {p.requireMappedGroup !== undefined && (
          <div className="flex flex-col gap-1">
            <Checkbox
              label={t("admin.sso.provider.requireMappedGroup")}
              checked={p.requireMappedGroup}
              onChange={(v) => set({ requireMappedGroup: v })}
            />
            <p className="m-0 text-[12.5px] text-fg-muted">
              {t("admin.sso.provider.requireMappedGroupHint")}
            </p>
          </div>
        )}
        <details
          className="rounded-control border border-divider p-3 [&[open]>summary]:mb-3"
          open={
            !!(initial.userNameClaim || initial.groupsClaim || initial.trustUnverifiedEmail) ||
            (isPreset && !!initial.issuerUriOverride && initial.provider !== "oidc")
          }
        >
          <summary className="cursor-pointer text-[13px] font-semibold text-fg-soft">
            {t("admin.sso.provider.advanced")}
          </summary>
          <div className="flex flex-col gap-4">
            {isPreset && (
              <Field
                label={t("admin.sso.provider.issuerOverride")}
                hint={t("admin.sso.provider.issuerOverrideHint")}
              >
                {(id) => (
                  <input
                    id={id}
                    value={p.issuerUriOverride ?? ""}
                    autoComplete="off"
                    onChange={(e) => set({ issuerUriOverride: e.target.value })}
                    className={inputClass}
                  />
                )}
              </Field>
            )}
            <Field
              label={t("admin.sso.provider.userNameClaim")}
              hint={t("admin.sso.provider.claimHint", { claim: defaultUserNameClaim })}
            >
              {(id) => (
                <input
                  id={id}
                  value={p.userNameClaim ?? ""}
                  placeholder={defaultUserNameClaim}
                  autoComplete="off"
                  onChange={(e) => set({ userNameClaim: e.target.value })}
                  className={inputClass}
                />
              )}
            </Field>
            <Field
              label={t("admin.sso.provider.groupsClaim")}
              hint={t("admin.sso.provider.claimHint", { claim: defaultGroupsClaim })}
            >
              {(id) => (
                <input
                  id={id}
                  value={p.groupsClaim ?? ""}
                  placeholder={defaultGroupsClaim}
                  autoComplete="off"
                  onChange={(e) => set({ groupsClaim: e.target.value })}
                  className={inputClass}
                />
              )}
            </Field>
            <div className="flex flex-col gap-1">
              <Checkbox
                label={t("admin.sso.provider.trustUnverified")}
                checked={p.trustUnverifiedEmail}
                onChange={(v) => set({ trustUnverifiedEmail: v })}
              />
              <p className="m-0 text-[12.5px] text-fg-muted">
                {t("admin.sso.provider.trustUnverifiedHint")}
              </p>
            </div>
          </div>
        </details>
        <p className="m-0 break-all text-[12.5px] text-fg-muted">
          {t("admin.sso.provider.redirects", {
            callback,
            logout: `${window.location.origin}/pentaho/index.jsp`,
          })}
        </p>
        {!!initial.serviceAccounts && (
          <p className="m-0 text-[12.5px] text-fg-muted">
            {t("admin.sso.provider.serviceAccounts", {
              count: initial.serviceAccounts,
            })}
          </p>
        )}
        {problem && <p className="m-0 text-[13px] text-fg-muted">{problem}</p>}
      </form>
    </Dialog>
  );
}

/** How many providers get a button on the sign-in page. */
const shownIn = (registrations: { showOnSignIn?: boolean }[]) => registrations.filter((r) => r.showOnSignIn !== false).length;

function checkLabel(id: string): string {
  switch (id) {
    case "discovery":
      return t("admin.sso.test.discovery");
    case "issuer":
      return t("admin.sso.test.issuer");
    case "endpoints":
      return t("admin.sso.test.endpoints");
    case "keys":
      return t("admin.sso.test.keys");
    default:
      return id;
  }
}

/** A section's heading that opens and closes it (CWBA-786). */
function SectionTitle({ open, onToggle, controls, children }: { open: boolean; onToggle: () => void; controls: string; children: ReactNode }) {
  return (
    <h2 className="m-0 text-[17px] font-bold">
      <button type="button" aria-expanded={open} aria-controls={controls} onClick={onToggle} className="-ml-1 flex items-center gap-1 rounded-control px-1 text-left hover:bg-accent-soft">
        <ChevronRight size={16} aria-hidden="true" className={open ? "rotate-90 transition-transform" : "transition-transform"} />
        {children}
      </button>
    </h2>
  );
}
