/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.plugin.services.connectors;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.pentaho.database.model.DatabaseAccessType;
import org.pentaho.database.model.DatabaseConnection;
import org.pentaho.database.model.DatabaseType;
import org.pentaho.database.model.IDatabaseConnection;
import org.pentaho.helix.plugins.connector.runtime.ConnectorRegistry;
import org.pentaho.platform.api.repository.datasource.IDatasourceMgmtService;

/** CWBA-999: connections of built-in types get the connector that replaced their driver, never with weaker security. */
public class ConnectionUpgradeTest {

  @Rule
  public TemporaryFolder tmp = new TemporaryFolder();

  private ConnectorRegistry registry;
  private Function<String, Optional<ConnectorRegistry.Connector>> installed;

  @Before
  public void setUp() throws Exception {
    Path system = tmp.newFolder( "system" ).toPath();
    Path folder = Files.createDirectories( system.resolve( "connector-postgresql/connectors/postgresql" ) );
    Files.writeString( folder.resolve( "connector.json" ), """
      {"descriptorVersion":1,"id":"postgresql","name":"PostgreSQL","category":"database","kind":"jdbc",
       "jdbc":{"driverClass":"org.h2.Driver","urlTemplate":"jdbc:h2:mem:{database}","urlPrefixes":["jdbc:h2:mem:"]},
       "properties":[{"name":"host","label":"Host","type":"string","required":true},
                     {"name":"port","label":"Port","type":"int","default":5432},
                     {"name":"database","label":"Database","type":"string","required":true},
                     {"name":"user","label":"User","type":"string"},
                     {"name":"password","label":"Password","type":"string","secret":true},
                     {"name":"sslmode","label":"TLS","type":"enum","values":["require","verify-ca","verify-full"],
                      "default":"require"},
                     {"name":"ApplicationName","label":"Application name","type":"string"}],
       "capabilities":["read"]}
      """ );
    Files.createDirectories( folder.resolve( "lib" ) );
    Files.copy( Path.of( org.h2.Driver.class.getProtectionDomain().getCodeSource().getLocation().toURI() ),
      folder.resolve( "lib/h2.jar" ) );
    registry = ConnectorRegistry.load( system, ConnectorRegistry.Options.defaults() );
    installed = registry::connector;
  }

  @After
  public void tearDown() {
    registry.close();
  }

  private static DatabaseConnection legacy( String name, String type, String... options ) {
    DatabaseConnection c = new DatabaseConnection();
    c.setName( name );
    c.setHostname( "db.example" );
    c.setDatabasePort( "5432" );
    c.setDatabaseName( "sales" );
    c.setUsername( "analyst" );
    c.setPassword( "pw-legacy-456" );
    c.setAccessType( DatabaseAccessType.NATIVE );
    c.setDatabaseType( new DatabaseType( type, type, List.of( DatabaseAccessType.NATIVE ), 5432, null ) );
    for ( int i = 0; i < options.length; i += 2 ) {
      c.addExtraOption( type, options[ i ], options[ i + 1 ] );
    }
    return c;
  }

  @Test
  public void aPostgresqlConnectionGetsItsConnectorWithItsFieldsAndTheConnectorsSecurityDefaults() {
    DatabaseConnection c = legacy( "Sales", "POSTGRESQL", "ApplicationName", "reports" );
    ConnectionUpgrade.Outcome o = ConnectionUpgrade.plan( c, installed );
    assertEquals( ConnectionUpgrade.Kind.UPGRADED, o.kind() );
    assertEquals( "postgresql", o.connectorId() );
    assertEquals( List.of( "sslmode=require" ), o.securityDefaults() );
    assertTrue( ConnectionUpgrade.apply( c, o, installed ) );
    assertEquals( "CONNECTOR_POSTGRESQL", c.getDatabaseType().getShortName() );
    assertEquals( "db.example", c.getHostname() );
    assertEquals( "sales", c.getDatabaseName() );
    assertEquals( "analyst", c.getUsername() );
    assertEquals( "pw-legacy-456", c.getPassword() ); // typed: the repository encrypts it on save
    assertEquals( "reports", c.getAttributes().get( "ApplicationName" ) );
    assertNull( c.getAttributes().get( ConnectionUpgrade.STATUS ) );
    assertTrue( o.line(), o.line().contains( "upgraded to connector postgresql" ) );
    assertFalse( o.line(), o.line().contains( "pw-legacy" ) );
  }

