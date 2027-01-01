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

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.pentaho.platform.api.data.DBDatasourceServiceException;
import org.pentaho.platform.api.engine.ICacheManager;
import org.pentaho.platform.api.engine.IPentahoSession;
import org.pentaho.platform.api.repository.datasource.IDatasourceMgmtService;
import org.pentaho.platform.engine.core.system.PentahoSessionHolder;
import org.pentaho.platform.engine.core.system.SimpleMapCacheManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import javax.sql.DataSource;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The server's own databases (the {@code system-datasources} setting) are not resolvable by name from content: only
 * the platform itself and the roles in {@code system-datasources-roles} get them.
 */
public class ServerDatabaseNamesTest {

  private final Map<String, DataSource> jndi = new HashMap<>();
  private ICacheManager cache;
  private DataSource hibernate;
  private DataSource quartz;
  private DataSource jackrabbit;
  private DataSource sales;
  private IDatasourceMgmtService mgmt;

  @Before
  public void setUp() throws Exception {
    cache = new SimpleMapCacheManager();
    hibernate = mock( DataSource.class );
    quartz = mock( DataSource.class );
    jackrabbit = mock( DataSource.class );
    sales = mock( DataSource.class );
    jndi.put( "Hibernate", hibernate );
    jndi.put( "Quartz", quartz );
    jndi.put( "jackrabbit", jackrabbit );
    jndi.put( "java:comp/env/jdbc/Hibernate", hibernate );
    jndi.put( "jdbc/Quartz", quartz );
    jndi.put( "Sales", sales );
    mgmt = mock( IDatasourceMgmtService.class );
    // the read check: whether the caller gets the connection
    when( mgmt.isReadable( anyString() ) ).thenCallRealMethod();
    when( mgmt.getDatasourceByName( anyString() ) ).thenReturn( null );
  }

  @After
  public void tearDown() {
    PentahoSessionHolder.removeSession();
    SecurityContextHolder.clearContext();
  }

  private void signIn( String user, String... roles ) {
    IPentahoSession session = mock( IPentahoSession.class );
    when( session.getName() ).thenReturn( user );
    when( session.isAuthenticated() ).thenReturn( true );
    PentahoSessionHolder.setSession( session );
    List<SimpleGrantedAuthority> authorities = new java.util.ArrayList<>();
    for ( String r : roles ) {
      authorities.add( new SimpleGrantedAuthority( r ) );
    }
    SecurityContextHolder.getContext().setAuthentication(
      new UsernamePasswordAuthenticationToken( user, "", authorities ) );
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
    };
  }

  private JndiDatasourceService jndiService() {
    return new JndiDatasourceService() {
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
    };
  }

  private static void assertRefused( BaseDatasourceService s, String name ) {
    try {
      DataSource ds = s.getDataSource( name );
      if ( ds != null ) {
        fail( "a user got the server database " + name );
      }
    } catch ( DBDatasourceServiceException expected ) {
      // refused
    }
  }

  @Test
  public void aUserDoesNotGetTheServerDatabasesByName() {
    signIn( "bob", "Authenticated", "Power User" );
    NonPooledOrJndiDatasourceService s = service();
    for ( String name : List.of( "Hibernate", "Quartz", "jackrabbit", "java:comp/env/jdbc/Hibernate", "jdbc/Quartz",
      "HIBERNATE", " Hibernate " ) ) {
      assertRefused( s, name );
    }
  }

  @Test
  public void aUserDoesNotGetAServerDatabaseTheSystemCached() throws Exception {
    NonPooledOrJndiDatasourceService s = service();
    // the platform (no user) looks it up first, which caches it under its name
    assertSame( hibernate, s.getDataSource( "Hibernate" ) );

    signIn( "bob", "Authenticated" );
    assertRefused( s, "Hibernate" );
  }

  @Test
  public void theJndiOnlyServiceRefusesThemToo() {
    signIn( "bob", "Authenticated" );
    assertRefused( jndiService(), "Hibernate" );
    assertRefused( jndiService(), "jackrabbit" );
  }

  @Test
  public void thePlatformItselfStillGetsThem() throws Exception {
    // start-up listeners, the audit log, Hibernate and Quartz set-up: no user on the thread
    NonPooledOrJndiDatasourceService s = service();
    assertSame( hibernate, s.getDataSource( "Hibernate" ) );
    assertSame( quartz, s.getDataSource( "Quartz" ) );
    assertSame( jackrabbit, jndiService().getDataSource( "jackrabbit" ) );
  }

  @Test
  public void anAdministratorStillGetsThem() throws Exception {
    signIn( "admin", "Authenticated", "Administrator" );
    assertSame( hibernate, service().getDataSource( "Hibernate" ) );
  }

  @Test
  public void otherContainerDataSourcesAreUnchanged() throws Exception {
    signIn( "bob", "Authenticated" );
    assertSame( sales, service().getDataSource( "Sales" ) );
    assertSame( sales, jndiService().getDataSource( "Sales" ) );
  }

  @Test
  public void namesAreComparedWithoutPrefixOrCase() {
    assertTrue( BaseDatasourceService.isServerDatabase( "java:comp/env/jdbc/HIBERNATE",
      List.of( "Hibernate" ) ) );
    assertTrue( BaseDatasourceService.isServerDatabase( "java:/comp/env/jdbc/quartz", List.of( "Quartz" ) ) );
    assertTrue( BaseDatasourceService.isServerDatabase( "java:jackrabbit", List.of( "jackrabbit" ) ) );
    assertFalse( BaseDatasourceService.isServerDatabase( "HibernateReports", List.of( "Hibernate" ) ) );
    assertFalse( BaseDatasourceService.isServerDatabase( null, List.of( "Hibernate" ) ) );
    assertNotNull( BaseDatasourceService.serverDatabaseNames() );
  }
}
