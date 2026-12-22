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
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import javax.sql.DataSource;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.pentaho.database.DatabaseDialectException;
import org.pentaho.database.IDatabaseDialect;
import org.pentaho.database.model.DatabaseAccessType;
import org.pentaho.database.model.DatabaseConnection;
import org.pentaho.database.model.IDatabaseType;
import org.pentaho.database.service.DatabaseDialectService;
import org.pentaho.database.service.IDatabaseDialectService;
import org.pentaho.database.util.DatabaseTypeHelper;
import org.pentaho.platform.api.data.IDBDatasourceService;
import org.pentaho.platform.engine.security.secrets.ServerSecrets;
import org.pentaho.platform.engine.services.connection.datasource.dbcp.ConnectorSecrets;
import org.pentaho.platform.engine.services.connection.datasource.dbcp.IConnectorDialect;
import org.pentaho.platform.engine.services.connection.datasource.dbcp.PooledDatasourceHelper;
import org.pentaho.test.platform.engine.core.MicroPlatform;

/**
 * CWBA-619: a connector plugin's connection type is in the platform's type list, and pools and data sources of that
 * type get connections from the connector's own driver, loaded in its own class loader (an H2 test connector; H2 is
 * also on the test class path, which shows that the connector's copy is the one used). CWBA-620: their secrets are
 * stored encrypted with the server's key and decrypted only to connect.
 */
public class ConnectorPoolsTest {

  @Rule
  public TemporaryFolder tmp = new TemporaryFolder();

  private MicroPlatform mp;
  private DatabaseDialectService dialects;
  private java.sql.Driver classPathH2;
  private Path system;

  @Before
  public void setUp() throws Exception {
    system = tmp.newFolder( "system" ).toPath();
    Path folder = Files.createDirectories( system.resolve( "connector-h2/connectors/h2" ) );
    Files.writeString( folder.resolve( "connector.json" ), """
      {"descriptorVersion":1,"id":"h2","name":"H2 (test connector)","category":"database","kind":"jdbc",
       "jdbc":{"driverClass":"org.h2.Driver","urlTemplate":"jdbc:h2:mem:{database}","urlPrefixes":["jdbc:h2:mem:"],
               "validationQuery":"SELECT 1"},
       "properties":[{"name":"database","label":"Database","type":"string","required":true},
                     {"name":"user","label":"User","type":"string"},
                     {"name":"password","label":"Password","type":"string","secret":true},
                     {"name":"token","label":"Token","type":"string","secret":true},
                     {"name":"ignorecase","label":"Ignore case","type":"string","default":"false"}],
       "capabilities":["read","write","test"]}
      """ );
    Path h2 = Paths.get( org.h2.Driver.class.getProtectionDomain().getCodeSource().getLocation().toURI() );
    Files.createDirectories( folder.resolve( "lib" ) );
    Files.copy( h2, folder.resolve( "lib/h2.jar" ) );
    // the class path's H2 registers with DriverManager first, so only a pool that asks the connector itself gets the
    // connector's driver
    classPathH2 = new org.h2.Driver();
    java.sql.DriverManager.registerDriver( classPathH2 );
    assertNotNull( Connectors.start( system ) );
    System.setProperty( ServerSecrets.KEY_FILE_PROPERTY, tmp.getRoot().toPath().resolve( "secrets.key" ).toString() );

    dialects = new DatabaseDialectService( true );
    mp = new MicroPlatform( "src/test/resources/solution" );
    mp.defineInstance( IDatabaseDialectService.class, dialects );
    mp.start();
  }

  @After
  public void tearDown() throws Exception {
    System.clearProperty( ServerSecrets.KEY_FILE_PROPERTY );
    Connectors.stop();
    java.sql.DriverManager.deregisterDriver( classPathH2 );
    if ( mp != null ) {
      mp.stop();
    }
  }

