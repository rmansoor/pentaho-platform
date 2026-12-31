/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.plugin.services.pluginmgr.manager;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.net.httpserver.HttpServer;
import jakarta.ws.rs.core.Response;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.pentaho.helix.plugins.catalog.CatalogFiles;
import org.pentaho.platform.web.http.api.resources.PluginManagerV1Resource;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.MessageDigest;
import java.security.Signature;
import java.util.Base64;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * The Plugins page's portal catalog through the Plugin Manager API (CWBA-588): link, available, install from the
 * portal through the staged path, with a local stand-in for the license portal. Keys are made at run time: one for
 * packages, one for catalogs.
 */
public class PortalCatalogTest {
  static final String TOKEN = "pdil_" + "s".repeat( 43 );
  static final ObjectMapper JSON = new ObjectMapper();
  /** What the portal's API says to a refused token: for developers, never shown on the Plugins page. */
  static final String PORTAL_TEXT = "Send a valid API token: Authorization: Bearer pdil_...";
  /** A token the portal knows but refuses for the catalog (CWBA-1434), and what it says. */
  static final String FORBIDDEN_TOKEN = "pdil_" + "f".repeat( 43 );
  static final String ORG_TEXT = "Your portal account is not linked to an organization yet.";

  @Rule
  public TemporaryFolder tmp = new TemporaryFolder();

  Path system;
  PluginManagerFolders folders;
  KeyPair packageKey;
  KeyPair catalogKey;
  HttpServer portal;
  String url;
  byte[] catalog;
  byte[] signature;
  /** The catalog's generatedAt; a later one for a newer catalog (CWBA-568). */
  String generatedAt = java.time.Instant.now().minusSeconds( 3600 ).toString();
  final Map<String, byte[]> packages = new HashMap<>();
  boolean script;

  @Before
  public void setUp() throws Exception {
    system = tmp.newFolder( "system" ).toPath();
    folders = new PluginManagerFolders( system );
    Files.createDirectories( folders.root() );
    packageKey = TestHpk.newKey();
    catalogKey = TestHpk.newKey();
    Files.writeString( folders.trustedKeys(), TestHpk.trustedKeysJson( "packages", packageKey ) );
    Files.writeString( folders.root().resolve( CatalogFiles.CATALOG_KEYS ), TestHpk.trustedKeysJson( "catalog",
      catalogKey ) );
    Files.writeString( folders.provides(), "{\"schema\":1,\"product\":\"helix-server\",\"helix\":\"1.0.0\","
      + "\"platform\":\"11.1.0.0\",\"kettle\":\"11.1.0.0\",\"libraries\":[]}" );

    portal = HttpServer.create( new InetSocketAddress( "127.0.0.1", 0 ), 0 );
    url = "http://127.0.0.1:" + portal.getAddress().getPort();
    portal.createContext( "/", x -> {
      String path = x.getRequestURI().getPath();
      boolean authorized = ( "Bearer " + TOKEN ).equals( x.getRequestHeaders().getFirst( "Authorization" ) );
      byte[] body;
      int status = 200;
      if ( ( "Bearer " + FORBIDDEN_TOKEN ).equals( x.getRequestHeaders().getFirst( "Authorization" ) ) ) {
        status = 403;
        body = ( "{\"error\":\"" + ORG_TEXT + "\"}" ).getBytes( StandardCharsets.UTF_8 );
      } else if ( path.equals( "/api/v1/plugins/catalog.json" ) && authorized ) {
        body = catalog;
        x.getResponseHeaders().add( "X-Catalog-Signature", new String( signature, StandardCharsets.US_ASCII ) );
      } else if ( path.startsWith( "/api/v1/plugins/packages/" ) && authorized ) {
        body = ( "{\"url\":\"" + url + "/signed/" + path.substring( path.lastIndexOf( '/' ) + 1 ) + "\"}" )
          .getBytes( StandardCharsets.UTF_8 );
      } else if ( path.startsWith( "/signed/" ) && packages.containsKey( path.substring( 8 ) ) ) {
        body = packages.get( path.substring( 8 ) );
      } else {
        status = authorized ? 404 : 401;
        // like the real portal: a refused token gets the API's developer text (CWBA-1233)
        body = ( authorized ? "{}" : "{\"error\":\"" + PORTAL_TEXT + "\"}" ).getBytes( StandardCharsets.UTF_8 );
      }
      x.sendResponseHeaders( status, body.length );
      x.getResponseBody().write( body );
      x.close();
    } );
    portal.start();
  }

