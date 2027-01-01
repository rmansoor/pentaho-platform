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

package org.pentaho.platform.plugin.action.kettle;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.pentaho.database.model.DatabaseAccessType;
import org.pentaho.database.model.IDatabaseConnection;
import org.pentaho.database.service.IDatabaseDialectService;
import org.pentaho.di.core.database.DataSourceProviderInterface.DatasourceType;
import org.pentaho.di.core.database.DatabaseMeta;
import org.pentaho.platform.api.data.DBDatasourceServiceException;
import org.pentaho.platform.api.data.IDBDatasourceService;
import org.pentaho.platform.api.data.IPooledDatasourceService;
import org.pentaho.platform.api.engine.ICacheManager;
import org.pentaho.platform.api.engine.IPentahoSession;
import org.pentaho.platform.api.repository.datasource.IDatasourceMgmtService;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.engine.core.system.SimpleMapCacheManager;
import org.pentaho.platform.engine.services.connection.datasource.dbcp.DynamicallyPooledOrJndiDatasourceService;
import org.pentaho.platform.engine.services.connection.datasource.dbcp.PooledDatasourceHelper;
import org.pentaho.platform.engine.services.connection.datasource.dbcp.PooledOrJndiDatasourceService;
import org.pentaho.platform.repository.DatabaseHelper;

import javax.sql.DataSource;
import java.lang.reflect.Field;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * A transformation run in the server may define a pooled connection with the name of a saved connection. The saved
 * connection's pool, which every report and dataset on that connection shares, stays as it is: the transformation
 * shares it only when it is the same connection and its user may read the saved one; otherwise it gets its own pool.
 */
public class TransformationPooledConnectionTest {

  private static final String HEALTHCARE = "Healthcare";
  private static final String SCRATCH = "Scratch";
  private static final String REGION = IDBDatasourceService.JDBC_DATASOURCE;

  private String currentUser;
  private ICacheManager cache;
  private IDatasourceMgmtService mgmt;
  private IDatabaseConnection saved;
  private final Map<DatabaseMeta, IDatabaseConnection> metas = new HashMap<>();
  private DynamicallyPooledOrJndiDatasourceService service;
  private MockedStatic<PentahoSystem> system;
  private MockedStatic<PooledDatasourceHelper> helper;
  private Object previousHelper;

  private static IDatabaseConnection connection( String name, String hash ) {
    IDatabaseConnection c = mock( IDatabaseConnection.class );
    when( c.getName() ).thenReturn( name );
    when( c.calculateHash() ).thenReturn( hash );
    when( c.getAccessType() ).thenReturn( DatabaseAccessType.NATIVE );
    when( c.isUsingConnectionPool() ).thenReturn( true );
    return c;
  }

  private static PoolingManagedDataSource pool( String hash ) {
    PoolingManagedDataSource p = mock( PoolingManagedDataSource.class );
    when( p.hasSameConfig( anyString() ) ).thenAnswer( inv -> hash.equals( inv.getArgument( 0 ) ) );
    when( p.getHash() ).thenReturn( hash );
    return p;
  }

  private DatabaseMeta meta( String name, String hash ) {
    DatabaseMeta m = mock( DatabaseMeta.class );
    when( m.getName() ).thenReturn( name );
    metas.put( m, connection( name, hash ) );
    return m;
  }

