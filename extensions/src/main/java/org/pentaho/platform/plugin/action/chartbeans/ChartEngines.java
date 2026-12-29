/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.plugin.action.chartbeans;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.pentaho.chart.plugin.jfreechart.JFreeChartPlugin;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * JFreeChart is the only chart engine. Open Flash Chart needed a Flash player, which no browser has had since 2021, and
 * is gone. A chart or action sequence that still names another engine is drawn with JFreeChart, with one warning per
 * engine name.
 */
final class ChartEngines {

  private static final Log LOG = LogFactory.getLog( ChartEngines.class );

  private static final Set<String> WARNED = ConcurrentHashMap.newKeySet();

  private ChartEngines() {
  }

  /** The engine to draw with: always JFreeChart. Null or blank means the default, also JFreeChart. */
  static String supported( String engine ) {
    if ( engine == null || engine.isBlank() || JFreeChartPlugin.PLUGIN_ID.equals( engine ) ) {
      return JFreeChartPlugin.PLUGIN_ID;
    }
    String shown = engine.length() > 64 ? engine.substring( 0, 64 ) : engine;
    if ( WARNED.size() < 32 && WARNED.add( shown ) ) {
      LOG.warn( "Chart engine \"" + shown.replaceAll( "[\\r\\n]", " " ) + "\" is not available; drawing with "
        + JFreeChartPlugin.PLUGIN_ID + " instead." );
    }
    return JFreeChartPlugin.PLUGIN_ID;
  }
}
