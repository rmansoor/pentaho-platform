#!/usr/bin/env python3
"""CWBA-1030 (engine plugins, rule 7): core reaches an engine only through its service interface.

Fails when core code takes a new dependency on an engine. Today's dependencies are listed in
.github/engine-boundary-allowed.txt, and that list may only shrink:

  - a main source file of a core module imports an engine class and isn't listed, or uses an engine its line
    doesn't name;
  - a core module's pom gains an engine dependency (compile, runtime or provided scope) that isn't listed;
  - a listed entry no longer depends on the engine: remove it from the list (or rerun with --write).

Engines, by package:  pipelines  org.pentaho.di.*
                      reporting  org.pentaho.reporting.engine.*
                      analysis   mondrian.*, org.olap4j.*
and by artifact:      pipelines  pentaho-kettle:*, *:pdi-*
                      reporting  org.pentaho.reporting.engine:*
                      analysis   *:mondrian*, *:olap4j*

Core modules are every module of this repository with Java sources; the assemblies (which package the engines today,
rule 2) are reported by the server build, not here. Test sources and test-scoped dependencies are not checked.

  check-engine-boundary.py            check against the list; a table per engine and module goes to the step summary
  check-engine-boundary.py --write    rewrite the list from the code as it is (for a pull request that removes uses;
                                      a pull request that adds lines shows them in its diff)
"""
import os
import re
import sys
import xml.etree.ElementTree as ET
from collections import defaultdict
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
ALLOWED = ROOT / '.github' / 'engine-boundary-allowed.txt'
SKIP_MODULES = {'assemblies', 'helix-console', 'docs', '.github'}

IMPORT = re.compile(r'^\s*import\s+(?:static\s+)?([\w.]+)', re.M)
PACKAGES = [('org.pentaho.di.', 'pipelines'), ('org.pentaho.reporting.engine.', 'reporting'),
            ('mondrian.', 'analysis'), ('org.olap4j.', 'analysis')]
ENGINES = ('reporting', 'pipelines', 'analysis')
POM = '{http://maven.apache.org/POM/4.0.0}'


def engine_of_import(name):
    for prefix, engine in PACKAGES:
        if name.startswith(prefix):
            return engine
    return None


def engine_of_artifact(group, artifact):
    if group == 'pentaho-kettle' or artifact.startswith('pdi-') or artifact.startswith('kettle-'):
        return 'pipelines'
    if group == 'org.pentaho.reporting.engine':
        return 'reporting'
    if artifact.startswith('mondrian') or artifact.startswith('olap4j'):
        return 'analysis'
    return None


def modules():
    for pom in sorted(ROOT.glob('*/pom.xml')):
        if pom.parent.name not in SKIP_MODULES and (pom.parent / 'src' / 'main' / 'java').is_dir():
            yield pom.parent


def source_uses():
    """{relative path: {engine: number of imports}}"""
    uses = {}
    for module in modules():
        for java in sorted((module / 'src' / 'main' / 'java').rglob('*.java')):
            counts = defaultdict(int)
            for name in IMPORT.findall(java.read_text(encoding='utf-8', errors='replace')):
                engine = engine_of_import(name)
                if engine:
                    counts[engine] += 1
            if counts:
                uses[java.relative_to(ROOT).as_posix()] = dict(counts)
    return uses


def pom_uses():
    """{'<module>/pom.xml group:artifact': engine} for the project's own (and its profiles') dependencies"""
    uses = {}
    for module in modules():
        pom = module / 'pom.xml'
        root = ET.parse(pom).getroot()
        lists = [root.find(POM + 'dependencies')] + [p.find(POM + 'dependencies') for p in root.iter(POM + 'profile')]
        for deps in lists:
            if deps is None:
                continue
            for dep in deps.findall(POM + 'dependency'):
                group = (dep.findtext(POM + 'groupId') or '').strip()
                artifact = (dep.findtext(POM + 'artifactId') or '').strip()
                scope = (dep.findtext(POM + 'scope') or 'compile').strip()
                engine = engine_of_artifact(group, artifact)
                if engine and scope != 'test':
                    uses[f'{pom.relative_to(ROOT).as_posix()} {group}:{artifact}'] = engine
    return uses