  @After
  public void stop() {
    portal.stop( 0 );
  }

  PluginManagerV1Resource api() {
    return new PluginManagerV1Resource() {
      @Override
      protected boolean allowed() {
        return true;
      }

      @Override
      protected boolean scriptCaller() {
        return script;
      }

      @Override
      protected String user() {
        return "admin";
      }

      @Override
      protected PluginManagerFolders folders() {
        return folders;
      }
    };
  }

  /** A signed server package published at {@code assetId}; returns its SHA-256. */
  String publish( String assetId, String id, String version ) throws Exception {
    Path dir = tmp.newFolder().toPath();
    byte[] bytes = Files.readAllBytes( TestHpk.server( id, version ).signedBy( packageKey ).write( dir ) );
    packages.put( assetId, bytes );
    return HexFormat.of().formatHex( MessageDigest.getInstance( "SHA-256" ).digest( bytes ) );
  }

  /** The portal's catalog format, catalogVersion 1, signed with {@code signer}. */
  void serve( KeyPair signer, Object[]... versions ) throws Exception {
    ObjectNode root = JSON.createObjectNode();
    root.put( "catalogVersion", 1 );
    root.put( "generatedAt", generatedAt );
    root.put( "publisher", url );
    ObjectNode p = root.putArray( "plugins" ).addObject();
    p.put( "id", "sales" );
    p.put( "name", "Sales reports" );
    p.put( "kind", "server" );
    p.put( "license", "none" );
    ArrayNode list = p.putArray( "versions" );
    for ( Object[] v : versions ) {
      ObjectNode e = list.addObject();
      e.put( "version", (String) v[ 0 ] );
      e.put( "channel", "stable" );
      e.put( "file", "sales-" + v[ 0 ] + ".hpk" );
      e.put( "sha256", (String) v[ 1 ] );
      e.put( "size", 100 );
      e.putObject( "requires" ).put( "helix", (String) v[ 2 ] );
      e.put( "withdrawn", false );
      e.put( "download", "/api/v1/plugins/packages/" + v[ 3 ] );
    }
    catalog = JSON.writeValueAsBytes( root );
    Signature s = Signature.getInstance( "SHA256withECDSA" );
    s.initSign( signer.getPrivate() );
    s.update( catalog );
    signature = Base64.getEncoder().encode( s.sign() );
  }

  static JsonNode body( Response r ) throws Exception {
    return r.getEntity() == null ? JSON.createObjectNode() : JSON.readTree( (String) r.getEntity() );
  }

  Response link() {
    return api().linkPortal( "{\"portal\":\"" + url + "\",\"token\":\"" + TOKEN + "\"}" );
  }

