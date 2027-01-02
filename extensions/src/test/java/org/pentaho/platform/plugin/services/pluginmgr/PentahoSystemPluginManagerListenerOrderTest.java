/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.plugin.services.pluginmgr;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.pentaho.platform.api.engine.IPluginManagerListener;
import org.pentaho.platform.api.engine.IPluginProvider;
import org.pentaho.platform.api.engine.IPluginResourceLoader;
import org.pentaho.test.platform.engine.core.MicroPlatform;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;

/** Plugin manager listeners are told about a reload in the order they were registered. */
public class PentahoSystemPluginManagerListenerOrderTest {

  @Rule
  public TemporaryFolder tmp = new TemporaryFolder();

  private MicroPlatform mp;

  @Before
  public void setUp() throws Exception {
    IPluginProvider provider = session -> List.of();
    mp = new MicroPlatform( tmp.newFolder( "solution" ).getAbsolutePath() );
    mp.defineInstance( IPluginProvider.class, provider );
    mp.define( IPluginResourceLoader.class, PluginResourceLoader.class );
    mp.start();
  }

  @After
  public void tearDown() {
    if ( mp != null ) {
      mp.stop();
    }
  }

  @Test
  public void listenersAreCalledInTheOrderTheyWereRegistered() {
    PentahoSystemPluginManager pm = new PentahoSystemPluginManager();
    List<Integer> called = new ArrayList<>();
    List<Integer> registered = new ArrayList<>();
    // many separate instances: an unordered set would hand them back in the order of their hash codes
    for ( int i = 0; i < 50; i++ ) {
      final int id = i;
      pm.addPluginManagerListener( new IPluginManagerListener() {
        @Override
        public void onReload() {
          called.add( id );
        }
      } );
      registered.add( id );
    }

    pm.reload();

    assertEquals( registered, called );
  }
}
