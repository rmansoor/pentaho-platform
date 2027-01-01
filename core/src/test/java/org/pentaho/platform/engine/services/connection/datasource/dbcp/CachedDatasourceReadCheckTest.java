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

package org.pentaho.platform.engine.services.connection.datasource.dbcp;

import org.junit.Before;
import org.junit.Test;
import org.pentaho.database.model.DatabaseAccessType;
import org.pentaho.database.model.IDatabaseConnection;
import org.pentaho.platform.api.data.DBDatasourceServiceException;
import org.pentaho.platform.api.engine.ICacheManager;
import org.pentaho.platform.api.repository.datasource.IDatasourceMgmtService;
import org.pentaho.platform.engine.core.system.SimpleMapCacheManager;

import javax.sql.DataSource;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.never;

/**
 * The data source cache is shared and keyed by name: a data source cached for one user must not be handed to another
 * user who can't read the connection.
 */
public class CachedDatasourceReadCheckTest {

  private static final String HEALTHCARE = "Healthcare";
  private static final String CONTAINER_ONLY = "ContainerOnly";

  /** Who is calling (stands in for the session the repository checks). */
  private String currentUser;
  /** Connection name -> users who can read it. */
  private final Map<String, Set<String>> readers = new HashMap<>();
  private final Map<String, DataSource> jndi = new HashMap<>();
  private ICacheManager cache;
  private DataSource healthcareDs;
  private IDatasourceMgmtService mgmt;

  @Before
  public void setUp() throws Exception {
    cache = new SimpleMapCacheManager();
    healthcareDs = mock( DataSource.class );
    readers.put( HEALTHCARE, new HashSet<>( Set.of( "alice" ) ) );
    IDatabaseConnection healthcare = mock( IDatabaseConnection.class );
    when( healthcare.getName() ).thenReturn( HEALTHCARE );
    when( healthcare.getAccessType() ).thenReturn( DatabaseAccessType.NATIVE );
    mgmt = mock( IDatasourceMgmtService.class );
    // the read check: whether the caller gets the connection
    when( mgmt.isReadable( anyString() ) ).thenCallRealMethod();
    when( mgmt.getDatasourceByName( anyString() ) ).thenAnswer( inv -> {
      String name = inv.getArgument( 0 );
      Set<String> r = readers.get( name );
      // as the repository does: a connection the caller can't read is not found
      return r != null && r.contains( currentUser ) && HEALTHCARE.equals( name ) ? healthcare : null;
    } );
  }

  private NonPooledOrJndiDatasourceService service() {
    return new NonPooledOrJndiDatasourceService() {
      @Override
      public IDatasourceMgmtService getDatasourceMgmtService() {
        return mgmt;
      }

      @Override
      public ICacheManager getCacheManager() {
        return cache;
      }

      @Override
      protected DataSource getJndiDataSource( String dsName ) throws DBDatasourceServiceException {
        DataSource ds = jndi.get( dsName );
        if ( ds == null ) {
          throw new DBDatasourceServiceException( "not in JNDI: " + dsName );
        }
        return ds;
      }

      @Override
      public DataSource resolveDatabaseConnection( IDatabaseConnection databaseConnection ) {
        return healthcareDs;
      }
    };
  }

  private static void assertRefused( NonPooledOrJndiDatasourceService s, String name ) {
    try {
      DataSource ds = s.getDataSource( name );
      assertNull( "a user without read access got the data source", ds );
    } catch ( DBDatasourceServiceException expected ) {
      // refused
    }
  }

  @Test
  public void aUserWithoutReadAccessDoesNotGetADataSourceAnotherUserCached() throws Exception {
    NonPooledOrJndiDatasourceService s = service();
    currentUser = "alice";
    assertSame( healthcareDs, s.getDataSource( HEALTHCARE ) );

    currentUser = "bob";
    assertRefused( s, HEALTHCARE );

    currentUser = "alice";
    assertSame( "the cache still serves readers", healthcareDs, s.getDataSource( HEALTHCARE ) );
  }

  @Test
  public void aDataSourceCachedAtStartupIsNotHandedToAUserWithoutReadAccess() throws Exception {
    NonPooledOrJndiDatasourceService s = service();
    // the start-up listener fills the cache as the system identity
    cache.addCacheRegion( "DataSource" );
    cache.putInRegionCache( "DataSource", HEALTHCARE, healthcareDs );

    currentUser = "bob";
    assertRefused( s, HEALTHCARE );
  }

  @Test
  public void losingReadAccessTakesEffectWithoutClearingTheCache() throws Exception {
    NonPooledOrJndiDatasourceService s = service();
    currentUser = "alice";
    assertSame( healthcareDs, s.getDataSource( HEALTHCARE ) );

    readers.get( HEALTHCARE ).remove( "alice" );
    assertRefused( s, HEALTHCARE );
  }

  @Test
  public void aContainerDataSourceIsStillFoundByAnyone() throws Exception {
    DataSource container = mock( DataSource.class );
    jndi.put( CONTAINER_ONLY, container );
    NonPooledOrJndiDatasourceService s = service();
    currentUser = "alice";
    assertSame( container, s.getDataSource( CONTAINER_ONLY ) );
    currentUser = "bob";
    assertSame( container, s.getDataSource( CONTAINER_ONLY ) );
  }

  @Test
  public void aHiddenConnectionIsNotReplacedByTheCachedPool() throws Exception {
    // a container data source with the same name is what a non-reader gets, never the repository connection's pool
    DataSource container = mock( DataSource.class );
    jndi.put( HEALTHCARE, container );
    NonPooledOrJndiDatasourceService s = service();
    currentUser = "alice";
    assertSame( healthcareDs, s.getDataSource( HEALTHCARE ) );
    currentUser = "bob";
    assertSame( container, s.getDataSource( HEALTHCARE ) );
  }

  @Test
  public void aFailingReadIsARefusal() throws Exception {
    NonPooledOrJndiDatasourceService s = service();
    currentUser = "alice";
    assertSame( healthcareDs, s.getDataSource( HEALTHCARE ) );
    when( mgmt.getDatasourceByName( HEALTHCARE ) ).thenThrow( new RuntimeException( "no session" ) );
    assertRefused( s, HEALTHCARE );
  }

  @Test
  public void theJndiOnlyServiceDoesNotAskTheRepository() throws Exception {
    DataSource container = mock( DataSource.class );
    IDatasourceMgmtService unused = mock( IDatasourceMgmtService.class );
    JndiDatasourceService s = new JndiDatasourceService() {
      @Override
      public IDatasourceMgmtService getDatasourceMgmtService() {
        return unused;
      }

      @Override
      public ICacheManager getCacheManager() {
        return cache;
      }

      @Override
      protected DataSource getJndiDataSource( String dsName ) {
        return container;
      }
    };
    assertSame( container, s.getDataSource( CONTAINER_ONLY ) );
    assertSame( container, s.getDataSource( CONTAINER_ONLY ) );
    verify( unused, never() ).getDatasourceByName( anyString() );
    verify( unused, never() ).isReadable( anyString() );
  }
}
