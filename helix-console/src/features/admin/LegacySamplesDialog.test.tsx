/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { afterEach, beforeAll, describe, expect, it, vi } from "vitest";
import { render, screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { LegacySamplesDialog } from "./LegacySamplesDialog";
import type { LegacyReport } from "../../api/legacy-samples";
import { loadTexts } from "../../i18n";

const PREVIEW: LegacyReport = {
  dryRun: true,
  applied: false,
  items: [
    {
      kind: "file",
      name: "/public/Steel Wheels/Reports/Product Sales.prpt",
      remove: true,
      reason: "as shipped",
    },
    {
      kind: "file",
      name: "/public/Steel Wheels/Reports/Invoice (report).prpt",
      remove: false,
      reason: "changed since it was shipped: stays",
    },
    {
      kind: "connection",
      name: "SampleData",
      remove: false,
      reason:
        "used by /public/Steel Wheels/Reports/Invoice (report).prpt: stays",
    },
    {
      kind: "user",
      name: "suzy",
      remove: true,
      reason: "owns nothing, has no schedule, shipped password",
    },
  ],
};

/** The server: the preview on GET, the removal on POST (recorded), the CSRF token on its own address. */
function server() {
  const posts: unknown[] = [];
  vi.spyOn(globalThis, "fetch").mockImplementation(async (input, init) => {
    const url = String(input);
    if (url.includes("/csrf/token")) return new Response(null, { status: 204 });
    if (url.endsWith("/system/legacy-samples") && init?.method === "POST") {
      posts.push(JSON.parse(String(init.body)));
      return new Response(
        JSON.stringify({ ...PREVIEW, dryRun: false, applied: true }),
        { status: 200, headers: { "Content-Type": "application/json" } },
      );
    }
    if (url.endsWith("/system/legacy-samples"))
      return new Response(JSON.stringify(PREVIEW), {
        status: 200,
        headers: { "Content-Type": "application/json" },
      });
    return new Response("{}", { status: 404 });
  });
  return { posts };
}

function show() {
  const client = new QueryClient({
    defaultOptions: { queries: { retry: false } },
  });
  render(
    <QueryClientProvider client={client}>
      <LegacySamplesDialog open onClose={() => {}} />
    </QueryClientProvider>,
  );
  return userEvent.setup();
}

beforeAll(() => loadTexts("admin"));
afterEach(() => vi.restoreAllMocks());

describe("Administration › Maintenance: Old samples (CWBA-525)", () => {
  it("shows the preview first: what goes and what stays, each with its reason, and removes nothing", async () => {
    const { posts } = server();
    show();
    const dialog = await screen.findByRole("dialog");
    expect(
      await within(dialog).findByText("Removed: 2 items"),
    ).toBeInTheDocument();
    expect(within(dialog).getByText("Stays: 2 items")).toBeInTheDocument();
    expect(
      within(dialog).getByText("changed since it was shipped: stays"),
    ).toBeInTheDocument();
    expect(
      within(dialog).getByText(/renamed to \*\.removed, not deleted/),
    ).toBeInTheDocument();
    expect(posts).toEqual([]);
  });

  it("removes only when the administrator presses Remove, never as a dry run", async () => {
    const { posts } = server();
    const user = show();
    const dialog = await screen.findByRole("dialog");
    await user.click(
      await within(dialog).findByRole("button", { name: "Remove 2 items" }),
    );
    expect(
      await within(dialog).findByText(
        /no longer served after the next restart/,
      ),
    ).toBeInTheDocument();
    expect(posts).toEqual([{ dryRun: false }]);
  });

  it("says so when nothing of the old samples is left", async () => {
    vi.spyOn(globalThis, "fetch").mockResolvedValue(
      new Response(
        JSON.stringify({ items: [], dryRun: true, applied: false }),
        { status: 200, headers: { "Content-Type": "application/json" } },
      ),
    );
    show();
    expect(
      await screen.findByText("Nothing of the old samples is left."),
    ).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: /^Remove/ })).toBeNull();
  });
});

describe("Administration › Maintenance: 1.0 business samples (CWBA-1124)", () => {
  const BUSINESS: LegacyReport = {
    dryRun: true,
    applied: false,
    items: [
      {
        kind: "package",
        name: "samples-retail",
        remove: false,
        reason:
          "its samples package is installed, which looks after these samples: stays",
      },
      {
        kind: "file",
        name: "/public/Meridian Health/Reports/Encounter Summary.prpt",
        remove: true,
        reason: "as shipped",
      },
    ],
  };

  function businessServer() {
    const calls: { url: string; method: string; body?: unknown }[] = [];
    vi.spyOn(globalThis, "fetch").mockImplementation(async (input, init) => {
      const url = String(input);
      if (url.includes("/csrf/token"))
        return new Response(null, { status: 204 });
      const method = init?.method ?? "GET";
      if (url.includes("/system/legacy-samples")) {
        calls.push({
          url,
          method,
          body: init?.body ? JSON.parse(String(init.body)) : undefined,
        });
        const answer =
          method === "POST"
            ? { ...BUSINESS, dryRun: false, applied: true }
            : BUSINESS;
        return new Response(JSON.stringify(answer), {
          status: 200,
          headers: { "Content-Type": "application/json" },
        });
      }
      return new Response("{}", { status: 404 });
    });
    return { calls };
  }

  it("asks for the second set only, shows the package that looks after a business, and removes only that set", async () => {
    const { calls } = businessServer();
    const client = new QueryClient({
      defaultOptions: { queries: { retry: false } },
    });
    render(
      <QueryClientProvider client={client}>
        <LegacySamplesDialog open onClose={() => {}} set="business-1.0" />
      </QueryClientProvider>,
    );
    const user = userEvent.setup();
    const dialog = await screen.findByRole("dialog", {
      name: "1.0 business samples",
    });
    expect(
      await within(dialog).findByText(
        "/public/Meridian Health/Reports/Encounter Summary.prpt",
      ),
    ).toBeInTheDocument();
    expect(within(dialog).getByText("samples-retail")).toBeInTheDocument();
    expect(within(dialog).getByText("Samples package")).toBeInTheDocument();
    expect(calls.every((c) => c.url.endsWith("?set=business-1.0"))).toBe(true);
    expect(calls.some((c) => c.method === "POST")).toBe(false);

    await user.click(within(dialog).getByRole("button", { name: "Remove 1 item" }));
    expect(
      await within(dialog).findByText(
        "Done. If a sample database was renamed, it is no longer served after the next restart.",
      ),
    ).toBeInTheDocument();
    const post = calls.find((c) => c.method === "POST");
    expect(post?.url.endsWith("/system/legacy-samples?set=business-1.0")).toBe(
      true,
    );
    expect(post?.body).toEqual({ dryRun: false });
  });
});