  @Test
  public void aSecurityOptionTheConnectorTakesExactlyMoves() {
    DatabaseConnection c = legacy( "Sales", "POSTGRESQL", "sslmode", "verify-full" );
    ConnectionUpgrade.Outcome o = ConnectionUpgrade.plan( c, installed );
    assertEquals( ConnectionUpgrade.Kind.UPGRADED, o.kind() );
    ConnectionUpgrade.apply( c, o, installed );
    assertEquals( "verify-full", c.getAttributes().get( "sslmode" ) );
    assertTrue( o.securityDefaults().isEmpty() );
  }

  @Test
  public void aSecurityOptionTheConnectorCantTakeExactlyLeavesTheConnectionForAnAdministrator() {
    for ( String[] option : List.of( new String[] { "sslmode", "disable" }, new String[] { "sslfactory", "x.Y" },
      new String[] { "sslcert", "/etc/c.pem" }, new String[] { "gsslib", "sspi" },
      new String[] { "kerberosServerName", "krb-service-name" }, new String[] { "authenticationPluginClassName", "a.B" } ) ) {
      DatabaseConnection c = legacy( "Sales", "POSTGRESQL", option );
      ConnectionUpgrade.Outcome o = ConnectionUpgrade.plan( c, installed );
      assertEquals( option[ 0 ], ConnectionUpgrade.Kind.NEEDS_ADMINISTRATOR, o.kind() );
      assertTrue( o.detail(), o.detail().contains( option[ 0 ] ) );
      assertFalse( o.line(), o.line().contains( option[ 1 ] ) ); // names only, never values
      assertTrue( ConnectionUpgrade.apply( c, o, installed ) );
      assertEquals( "POSTGRESQL", c.getDatabaseType().getShortName() );
      assertEquals( "needs an administrator: " + option[ 0 ], c.getAttributes().get( ConnectionUpgrade.STATUS ) );
      assertEquals( "pw-legacy-456", c.getPassword() );
    }
  }

  @Test
  public void aPasswordWithAVariableWaitsForAnAdministrator() {
    DatabaseConnection c = legacy( "Sales", "POSTGRESQL" );
    c.setPassword( "${DB_PASSWORD}" );
    ConnectionUpgrade.Outcome o = ConnectionUpgrade.plan( c, installed );
    assertEquals( ConnectionUpgrade.Kind.NEEDS_ADMINISTRATOR, o.kind() );
    assertTrue( o.detail().contains( "variable" ) );
  }

  @Test
  public void otherOptionsStayUnusedAndAreReported() {
    DatabaseConnection c = legacy( "Sales", "POSTGRESQL", "prepareThreshold", "0", "OTHER.x", "y" );
    c.addExtraOption( "MYSQL", "useCursorFetch", "true" ); // another type's option: not this connection's
    ConnectionUpgrade.Outcome o = ConnectionUpgrade.plan( c, installed );
    assertEquals( ConnectionUpgrade.Kind.UPGRADED, o.kind() );
    assertEquals( List.of( "OTHER.x", "prepareThreshold" ), o.notCarried() ); // in name order
    ConnectionUpgrade.apply( c, o, installed );
    assertEquals( "0", c.getExtraOptions().get( "POSTGRESQL.prepareThreshold" ) );
    assertTrue( o.line().contains( "options kept unused: OTHER.x, prepareThreshold" ) );
  }

  @Test
  public void aConnectionWhoseConnectorIsNotInstalledIsMarkedOnceAndKeepsItsSettings() {
    DatabaseConnection c = legacy( "Shop", "MYSQL", "useSSL", "true" );
    ConnectionUpgrade.Outcome o = ConnectionUpgrade.plan( c, installed );
    assertEquals( ConnectionUpgrade.Kind.CONNECTOR_NOT_INSTALLED, o.kind() );
    assertEquals( "mysql", o.connectorId() );
    assertTrue( ConnectionUpgrade.apply( c, o, installed ) );
    assertEquals( "connector not installed: mysql", c.getAttributes().get( ConnectionUpgrade.STATUS ) );
    assertEquals( "MYSQL", c.getDatabaseType().getShortName() );
    assertEquals( "true", c.getExtraOptions().get( "MYSQL.useSSL" ) );
    // the next start: nothing new to save
    assertFalse( ConnectionUpgrade.apply( c, ConnectionUpgrade.plan( c, installed ), installed ) );
    assertTrue( ConnectionUpgrade.plan( c, installed ).line().contains( "install the mysql connector" ) );
  }