  @Test
  public void aLinkedServerSeesWhatItCanRunAndInstallsItThroughTheStagedPath() throws Exception {
    serve( catalogKey, new Object[] { "1.0.0", publish( "71", "sales", "1.0.0" ), ">=1.0.0 <2.0.0", 71 },
      new Object[] { "2.0.0", publish( "72", "sales", "2.0.0" ), ">=2.0.0 <3.0.0", 72 } );
    assertFalse( body( api().portal() ).get( "linked" ).asBoolean() );
    Response r = api().available( false );
    assertEquals( 409, r.getStatus() );
    assertTrue( body( r ).get( "error" ).asText().contains( "isn't linked" ) );

    r = link();
    assertEquals( 200, r.getStatus() );
    JsonNode status = body( r );
    assertTrue( status.get( "linked" ).asBoolean() );
    assertEquals( url, status.get( "portal" ).asText() );
    assertEquals( "admin", status.get( "linkedBy" ).asText() );
    assertEquals( 1, status.get( "catalogKeys" ).asInt() );
    assertFalse( "the token is never answered", r.getEntity().toString().contains( TOKEN ) );

    r = api().available( false );
    assertEquals( 200, r.getStatus() );
    JsonNode offer = body( r ).get( "available" ).get( 0 );
    assertEquals( "sales", offer.get( "id" ).asText() );
    assertEquals( "1.0.0", offer.get( "version" ).asText() );
    assertEquals( "2.0.0", offer.get( "newerVersion" ).asText() );
    assertTrue( offer.get( "newerNotHere" ).get( 0 ).asText().contains( "Helix" ) );
    assertEquals( "catalog", body( r ).get( "signedBy" ).asText() );

    r = api().installFromPortal( "{\"id\":\"sales\"}" );
    assertEquals( r.getEntity().toString(), 200, r.getStatus() );
    JsonNode staged = body( r );
    assertEquals( "install", staged.get( "action" ).asText() );
    assertEquals( "1.0.0", staged.get( "version" ).asText() );
    assertEquals( "packages", staged.get( "signedBy" ).asText() );
    assertTrue( staged.get( "restartNeeded" ).asBoolean() );
    assertTrue( Files.isDirectory( folders.pending( "sales" ) ) );
    assertTrue( Files.readString( folders.action( "sales" ) ).contains( "portal:" + url + "/sales-1.0.0.hpk" ) );
    try ( var left = Files.list( folders.uploads() ) ) {
      assertEquals( "the download is deleted after staging", 0, left.count() );
    }

    r = api().installFromPortal( "{\"id\":\"sales\",\"version\":\"9.9.9\"}" );
    assertEquals( 422, r.getStatus() );
    assertTrue( body( r ).get( "refusals" ).get( 0 ).get( "message" ).asText().contains( "isn't in the portal's catalog" ) );
    assertEquals( 422, api().installFromPortal( "{\"id\":\"../etc\"}" ).getStatus() );
  }

  /** CWBA-568: with catalog-mirror set, the catalog and packages come from a plain web folder; no link, no token. */
  @Test
  public void aServerWithACatalogMirrorInstallsFromItWithoutALink() throws Exception {
    serve( catalogKey, new Object[] { "1.0.0", publish( "71", "sales", "1.0.0" ), ">=1.0.0 <2.0.0", 71 } );
    Path folder = tmp.newFolder( "mirror" ).toPath();
    Files.write( folder.resolve( "catalog.json" ), catalog );
    Files.write( folder.resolve( "catalog.json.sig" ), signature );
    Files.createDirectories( folder.resolve( "packages" ) );
    Files.write( folder.resolve( "packages/sales-1.0.0.hpk" ), packages.get( "71" ) );
    java.util.List<String> auth = new java.util.concurrent.CopyOnWriteArrayList<>();
    HttpServer web = HttpServer.create( new InetSocketAddress( "127.0.0.1", 0 ), 0 );
    String mirror = "http://127.0.0.1:" + web.getAddress().getPort() + "/m";
    web.createContext( "/m/", x -> {
      auth.add( String.valueOf( x.getRequestHeaders().getFirst( "Authorization" ) ) );
      Path f = folder.resolve( x.getRequestURI().getPath().substring( 3 ) ).normalize();
      byte[] b = f.startsWith( folder ) && Files.isRegularFile( f ) ? Files.readAllBytes( f ) : null;
      x.sendResponseHeaders( b == null ? 404 : 200, b == null ? -1 : b.length );
      if ( b != null ) x.getResponseBody().write( b );
      x.close();
    } );
    web.start();
    try {
      Files.writeString( folders.root().resolve( "plugin-manager.properties" ), "catalog-mirror=" + mirror + "\n" );
      JsonNode status = body( api().portal() );
      assertFalse( status.get( "linked" ).asBoolean() );
      assertEquals( mirror, status.get( "mirror" ).asText() );

      Response r = api().available( false );
      assertEquals( r.getEntity().toString(), 200, r.getStatus() );
      assertEquals( "mirror", body( r ).get( "source" ).asText() );
      assertEquals( mirror, body( r ).get( "mirror" ).asText() );
      assertEquals( "1.0.0", body( r ).get( "available" ).get( 0 ).get( "version" ).asText() );

      r = api().installFromPortal( "{\"id\":\"sales\"}" );
      assertEquals( r.getEntity().toString(), 200, r.getStatus() );
      assertEquals( "packages", body( r ).get( "signedBy" ).asText() );
      assertTrue( Files.readString( folders.action( "sales" ) ).contains( "mirror:" + mirror + "/sales-1.0.0.hpk" ) );
      assertTrue( "no token goes to a mirror: " + auth, auth.stream().allMatch( "null"::equals ) );

      // a mirror that serves another package than the catalog names is refused, and nothing is left
      api().cancel( "sales" );
      Files.write( folder.resolve( "packages/sales-1.0.0.hpk" ), "not the package".getBytes( StandardCharsets.UTF_8 ) );
      r = api().installFromPortal( "{\"id\":\"sales\"}" );
      assertEquals( 422, r.getStatus() );
      assertEquals( "BAD_CHECKSUM", body( r ).get( "refusals" ).get( 0 ).get( "reason" ).asText() );
      try ( var left = Files.list( folders.uploads() ) ) {
        assertEquals( 0, left.count() );
      }
    } finally {
      web.stop( 0 );
    }
  }

