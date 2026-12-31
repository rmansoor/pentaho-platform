/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.tray;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import jakarta.ws.rs.core.Response;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.pentaho.platform.api.engine.IAuthorizationPolicy;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** CWBA-901: the Administration form's settings: read, save, test. Made-up keys only. */
public class TraySettingsResourceTest {

  private static final ObjectMapper JSON = new ObjectMapper();
  private static final String KEY = "made-up-admin-key-1234";

  @Rule
  public TemporaryFolder tmp = new TemporaryFolder();

  private HttpServer tray;
  private final List<String> auth = new CopyOnWriteArrayList<>();
  private final AtomicInteger status = new AtomicInteger( 200 );
  private volatile String body = "{\"workers\":{\"ONLINE\":2,\"STALE\":1}}";
  private Path file;
  private IAuthorizationPolicy policy;
  private final List<String> audit = new CopyOnWriteArrayList<>();

  @Before
  public void setUp() throws Exception {
    tray = HttpServer.create( new InetSocketAddress( "127.0.0.1", 0 ), 0 );
    tray.createContext( "/", ex -> {
      auth.add( ex.getRequestURI() + " " + ex.getRequestHeaders().getFirst( "Authorization" ) );
      byte[] out = body.getBytes( StandardCharsets.UTF_8 );
      ex.getResponseHeaders().add( "Content-Type", "application/json" );
      ex.sendResponseHeaders( status.get(), out.length );
      try ( OutputStream os = ex.getResponseBody() ) {
        os.write( out );
      }
      ex.close();
    } );
    tray.start();
    file = tmp.getRoot().toPath().resolve( "helix-tray" ).resolve( "tray.properties" );
    Files.createDirectories( file.getParent() );
    Files.writeString( file, "# The Tray page\ntray.enabled=false\ntray.url=\ntray.adminToken=\ntray.timeoutMs=2000\n" );
    policy = mock( IAuthorizationPolicy.class );
    when( policy.isAllowed( TrayResource.PERMISSION ) ).thenReturn( true );
  }

  @After
  public void tearDown() {
    tray.stop( 0 );
  }

  private String trayUrl() {
    return "http://127.0.0.1:" + tray.getAddress().getPort();
  }

  private TrayResource resource() {
    return new TrayResource( TrayProxyConfig::disabled, () -> policy, () -> "admin", null, audit::add, () -> true,
      new OncePer( java.time.Duration.ofMinutes( 1 ), java.time.Clock.systemUTC(), 10 ) )
      .withSettings( () -> file, v -> "ENC:" + new StringBuilder( v ).reverse(),
        v -> v.startsWith( "ENC:" ) ? new StringBuilder( v.substring( 4 ) ).reverse().toString() : v );
  }

  private static JsonNode json( Response r ) throws Exception {
    return JSON.readTree( (String) r.getEntity() );
  }

  private static String body( String... kv ) throws Exception {
    com.fasterxml.jackson.databind.node.ObjectNode n = JSON.createObjectNode();
    for ( int i = 0; i < kv.length; i += 2 ) {
      if ( kv[ i + 1 ] == null ) {
        continue;
      }
      if ( "true".equals( kv[ i + 1 ] ) || "false".equals( kv[ i + 1 ] ) ) {
        n.put( kv[ i ], Boolean.parseBoolean( kv[ i + 1 ] ) );
      } else {
        n.put( kv[ i ], kv[ i + 1 ] );
      }
    }
    return JSON.writeValueAsString( n );
  }

  @Test
  public void savesAddressAndKeySealedAndNeverGivesTheKeyBack() throws Exception {
    Response r = resource().saveSettings( body( "enabled", "true", "url", trayUrl() + "/", "adminToken", KEY ) );

    assertEquals( 200, r.getStatus() );
    JsonNode out = json( r );
    assertTrue( out.get( "enabled" ).asBoolean() );
    assertEquals( trayUrl(), out.get( "url" ).asText() );
    assertTrue( out.get( "tokenSet" ).asBoolean() );
    assertFalse( r.getEntity().toString().contains( KEY ) );
    String text = Files.readString( file );
    assertTrue( text.startsWith( "# The Tray page\n" ) );
    assertTrue( text.contains( "tray.adminToken=ENC:" + new StringBuilder( KEY ).reverse() ) );
    assertFalse( text.contains( KEY ) );
    assertTrue( text.contains( "tray.timeoutMs=2000" ) );
    assertFalse( json( resource().getSettings() ).toString().contains( KEY ) );
    assertTrue( audit.get( audit.size() - 1 ).contains( "key=changed" ) );
    assertFalse( String.join( "\n", audit ).contains( KEY ) );
    if ( Files.getFileAttributeView( file, java.nio.file.attribute.PosixFileAttributeView.class ) != null ) {
      assertEquals( "rw-------", PosixFilePermissions.toString( Files.getPosixFilePermissions( file ) ) );
    }
  }

