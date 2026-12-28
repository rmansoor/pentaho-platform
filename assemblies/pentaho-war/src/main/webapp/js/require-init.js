/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

/*!
 * Helix Platform — require-init.js
 *
 * The last step of RequireJS configuration. Plugins contribute their RequireJS config through
 *   <external-resources context="requirejs"> in plugin.xml
 * which webcontext.js collects into window.requireCfg. webcontext.js loads RequireJS itself
 * (content/common-ui/resources/web/require.js), then writes a script tag for this file,
 *   js/require-init.js?requirejs=false
 * which merges window.requireCfg.config and .waitSeconds into the live require.config().
 * So this file must not include the RequireJS library.
 *
 * It replaces the OSGi RequireJS manager, which built this file at runtime from OSGi bundles
 * and served it at /osgi/requirejs-manager/js/require-init.js.
 */
if ( typeof require === "undefined" || typeof require.config !== "function" ) {
  // RequireJS not present yet — nothing to configure. (webcontext.js loads it first in normal flow.)
} else
(function(w) {
  var legacyConfig = null;
  var legacyWaitSeconds = null;
  if (w.requireCfg != null) {
    if (w.requireCfg.waitSeconds != null) {
      legacyWaitSeconds = w.requireCfg.waitSeconds;
    }
    if (w.requireCfg.config != null) {
      legacyConfig = w.requireCfg.config;
    }
  }

  var requireCfg = {"paths":{},"bundles":{},"packages":[],"shim":{},"map":{"*":{}},"config":{}};
  requireCfg.skipDataMain = true;

  if (legacyWaitSeconds != null) {
    requireCfg.waitSeconds = legacyWaitSeconds;
  }

  if (legacyConfig != null) {
    for (var key in legacyConfig) {
      if (Object.prototype.hasOwnProperty.call(legacyConfig, key)) {
        if (!requireCfg.config[key]) {
          requireCfg.config[key] = {};
        }

        for (var moduleId in legacyConfig[key]) {
          if (Object.prototype.hasOwnProperty.call(legacyConfig[key], moduleId)) {
            requireCfg.config[key][moduleId] = legacyConfig[key][moduleId];
          }
        }
      }
    }
  }

  require.config(requireCfg);
}(window));