  /** CWBA-1432: a catalog mirror nothing answers at is named as the mirror, not the portal, with a code the page reads. */
  @Test
  public void aMirrorThatCantBeReachedIsNamedWithItsAddress() throws Exception {
    int port;
    try ( java.net.ServerSocket free = new java.net.ServerSocket( 0, 1, java.net.InetAddress.getLoopbackAddress() ) ) {
      port = free.getLocalPort();
    }
    String mirror = "http://127.0.0.1:" + port + "/helix-mirror";
    Files.writeString( folders.root().resolve( "plugin-manager.properties" ), "catalog-mirror=" + mirror + "\n" );

    JsonNode status = body( api().portal() );
    assertEquals( mirror, status.get( "mirror" ).asText() );
    assertTrue( status.get( "mirrorProblem" ).isNull() );

    Response r = api().available( false );
    assertEquals( 502, r.getStatus() );
    assertEquals( "application/json", String.valueOf( r.getMediaType() ) );
    JsonNode b = body( r );
    assertEquals( "MIRROR_UNREACHABLE", b.get( "code" ).asText() );
    assertEquals( mirror, b.get( "mirror" ).asText() );
    String said = b.get( "error" ).asText();
    assertTrue( said, said.startsWith( "The catalog mirror " + mirror ) );
    assertTrue( said, said.contains( "catalog-mirror in plugin-manager.properties" ) );
    assertFalse( "says what happened: " + said, said.endsWith( ": " ) || said.endsWith( ": )" ) );

    r = api().installFromPortal( "{\"id\":\"sales\"}" );
    assertEquals( 502, r.getStatus() );
    assertEquals( "MIRROR_UNREACHABLE", body( r ).get( "code" ).asText() );
  }

  /** CWBA-1432: a mirror address that isn't allowed (http to another host) says so on every call, never a bare 500. */
  @Test
  public void aMirrorAddressThatIsntAllowedSaysSo() throws Exception {
    String mirror = "http://mirror.example.internal/helix-mirror";
    Files.writeString( folders.root().resolve( "plugin-manager.properties" ), "catalog-mirror=" + mirror + "\n" );

    Response s = api().portal();
    assertEquals( 200, s.getStatus() );
    JsonNode status = body( s );
    assertEquals( "the address as written", mirror, status.get( "mirror" ).asText() );
    assertEquals( "NOT_ALLOWED", status.get( "mirrorProblem" ).asText() );
    assertFalse( status.get( "linked" ).asBoolean() );

    for ( Response r : new Response[] { api().available( false ), api().installFromPortal( "{\"id\":\"sales\"}" ) } ) {
      assertEquals( 409, r.getStatus() );
      JsonNode b = body( r );
      assertEquals( "MIRROR_NOT_ALLOWED", b.get( "code" ).asText() );
      assertEquals( mirror, b.get( "mirror" ).asText() );
      assertTrue( b.get( "error" ).asText(), b.get( "error" ).asText().contains(
        "catalog-mirror: The mirror address must be https://host[/path] (http only to this computer)" ) );
    }
  }

  @Test
  public void aCatalogSignedWithAnotherKeyIsRefused() throws Exception {
    // the package key is trusted for packages, not for catalogs
    serve( packageKey, new Object[] { "1.0.0", publish( "71", "sales", "1.0.0" ), ">=1.0.0 <2.0.0", 71 } );
    link();
    Response r = api().available( false );
    assertEquals( 422, r.getStatus() );
    assertEquals( "SIGNATURE", body( r ).get( "refusals" ).get( 0 ).get( "reason" ).asText() );
    assertEquals( 422, api().installFromPortal( "{\"id\":\"sales\"}" ).getStatus() );
    assertFalse( Files.exists( folders.pending( "sales" ) ) );
  }

