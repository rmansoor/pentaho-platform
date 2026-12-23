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


package org.pentaho.platform.plugin.services.connectors;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.Properties;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.pentaho.database.model.DatabaseAccessType;
import org.pentaho.database.model.DatabaseConnection;
import org.pentaho.database.service.DatabaseDialectService;
import org.pentaho.database.util.DatabaseTypeHelper;
import org.pentaho.helix.connector.spi.ConnectorException;
import org.pentaho.helix.plugins.connector.runtime.ConnectionResolver;
import org.pentaho.helix.plugins.connector.runtime.ConnectorHost;
import org.pentaho.platform.api.engine.IPentahoSession;
import org.pentaho.platform.api.repository.datasource.DatasourceMgmtServiceException;
import org.pentaho.platform.api.repository.datasource.IDatasourceMgmtService;
import org.pentaho.platform.engine.core.system.PentahoSessionHolder;
import org.pentaho.platform.engine.core.system.StandaloneSession;
import org.pentaho.platform.engine.core.system.SystemSessions;

/**
 * CWBA-624b: the server hands Kettle its connectors and resolves a saved connection by name for the session's user, the
 * way its own pools open it.
 */
public class ServerConnectionResolverTest {

  @Rule
  public TemporaryFolder tmp = new TemporaryFolder();

  private DatabaseDialectService dialects;
  private IPentahoSession session;
  private IDatasourceMgmtService saved;
  private ServerConnectionResolver resolver;

  @Before
  public void setUp() throws Exception {
    Path system = tmp.newFolder( "system" ).toPath();
    Path folder = Files.createDirectories( system.resolve( "connector-h2/connectors/h2" ) );
    Files.writeString( folder.resolve( "connector.json" ), """
      {"descriptorVersion":1,"id":"h2","name":"H2 (test connector)","category":"database","kind":"jdbc",
       "jdbc":{"driverClass":"org.h2.Driver","urlTemplate":"jdbc:h2:mem:{database}","urlPrefixes":["jdbc:h2:mem:"],
               "validationQuery":"SELECT 1"},
       "properties":[{"name":"database","label":"Database","type":"string","required":true},
                     {"name":"user","label":"User","type":"string"},
                     {"name":"password","label":"Password","type":"string","secret":true}],
       "capabilities":["read","write","test"]}
      """ );
    Path h2 = Paths.get( org.h2.Driver.class.getProtectionDomain().getCodeSource().getLocation().toURI() );
    Files.createDirectories( folder.resolve( "lib" ) );
    Files.copy( h2, folder.resolve( "lib/h2.jar" ) );
    assertNotNull( Connectors.start( system ) );
    dialects = new DatabaseDialectService( true );
    session = mock( IPentahoSession.class );
    when( session.getName() ).thenReturn( "ann" );
    saved = mock( IDatasourceMgmtService.class );
    resolver = new ServerConnectionResolver( () -> session, SystemSessions::isSystem, s -> saved, s -> dialects );
  }

  @After
  public void tearDown() {
    Connectors.stop();
  }

  private DatabaseConnection connection( String name, String type, String database ) {
    DatabaseConnection c = new DatabaseConnection();
    c.setId( name );
    c.setName( name );
    c.setAccessType( DatabaseAccessType.NATIVE );
    c.setDatabaseType( new DatabaseTypeHelper( dialects.getDatabaseTypes() ).getDatabaseTypeByShortName( type ) );
    c.setDatabaseName( database );
    c.setUsername( "sa" );
    c.setPassword( "" );
    return c;
  }

  @Test
  public void theServerHandsKettleItsConnectorsAndResolverUntilItStops() {
    assertSame( Connectors.registry().orElseThrow(), ConnectorHost.registry().orElseThrow() );
    assertTrue( ConnectorHost.resolver().orElseThrow() instanceof ServerConnectionResolver );
    Connectors.stop();
    assertTrue( ConnectorHost.registry().isEmpty() );
    assertTrue( ConnectorHost.resolver().isEmpty() );
  }

  @Test
  public void aSavedConnectionResolvesAsThePoolsOpenIt() throws Exception {
    when( saved.getDatasourceByName( "warehouse" ) ).thenReturn( connection( "warehouse", "CONNECTOR_H2", "wh" ) );
    ConnectionResolver.Resolved r = resolver.resolve( "h2", "warehouse" ).orElseThrow();
    assertTrue( r.url(), r.url().startsWith( "jdbc:h2:mem:wh" ) );
    assertEquals( "sa", r.properties().get( "user" ) );
    assertFalse( "values are never printed", r.toString().contains( "wh" ) );
    Properties p = new Properties();
    p.putAll( r.properties() );
    try ( Connection con = Connectors.registry().orElseThrow().connector( "h2" ).orElseThrow().connect( r.url(), p );
          Statement s = con.createStatement(); ResultSet rs = s.executeQuery( "SELECT 42" ) ) {
      assertTrue( rs.next() );
      assertEquals( 42, rs.getInt( 1 ) );
    }
  }

