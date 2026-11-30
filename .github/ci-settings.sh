#!/bin/bash
# Writes the Maven settings CI builds with (.ci-settings.xml): every repository through Hitachi Vantara's Artifactory,
# with the credentials from the ARTIFACTORY_USERNAME / ARTIFACTORY_PASSWORD repository secrets.
set -euo pipefail
if [ -z "${ARTIFACTORY_USERNAME:-}" ] || [ -z "${ARTIFACTORY_PASSWORD:-}" ]; then
  echo "::error::Set the ARTIFACTORY_USERNAME and ARTIFACTORY_PASSWORD repository secrets (Settings > Secrets and variables > Actions): Pentaho's parent POMs and SNAPSHOT dependencies come from Hitachi Vantara's Artifactory."
  exit 1
fi
cat > .ci-settings.xml <<'EOF'
<settings xmlns="http://maven.apache.org/SETTINGS/1.2.0">
  <servers>
    <server>
      <id>hitachi</id>
      <username>${env.ARTIFACTORY_USERNAME}</username>
      <password>${env.ARTIFACTORY_PASSWORD}</password>
    </server>
  </servers>
  <mirrors>
    <mirror>
      <id>hitachi</id>
      <mirrorOf>*</mirrorOf>
      <url>https://one.hitachivantara.com/artifactory/maven</url>
    </mirror>
  </mirrors>
</settings>
EOF