  /** CWBA-568: the catalog's age, with a warning past 7 days; an older catalog than one already read is refused. */
  @Test
  public void anOldCatalogIsAWarningAndAnOlderOneIsRefused() throws Exception {
    String sha = publish( "71", "sales", "1.0.0" );
    generatedAt = java.time.Instant.now().minus( java.time.Duration.ofDays( 9 ) ).toString();
    serve( catalogKey, new Object[] { "1.0.0", sha, ">=1.0.0 <2.0.0", 71 } );
    link();
    Response r = api().available( false );
    assertEquals( 200, r.getStatus() );
    assertEquals( 9, body( r ).get( "ageDays" ).asInt() );
    assertTrue( body( r ).get( "old" ).asBoolean() );
    assertTrue( body( r ).get( "ageWarning" ).asText().contains( "generated 9 days ago" ) );
    assertEquals( generatedAt, body( api().portal() ).get( "catalogGeneratedAt" ).asText() );

    String newer = java.time.Instant.now().minusSeconds( 60 ).toString();
    generatedAt = newer;
    serve( catalogKey, new Object[] { "1.0.0", sha, ">=1.0.0 <2.0.0", 71 },
      new Object[] { "1.0.1", publish( "72", "sales", "1.0.1" ), ">=1.0.0 <2.0.0", 72 } );
    r = api().available( false );
    assertFalse( body( r ).get( "old" ).asBoolean() );
    assertTrue( body( r ).get( "ageWarning" ).isNull() );

    // an older catalog with other content, correctly signed, is refused
    generatedAt = java.time.Instant.now().minus( java.time.Duration.ofDays( 9 ) ).toString();
    serve( catalogKey, new Object[] { "1.0.0", sha, ">=1.0.0 <2.0.0", 71 } );
    r = api().available( false );
    assertEquals( 422, r.getStatus() );
    assertTrue( body( r ).get( "refusals" ).get( 0 ).get( "message" ).asText().contains( "before the one this"
      + " installation already read (" + newer + ")" ) );
    assertEquals( 422, api().installFromPortal( "{\"id\":\"sales\"}" ).getStatus() );
    assertFalse( Files.exists( folders.pending( "sales" ) ) );
  }

  @Test
  public void onlyPeopleLinkAndUnlinkAndABadTokenIsRefused() throws Exception {
    Response r = api().linkPortal( "{\"portal\":\"" + url + "\",\"token\":\"ghp_not_a_portal_token\"}" );
    assertEquals( 400, r.getStatus() );
    assertTrue( body( r ).get( "error" ).asText().contains( "portal API token" ) );
    assertEquals( 400, api().linkPortal( "{\"portal\":\"http://portal.example.test\",\"token\":\"" + TOKEN + "\"}" )
      .getStatus() );

    script = true;
    assertEquals( 403, link().getStatus() );
    script = false;
    assertEquals( 200, link().getStatus() );
    script = true;
    assertEquals( 403, api().unlinkPortal().getStatus() );
    // a script may read what is available
    serve( catalogKey, new Object[] { "1.0.0", publish( "71", "sales", "1.0.0" ), ">=1.0.0 <2.0.0", 71 } );
    assertEquals( 200, api().available( false ).getStatus() );
    script = false;
    assertEquals( 204, api().unlinkPortal().getStatus() );
    assertEquals( 404, api().unlinkPortal().getStatus() );
    assertFalse( Files.exists( folders.root().resolve( CatalogFiles.LINK_TOKEN ) ) );
  }

