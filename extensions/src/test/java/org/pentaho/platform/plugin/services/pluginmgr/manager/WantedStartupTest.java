/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.plugin.services.pluginmgr.manager;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.pentaho.helix.plugins.stage.Applier;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** plugins.yaml at start-up (CWBA-566). */
public class WantedStartupTest {

  @Rule
  public TemporaryFolder tmp = new TemporaryFolder();

  static final Clock CLOCK = Clock.fixed( Instant.parse( "2026-12-22T10:00:00Z" ), ZoneOffset.UTC );

  Path system;
  Path packages;
  PluginManagerFolders folders;
  KeyPair key;

  @Before
  public void setUp() throws Exception {
    system = tmp.newFolder( "system" ).toPath();
    packages = tmp.newFolder( "packages" ).toPath();
    folders = new PluginManagerFolders( system );
    key = TestHpk.newKey();
    Files.createDirectories( folders.root() );
    Files.writeString( folders.trustedKeys(), TestHpk.trustedKeysJson( "test-key", key ) );
    Files.writeString( folders.provides(), "{\"schema\":1,\"product\":\"helix-server\",\"helix\":\"1.0.0\","
      + "\"platform\":\"11.1.0.0\",\"kettle\":\"11.1.0.0\",\"libraries\":[]}" );
  }

  void pkg( String id, String version, boolean signed ) throws Exception {
    TestHpk p = TestHpk.server( id, version );
    ( signed ? p.signedBy( key ) : p ).write( packages );
  }

  void wanted( String yaml ) throws Exception {
    Files.writeString( system.resolve( WantedStartup.FILE ), "packages: " + packages + "\n" + yaml );
  }

  static String installedVersion( Path system, String id ) throws Exception {
    return new PluginInventory( system, () -> List.of( id ), List::of ).list().stream()
      .filter( p -> p.id().equals( id ) ).map( InstalledPlugin::version ).findFirst().orElse( null );
  }

  @SuppressWarnings( "unchecked" )
  List<Map<String, Object>> reportSteps() {
    return (List<Map<String, Object>>) WantedStartup.lastReport( system ).orElseThrow().get( "steps" );
  }

  @Test
  public void theWantedPluginsAreInstalledAndUpgradedInTheSameStart() throws Exception {
    pkg( "sales", "1.0.0", true );
    wanted( "plugins:\n  sales: 1.0.x\n" );
    List<Applier.Result> results = PluginStartup.apply( system, CLOCK );
    assertEquals( 1, results.size() );
    assertEquals( "1.0.0", installedVersion( system, "sales" ) );

    pkg( "sales", "1.1.0", true );
    wanted( "plugins:\n  sales: 1.1.x\n" );
    PluginStartup.apply( system, CLOCK );
    assertEquals( "1.1.0", installedVersion( system, "sales" ) );
    assertEquals( "upgrade", reportSteps().get( 0 ).get( "kind" ) );
    assertTrue( "nothing is done when all is in place", PluginStartup.apply( system, CLOCK ).isEmpty() );
    assertEquals( "keep", reportSteps().get( 0 ).get( "kind" ) );
  }

