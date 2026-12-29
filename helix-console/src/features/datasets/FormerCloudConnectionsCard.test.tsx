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

const FORMER = {
  present: true,
  changed: Date.UTC(2026, 11, 12, 15, 0),
  connections: [
    { name: "Sales Bucket", type: "s3", stillThere: true },
    { name: "Old Archive", type: "gcs", stillThere: false },
  ],
  versions: 0,
  removable: true,
  refusal: null,
};

describe("Administration › Connections: the former cloud connections file (CWBA-542)", () => {
  it("shows nothing on a server without one", async () => {
    await open(createFixtureDatasetSource());
    await screen.findByRole("heading", {
      name: "File connections for datasets",
    });
    expect(
      screen.queryByRole("heading", { name: "Former cloud connections file" }),
    ).toBeNull();
  });

  it("lists what it holds, without secrets, and removes it only after the confirmation", async () => {
    const datasets = createFixtureDatasetSource();
    datasets.formerCloud = structuredClone(FORMER);
    const user = await open(datasets);
    const card = (
      await screen.findByRole("heading", {
        name: "Former cloud connections file",
      })
    ).closest("div.flex.flex-col.gap-4") as HTMLElement;
    expect(within(card).getByText(/Last changed/)).toBeInTheDocument();
    expect(
      within(card).getByText("Sales Bucket").closest("li"),
    ).toHaveTextContent("still a VFS connection");
    expect(
      within(card).getByText("Old Archive").closest("li"),
    ).toHaveTextContent("no longer a VFS connection");

    await user.click(
      within(card).getByRole("button", { name: "Remove the former file…" }),
    );
    const dialog = await screen.findByRole("dialog");
    expect(dialog).toHaveTextContent(
      "Going back to the previous version will no longer bring back these 2 connections.",
    );
    expect(dialog).toHaveTextContent(
      "deleted permanently, not moved to the trash",
    );
    expect(datasets.calls).not.toContain("former-cloud-connections remove");

    await user.click(
      within(dialog).getByRole("button", { name: "Remove permanently" }),
    );
    expect(
      await screen.findByText("The former cloud connections file was removed."),
    ).toBeInTheDocument();
    expect(datasets.calls).toContain("former-cloud-connections remove");
    expect(
      screen.queryByRole("heading", { name: "Former cloud connections file" }),
    ).toBeNull();
  });

  it("says why it can’t be removed yet, and offers no button then", async () => {
    const datasets = createFixtureDatasetSource();
    datasets.formerCloud = {
      ...structuredClone(FORMER),
      removable: false,
      refusal:
        "The connections haven’t been copied to the VFS connections file yet.",
    };
    await open(datasets);
    const card = (
      await screen.findByRole("heading", {
        name: "Former cloud connections file",
      })
    ).closest("div.flex.flex-col.gap-4") as HTMLElement;
    expect(within(card).getByRole("status")).toHaveTextContent(
      "It can’t be removed yet: The connections haven’t been copied",
    );
    expect(
      within(card).queryByRole("button", { name: "Remove the former file…" }),
    ).toBeNull();
  });
});