  @Test
  public void nothingResolvesWithoutASessionOrAConnectionOfThatConnector() throws Exception {
    when( saved.getDatasourceByName( "other" ) ).thenReturn( connection( "other", "H2", "x" ) );
    when( saved.getDatasourceByName( "hidden" ) ).thenThrow( new DatasourceMgmtServiceException( "no access" ) );
    assertTrue( resolver.resolve( "h2", "missing" ).isEmpty() );
    assertTrue( "another type", resolver.resolve( "h2", "other" ).isEmpty() );
    assertTrue( "not readable by the user", resolver.resolve( "h2", "hidden" ).isEmpty() );
    assertTrue( resolver.resolve( "h2", " " ).isEmpty() );
    assertTrue( new ServerConnectionResolver( () -> null, SystemSessions::isSystem, s -> saved, s -> dialects ).resolve( "h2", "x" ).isEmpty() );
  }

  @Test
  public void aConnectionWhoseConnectorIsGoneSaysSo() throws Exception {
    when( saved.getDatasourceByName( "warehouse" ) ).thenReturn( connection( "warehouse", "CONNECTOR_H2", "wh" ) );
    ServerConnectionResolver noDialect = new ServerConnectionResolver( () -> session, SystemSessions::isSystem, s -> saved, s -> null );
    ConnectorException e = assertThrows( ConnectorException.class, () -> noDialect.resolve( "h2", "warehouse" ) );
    assertEquals( "its connector h2 isn't loaded on the server", e.getMessage() );
  }

  @Test
  public void aSystemSessionIsRefusedNeverResolvedWithTheSystemsRights() throws Exception {
    when( saved.getDatasourceByName( "warehouse" ) ).thenReturn( connection( "warehouse", "CONNECTOR_H2", "wh" ) );
    // CWBA-789: the mark decides, whatever the name: the system runs as "admin", and so does the administrator
    for ( String name : new String[] { "admin", "ann", "pentahoRepoAdmin" } ) {
      IPentahoSession system = SystemSessions.mark( new StandaloneSession( name ) );
      ServerConnectionResolver asSystem = new ServerConnectionResolver( () -> system, SystemSessions::isSystem,
        s -> saved, s -> dialects );
      ConnectorException e = assertThrows( name, ConnectorException.class, () -> asSystem.resolve( "h2", "warehouse" ) );
      assertEquals( ConnectorException.Reason.AUTH, e.reason() );
    }
    // the owner's session resolves
    assertTrue( resolver.resolve( "h2", "warehouse" ).isPresent() );
  }

  /** CWBA-789: the administrator's own runs (schedules, "Run", workers' grants) resolve like anyone else's. */
  @Test
  public void theAdministratorsOwnSessionResolves() throws Exception {
    when( saved.getDatasourceByName( "warehouse" ) ).thenReturn( connection( "warehouse", "CONNECTOR_H2", "wh" ) );
    IPentahoSession admin = new StandaloneSession( "admin" );
    admin.setAttribute( SystemSessions.ATTRIBUTE, "the platform's system session" );
    ServerConnectionResolver asAdmin = new ServerConnectionResolver( () -> admin, SystemSessions::isSystem, s -> saved,
      s -> dialects );
    assertTrue( "a look-alike value is no mark", asAdmin.resolve( "h2", "warehouse" ).isPresent() );
  }

  /** The default resolver reads the mark, not singleTenantAdminUserName. */
  @Test
  public void theDefaultResolverTellsTheSystemByItsMark() throws Exception {
    IPentahoSession before = PentahoSessionHolder.getSession();
    try {
      PentahoSessionHolder.setSession( SystemSessions.mark( new StandaloneSession( "anyone" ) ) );
      assertThrows( ConnectorException.class, () -> new ServerConnectionResolver().resolve( "h2", "warehouse" ) );
    } finally {
      PentahoSessionHolder.setSession( before );
    }
  }

  /** CWBA-624c/d: "Usable by workers" off keeps a connection's details on the server, never in the PDI designer. */
  @Test
  public void aServerOnlyConnectionNeverLeavesTheServer() throws Exception {
    DatabaseConnection kept = connection( "vault", "CONNECTOR_H2", "vault" );
    kept.getAttributes().put( ServerConnectionResolver.USABLE_BY_WORKERS, "N" );
    DatabaseConnection usable = connection( "sales", "CONNECTOR_H2", "sales" );
    when( saved.getDatasourceByName( "vault" ) ).thenReturn( kept );
    when( saved.getDatasourceByName( "sales" ) ).thenReturn( usable );
    ServerConnectionResolver outside = new ServerConnectionResolver( () -> session, SystemSessions::isSystem, s -> saved,
      s -> dialects ).outsideServer();
    assertThrows( ServerConnectionResolver.ServerOnlyException.class, () -> outside.resolve( "h2", "vault" ) );
    assertTrue( "on by default", outside.resolve( "h2", "sales" ).isPresent() );
    // Kettle inside the server still uses it
    assertTrue( resolver.resolve( "h2", "vault" ).isPresent() );
  }
}
