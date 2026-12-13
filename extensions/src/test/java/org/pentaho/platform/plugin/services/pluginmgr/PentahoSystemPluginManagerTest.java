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


package org.pentaho.platform.plugin.services.pluginmgr;

import org.junit.Test;
import org.mockito.Mockito;
import org.pentaho.platform.api.engine.IPlatformPlugin;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class PentahoSystemPluginManagerTest {
  @Test
  public void testSetResourceBundleProvider() {
    IPlatformPlugin platformPlugin = Mockito.mock( IPlatformPlugin.class );
    when( platformPlugin.getResourceBundleClassName() ).thenReturn( "messages" );

    ClassLoader classLoader = Mockito.mock( ClassLoader.class );
    PentahoSystemPluginManager pluginManager = new PentahoSystemPluginManager();

    pluginManager.setResourceBundleProvider( platformPlugin, classLoader );

    verify( platformPlugin ).setResourceBundleProvider( any() );
  }

  @Test
  public void testSetResourceBundleProviderEmptyResourceBundleClassName() {
    IPlatformPlugin platformPlugin = Mockito.mock( IPlatformPlugin.class );
    when( platformPlugin.getResourceBundleClassName() ).thenReturn( "" );

    ClassLoader classLoader = Mockito.mock( ClassLoader.class );
    PentahoSystemPluginManager pluginManager = new PentahoSystemPluginManager();

    pluginManager.setResourceBundleProvider( platformPlugin, classLoader );

    verify( platformPlugin, never() ).setResourceBundleProvider( any() );
  }

  @Test
  public void testSetResourceBundleProviderNullResourceBundleClassName() {
    IPlatformPlugin platformPlugin = Mockito.mock( IPlatformPlugin.class );
    when( platformPlugin.getResourceBundleClassName() ).thenReturn( null );

    ClassLoader classLoader = Mockito.mock( ClassLoader.class );
    PentahoSystemPluginManager pluginManager = new PentahoSystemPluginManager();

    pluginManager.setResourceBundleProvider( platformPlugin, classLoader );

    verify( platformPlugin, never() ).setResourceBundleProvider( any() );
  }

  private static PlatformPlugin pluginWithType( String id, String extension, String title, int priority ) {
    PlatformPlugin plugin = new PlatformPlugin();
    plugin.setId( id );
    org.pentaho.platform.engine.core.solution.ContentInfo info = new org.pentaho.platform.engine.core.solution.ContentInfo();
    info.setExtension( extension );
    info.setTitle( title );
    info.setPriority( priority );
    plugin.addContentInfo( info );
    return plugin;
  }

  /** CWDI-218: two plugins register one type (Studio Pipelines and the PDI plugin, .ktr); the higher priority wins. */
  @Test
  public void theHighestPriorityRegistrationOfAContentTypeWinsWhateverTheOrder() {
    PentahoSystemPluginManager pluginManager = new PentahoSystemPluginManager();
    pluginManager.registerContentTypes( pluginWithType( "first-low", "cwdi218a", "Low", 0 ), null, null );
    pluginManager.registerContentTypes( pluginWithType( "then-high", "cwdi218a", "High", 10 ), null, null );
    org.junit.Assert.assertEquals( "High", pluginManager.getContentTypeInfo( "cwdi218a" ).getTitle() );

    pluginManager.registerContentTypes( pluginWithType( "first-high", "cwdi218b", "High", 10 ), null, null );
    pluginManager.registerContentTypes( pluginWithType( "then-low", "cwdi218b", "Low", 0 ), null, null );
    org.junit.Assert.assertEquals( "High", pluginManager.getContentTypeInfo( "cwdi218b" ).getTitle() );
  }
}