  @Before
  public void setUp() throws Exception {
    cache = new SimpleMapCacheManager();
    saved = connection( HEALTHCARE, "saved-settings" );
    mgmt = mock( IDatasourceMgmtService.class );
    // the read check: whether the caller gets the connection
    when( mgmt.isReadable( anyString() ) ).thenCallRealMethod();
    // as the repository does: a connection the caller can't read is not found
    when( mgmt.getDatasourceByName( anyString() ) ).thenAnswer(
      inv -> HEALTHCARE.equals( inv.getArgument( 0 ) ) && Set.of( "alice" ).contains( currentUser ) ? saved : null );

    system = Mockito.mockStatic( PentahoSystem.class );
    system.when( () -> PentahoSystem.getCacheManager( nullable( IPentahoSession.class ) ) ).thenReturn( cache );
    system.when( () -> PentahoSystem.get( eq( IDatabaseDialectService.class ) ) )
      .thenReturn( mock( IDatabaseDialectService.class ) );
    system.when( () -> PentahoSystem.get( eq( IPooledDatasourceService.class ), nullable( IPentahoSession.class ) ) )
      .thenReturn( null );

    helper = Mockito.mockStatic( PooledDatasourceHelper.class );
    helper.when( () -> PooledDatasourceHelper.setupPooledDataSource( any( IDatabaseConnection.class ), anyBoolean() ) )
      .thenAnswer( inv -> {
        IDatabaseConnection c = inv.getArgument( 0 );
        PoolingManagedDataSource p = pool( c.calculateHash() );
        if ( (Boolean) inv.getArgument( 1 ) ) {
          cache.putInRegionCache( REGION, c.getName(), p );
        }
        return p;
      } );
    helper.when( () -> PooledDatasourceHelper.setupPooledDataSource( any( IDatabaseConnection.class ) ) )
      .thenAnswer( inv -> PooledDatasourceHelper.setupPooledDataSource( inv.getArgument( 0 ), true ) );
    helper.when( () -> PooledDatasourceHelper.getJndiDataSource( anyString() ) ).thenThrow(
      new DBDatasourceServiceException( "not in JNDI" ) );

    PooledOrJndiDatasourceService pooled = new PooledOrJndiDatasourceService() {
      @Override
      public IDatasourceMgmtService getDatasourceMgmtService() {
        return mgmt;
      }

      @Override
      public ICacheManager getCacheManager() {
        return cache;
      }
    };
    service = new DynamicallyPooledOrJndiDatasourceService() {
      @Override
      public IDatasourceMgmtService getDatasourceMgmtService() {
        return mgmt;
      }

      @Override
      public ICacheManager getCacheManager() {
        return cache;
      }
    };
    service.setPooledDatasourceService( pooled );
    system.when( () -> PentahoSystem.get( eq( IDBDatasourceService.class ), nullable( IPentahoSession.class ) ) )
      .thenReturn( service );

    DatabaseHelper dbHelper = mock( DatabaseHelper.class );
    when( dbHelper.databaseMetaToDatabaseConnection( any( DatabaseMeta.class ) ) )
      .thenAnswer( inv -> metas.get( inv.getArgument( 0 ) ) );
    Field f = PlatformKettleDataSourceProvider.class.getDeclaredField( "dbHelper" );
    f.setAccessible( true );
    previousHelper = f.get( null );
    f.set( null, dbHelper );
  }

  @After
  public void tearDown() throws Exception {
    TransformationConnectionPools.clear( HEALTHCARE );
    TransformationConnectionPools.clear( SCRATCH );
    Field f = PlatformKettleDataSourceProvider.class.getDeclaredField( "dbHelper" );
    f.setAccessible( true );
    f.set( null, previousHelper );
    helper.close();
    system.close();
  }

  private DataSource fromTransformation( DatabaseMeta meta ) throws Exception {
    return PlatformKettleDataSourceProvider.instance.getPooledDataSourceFromMeta( meta, DatasourceType.POOLED );
  }

  /** The saved connection's pool, as a reader (alice) gets it; it is cached from here on. */
  private DataSource savedPool() throws Exception {
    String before = currentUser;
    currentUser = "alice";
    try {
      DataSource p = service.getDataSource( HEALTHCARE );
      assertNotNull( p );
      return p;
    } finally {
      currentUser = before;
    }
  }

  @Test
  public void aTransformationConnectionWithOtherSettingsDoesNotReplaceTheSavedPool() throws Exception {
    DataSource shared = savedPool();

    currentUser = "bob";
    DataSource own = fromTransformation( meta( HEALTHCARE, "other-settings" ) );
    assertNotNull( own );
    assertNotSame( shared, own );

    assertSame( "the saved connection's readers still get its pool", shared, savedPool() );
    verify( (PoolingManagedDataSource) shared, never() ).expire();
  }

  @Test
  public void theSameConnectionSharesTheSavedPoolWithAReader() throws Exception {
    DataSource shared = savedPool();
    currentUser = "alice";
    assertSame( shared, fromTransformation( meta( HEALTHCARE, "saved-settings" ) ) );
  }

  @Test
  public void aCallerWhoCannotReadTheSavedConnectionDoesNotGetItsPool() throws Exception {
    DataSource shared = savedPool();
    currentUser = "bob";
    DataSource own = fromTransformation( meta( HEALTHCARE, "saved-settings" ) );
    assertNotSame( shared, own );
    assertSame( shared, savedPool() );
  }

  @Test
  public void aTransformationPoolIsReusedNotRebuilt() throws Exception {
    currentUser = "bob";
    DatabaseMeta m = meta( SCRATCH, "scratch-settings" );
    DataSource first = fromTransformation( m );
    assertSame( first, fromTransformation( m ) );
  }

  @Test
  public void aTransformationPoolIsNotCachedUnderItsName() throws Exception {
    currentUser = "bob";
    DataSource own = fromTransformation( meta( SCRATCH, "scratch-settings" ) );
    assertNotNull( own );
    assertNull( "the shared cache holds only saved connections' pools", cache.getFromRegionCache( REGION, SCRATCH ) );
    currentUser = "alice";
    try {
      DataSource byName = service.getDataSource( SCRATCH );
      if ( byName == own ) {
        fail( "a transformation's pool was found by its name" );
      }
    } catch ( DBDatasourceServiceException expected ) {
      // no saved connection or container data source of that name
    }
  }
}