  @Test
  public void theProxyReadsTheSavedSettings() throws Exception {
    resource().saveSettings( body( "enabled", "true", "url", trayUrl(), "adminToken", KEY ) );

    TrayProxyConfig c = TrayProxyConfig.load( file, v -> new StringBuilder( v.substring( 4 ) ).reverse().toString() );

    assertTrue( c.isUsable() );
    assertEquals( trayUrl(), c.getUrl() );
    assertEquals( KEY, c.getAdminToken() );
  }

  @Test
  public void keepsTheSavedKeyForTheSameAddress() throws Exception {
    resource().saveSettings( body( "enabled", "true", "url", trayUrl(), "adminToken", KEY ) );

    Response r = resource().saveSettings( body( "enabled", "true", "url", trayUrl() ) );

    assertEquals( 200, r.getStatus() );
    assertTrue( json( r ).get( "tokenSet" ).asBoolean() );
    assertTrue( audit.get( audit.size() - 1 ).contains( "key=kept" ) );
  }

  @Test
  public void aNewAddressNeedsTheKeyAgain() throws Exception {
    resource().saveSettings( body( "enabled", "true", "url", trayUrl(), "adminToken", KEY ) );

    Response r = resource().saveSettings( body( "enabled", "true", "url", "http://elsewhere.example:8443" ) );

    assertEquals( 400, r.getStatus() );
    assertEquals( "adminToken", json( r ).get( "field" ).asText() );
    assertTrue( Files.readString( file ).contains( "tray.url=" + trayUrl() ) );
  }

  @Test
  public void removesTheKeyWhenAsked() throws Exception {
    resource().saveSettings( body( "enabled", "true", "url", trayUrl(), "adminToken", KEY ) );

    Response r = resource().saveSettings( body( "enabled", "false", "url", trayUrl(), "removeToken", "true" ) );

    assertEquals( 200, r.getStatus() );
    assertFalse( json( r ).get( "tokenSet" ).asBoolean() );
    assertTrue( Files.readString( file ).contains( "tray.adminToken=\n" ) );
    assertTrue( audit.get( audit.size() - 1 ).contains( "key=removed" ) );
  }

  @Test
  public void refusesAWrongAddressInPlainWords() throws Exception {
    for ( String[] c : new String[][] { { "ftp://tray.example", "http:// or https://" }, { "tray.example:8443", "http:// or https://" },
      { "https://user:pw@tray.example", "no user name" }, { "https://tray.example/?x=1", "no user name" }, { "", "Enter Tray's address" } } ) {
      Response r = resource().saveSettings( body( "enabled", "true", "url", c[ 0 ], "adminToken", KEY ) );

      assertEquals( c[ 0 ], 400, r.getStatus() );
      assertEquals( c[ 0 ], "url", json( r ).get( "field" ).asText() );
      assertTrue( c[ 0 ] + ": " + json( r ).get( "message" ).asText(), json( r ).get( "message" ).asText().contains( c[ 1 ] ) );
    }
  }

  @Test
  public void refusesAKeyWithSpaces() throws Exception {
    Response r = resource().saveSettings( body( "enabled", "true", "url", trayUrl(), "adminToken", "Bearer " + KEY ) );

    assertEquals( 400, r.getStatus() );
    assertEquals( "adminToken", json( r ).get( "field" ).asText() );
    assertFalse( r.getEntity().toString().contains( KEY ) );
  }