  private DatabaseConnection connection( String database ) {
    IDatabaseType type = new DatabaseTypeHelper( dialects.getDatabaseTypes() ).getDatabaseTypeByShortName( "CONNECTOR_H2" );
    assertNotNull( "the connector's type is in the platform's list", type );
    DatabaseConnection c = new DatabaseConnection();
    c.setId( "h2-test" );
    c.setName( "h2-test" );
    c.setAccessType( DatabaseAccessType.NATIVE );
    c.setDatabaseType( type );
    c.setDatabaseName( database );
    c.setUsername( "sa" );
    c.setPassword( "" );
    // the pool's settings (a test platform has no system settings for the defaults)
    Map<String, String> pool = new HashMap<>();
    pool.put( IDBDatasourceService.MAX_IDLE_KEY, "2" );
    pool.put( IDBDatasourceService.MIN_IDLE_KEY, "0" );
    pool.put( IDBDatasourceService.MAX_ACTIVE_KEY, "4" );
    pool.put( IDBDatasourceService.MAX_WAIT_KEY, "5000" );
    pool.put( IDBDatasourceService.TEST_WHILE_IDLE, "false" );
    pool.put( IDBDatasourceService.TEST_ON_BORROW, "true" );
    pool.put( IDBDatasourceService.TEST_ON_RETURN, "false" );
    pool.put( IDBDatasourceService.QUERY_KEY, "SELECT 1" );
    c.setConnectionPoolingProperties( pool );
    c.setAttributes( new HashMap<>( pool ) );
    return c;
  }

  /**
   * The connection is H2's, but not from the H2 on the test class path: it came from the connector's copy, whose
   * driver the registry loaded on first use.
   */
  private static void assertConnectorsDriver( Connection con ) throws Exception {
    assertEquals( "H2", con.getMetaData().getDatabaseProductName() );
    assertFalse( "not the class path's H2", con.isWrapperFor( org.h2.jdbc.JdbcConnection.class ) );
    java.sql.Driver shim = Connectors.registry().orElseThrow().connector( "h2" ).orElseThrow().driver().orElseThrow();
    assertEquals( "the connector's driver was loaded and used", 2, shim.getMajorVersion() );
  }

  @Test
  public void theTypeListHasOneTypePerConnector() {
    List<IDatabaseType> types = dialects.getDatabaseTypes();
    IDatabaseType type = types.stream().filter( t -> "CONNECTOR_H2".equals( t.getShortName() ) ).findFirst()
      .orElseThrow();
    assertEquals( "H2 (test connector)", type.getName() );
    assertEquals( List.of( DatabaseAccessType.NATIVE ), type.getSupportedAccessTypes() );
    IDatabaseDialect d = dialects.getDialect( type );
    assertTrue( d instanceof IConnectorDialect );
    assertEquals( "org.h2.Driver", d.getNativeDriver() );
  }

  @Test
  public void aPoolUsesTheConnectorsOwnDriver() throws Exception {
    DataSource ds = PooledDatasourceHelper.setupPooledDataSource( connection( "pooltest" ), false );
    try ( Connection con = ds.getConnection(); Statement s = con.createStatement() ) {
      assertConnectorsDriver( con );
      s.execute( "create table t(id int)" );
      s.execute( "insert into t values (1), (2), (3)" );
      try ( ResultSet rs = s.executeQuery( "select count(*) from t" ) ) {
        assertTrue( rs.next() );
        assertEquals( 3, rs.getInt( 1 ) );
      }
    }
  }

  @Test
  public void aPlainDataSourceUsesTheConnectorsOwnDriver() throws Exception {
    DataSource ds = PooledDatasourceHelper.convert( connection( "plaintest" ) );
    try ( Connection con = ds.getConnection(); Statement s = con.createStatement();
          ResultSet rs = s.executeQuery( "select 42" ) ) {
      assertConnectorsDriver( con );
      assertTrue( rs.next() );
      assertEquals( 42, rs.getInt( 1 ) );
    }
  }

  @Test
  public void settingsCannotAddOptionsToTheUrl() {
    IDatabaseDialect d = dialects.getDialect( connection( "x" ).getDatabaseType() );
    for ( String bad : List.of( "x;INIT=RUNSCRIPT FROM 'http://h/x.sql'", "x?a=b", "x/../y", "x y", "x;MODE=MySQL",
      "x'", "{x}" ) ) {
      DatabaseDialectException e = assertThrows( DatabaseDialectException.class, () -> d.getURL( connection( bad ) ) );
      assertTrue( e.getMessage().contains( "Database" ) );
    }
    assertThrows( DatabaseDialectException.class, () -> d.getURL( connection( "" ) ) );
    assertThrows( Exception.class, () -> PooledDatasourceHelper.convert( connection( "x;INIT=X" ) ) );
  }