  @Test
  public void onceTheConnectorIsInstalledTheMarkGoes() {
    DatabaseConnection c = legacy( "Sales", "POSTGRESQL" );
    ConnectionUpgrade.apply( c, ConnectionUpgrade.plan( c, id -> Optional.empty() ), id -> Optional.empty() );
    assertEquals( "connector not installed: postgresql", c.getAttributes().get( ConnectionUpgrade.STATUS ) );
    ConnectionUpgrade.apply( c, ConnectionUpgrade.plan( c, installed ), installed );
    assertEquals( "CONNECTOR_POSTGRESQL", c.getDatabaseType().getShortName() );
    assertNull( c.getAttributes().get( ConnectionUpgrade.STATUS ) );
  }

  @Test
  public void typesNoConnectorReplacesAndThePlatformsOwnAreLeftAlone() {
    assertEquals( ConnectionUpgrade.Kind.NO_CONNECTOR, ConnectionUpgrade.plan( legacy( "Erp", "ORACLE" ), installed ).kind() );
    assertEquals( ConnectionUpgrade.Kind.UNCHANGED, ConnectionUpgrade.plan( legacy( "SampleData", "HYPERSONIC" ), installed ).kind() );
    DatabaseConnection done = legacy( "Done", "POSTGRESQL" );
    ConnectionUpgrade.apply( done, ConnectionUpgrade.plan( done, installed ), installed );
    assertEquals( ConnectionUpgrade.Kind.UNCHANGED, ConnectionUpgrade.plan( done, installed ).kind() );
  }

  /** The table is helix-plugin-core's one copy: the upgrade and the Kettle bridge can't disagree. */
  @Test
  public void theTableIsTheSharedCopy() {
    assertTrue( ConnectionUpgrade.CONNECTOR_OF_TYPE == org.pentaho.helix.plugins.connector.BuiltInTypes.CONNECTOR_OF_TYPE );
    assertTrue( ConnectionUpgrade.PLATFORM_TYPES == org.pentaho.helix.plugins.connector.BuiltInTypes.PLATFORM_TYPES );
    assertEquals( 15, ConnectionUpgrade.CONNECTOR_OF_TYPE.size() );
  }

  @Test
  public void theMappingIsExplicit() {
    assertEquals( "postgresql", ConnectionUpgrade.CONNECTOR_OF_TYPE.get( "POSTGRESQL" ) );
    assertEquals( "sqlserver", ConnectionUpgrade.CONNECTOR_OF_TYPE.get( "MSSQLNATIVE" ) );
    assertEquals( "sqlserver", ConnectionUpgrade.CONNECTOR_OF_TYPE.get( "MSSQL" ) );
    assertEquals( "snowflake", ConnectionUpgrade.CONNECTOR_OF_TYPE.get( "SNOWFLAKEHV" ) );
    assertNull( ConnectionUpgrade.CONNECTOR_OF_TYPE.get( "MONETDB" ) );
    assertNull( ConnectionUpgrade.CONNECTOR_OF_TYPE.get( "ATHENA" ) );
  }

  /** The start-up run: saves only what changed, so a second start saves nothing. */
  @Test
  public void aSecondStartChangesNothing() throws Exception {
    List<IDatabaseConnection> stored = new ArrayList<>( List.of( legacy( "Sales", "POSTGRESQL" ),
      legacy( "Shop", "MYSQL" ), legacy( "Erp", "ORACLE" ), legacy( "SampleData", "HYPERSONIC" ) ) );
    Map<String, Integer> saves = new HashMap<>();
    IDatasourceMgmtService service = (IDatasourceMgmtService) java.lang.reflect.Proxy.newProxyInstance(
      getClass().getClassLoader(), new Class<?>[] { IDatasourceMgmtService.class }, ( p, m, a ) -> {
        if ( m.getName().equals( "getDatasources" ) ) {
          return stored;
        }
        if ( m.getName().equals( "updateDatasourceByName" ) ) {
          saves.merge( (String) a[ 0 ], 1, Integer::sum );
          return "id";
        }
        return null;
      } );
    List<String> forgotten = new ArrayList<>();
    ConnectionsUpgradeSystemListener.Report first = ConnectionsUpgradeSystemListener.run( service, installed,
      forgotten::add );
    assertEquals( 3, first.outcomes().size() );
    assertEquals( Map.of( "Sales", 1, "Shop", 1 ), saves );
    // the data sources start-up made with the old types are dropped, so the next use takes the saved connection
    assertEquals( List.of( "Sales", "Shop" ), forgotten.stream().sorted().toList() );
    ConnectionsUpgradeSystemListener.Report second = ConnectionsUpgradeSystemListener.run( service, installed );
    assertEquals( Map.of( "Sales", 1, "Shop", 1 ), saves );
    assertEquals( 2, second.outcomes().size() ); // Shop (not installed) and Erp (no connector) are still reported
  }
}
