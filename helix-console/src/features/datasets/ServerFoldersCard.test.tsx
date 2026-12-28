/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

import { describe, expect, it } from "vitest";
import { screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { renderApp, adminPageLink } from "../../test/render-app";
import { createFixtureRepoSource } from "../../api/mock/repo-fixture";
import { createFixtureSchedulerSource } from "../../api/mock/scheduler-fixture";
import { createFixtureDataSourceSource } from "../../api/mock/datasource-fixture";
import { createFixtureAdminSource } from "../../api/mock/admin-fixture";
import {
  createFixtureDatasetSource,
  type FixtureDatasetSource,
} from "../../api/mock/dataset-fixture";

const open = async (datasets: FixtureDatasetSource) => {
  const user = userEvent.setup();
  await renderApp(
    "/admin",
    createFixtureRepoSource(),
    createFixtureSchedulerSource({ jobs: [] }),
    createFixtureDataSourceSource(),
    createFixtureAdminSource(),
    datasets,
  );
  await user.click(await adminPageLink("Connections"));
  return user;
};

describe("Administration › Connections: server folders (CWBA-1080)", () => {
  it("says how to allow folders when the operator allowed none, and offers no choice", async () => {
    await open(createFixtureDatasetSource());
    const card = (
      await screen.findByRole("heading", { name: "Server folders" })
    ).closest("div")!.parentElement!;
    expect(within(card).getByText(/hasn’t allowed any folder/)).toBeTruthy();
    expect(within(card).getByText(/vfs\.local\.roots/)).toBeTruthy();
    expect(within(card).queryByRole("button", { name: "Add" })).toBeNull();
  });

  it("chooses a folder inside an allowed one, and removes it", async () => {
    const datasets = createFixtureDatasetSource();
    datasets.serverFolderState = {
      allowed: ["/data"],
      chosen: [],
      network: [],
    };
    const user = await open(datasets);
    const card = (
      await screen.findByRole("heading", { name: "Server folders" })
    ).closest("div")!.parentElement!;
    expect(
      within(card).getByRole("list", { name: "Allowed by the operator" })
        .textContent,
    ).toContain("/data");
    expect(within(card).getByText("No folder is chosen yet.")).toBeTruthy();

    await user.type(
      within(card).getByLabelText(/^Folder to add/),
      "/data/sales",
    );
    await user.click(within(card).getByRole("button", { name: "Add" }));
    expect(
      await within(card).findByRole("listitem", { name: "/data/sales" }),
    ).toBeTruthy();
    expect(datasets.calls).toContain("server-folders choose /data/sales");

    await user.click(
      within(card).getByRole("button", { name: "Remove /data/sales" }),
    );
    expect(
      await within(card).findByText("No folder is chosen yet."),
    ).toBeTruthy();
    expect(datasets.calls).toContain("server-folders choose ");
  });

  it("shows the server's refusal of a folder outside the allowed ones", async () => {
    const datasets = createFixtureDatasetSource();
    datasets.serverFolderState = {
      allowed: ["/data"],
      chosen: [],
      network: [],
    };
    const user = await open(datasets);
    const card = (
      await screen.findByRole("heading", { name: "Server folders" })
    ).closest("div")!.parentElement!;
    await user.type(within(card).getByLabelText(/^Folder to add/), "/etc");
    await user.click(within(card).getByRole("button", { name: "Add" }));
    expect(
      await screen.findByText(
        /The server folders weren’t saved: .*'\/etc' can't be chosen/,
      ),
    ).toBeTruthy();
    expect(datasets.serverFolderState.chosen).toEqual([]);
  });

  it("marks a chosen folder on a network share", async () => {
    const datasets = createFixtureDatasetSource();
    datasets.serverFolderState = {
      allowed: ["/mnt"],
      chosen: ["/mnt/nfs/sales"],
      network: ["/mnt/nfs/sales"],
    };
    await open(datasets);
    const item = await screen.findByRole("listitem", {
      name: "/mnt/nfs/sales",
    });
    expect(within(item).getByText(/network share/)).toBeTruthy();
  });
  it("makes a Local folder connection in a chosen server folder", async () => {
    const datasets = createFixtureDatasetSource();
    datasets.serverFolderState = {
      allowed: ["/data"],
      chosen: ["/data/sales", "/data/hr"],
      network: [],
    };
    const user = await open(datasets);
    const card = (
      await screen.findByRole("heading", { name: "VFS connections" })
    ).closest("div.flex.flex-col.gap-4") as HTMLElement;
    await user.click(
      within(card).getByRole("button", { name: "Add a VFS connection" }),
    );
    const dialog = await screen.findByRole("dialog", {
      name: "New VFS connection",
    });
    await user.type(within(dialog).getByLabelText("Name"), "Sales share");
    await user.selectOptions(
      within(dialog).getByLabelText("Type"),
      "Local folder",
    );
    const folder = within(dialog).getByLabelText(
      /^Server folder/,
    ) as HTMLSelectElement;
    expect([...folder.options].map((o) => o.value)).toEqual([
      "",
      "/data/sales",
      "/data/hr",
    ]);
    await user.selectOptions(folder, "/data/sales");
    await user.type(within(dialog).getByLabelText(/^Folder inside it/), "2026");
    await user.click(within(dialog).getByRole("button", { name: "Save" }));
    const row = await within(card).findByRole("listitem", {
      name: "Sales share",
    });
    expect(row).toHaveTextContent("/data/sales/2026");
    expect(datasets.vfs[0]!.type).toBe("local");
    expect(datasets.vfs[0]!.container).toBe("/data/sales");
  });
});