def read_allowed():
    """{entry: set of engines}"""
    allowed = {}
    if not ALLOWED.exists():
        return allowed
    for line in ALLOWED.read_text(encoding='utf-8').splitlines():
        line = line.strip()
        if not line or line.startswith('#'):
            continue
        entry, _, engines = line.rpartition(' ')
        allowed[entry.strip()] = set(engines.split(','))
    return allowed


def write_allowed(sources, poms):
    lines = ['# CWBA-1030 (engine plugins, rule 7): core code that still uses an engine directly. This list may only',
             '# shrink: .github/check-engine-boundary.py fails on anything new and on an entry that no longer applies.',
             '# Each engine story removes its lines (rerun the script with --write). Format: <entry> <engine,...>', '',
             '# Imports in main sources']
    lines += [f'{path} {",".join(sorted(engines))}' for path, engines in sorted(sources.items())]
    lines += ['', '# Dependencies in module poms (compile, runtime or provided scope)']
    lines += [f'{entry} {engine}' for entry, engine in sorted(poms.items())]
    ALLOWED.write_text('\n'.join(lines) + '\n', encoding='utf-8')


def summary(sources, poms):
    by = defaultdict(lambda: defaultdict(lambda: [0, 0]))  # engine -> module -> [files, imports]
    for path, counts in sources.items():
        module = path.split('/', 1)[0]
        for engine, n in counts.items():
            by[engine][module][0] += 1
            by[engine][module][1] += n
    out = ['### Engine boundary (CWBA-1030)', '',
           'What core still uses of each engine directly. Each engine story brings its row to nothing.', '',
           '| Engine | Module | Files | Imports | Pom dependencies |', '|---|---|---:|---:|---|']
    deps = defaultdict(lambda: defaultdict(list))
    for entry, engine in poms.items():
        pom, artifact = entry.split(' ')
        deps[engine][pom.split('/', 1)[0]].append(artifact.split(':', 1)[1])
    for engine in ENGINES:
        mods = sorted(set(by[engine]) | set(deps[engine]))
        if not mods:
            out.append(f'| {engine} | (none) | 0 | 0 | |')
        for module in mods:
            files, imports = by[engine][module]
            out.append(f'| {engine} | {module} | {files} | {imports} | {", ".join(sorted(deps[engine][module]))} |')
    total_files = len(sources)
    out += ['', f'{total_files} source files and {len(poms)} pom dependencies in all.']
    return '\n'.join(out) + '\n'


def main():
    sources = {path: set(counts) for path, counts in source_uses().items()}
    poms = pom_uses()
    if '--write' in sys.argv:
        write_allowed(sources, poms)
        print(f'Wrote {ALLOWED.relative_to(ROOT)}: {len(sources)} files, {len(poms)} pom dependencies')
        return 0

    allowed = read_allowed()
    current = dict(sources)
    current.update({entry: {engine} for entry, engine in poms.items()})
    problems = []
    for entry, engines in sorted(current.items()):
        new = engines - allowed.get(entry, set())
        if new:
            kind = 'depends on' if ' ' in entry else 'imports classes of'
            problems.append(f'{entry} {kind} the {", ".join(sorted(new))} engine. Core reaches an engine only through '
                            'its service interface in helix-plugin-core (engine plugins, rule 7).')
    for entry, engines in sorted(allowed.items()):
        gone = engines - current.get(entry, set())
        if gone:
            problems.append(f'{entry} no longer uses the {", ".join(sorted(gone))} engine: remove it from '
                            f'{ALLOWED.relative_to(ROOT)} (or run .github/check-engine-boundary.py --write), so the '
                            'list only shrinks.')

    text = summary(source_uses(), poms)
    print(text)
    step_summary = os.environ.get('GITHUB_STEP_SUMMARY')
    if step_summary:
        with open(step_summary, 'a', encoding='utf-8') as f:
            f.write(text)
            if problems:
                f.write('\n**Failed:**\n\n' + ''.join(f'- {p}\n' for p in problems))
    for p in problems:
        print(f'::error title=Engine boundary::{p}' if os.environ.get('GITHUB_ACTIONS') else f'ERROR: {p}')
    return 1 if problems else 0


if __name__ == '__main__':
    sys.exit(main())
