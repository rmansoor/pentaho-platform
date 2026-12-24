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

package org.pentaho.platform.plugin.services.pluginmgr;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.pentaho.platform.api.engine.IPlatformPlugin;
import org.pentaho.platform.api.engine.IPluginManager;
import org.pentaho.platform.api.engine.IPluginProvider;
import org.pentaho.platform.api.engine.IPluginResourceLoader;
import org.pentaho.platform.plugin.services.pluginmgr.manager.LoadedPlugins;
import org.pentaho.test.platform.engine.core.MicroPlatform;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** CWBA-838: a plugin whose registration fails half way is not counted as loaded. */
public class PentahoSystemPluginManagerFailedPluginsTest {

  @Rule
  public TemporaryFolder tmp = new TemporaryFolder();

  private MicroPlatform mp;
  private final List<IPlatformPlugin> provided = new ArrayList<>();

  @Before
  public void setUp() throws Exception {
    File solution = tmp.newFolder( "solution" );
    new File( solution, "system/good" ).mkdirs();
    new File( solution, "system/bad-listener" ).mkdirs();
    // no folder for "no-folder": its class loader can't be made, after its plugin object was registered
    IPluginProvider provider = session -> provided;
    mp = new MicroPlatform( solution.getAbsolutePath() );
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

  private static PlatformPlugin plugin( String id ) {
    PlatformPlugin p = new PlatformPlugin();
    p.setId( id );
    p.setSourceDescription( id );
    return p;
  }

  @Test
  public void pluginsWhoseRegistrationFailsAreKeptApartFromTheLoadedOnes() {
    provided.add( plugin( "good" ) );
    PlatformPlugin badListener = plugin( "bad-listener" );
    badListener.addLifecycleListenerClassname( "org.example.cwba838.DoesNotExist" );
    provided.add( badListener );
    provided.add( plugin( "no-folder" ) );

    PentahoSystemPluginManager pm = new PentahoSystemPluginManager();
    pm.reload();

    assertEquals( Set.of( "bad-listener", "no-folder" ), pm.getFailedPlugins() );
    // the platform's own list still names them, which is why the Plugin Manager can't rely on it
    assertTrue( pm.getRegisteredPlugins().containsAll( List.of( "good", "bad-listener" ) ) );
    assertEquals( List.of( "good" ), LoadedPlugins.of( pm ) );

    // the next reload starts afresh
    provided.clear();
    provided.add( plugin( "good" ) );
    pm.reload();
    assertEquals( Set.of(), pm.getFailedPlugins() );
    assertEquals( List.of( "good" ), LoadedPlugins.of( pm ) );
  }

  @Test
  public void anotherPluginManagerIsTakenAtItsWord() {
    IPluginManager other = mock( IPluginManager.class );
    when( other.getRegisteredPlugins() ).thenReturn( List.of( "a", "b" ) );
    assertEquals( List.of( "a", "b" ), LoadedPlugins.of( other ) );
    assertEquals( List.of(), LoadedPlugins.of( null ) );
  }
}