  /** CWBA-1434: for a 403 the portal's own reason is on the answer, next to the hint; the 401 has none. */
  @Test
  public void aPortalThatForbidsTheCallAnswers502WithThePortalsReason() throws Exception {
    Files.writeString( folders.root().resolve( CatalogFiles.LINK ), "{\"portal\":\"" + url + "\"}" );
    Path token = folders.root().resolve( CatalogFiles.LINK_TOKEN );
    Files.writeString( token, FORBIDDEN_TOKEN );
    if ( Files.getFileStore( token ).supportsFileAttributeView( "posix" ) ) {
      Files.setPosixFilePermissions( token, java.nio.file.attribute.PosixFilePermissions.fromString( "rw-------" ) );
    }
    Response r = api().available( false );
    assertEquals( 502, r.getStatus() );
    JsonNode b = body( r );
    assertEquals( "portal-forbidden", b.get( "code" ).asText() );
    assertEquals( 403, b.get( "portalStatus" ).asInt() );
    assertEquals( "the portal refused this token", b.get( "error" ).asText() );
    assertEquals( ORG_TEXT, b.get( "portalText" ).asText() );
  }

  @Test
  public void aPortalThatRefusesTheTokenAnswers502WithItsReason() throws Exception {
    Files.writeString( folders.root().resolve( CatalogFiles.LINK ), "{\"portal\":\"" + url + "\"}" );
    Path token = folders.root().resolve( CatalogFiles.LINK_TOKEN );
    Files.writeString( token, "pdil_" + "w".repeat( 43 ) );
    if ( Files.getFileStore( token ).supportsFileAttributeView( "posix" ) ) {
      Files.setPosixFilePermissions( token, java.nio.file.attribute.PosixFilePermissions.fromString( "rw-------" ) );
    }
    java.util.List<String> logged = new java.util.ArrayList<>();
    Response r = logging( logged, () -> api().available( false ) );
    assertEquals( 502, r.getStatus() );
    JsonNode b = body( r );
    assertTrue( b.toString(), b.get( "error" ).asText().contains( "link again" ) );
    // CWBA-1233: a code the page translates, and none of the portal's own text
    assertEquals( "portal-token-refused", b.get( "code" ).asText() );
    assertEquals( 401, b.get( "portalStatus" ).asInt() );
    assertFalse( b.toString(), b.toString().contains( "Bearer" ) );
    assertFalse( b.toString(), b.has( "portalText" ) );
    // which goes to the server log, at INFO
    // CWBA-1340: the client no longer passes on the portal's 401 text, so the log names the code only
    assertTrue( logged.toString(), logged.stream().anyMatch( l -> l.startsWith( "INFO " ) && l.contains( "portal-token-refused" ) ) );
    assertFalse( logged.toString(), logged.stream().anyMatch( l -> l.contains( PORTAL_TEXT ) ) );
  }

  /** Runs {@code call}, adding what the Plugin Manager API logs to {@code lines} ("LEVEL message"). */
  static <T> T logging( java.util.List<String> lines, java.util.concurrent.Callable<T> call ) throws Exception {
    String name = PluginManagerV1Resource.class.getName();
    org.apache.logging.log4j.core.LoggerContext ctx =
      (org.apache.logging.log4j.core.LoggerContext) org.apache.logging.log4j.LogManager.getContext( false );
    org.apache.logging.log4j.core.config.Configuration config = ctx.getConfiguration();
    org.apache.logging.log4j.core.config.LoggerConfig own = new org.apache.logging.log4j.core.config.LoggerConfig( name,
      org.apache.logging.log4j.Level.INFO, true );
    org.apache.logging.log4j.core.appender.AbstractAppender appender =
      new org.apache.logging.log4j.core.appender.AbstractAppender( "CWBA-1233", null, null, true,
        org.apache.logging.log4j.core.config.Property.EMPTY_ARRAY ) {
        @Override
        public void append( org.apache.logging.log4j.core.LogEvent event ) {
          lines.add( event.getLevel() + " " + event.getMessage().getFormattedMessage() );
        }
      };
    appender.start();
    own.addAppender( appender, org.apache.logging.log4j.Level.INFO, null );
    boolean added = config.getLoggers().get( name ) == null;
    if ( added ) {
      config.addLogger( name, own );
    } else {
      config.getLoggerConfig( name ).addAppender( appender, org.apache.logging.log4j.Level.INFO, null );
    }
    ctx.updateLoggers();
    try {
      return call.call();
    } finally {
      if ( added ) {
        config.removeLogger( name );
      } else {
        config.getLoggerConfig( name ).removeAppender( appender.getName() );
      }
      ctx.updateLoggers();
      appender.stop();
    }
  }
}
