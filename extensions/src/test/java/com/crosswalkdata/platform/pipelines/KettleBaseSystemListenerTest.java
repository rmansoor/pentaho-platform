/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.pipelines;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.pentaho.di.core.database.DataSourceProviderFactory;
import org.pentaho.database.service.DatabaseDialectService;
import org.pentaho.database.service.IDatabaseDialectService;
import org.pentaho.platform.api.engine.IApplicationContext;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.plugin.action.kettle.PlatformKettleDataSourceProvider;

/**
 * CWBA-885: Kettle's base layer starts in the web application without the engine: DI_HOME defaults to
 * system/pipelines, the data source provider is hooked up, and the client environment (database types, password
 * encoders) is initialised. It never stops the server.
 */
public class KettleBaseSystemListenerTest {

  private String diHome;

  @Before
  public void saveDiHome() {
    diHome = System.getProperty( "DI_HOME" );
  }

  @After
  public void restoreDiHome() {
    if ( diHome == null ) {
      System.clearProperty( "DI_HOME" );
    } else {
      System.setProperty( "DI_HOME", diHome );
    }
  }

  @Test
  public void diHomeDefaultsToSystemPipelinesAndAValueThatIsSetStays() {
    IApplicationContext context = mock( IApplicationContext.class );
    when( context.getSolutionPath( nullable( String.class ) ) ).thenAnswer( i -> "/solutions/" + i.getArgument( 0 ) );
    try ( MockedStatic<PentahoSystem> system = Mockito.mockStatic( PentahoSystem.class ) ) {
      system.when( PentahoSystem::getApplicationContext ).thenReturn( context );
      KettleBaseSystemListener listener = new KettleBaseSystemListener();
      listener.setUsePlatformLogFile( false );

      System.setProperty( "DI_HOME", "" );
      assertTrue( listener.startup( null ) );
      assertEquals( "/solutions/system" + java.io.File.separator + "pipelines", System.getProperty( "DI_HOME" ) );

      System.setProperty( "DI_HOME", "/custom" );
      assertTrue( listener.startup( null ) );
      assertEquals( "/custom", System.getProperty( "DI_HOME" ) );
    }
  }

  /**
   * The password encoder plugin file is in the war's WEB-INF/classes, not on this class path, so the client environment
   * can't start here: that is logged and the server still starts. The data source provider is hooked up before it.
   * (The real start is checked on a server: a data-access connection test.)
   */
  @Test
  public void theDataSourceProviderIsHookedUpAndAFailingStartNeverStopsTheServer() {
    IApplicationContext context = mock( IApplicationContext.class );
    when( context.getSolutionPath( nullable( String.class ) ) ).thenReturn( "/solutions/system/pipelines" );
    try ( MockedStatic<PentahoSystem> system = Mockito.mockStatic( PentahoSystem.class ) ) {
      system.when( PentahoSystem::getApplicationContext ).thenReturn( context );
      // the provider's constructor asks for the database dialect service
      system.when( () -> PentahoSystem.get( IDatabaseDialectService.class ) ).thenReturn( mock( DatabaseDialectService.class ) );
      KettleBaseSystemListener listener = new KettleBaseSystemListener();
      listener.setUsePlatformLogFile( false );
      assertTrue( listener.startup( null ) );
      assertTrue( DataSourceProviderFactory.getDataSourceProviderInterface() instanceof PlatformKettleDataSourceProvider );
    }
  }
}