  /** CWBA-568: catalog: <mirror> in plugins.yaml; the package comes from the mirror, checked like any other. */
  @Test
  public void aPluginsYamlNamingACatalogMirrorInstallsFromIt() throws Exception {
    java.security.KeyPair catalogKey = TestHpk.newKey();
    Files.writeString( folders.root().resolve( "catalog-keys.json" ), TestHpk.trustedKeysJson( "catalog", catalogKey ) );
    Path folder = tmp.newFolder( "mirror" ).toPath();
    Files.createDirectories( folder.resolve( "packages" ) );
    Path built = TestHpk.server( "sales", "1.0.0" ).signedBy( key ).write( tmp.newFolder().toPath() );
    byte[] bytes = Files.readAllBytes( built );
    Files.write( folder.resolve( "packages/sales-1.0.0.hpk" ), bytes );
    String sha = java.util.HexFormat.of().formatHex( java.security.MessageDigest.getInstance( "SHA-256" ).digest( bytes ) );
    byte[] catalog = ( "{\"catalogVersion\":1,\"generatedAt\":\"2026-12-21T10:00:00Z\",\"plugins\":[{\"id\":\"sales\",\"name\":\"Sales\",\"kind\":\"server\","
      + "\"license\":\"none\",\"versions\":[{\"version\":\"1.0.0\",\"channel\":\"stable\",\"file\":\"sales-1.0.0.hpk\","
      + "\"sha256\":\"" + sha + "\",\"size\":" + bytes.length + ",\"requires\":{\"helix\":\">=1.0.0 <2.0.0\"},"
      + "\"withdrawn\":false}]}]}" ).getBytes( java.nio.charset.StandardCharsets.UTF_8 );
    java.security.Signature sig = java.security.Signature.getInstance( "SHA256withECDSA" );
    sig.initSign( catalogKey.getPrivate() );
    sig.update( catalog );
    Files.write( folder.resolve( "catalog.json" ), catalog );
    Files.write( folder.resolve( "catalog.json.sig" ), java.util.Base64.getEncoder().encode( sig.sign() ) );
    com.sun.net.httpserver.HttpServer web = com.sun.net.httpserver.HttpServer.create(
      new java.net.InetSocketAddress( "127.0.0.1", 0 ), 0 );
    String mirror = "http://127.0.0.1:" + web.getAddress().getPort() + "/m";
    web.createContext( "/m/", x -> {
      Path f = folder.resolve( x.getRequestURI().getPath().substring( 3 ) ).normalize();
      byte[] b = f.startsWith( folder ) && Files.isRegularFile( f ) ? Files.readAllBytes( f ) : null;
      x.sendResponseHeaders( b == null ? 404 : 200, b == null ? -1 : b.length );
      if ( b != null ) x.getResponseBody().write( b );
      x.close();
    } );
    web.start();
    try {
      Files.writeString( system.resolve( WantedStartup.FILE ), "catalog: " + mirror + "\nplugins:\n  sales: 1.0.x\n" );
      assertEquals( 1, PluginStartup.apply( system, CLOCK ).size() );
      assertEquals( "1.0.0", installedVersion( system, "sales" ) );
      assertEquals( "install", reportSteps().get( 0 ).get( "kind" ) );
    } finally {
      web.stop( 0 );
    }
    // the mirror is gone: the server still starts, and the problem says why
    Files.writeString( system.resolve( WantedStartup.FILE ), "catalog: " + mirror + "\nplugins:\n  sales: 2.0.x\n" );
    PluginStartup.apply( system, CLOCK );
    assertEquals( "problem", reportSteps().get( 0 ).get( "kind" ) );
    assertTrue( String.valueOf( reportSteps().get( 0 ).get( "message" ) ).contains( "can't be read" ) );
  }

  @Test
  public void aWantedPdiPluginGoesIntoTheServersKettlePluginsAndThenStaysInPlace() throws Exception {
    // CWBA-589
    TestHpk.pdi( "steps", "1.0.0", false ).signedBy( key ).write( packages );
    wanted( "plugins:\n  steps: '*'\n" );
    assertEquals( 1, PluginStartup.apply( system, CLOCK ).size() );
    assertTrue( Files.isRegularFile( system.resolve( "pipelines/plugins/steps/steps-steps.jar" ) ) );
    assertTrue( "it is known as installed, so nothing is staged again", PluginStartup.apply( system, CLOCK ).isEmpty() );
    assertEquals( "keep", reportSteps().get( 0 ).get( "kind" ) );
  }

  @Test
  public void aRefusedPackageOrABadFileIsReportedAndTheRestGoesAhead() throws Exception {
    pkg( "sales", "1.0.0", false );
    pkg( "hr", "1.0.0", true );
    wanted( "plugins:\n  sales: '*'\n  hr: '*'\n  missing: '*'\n" );
    PluginStartup.apply( system, CLOCK );
    assertEquals( "1.0.0", installedVersion( system, "hr" ) );
    assertFalse( Files.exists( system.resolve( "sales" ) ) );
    List<Map<String, Object>> steps = reportSteps();
    assertEquals( List.of( "install hr", "problem missing", "problem sales" ),
      steps.stream().map( s -> s.get( "kind" ) + " " + s.get( "id" ) ).toList() );
    assertTrue( String.valueOf( steps.get( 2 ).get( "message" ) ).toLowerCase().contains( "sign" ) );

    Files.writeString( system.resolve( WantedStartup.FILE ), "plugin:\n  hr: '*'\n" );
    PluginStartup.apply( system, CLOCK );
    assertTrue( String.valueOf( WantedStartup.lastReport( system ).orElseThrow().get( "error" ) )
      .contains( "unknown key 'plugin'" ) );
    assertEquals( "1.0.0", installedVersion( system, "hr" ) );
  }

  @Test
  public void removeOthersIsOffByDefault() throws Exception {
    pkg( "sales", "1.0.0", true );
    pkg( "hr", "1.0.0", true );
    wanted( "plugins:\n  sales: '*'\n  hr: '*'\n" );
    PluginStartup.apply( system, CLOCK );
    wanted( "plugins:\n  sales: '*'\n" );
    PluginStartup.apply( system, CLOCK );
    assertEquals( "1.0.0", installedVersion( system, "hr" ) );
    wanted( "plugins:\n  sales: '*'\nremove-others: true\n" );
    PluginStartup.apply( system, CLOCK );
    assertFalse( Files.exists( system.resolve( "hr" ) ) );
    assertEquals( "1.0.0", installedVersion( system, "sales" ) );
  }

