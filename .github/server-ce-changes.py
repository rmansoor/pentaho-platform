#!/usr/bin/env python3
# SPDX-FileCopyrightText: 2027 CrossWalk Data
# SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary
"""Which pentaho-server-ce test jobs a change needs (CWBA-1328).

Reads the changed file paths (one per line) on stdin and prints key=value lines for $GITHUB_OUTPUT: one per test job
(true = run it). The build and publish jobs always run: a push that reaches the workflow always builds the zip.

  docs       *.md outside assemblies/ and src/ folders (there a .md can be packaged). Only Markdown: docs/ also holds
             files tests read (docs/brand/samples). The workflow's push paths filter drops a push with nothing else;
             here they are simply ignored.
  console    helix-console/: runs the jobs that use the console (RUN_ON_CONSOLE) and no other.
  .github    a file a job lists in JOB_FILES runs that job; a file in BUILD_ONLY runs none (the build job, which always
             runs, is what uses it); any other .github file runs every job.
  anything   else (server source, poms, .mvn/, assemblies/ ...) runs every job.

So a new script that a job needs runs every job until it is listed here: forgetting it costs time, never a test.

  python3 .github/server-ce-changes.py < changed-files.txt
  python3 .github/server-ce-changes.py --self-test
"""
import re
import sys

JOBS = ['legacy', 'smoke', 'plugin_manager', 'bundled_tray', 'connector', 'connections_upgrade', 'brand_upgrade',
        'core_only']

# Jobs that test through the console (the browser, its sign-in page or its e2e suite): a helix-console change runs them.
RUN_ON_CONSOLE = {'smoke', 'connections_upgrade', 'brand_upgrade', 'core_only'}

SAMPLES = ['.github/ci-sample-packages.sh', '.github/check-sample-packages.py', '.github/test-check-sample-packages.py',
           '.github/business-samples-manifest.py']
SMOKE = ['.github/ci-oak-smoke.sh']  # sourced by bundled-tray, core-only and legacy dashboards too

# The .github files each job runs (directly or through a script it sources). A path ending in / is a folder prefix.
JOB_FILES = {
    'legacy': ['.github/ci-legacy-dashboards-e2e.sh', '.github/ci-prompt-libs-check.js', '.github/ci-plugin-manager-e2e.sh',
               '.github/check-samples.py'] + SMOKE + SAMPLES,
    'smoke': SMOKE + SAMPLES,
    'plugin_manager': ['.github/ci-plugin-manager-e2e.sh'],
    'bundled_tray': ['.github/ci-bundled-tray.sh'] + SMOKE,
    'connector': ['.github/ci-connector-e2e.sh', '.github/connector-e2e/'],
    'connections_upgrade': ['.github/ci-connections-upgrade.sh', '.github/check-drivers.py'] + SAMPLES,
    'brand_upgrade': ['.github/ci-brand-upgrade.sh', '.github/ci-keycloak-theme.sh', '.github/ci-connections-upgrade.sh'],
    'core_only': ['.github/ci-core-only.sh', '.github/workflows/core-only.yml', '.github/check-engine-boundary.py',
                  '.github/engine-boundary-'] + SMOKE,
}

# .github files that no test job uses: the build job's zip checks, other workflows and repository settings.
BUILD_ONLY = ['.github/check-deployed-server.py', '.github/check-licences.py', '.github/check-no-business-samples.py',
              '.github/check-no-osgi.py', '.github/check-old-samples.py', '.github/check-patched-jars.py',
              '.github/check-provides.py', '.github/check-public-zip.py', '.github/ci-migration-tool.sh',
              '.github/ci-worker-service.sh', '.github/CODEOWNERS', '.github/dependabot.yml',
              '.github/source-headers-', '.github/patched-libraries/', '.github/patched-libraries-', '.github/workflows/']

DOCS = re.compile(r'\.md$')
DOCS_KEPT = re.compile(r'^assemblies/|/src/')  # a .md there can be packaged


def is_docs(path):
    if path.endswith('.md') and DOCS_KEPT.search(path):
        return False
    return bool(DOCS.search(path))


def listed(path, prefixes):
    return any(path == p or (p.endswith(('/', '-')) and path.startswith(p)) for p in prefixes)


def classify(paths):
    """{job: bool} for the changed paths; every job runs when a path needs them all."""
    run = dict.fromkeys(JOBS, False)
    everything = dict.fromkeys(JOBS, True)
    for path in (p.strip() for p in paths):
        if not path or is_docs(path):
            continue
        if path.startswith('helix-console/'):
            for job in RUN_ON_CONSOLE:
                run[job] = True
        elif path.startswith('.github/'):
            jobs = [j for j in JOBS if listed(path, JOB_FILES.get(j, []))]
            if jobs:
                for job in jobs:
                    run[job] = True
            elif not listed(path, BUILD_ONLY) or path == '.github/workflows/pentaho-server-ce.yml':
                return everything
        else:
            return everything
    return run


def self_test():
    cases = [
        (['README.md', 'docs/semver.md', 'repository-oak/docs/oak.md', 'helix-console/README.md'], set()),
        (['docs/brand/samples/lakeside-health/brand.json'], set(JOBS)),
        (['helix-console/src/App.tsx'], RUN_ON_CONSOLE),
        (['helix-console/src/App.tsx', 'README.md'], RUN_ON_CONSOLE),
        (['core/src/main/java/org/pentaho/X.java'], set(JOBS)),
        (['pom.xml'], set(JOBS)),
        (['assemblies/pentaho-samples/README.md'], set(JOBS)),
        (['repository-oak-migration/src/dist/migrate-repository/README.md'], set(JOBS)),
        (['.github/workflows/pentaho-server-ce.yml'], set(JOBS)),
        (['.github/actions/maven/action.yml'], set(JOBS)),
        (['.github/ci-mvn.sh'], set(JOBS)),
        (['.github/server-ce-changes.py'], set(JOBS)),
        (['.github/some-new-script.sh'], set(JOBS)),
        (['.github/check-no-osgi.py'], set()),
        (['.github/workflows/helix-console.yml'], set()),
        (['.github/ci-connector-e2e.sh'], {'connector'}),
        (['.github/connector-e2e/fixture.sql'], {'connector'}),
        (['.github/ci-oak-smoke.sh'], {'smoke', 'bundled_tray', 'core_only', 'legacy'}),
        (['.github/ci-connections-upgrade.sh'], {'connections_upgrade', 'brand_upgrade'}),
        (['.github/engine-boundary-allowed.txt'], {'core_only'}),
        (['.github/workflows/core-only.yml'], {'core_only'}),
        (['.github/ci-plugin-manager-e2e.sh', 'helix-console/x.ts'], RUN_ON_CONSOLE | {'plugin_manager', 'legacy'}),
    ]
    bad = 0
    for paths, want in cases:
        got = {j for j, v in classify(paths).items() if v}
        if got != set(want):
            bad += 1
            print(f'FAIL {paths}: got {sorted(got)}, want {sorted(want)}')
    print(f'{len(cases) - bad}/{len(cases)} cases pass')
    return 1 if bad else 0


if __name__ == '__main__':
    if sys.argv[1:] == ['--self-test']:
        sys.exit(self_test())
    for job, run in classify(sys.stdin.read().splitlines()).items():
        print(f'{job}={"true" if run else "false"}')