  @Test
  public void extraOptionsNeverReachTheUrl() throws Exception {
    DatabaseConnection c = connection( "opts" );
    Map<String, String> extra = new HashMap<>();
    extra.put( "H2.INIT", "RUNSCRIPT FROM 'x'" );
    c.setExtraOptions( extra );
    assertEquals( "jdbc:h2:mem:opts", dialects.getDialect( c.getDatabaseType() ).getURLWithExtraOptions( c ) );
  }

  /** CWBA-632: a turned-off plugin's connections fail with a message that says why, and never use another driver. */
  @Test
  public void whenThePluginIsTurnedOffItsConnectionsSaySo() throws Exception {
    DatabaseConnection c = connection( "off" );
    Files.writeString( system.resolve( "connector-h2" ).resolve(
      org.pentaho.platform.plugin.services.pluginmgr.manager.PluginToggles.MARKER ), "off" );
    Connectors.start( system );
    assertTrue( Connectors.registry().orElseThrow().connectors().isEmpty() );
    assertNull( dialects.getDialect( c.getDatabaseType() ) );

    Exception plain = assertThrows( Exception.class, () -> PooledDatasourceHelper.convert( c ) );
    assertTrue( plain.getMessage(), plain.getMessage().contains( "uses the connector h2, which isn't loaded" ) );
    Exception pool = assertThrows( Exception.class, () -> PooledDatasourceHelper.setupPooledDataSource( c, false ) );
    assertTrue( pool.getMessage(), pool.getMessage().contains( "Administration > Plugins" ) );
  }

  @Test
  public void whenTheConnectorIsGoneItsConnectionsFailClosed() throws Exception {
    DatabaseConnection c = connection( "gone" );
    IDatabaseDialect d = dialects.getDialect( c.getDatabaseType() );
    Connectors.stop();
    assertFalse( ( (IConnectorDialect) d ).isUsable() );
    assertNull( dialects.getDialect( c.getDatabaseType() ) );
    assertTrue( dialects.getDatabaseTypes().stream().noneMatch( t -> "CONNECTOR_H2".equals( t.getShortName() ) ) );
    assertThrows( Exception.class, () -> PooledDatasourceHelper.setupPooledDataSource( c, false ) );
  }

  @Test
  public void theDialectIsTheSameObjectWhileTheConnectorsStay() {
    IDatabaseType type = connection( "same" ).getDatabaseType();
    assertSame( dialects.getDialect( type ), dialects.getDialect( type ) );
  }

  // ---- CWBA-620: secrets

  private IConnectorDialect dialect() {
    return (IConnectorDialect) dialects.getDialect( connection( "x" ).getDatabaseType() );
  }

  private DatabaseConnection saved( String database, String password ) {
    DatabaseConnection c = connection( database );
    c.setPassword( password );
    ConnectorSecrets.beforeSave( dialect(), c, null );
    return c;
  }

  @Test
  public void aSavedPasswordIsStoredEncryptedAndStillSignsIn() throws Exception {
    // H2 makes the database with the first sign-in's password; keep it open so the database stays
    DatabaseConnection typed = connection( "signin" );
    typed.setPassword( "pw-123 typed" );
    try ( Connection first = PooledDatasourceHelper.convert( typed ).getConnection() ) {
      DatabaseConnection c = saved( "signin", "pw-123 typed" );
      assertTrue( ConnectorSecrets.isSealed( c.getPassword() ) );
      assertFalse( c.getPassword().contains( "pw-123" ) );
      assertNotNull( c.getAttributes().get( ConnectorSecrets.SECRETS_ID ) );
      try ( Connection con = PooledDatasourceHelper.convert( c ).getConnection() ) {
        assertConnectorsDriver( con );
      }
      DataSource pool = PooledDatasourceHelper.setupPooledDataSource( c, false );
      try ( Connection con = pool.getConnection() ) {
        assertConnectorsDriver( con );
      }
      DatabaseConnection wrong = saved( "signin", "not it" );
      assertThrows( java.sql.SQLException.class, () -> PooledDatasourceHelper.convert( wrong ).getConnection().close() );
    }
  }

