/*! ******************************************************************************
 *
 * Pentaho
 *
 * Copyright (C) 2026 by Pentaho Canada Inc. : http://www.pentaho.com
 *
 * Use of this software is governed by the Business Source License included
 * in the LICENSE.TXT file.
 *
 * Change Date: 2030-06-15
 ******************************************************************************/

// CWBA-834: checks of the report prompt's libraries (system/helix-prompt-libs), for ci-legacy-dashboards-e2e.sh.
//
//   node ci-prompt-libs-check.js files <prompt-libs cfg> <context path>
//       prints the URL of every file the configuration points at (each library, and the style sheets its shims and the
//       viewer bundle's dashboard modules ask for), one per line, for the script to request
//   node ci-prompt-libs-check.js takeover <prompt-libs cfg> <framework cfg> <context path>
//       with the Legacy dashboards installed, both configurations run, in either order: every id the prompt-libs file
//       sets must end up with the framework's definition, so no module is loaded twice or from the prompt-libs folder
'use strict';
const fs = require('fs');
const vm = require('vm');

const [mode, ...args] = process.argv.slice(2);
const OURS = 'content/helix-prompt-libs/js';

function run(sources, contextPath) {
  const requireCfg = {paths: {}, shim: {}, map: {}, config: {}};
  const context = {requireCfg, CONTEXT_PATH: contextPath, document: {location: {href: 'http://localhost/'}}};
  for (const source of sources) vm.runInNewContext(source, context);
  return requireCfg;
}

// the framework's own style sheets the bundled dashboard modules load with css! (reportviewer-main-module)
const BUNDLE_CSS = ['theme/Dashboard', 'dashboard/theme/Dashboard.legacy', 'dashboard/theme/Dashboard.notifications',
  'dashboard/theme/Popups', 'components/theme/MultiButtonComponent'];

if (mode === 'files') {
  const [cfgFile, contextPath] = args;
  const cfg = run([fs.readFileSync(cfgFile, 'utf8')], contextPath);
  const urls = new Set();
  for (const [id, url] of Object.entries(cfg.paths)) {
    if (id !== 'cdf' && id !== 'cdf/lib') urls.add(url + '.js');
  }
  const resolve = (id) => {
    const key = Object.keys(cfg.paths).filter((k) => id === k || id.startsWith(k + '/'))
      .sort((a, b) => b.length - a.length)[0];
    if (!key) throw new Error('no path for ' + id);
    return cfg.paths[key] + id.slice(key.length);
  };
  for (const shim of Object.values(cfg.config.amd.shim)) {
    for (const dep of Object.keys(shim.deps || {})) {
      if (dep.startsWith('css!')) urls.add(resolve(dep.slice(4)) + '.css');
    }
  }
  for (const css of BUNDLE_CSS) urls.add(resolve('cdf/' + css) + '.css');
  console.log([...urls].sort().join('\n'));
} else if (mode === 'takeover') {
  const [oursFile, frameworkFile, contextPath] = args;
  const ours = fs.readFileSync(oursFile, 'utf8');
  const framework = fs.readFileSync(frameworkFile, 'utf8');
  const ids = Object.keys(run([ours], contextPath).paths);
  const alone = run([framework], contextPath);
  const describe = (cfg, id) => JSON.stringify({
    path: cfg.paths[id],
    shim: cfg.shim[id] && {...cfg.shim[id], init: String(cfg.shim[id].init)},
    amd: cfg.config.amd.shim[id]
  });
  let problems = 0;
  for (const [order, sources] of [['prompt-libs first', [ours, framework]], ['framework first', [framework, ours]]]) {
    const both = run(sources, contextPath);
    for (const id of ids) {
      if (describe(both, id) !== describe(alone, id)) {
        console.log(`${order}: ${id} is not the framework's: ${describe(both, id)}`);
        problems++;
      }
    }
    const left = Object.entries(both.paths).filter(([, url]) => String(url).includes(OURS));
    for (const [id, url] of left) {
      console.log(`${order}: ${id} still loads from the prompt-libs folder (${url})`);
      problems++;
    }
    for (const [id, target] of [['jquery', 'cdf/lib/jquery'], ['moment', 'cdf/lib/moment']]) {
      if (both.map.cdf[id] !== target) {
        console.log(`${order}: "${id}" inside cdf is ${both.map.cdf[id]}`);
        problems++;
      }
    }
  }
  console.log(`${ids.length} ids, ${problems} problems`);
  process.exit(problems ? 1 : 0);
} else {
  console.error('usage: ci-prompt-libs-check.js files <cfg> <context path> | takeover <cfg> <framework cfg> <context path>');
  process.exit(2);
}
