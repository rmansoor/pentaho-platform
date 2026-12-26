/*! ******************************************************************************
 *
 * Pentaho
 *
 * Copyright (C) 2024 - 2026 by Pentaho Canada Inc. : http://www.pentaho.com
 *
 * Use of this software is governed by the Business Source License included
 * in the LICENSE.TXT file.
 *
 * Change Date: 2030-06-15
 ******************************************************************************/



package org.pentaho.platform.plugin.action.chartbeans;

import org.pentaho.platform.api.engine.IPentahoSession;
import org.pentaho.platform.engine.core.system.PentahoSystem;

import java.io.File;
import java.io.IOException;
import java.util.Map;

/**
 * Takes all inputs necessary to generate a chart and passes them to the ChartBeans engine (via an xaction).
 */
public class ChartBeansGeneratorUtil {

  private static IChartBeansGenerator generator;

  static {
    IChartBeansGenerator gen = PentahoSystem.get( IChartBeansGenerator.class );

    // If we are not running the PentahoSystem, at least give us a default generator...
    if ( gen == null ) {
      gen = new DefaultChartBeansGenerator();
    }
    generator = gen;
  }

  private ChartBeansGeneratorUtil() {
  }

  public static String createChartAsHtml( IPentahoSession userSession, Map<String, Object> parameterMap,
      String serializedChartDataDefinition, String serializedChartModel, int chartWidth, int chartHeight )
    throws IOException {

    return generator.createChartAsHtml( userSession, parameterMap, serializedChartDataDefinition, serializedChartModel,
      chartWidth, chartHeight );

  }

  public static String createChartAsHtml( IPentahoSession userSession, Map<String, Object> parameterMap,
      String serializedChartDataDefinition, String serializedChartModel, int chartWidth, int chartHeight,
      String contentLinkingTemplate ) throws IOException {
    // TODO: temp!

    return ( (DefaultChartBeansGenerator) generator ).createChartAsHtml( userSession, parameterMap,
      serializedChartDataDefinition, serializedChartModel, chartWidth, chartHeight, contentLinkingTemplate );

  }

  public static String mergeJFreeChartHtmlTemplate( File imageFile, String imageMap, String imageMapName,
      int chartWidth, int chartHeight, String contextPath ) {
    return generator.mergeJFreeChartHtmlTemplate( imageFile, imageMap, imageMapName, chartWidth, chartHeight,
      contextPath );
  }
}