  static org.pentaho.database.model.IDatabaseConnection connection( String name, String type ) {
    org.pentaho.database.model.DatabaseConnection c = new org.pentaho.database.model.DatabaseConnection();
    c.setName( name );
    c.setDatabaseType( new org.pentaho.database.model.DatabaseType( type, type, List.of(), -1, null ) );
    return c;
  }

  /** CWBA-704: plugins.yaml removes a connector plugin only once the repository says no connection uses it. */
  @Test
  public void aConnectorPluginIsRemovedOnlyWhenNoConnectionUsesIt() throws Exception {
    pkg( "sales", "1.0.0", true );
    pkg( "hr", "1.0.0", true );
    wanted( "plugins:\n  sales: '*'\n  hr: '*'\n" );
    PluginStartup.apply( system, CLOCK );
    Path connector = Files.createDirectories( system.resolve( "hr/connectors/acme" ) );
    Files.writeString( connector.resolve( "connector.json" ), "{\"descriptorVersion\":1,\"id\":\"acme\"}" );

    wanted( "plugins:\n  sales: '*'\nremove-others: true\n" );
    PluginStartup.apply( system, CLOCK );
    assertTrue( "not removed before the check", Files.exists( system.resolve( "hr/plugin.xml" ) )
      || Files.isDirectory( system.resolve( "hr" ) ) );
    assertEquals( List.of( "hr" ), WantedStartup.deferredRemovals() );
    Map<String, Object> step = reportSteps().stream().filter( s -> "hr".equals( s.get( "id" ) ) ).findFirst()
      .orElseThrow();
    assertEquals( "remove", step.get( "kind" ) );
    assertEquals( WantedStartup.DEFERRED_MESSAGE, step.get( "message" ) );

    // the repository is up: a connection uses it, so it stays
    assertEquals( List.of( "hr" ), WantedStartup.checkDeferredRemovals( system, CLOCK,
      () -> List.of( connection( "Sales DB", "CONNECTOR_ACME" ), connection( "Other", "POSTGRESQL" ) ) ) );
    assertFalse( "nothing staged", Files.exists( folders.action( "hr" ) ) );
    step = reportSteps().stream().filter( s -> "hr".equals( s.get( "id" ) ) ).findFirst().orElseThrow();
    assertEquals( "problem", step.get( "kind" ) );
    assertTrue( String.valueOf( step.get( "message" ) ), String.valueOf( step.get( "message" ) )
      .contains( "used by 1 connection" ) );
    assertFalse( "no names on the page", String.valueOf( step.get( "message" ) ).contains( "Sales DB" ) );
    assertTrue( WantedStartup.deferredRemovals().isEmpty() );

    // a connection list that can't be read: it stays, and is tried again
    PluginStartup.apply( system, CLOCK );
    assertEquals( List.of(), WantedStartup.checkDeferredRemovals( system, CLOCK, () -> {
      throw new IllegalStateException( "no repository" );
    } ) );
    assertFalse( Files.exists( folders.action( "hr" ) ) );

    // next start: no connection uses it any more, so it is staged and goes at the start after
    PluginStartup.apply( system, CLOCK );
    assertEquals( List.of(), WantedStartup.checkDeferredRemovals( system, CLOCK,
      () -> List.of( connection( "Other", "POSTGRESQL" ) ) ) );
    assertTrue( Files.exists( folders.action( "hr" ) ) );
    PluginStartup.apply( system, CLOCK );
    assertFalse( Files.exists( system.resolve( "hr" ) ) );
    // CWBA-712: the plan saw the staged removal before it applied, and says so without a warning
    step = reportSteps().stream().filter( s -> "hr".equals( s.get( "id" ) ) ).findFirst().orElseThrow();
    assertEquals( "keep", step.get( "kind" ) );
    assertEquals( "isn't listed; its staged removal applies at this start", step.get( "message" ) );
    assertEquals( "1.0.0", installedVersion( system, "sales" ) );
  }

  @Test
  public void withoutAFileNothingIsReadOrWritten() throws Exception {
    PluginStartup.apply( system, CLOCK );
    assertFalse( WantedStartup.lastReport( system ).isPresent() );
    assertEquals( system.resolve( "plugins.yaml" ), WantedStartup.file( system, Map.of() ) );
    assertEquals( Path.of( "/etc/helix/plugins.yaml" ), WantedStartup.file( system,
      Map.of( WantedStartup.ENV, "/etc/helix/plugins.yaml" ) ) );
  }
}
