/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.plugin.action.chartbeans;

import org.junit.Test;
import org.pentaho.chart.ChartBeanFactory;
import org.pentaho.chart.model.BarPlot;
import org.pentaho.chart.model.ChartModel;
import org.pentaho.chart.plugin.IChartPlugin;
import org.pentaho.chart.plugin.api.IOutput;
import org.pentaho.chart.plugin.jfreechart.JFreeChartPlugin;

import java.io.InputStream;
import java.lang.reflect.InvocationTargetException;
import java.util.Collections;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * CWBA-1104: ofc4j is excluded from pentaho-chartbeans. Charts still draw with JFreeChart; the Open Flash Chart engine
 * left inside the chartbeans jar can no longer be made, and the start-up listener skips it instead of failing.
 */
public class ChartsWithoutOpenFlashChartTest {

  private static final String OFC_PLUGIN = "org.pentaho.chart.plugin.openflashchart.OpenFlashChartPlugin";

  @Test
  public void ofc4jIsNotOnTheClasspath() {
    try {
      Class.forName( "ofc4j.model.Chart" );
      fail( "ofc4j should be excluded" );
    } catch ( ClassNotFoundException expected ) {
      // excluded
    }
  }

  @Test
  public void aJFreeChartBarChartStillDraws() throws Exception {
    ChartBeanFactory.loadDefaultChartPlugins( Collections.singletonList( new JFreeChartPlugin() ) );
    ChartModel model = new ChartModel();
    model.setChartEngineId( JFreeChartPlugin.PLUGIN_ID );
    model.setPlot( new BarPlot() );
    Object[][] data = { { "East", "Q1", 10 }, { "East", "Q2", 12 }, { "West", "Q1", 7 }, { "West", "Q2", 9 } };

    byte[] png;
    try ( InputStream in = ChartBeanFactory.createChart( data, 1, true, 2, 0, 1, model, null, 400, 300,
      IOutput.OutputTypes.FILE_TYPE_PNG ) ) {
      png = in.readAllBytes();
    }
    assertTrue( "a PNG of some size", png.length > 1000 );
    byte[] head = new byte[ 8 ];
    System.arraycopy( png, 0, head, 0, 8 );
    assertArrayEquals( new byte[] { (byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1a, '\n' }, head );
  }

  @Test
  public void theOpenFlashChartEngineCanNoLongerBeMade() {
    InvocationTargetException made = assertThrows( InvocationTargetException.class,
      () -> Class.forName( OFC_PLUGIN ).getDeclaredConstructor().newInstance() );
    assertTrue( "the constructor fails to link: " + made.getCause(), made.getCause() instanceof NoClassDefFoundError );
    assertTrue( "on ofc4j: " + made.getCause().getMessage(), made.getCause().getMessage().contains( "ofc4j" ) );
  }

  @Test
  public void startUpSkipsAnOldOpenFlashChartEntryAndKeepsJFreeChart() {
    assertNull( "the old entry is skipped, not thrown", ChartBeansSystemListener.engine( OFC_PLUGIN ) );
    IChartPlugin jfree = ChartBeansSystemListener.engine( JFreeChartPlugin.class.getName() );
    assertNotNull( jfree );
    assertEquals( JFreeChartPlugin.PLUGIN_ID, jfree.getPluginId() );
  }

  @Test
  public void anEngineNameOtherThanJFreeChartIsDrawnWithJFreeChart() {
    assertEquals( JFreeChartPlugin.PLUGIN_ID, ChartEngines.supported( "OpenFlashChart" ) );
    assertEquals( JFreeChartPlugin.PLUGIN_ID, ChartEngines.supported( null ) );
    assertEquals( JFreeChartPlugin.PLUGIN_ID, ChartEngines.supported( " " ) );
    assertEquals( JFreeChartPlugin.PLUGIN_ID, ChartEngines.supported( JFreeChartPlugin.PLUGIN_ID ) );
  }
}