  @Test
  public void onlyAdministratorsMayReadSaveOrTest() throws Exception {
    when( policy.isAllowed( TrayResource.PERMISSION ) ).thenReturn( false );

    assertEquals( 403, resource().getSettings().getStatus() );
    assertEquals( 403, resource().saveSettings( body( "enabled", "true", "url", trayUrl(), "adminToken", KEY ) ).getStatus() );
    assertEquals( 403, resource().testSettings( body( "url", trayUrl(), "adminToken", KEY ) ).getStatus() );
    assertTrue( Files.readString( file ).contains( "tray.enabled=false" ) );
  }

  @Test
  public void testConnectsWithTheTypedKey() throws Exception {
    JsonNode out = json( resource().testSettings( body( "url", trayUrl(), "adminToken", KEY ) ) );

    assertTrue( out.toString(), out.get( "ok" ).asBoolean() );
    assertEquals( "Connected to Tray. It knows 3 workers.", out.get( "message" ).asText() );
    assertEquals( "/api/v1/environment Bearer " + KEY, auth.get( 0 ) );
    assertTrue( Files.readString( file ).contains( "tray.enabled=false" ) ); // nothing saved
  }

  @Test
  public void testUsesTheSavedKeyOnlyForItsAddress() throws Exception {
    resource().saveSettings( body( "enabled", "true", "url", trayUrl(), "adminToken", KEY ) );

    assertTrue( json( resource().testSettings( body( "url", trayUrl() ) ) ).get( "ok" ).asBoolean() );
    assertEquals( "/api/v1/environment Bearer " + KEY, auth.get( 0 ) );

    JsonNode elsewhere = json( resource().testSettings( body( "url", "http://127.0.0.1:1" ) ) );
    assertFalse( elsewhere.get( "ok" ).asBoolean() );
    assertEquals( "adminToken", elsewhere.get( "field" ).asText() );
    assertEquals( 1, auth.size() ); // the saved key went nowhere else
  }

  @Test
  public void testSaysWhenTrayRefusesTheKey() throws Exception {
    status.set( 401 );
    body = "{\"error\":\"unauthorized\",\"message\":\"Missing or invalid bearer token.\"}";

    JsonNode out = json( resource().testSettings( body( "url", trayUrl(), "adminToken", KEY ) ) );

    assertFalse( out.get( "ok" ).asBoolean() );
    assertEquals( "adminToken", out.get( "field" ).asText() );
    assertTrue( out.get( "message" ).asText().startsWith( "Tray refused the key." ) );
    assertFalse( out.toString().contains( KEY ) );
  }

  @Test
  public void testSaysWhenNothingAnswers() throws Exception {
    int closed;
    try ( ServerSocket s = new ServerSocket( 0 ) ) {
      closed = s.getLocalPort();
    }

    JsonNode out = json( resource().testSettings( body( "url", "http://127.0.0.1:" + closed, "adminToken", KEY ) ) );

    assertFalse( out.get( "ok" ).asBoolean() );
    assertEquals( "url", out.get( "field" ).asText() );
    assertTrue( out.get( "message" ).asText(), out.get( "message" ).asText().startsWith( "Nothing answers at" ) );
  }

  @Test
  public void testSaysWhenSomethingElseAnswers() throws Exception {
    status.set( 404 );
    JsonNode notFound = json( resource().testSettings( body( "url", trayUrl(), "adminToken", KEY ) ) );
    status.set( 401 ); // a sign-in page, such as this Helix server's own address
    body = "<!doctype html><title>HTTP Status 401 – Unauthorized</title>";
    JsonNode signIn = json( resource().testSettings( body( "url", trayUrl(), "adminToken", KEY ) ) );
    status.set( 200 );
    body = "<html>a web server</html>";
    JsonNode html = json( resource().testSettings( body( "url", trayUrl(), "adminToken", KEY ) ) );

    for ( JsonNode out : new JsonNode[] { notFound, signIn, html } ) {
      assertFalse( out.get( "ok" ).asBoolean() );
      assertTrue( out.get( "message" ).asText(), out.get( "message" ).asText().contains( "isn't Tray" ) );
    }
  }

  @Test
  public void testSaysWhenTheHostIsUnknown() throws Exception {
    JsonNode out = json( resource().testSettings( body( "url", "http://no-such-host.invalid:8443", "adminToken", KEY ) ) );

    assertFalse( out.get( "ok" ).asBoolean() );
    assertEquals( "url", out.get( "field" ).asText() );
    assertEquals( "This server doesn't know the host no-such-host.invalid.", out.get( "message" ).asText() );
  }
}
