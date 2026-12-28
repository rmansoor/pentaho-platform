#!/bin/bash
# SPDX-FileCopyrightText: 2026 CrossWalk Data
# SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary
# Writes ~/.m2/settings.xml for CI, the same way pentaho-server-ce.yml does: Maven Central, plus Pentaho's 11.1
# artifacts (parent POMs, kettle, reporting, metadata, ...) from rmansoor's GitHub Packages Maven registry, plus the
# three artifacts the registry refuses, from .mvn/ci-repository, plus crosswalk-license (Helix's license reader, CWBA-574)
# from crosswalk-data's registry. Needs the PACKAGES_READ_TOKEN repository secret (a
# classic personal access token with read:packages) in the environment; settings.xml only refers to it.
set -euo pipefail
if [ -z "${PACKAGES_READ_TOKEN:-}" ]; then
  echo "::error title=Packages token missing::Add the repository secret PACKAGES_READ_TOKEN: a classic personal access token with the read:packages scope (Settings > Secrets and variables > Actions)."
  exit 1
fi
mkdir -p ~/.m2
cat > ~/.m2/settings.xml <<'XML'
<settings>
  <servers>
    <server>
      <id>github-packages</id>
      <username>${env.GITHUB_ACTOR}</username>
      <password>${env.PACKAGES_READ_TOKEN}</password>
    </server>
    <server>
      <id>crosswalk-packages</id>
      <username>${env.GITHUB_ACTOR}</username>
      <password>${env.PACKAGES_READ_TOKEN}</password>
    </server>
  </servers>
  <mirrors>
    <mirror>
      <id>github-packages</id>
      <mirrorOf>*,!central,!ci-repository,!github-packages,!crosswalk-packages</mirrorOf>
      <url>https://maven.pkg.github.com/rmansoor/pentaho-platform</url>
    </mirror>
  </mirrors>
  <profiles>
    <profile>
      <id>ci-repository</id>
      <repositories>
        <repository>
          <id>github-packages</id>
          <url>https://maven.pkg.github.com/rmansoor/pentaho-platform</url>
          <snapshots><enabled>true</enabled></snapshots>
        </repository>
        <repository>
          <id>crosswalk-packages</id>
          <url>https://maven.pkg.github.com/crosswalk-data/crosswalk-license-reader</url>
          <snapshots><enabled>true</enabled></snapshots>
        </repository>
        <repository>
          <id>ci-repository</id>
          <url>file://${env.GITHUB_WORKSPACE}/.mvn/ci-repository</url>
        </repository>
      </repositories>
      <pluginRepositories>
        <pluginRepository>
          <id>github-packages</id>
          <url>https://maven.pkg.github.com/rmansoor/pentaho-platform</url>
          <snapshots><enabled>true</enabled></snapshots>
        </pluginRepository>
      </pluginRepositories>
    </profile>
  </profiles>
  <activeProfiles>
    <activeProfile>ci-repository</activeProfile>
  </activeProfiles>
</settings>
XML
