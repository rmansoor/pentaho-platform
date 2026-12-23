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

/**
 * CWBA-834: the RequireJS configuration of the libraries the classic report prompt needs.
 *
 * The reporting plugin's viewer bundle (reportviewer-main-module) holds the dashboard framework's dashboard,
 * component and query modules that the prompt uses, but they load these libraries, under the same "cdf/lib/..."
 * module ids and with the same shims as the framework's own configuration (cdf-require-js-cfg.js, which this
 * mirrors for these ids only). The files are the framework's compressed builds, copied in by
 * assemblies/pentaho-solutions/pom.xml (execution helix-prompt-libs).
 *
 * The Legacy dashboards package brings the whole framework with its own configuration. The order the two files run
 * in is not fixed, so:
 *   - when the framework's configuration ran first ("cdf" is configured), this file changes nothing;
 *   - when it runs after this one, it sets every id below again, to its own files.
 * Either way each module is loaded once, from one place.
 *
 * "amd", "text" and "css" (the loader plugins) are common-ui's; this file doesn't set them.
 */
(function() {

  /* globals requireCfg, CONTEXT_PATH, FULL_QUALIFIED_URL */

  var requirePaths = requireCfg.paths = requireCfg.paths || {};
  if(requirePaths["cdf"] !== undefined || requirePaths["cdf/lib"] !== undefined) {
    return; // the Legacy dashboards' framework is installed and configured
  }

  var root = typeof CONTEXT_PATH !== "undefined" ? CONTEXT_PATH
           : typeof FULL_QUALIFIED_URL !== "undefined" ? FULL_QUALIFIED_URL
           : "";
  var base = root + "content/helix-prompt-libs/js";
  var prefix = base + "/lib";

  var requireShims = requireCfg.shim = requireCfg.shim || {};
  var requireMap = requireCfg.map = requireCfg.map || {};
  requireMap["cdf"] = requireMap["cdf"] || {};
  var requireConfig = requireCfg.config = requireCfg.config || {};
  requireConfig["amd"] = requireConfig["amd"] || {};
  var amdShim = requireConfig["amd"]["shim"] = requireConfig["amd"]["shim"] || {};

  // the framework's own files under "cdf" are only its themes (Dashboard.css and the dashboard, popup and button
  // styles the bundled modules ask for with css!)
  requirePaths["cdf"] = base;
  requirePaths["cdf/lib"] = prefix;

  // Google Caja HTML Sanitizer (sanitizer.js itself is in the viewer bundle)
  requirePaths["cdf/lib/sanitizer/lib/html4"] = prefix + "/sanitizer/lib/html4";
  requireShims["cdf/lib/sanitizer/lib/html4"] = {exports: "html4"};
  requirePaths["cdf/lib/sanitizer/lib/uri"] = prefix + "/sanitizer/lib/uri";
  requireShims["cdf/lib/sanitizer/lib/uri"] = {exports: "URI"};
  requirePaths["cdf/lib/sanitizer"] = prefix + "/sanitizer/sanitizer";
  requireShims["cdf/lib/sanitizer"] = {
    exports: "Sanitizer",
    deps: ["cdf/lib/sanitizer/lib/html4", "cdf/lib/sanitizer/lib/uri"]
  };

  // jQuery without globally scoped variables, and every "jquery" asked for inside "cdf" is that one
  requirePaths["cdf/lib/jquery"] = prefix + "/jQuery/jquery";
  requireShims["cdf/lib/jquery"] = {
    exports: "$",
    init: function() {
      return $.noConflict(true);
    }
  };
  requireMap["cdf"]["jquery"] = "cdf/lib/jquery";

  // jQuery UI 1.10.4
  requirePaths["cdf/lib/jquery.ui"] = prefix + "/jQuery/jquery.ui";
  amdShim["cdf/lib/jquery.ui"] = {
    exports: "jQuery",
    deps: {
      "cdf/lib/jquery": "jQuery",
      "css!cdf/lib/theme/cupertino/jquery-ui-1.10.4.custom": ""
    },
    prescript: "var setTimeout = window.setTimeout.bind(window);\n"
  };

  // blockUI 2.66.0
  requirePaths["cdf/lib/jquery.blockUI"] = prefix + "/blockUI/jquery.blockUI";
  amdShim["cdf/lib/jquery.blockUI"] = {
    exports: "jQuery",
    deps: {
      "cdf/lib/jquery": "jQuery",
      "amd!cdf/lib/jquery.ui": ""
    },
    prescript: "var setTimeout = window.setTimeout.bind(window);\n"
  };

  // Impromptu 5.2.4
  requirePaths["cdf/lib/jquery.impromptu"] = prefix + "/impromptu/jquery-impromptu";
  amdShim["cdf/lib/jquery.impromptu"] = {
    exports: "jQuery",
    deps: {
      "cdf/lib/jquery": "jQuery",
      "css!cdf/lib/impromptu/jquery-impromptu": ""
    }
  };

  // Underscore 1.13.7
  requirePaths["cdf/lib/underscore"] = prefix + "/underscore/underscore";
  amdShim["cdf/lib/underscore"] = {
    prescript: "var setTimeout = window.setTimeout.bind(window);\n" +
               "var exports = {};\n" +
               "var module = {exports: exports};\n" +
               "(function() {\n",
    postscript: "}.call(this));\n" +
                "return module.exports;"
  };

  // Backbone 1.2.3
  requirePaths["cdf/lib/backbone"] = prefix + "/backbone/backbone";
  amdShim["cdf/lib/backbone"] = {
    deps: {
      "cdf/lib/jquery": "jQuery",
      "amd!cdf/lib/underscore": "_"
    },
    prescript: "var _self = self;\n" +
               "var self = {jQuery: jQuery, _: _};\n" +
               "self.self = self;\n" +
               "(function() {\n",
    postscript: "}.call(self));\n" +
                "var Backbone = self.Backbone;\n" +
                "self = _self; \n" +
                "return Backbone;"
  };

  // jQuery i18n properties (cdf.jquery.i18n is in the viewer bundle)
  requirePaths["cdf/lib/cdf.jquery.i18n"] = prefix + "/i18n/cdf.jquery.i18n";
  requirePaths["cdf/lib/jquery.i18n"] = prefix + "/i18n/jquery.i18n.properties";
  amdShim["cdf/lib/jquery.i18n"] = {
    exports: "jQuery",
    deps: {
      "cdf/lib/jquery": "jQuery"
    }
  };

  // uriQueryParser
  requirePaths["cdf/lib/queryParser"] = prefix + "/uriQueryParser/jquery-queryParser";
  amdShim["cdf/lib/queryParser"] = {
    exports: "jQuery",
    deps: {
      "cdf/lib/jquery": "jQuery"
    }
  };

  // Select2 4.0.3
  requirePaths["cdf/lib/jquery.select2"] = prefix + "/select2/select2";
  amdShim["cdf/lib/jquery.select2"] = {
    exports: "jQuery",
    deps: {
      "cdf/lib/jquery": "jQuery",
      "css!cdf/lib/select2/select2": ""
    }
  };

  // Chosen 0.9.1
  requirePaths["cdf/lib/jquery.chosen"] = prefix + "/chosen/chosen.jquery";
  amdShim["cdf/lib/jquery.chosen"] = {
    exports: "jQuery",
    deps: {
      "cdf/lib/jquery": "jQuery",
      "css!cdf/lib/chosen/chosen": ""
    }
  };

  // MultiSelect UI Widget 1.12
  requirePaths["cdf/lib/jquery.multiselect"] = prefix + "/hynds/jquery.multiselect";
  amdShim["cdf/lib/jquery.multiselect"] = {
    exports: "jQuery",
    deps: {
      "cdf/lib/jquery": "jQuery",
      "amd!cdf/lib/jquery.ui": "",
      "css!cdf/lib/hynds/jquery.multiselect": ""
    }
  };

  // Moment: the library and its time zones are in the viewer bundle (cdf/lib/moment, cdf/lib/moment-timezone), but
  // every "moment" asked for inside "cdf" must be that one, without a global
  requireConfig["cdf/lib/moment"] = {noGlobal: true};
  requireMap["cdf"]["moment"] = "cdf/lib/moment";

  // Base64
  requirePaths["cdf/lib/base64"] = prefix + "/base64";
  requireShims["cdf/lib/base64"] = {exports: "Base64"};

  // xmla4js
  requirePaths["cdf/lib/xmla"] = prefix + "/xmla/Xmla";
  amdShim["cdf/lib/xmla"] = {exports: "Xmla"};

})();
