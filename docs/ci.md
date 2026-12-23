# CI notes

For people with open pull requests. The workflows are in `.github/workflows`.

## A red PR right after a helix-plugin-core merge

The platform builds against `helix-plugin-core` `0.1.0-SNAPSHOT` from GitHub Packages (see
`<helix-plugin-core.version>` in `extensions/pom.xml`). Each merge in helix-plugin-core replaces that snapshot, and
every open platform PR builds against the new one at its next run.

A red PR right after a helix-plugin-core merge usually means the platform side landed on helix-rebrand; merge
helix-rebrand into the PR (never force-push).

Example: helix-plugin-core #39 changed where refused drivers go. Open PRs failed
`ConnectorDriversResourceTest` until platform #407, with the matching test, was merged into them.
