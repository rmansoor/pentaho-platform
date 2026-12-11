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
package org.pentaho.platform.web.hsqldb;

import org.junit.After;
import org.junit.Test;
import org.pentaho.database.model.DatabaseConnection;
import org.pentaho.database.model.DatabaseType;
import org.pentaho.database.model.IDatabaseConnection;
import org.pentaho.platform.api.repository.datasource.IDatasourceMgmtService;
import org.pentaho.platform.plugin.services.importer.SolutionImportHandler;
import org.pentaho.platform.web.http.context.HsqldbStartupListener;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** CWBA-341: the bundled HSQLDB's port is one setting, and everything that connects to it follows. */
public class BundledHsqldbTest {

  private static final List<String> SERVED = List.of( "sampledata", "hibernate", "quartz", "jackrabbit", "healthcare", "saas" );

  @After
  public void tearDown() {
    BundledHsqldb.reset();
  }

  /** A Tomcat pool as context.xml defines it: only getUrl/setUrl matter. */
  public static class Pool {
    private String url;

    Pool( String url ) {
      this.url = url;
    }

    public String getUrl() {
      return url;
    }

    public void setUrl( String url ) {
      this.url = url;
    }
  }

  private static IDatabaseConnection connection( String name, String type, String host, String port, String db ) {
    DatabaseConnection c = new DatabaseConnection();
    c.setName( name );
    c.setDatabaseType( new DatabaseType( type, type, null, 0, null ) );
    c.setHostname( host );
    c.setDatabasePort( port );
    c.setDatabaseName( db );
    return c;
  }

  @Test
  public void changingThePortOnceMovesEverything() throws Exception {
    BundledHsqldb.configure( 9301, SERVED );

    // 1. the webapp's data sources (META-INF/context.xml, as shipped)
    Map<String, Object> pools = new LinkedHashMap<>();
    for ( String db : List.of( "hibernate", "quartz", "jackrabbit", "sampledata", "healthcare", "saas" ) ) {
      pools.put( "jdbc/" + db, new Pool( "jdbc:hsqldb:hsql://localhost:9001/" + db ) );
    }
    assertEquals( 6, HsqldbStartupListener.pointAtBundledPort( pools ).size() );
    for ( Map.Entry<String, Object> e : pools.entrySet() ) {
      assertEquals( "jdbc:hsqldb:hsql://localhost:9301/" + e.getKey().substring( 5 ), ( (Pool) e.getValue() ).getUrl() );
    }

    // 2. the samples' connections as the export manifest brings them in
    org.pentaho.platform.plugin.services.importexport.exportManifest.bindings.DatabaseConnection imported =
      new org.pentaho.platform.plugin.services.importexport.exportManifest.bindings.DatabaseConnection();
    imported.setName( "SampleData" );
    org.pentaho.platform.plugin.services.importexport.exportManifest.bindings.DatabaseType hypersonic =
      new org.pentaho.platform.plugin.services.importexport.exportManifest.bindings.DatabaseType();
    hypersonic.setName( "Hypersonic" );
    hypersonic.setShortName( "HYPERSONIC" );
    imported.setDatabaseType( hypersonic );
    imported.setHostname( "localhost" );
    imported.setDatabasePort( "9001" );
    imported.setDatabaseName( "SampleData" );
    SolutionImportHandler.followBundledHsqldbPort( imported );
    assertEquals( "9301", imported.getDatabasePort() );

    // 3. connections already in the repository, from before the change
    IDatasourceMgmtService service = mock( IDatasourceMgmtService.class );
    List<IDatabaseConnection> stored = new ArrayList<>( List.of(
      connection( "SampleData", "HYPERSONIC", "localhost", "9001", "SampleData" ),
      connection( "Healthcare", "HYPERSONIC", "127.0.0.1", "9001", "healthcare" ),
      connection( "SaaS", "HYPERSONIC", "localhost", "9301", "saas" ),
      connection( "Warehouse", "POSTGRESQL", "localhost", "9001", "sampledata" ),
      connection( "Elsewhere", "HYPERSONIC", "db.example.com", "9001", "sampledata" ),
      connection( "Private", "HYPERSONIC", "localhost", "9001", "mydb" ) ) );
    when( service.getDatasources() ).thenReturn( stored );
    assertEquals( List.of( "SampleData", "Healthcare" ), BundledHsqldbConnectionsSystemListener.follow( service ) );
    verify( service ).updateDatasourceByName( eq( "SampleData" ), any() );
    verify( service ).updateDatasourceByName( eq( "Healthcare" ), any() );
    verify( service, never() ).updateDatasourceByName( eq( "Warehouse" ), any() );
    assertEquals( "9301", stored.get( 0 ).getDatabasePort() );
    assertEquals( "9001", stored.get( 3 ).getDatabasePort() );
  }

  @Test
  public void onlyUrlsToTheBundledServerMove() {
    BundledHsqldb.configure( 9301, SERVED );
    assertEquals( "jdbc:hsqldb:hsql://localhost:9301/hibernate;ifexists=true",
      BundledHsqldb.urlFor( "jdbc:hsqldb:hsql://localhost:9001/hibernate;ifexists=true" ) );
    assertEquals( "jdbc:hsqldb:hsql://127.0.0.1:9301/quartz", BundledHsqldb.urlFor( "jdbc:hsqldb:hsql://127.0.0.1:9001/quartz" ) );
    assertNull( BundledHsqldb.urlFor( "jdbc:hsqldb:hsql://localhost:9301/hibernate" ) );
    assertNull( BundledHsqldb.urlFor( "jdbc:hsqldb:hsql://dbhost:9001/hibernate" ) );
    assertNull( BundledHsqldb.urlFor( "jdbc:hsqldb:hsql://localhost:9001/notours" ) );
    assertNull( BundledHsqldb.urlFor( "jdbc:postgresql://localhost:9001/hibernate" ) );
    assertNull( BundledHsqldb.urlFor( null ) );
  }

  @Test
  public void withoutABundledServerNothingMoves() {
    assertNull( BundledHsqldb.urlFor( "jdbc:hsqldb:hsql://localhost:9001/hibernate" ) );
    assertNull( BundledHsqldb.portFor( "HYPERSONIC", "localhost", "9001", "sampledata" ) );
  }

  @Test
  public void theDefaultPortChangesNothing() {
    BundledHsqldb.configure( 9001, SERVED );
    assertNull( BundledHsqldb.urlFor( "jdbc:hsqldb:hsql://localhost:9001/hibernate" ) );
    assertNull( BundledHsqldb.portFor( "HYPERSONIC", "localhost", "9001", "SampleData" ) );
  }
}