  @Test
  public void secretsAreBoundToTheirConnection() {
    DatabaseConnection a = saved( "a", "pw-a" );
    DatabaseConnection b = saved( "b", "pw-b" );
    assertFalse( a.getAttributes().get( ConnectorSecrets.SECRETS_ID ).equals( b.getAttributes().get( ConnectorSecrets.SECRETS_ID ) ) );
    assertEquals( "pw-a", ConnectorSecrets.reveal( a, "password" ) );
    // a's stored password moved into b doesn't decrypt
    b.setPassword( a.getPassword() );
    assertThrows( ServerSecrets.Unreadable.class, () -> ConnectorSecrets.reveal( b, "password" ) );
    // and a client can't choose the secrets id
    DatabaseConnection c = connection( "c" );
    c.getAttributes().put( ConnectorSecrets.SECRETS_ID, a.getAttributes().get( ConnectorSecrets.SECRETS_ID ) );
    c.setPassword( "pw-c" );
    ConnectorSecrets.beforeSave( dialect(), c, null );
    assertFalse( a.getAttributes().get( ConnectorSecrets.SECRETS_ID ).equals( c.getAttributes().get( ConnectorSecrets.SECRETS_ID ) ) );
  }

  @Test
  public void anEmptySecretKeepsTheSavedOneOnlyForTheSameDestination() {
    DatabaseConnection old = connection( "keep" );
    old.setPassword( "pw-keep" );
    old.getAttributes().put( "token", "tok-keep" );
    ConnectorSecrets.beforeSave( dialect(), old, null );
    assertTrue( ConnectorSecrets.isSealed( old.getAttributes().get( "token" ) ) );

    DatabaseConnection same = connection( "keep" );
    same.setPassword( "" );
    ConnectorSecrets.beforeSave( dialect(), same, old );
    assertEquals( old.getPassword(), same.getPassword() );
    assertEquals( old.getAttributes().get( "token" ), same.getAttributes().get( "token" ) );
    assertEquals( "pw-keep", ConnectorSecrets.reveal( same, "password" ) );

    // sent back as stored: also kept
    DatabaseConnection echoed = connection( "keep" );
    echoed.setPassword( old.getPassword() );
    ConnectorSecrets.beforeSave( dialect(), echoed, old );
    assertEquals( "tok-keep", ConnectorSecrets.reveal( echoed, "token" ) );

    // another database, another user, another setting: the secrets must be typed again
    for ( java.util.function.Consumer<DatabaseConnection> change : List.<java.util.function.Consumer<DatabaseConnection>>of(
      c -> c.setDatabaseName( "elsewhere" ), c -> c.setUsername( "admin" ), c -> c.getAttributes().put( "ignorecase", "true" ) ) ) {
      DatabaseConnection moved = connection( "keep" );
      moved.setPassword( "" );
      change.accept( moved );
      ConnectorSecrets.Refused e = assertThrows( ConnectorSecrets.Refused.class, () -> ConnectorSecrets.beforeSave( dialect(), moved, old ) );
      assertFalse( e.getMessage().contains( "pw-keep" ) );
    }
    // typed again: fine
    DatabaseConnection retyped = connection( "elsewhere" );
    retyped.setPassword( "pw-new" );
    retyped.getAttributes().put( "token", "tok-new" );
    ConnectorSecrets.beforeSave( dialect(), retyped, old );
    assertEquals( "pw-new", ConnectorSecrets.reveal( retyped, "password" ) );

    // an encrypted value that isn't the saved one is refused
    DatabaseConnection other = saved( "keep", "pw-other" );
    DatabaseConnection forged = connection( "keep" );
    forged.setPassword( other.getPassword() );
    assertThrows( ConnectorSecrets.Refused.class, () -> ConnectorSecrets.beforeSave( dialect(), forged, old ) );
  }

  @Test
  public void secretsGoToTheDriverAsPropertiesNeverIntoTheUrl() throws Exception {
    DatabaseConnection c = connection( "props" );
    c.setPassword( "pw-props" );
    c.getAttributes().put( "token", "tok-props" );
    ConnectorSecrets.beforeSave( dialect(), c, null );
    java.util.Properties p = dialect().connectionProperties( c );
    assertEquals( "sa", p.getProperty( "user" ) );
    assertEquals( "pw-props", p.getProperty( "password" ) );
    assertEquals( "tok-props", p.getProperty( "token" ) );
    assertEquals( "false", p.getProperty( "ignorecase" ) );
    assertFalse( p.containsKey( "database" ) );
    assertFalse( p.containsKey( ConnectorSecrets.SECRETS_ID ) );
    String url = dialects.getDialect( c.getDatabaseType() ).getURLWithExtraOptions( c );
    assertFalse( url.contains( "pw-props" ) || url.contains( "tok-props" ) );
    assertEquals( List.of( "password", "token" ), List.copyOf( dialect().secretProperties() ) );
    assertFalse( dialect().settings( c ).containsKey( "password" ) );
  }
}
