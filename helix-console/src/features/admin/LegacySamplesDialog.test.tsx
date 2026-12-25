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
