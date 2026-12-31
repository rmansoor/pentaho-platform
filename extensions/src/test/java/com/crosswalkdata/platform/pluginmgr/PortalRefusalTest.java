/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.pluginmgr;

import com.sun.net.httpserver.HttpServer;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.pentaho.helix.plugins.catalog.PortalClient;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * CWBA-1233: the portal's refusals, as helix-plugin-core's real PortalClient reports them, are told apart from the
 * portal's own text. A changed sentence in helix-plugin-core fails here.
 */
public class PortalRefusalTest {

  private static final String PORTAL_TEXT = "Send a valid API token: Authorization: Bearer pdil_...";

  private HttpServer portal;
  private int status;
  private String body;

  @Before
  public void start() throws IOException {
    portal = HttpServer.create( new InetSocketAddress( "127.0.0.1", 0 ), 0 );
    portal.createContext( "/", x -> {
      byte[] b = body.getBytes( StandardCharsets.UTF_8 );
      x.sendResponseHeaders( status, b.length == 0 ? -1 : b.length );
      if ( b.length > 0 ) {
        x.getResponseBody().write( b );
      }
      x.close();
    } );
    portal.start();
  }

  @After
  public void stop() {
    portal.stop( 0 );
  }

  /** What the real client throws when the portal answers {@code status} with {@code body}. */
  private String clientMessage( int status, String body ) {
    this.status = status;
    this.body = body;
    try {
      new PortalClient( URI.create( "http://127.0.0.1:" + portal.getAddress().getPort() ), "pdil_x" ).catalog();
      fail( "HTTP " + status + " is not a catalog" );
      return null;
    } catch ( IOException e ) {
      return e.getMessage();
    }
  }

  @Test
  public void eachRefusalOfTheRealClientHasItsCodeAndThePortalsTextApart() {
    String[][] cases = {
      { "401", PortalRefusal.TOKEN },
      { "403", PortalRefusal.FORBIDDEN },
      { "404", PortalRefusal.NOT_FOUND },
      { "503", PortalRefusal.UNAVAILABLE },
      { "500", PortalRefusal.OTHER } };
    for ( String[] c : cases ) {
      int code = Integer.parseInt( c[ 0 ] );
      String message = clientMessage( code, "{\"error\":\"" + PORTAL_TEXT + "\"}" );
      PortalRefusal r = PortalRefusal.of( message ).orElseThrow( () -> new AssertionError( "not recognised: " + message ) );
      assertEquals( message, c[ 1 ], r.code() );
      assertEquals( code, r.status() );
      // CWBA-1340: on 401 the client gives only its own hint, never the portal's API advice
      assertEquals( message, code == 401 ? null : PORTAL_TEXT, r.portalText() );
      assertFalse( r.message(), r.message().contains( "Bearer" ) );

      // without the portal's text
      PortalRefusal plain = PortalRefusal.of( clientMessage( code, "" ) ).orElseThrow();
      assertEquals( c[ 1 ], plain.code() );
      assertNull( plain.portalText() );
      assertEquals( "-", plain.portalTextForLog() );
    }
    assertTrue( PortalRefusal.of( clientMessage( 401, "" ) ).orElseThrow().message().contains( "link again" ) );
  }

  /** CWBA-1434: the portal's reason reaches the page for a 403 only. */
  @Test
  public void onlyA403HasThePortalsReasonForThePage() {
    String reason = "Your portal account is not linked to an organization yet.";
    for ( int code : new int[] { 401, 403, 404, 503, 500 } ) {
      PortalRefusal r = PortalRefusal.of( clientMessage( code, "{\"error\":\"" + reason + "\"}" ) ).orElseThrow();
      assertEquals( "HTTP " + code, code == 403 ? reason : null, r.portalTextToShow() );
    }
    assertNull( PortalRefusal.of( clientMessage( 403, "" ) ).orElseThrow().portalTextToShow() );
    PortalRefusal forged = PortalRefusal.of( "the portal refused this token: line one\nINFO forged " + "x".repeat( 1000 ) )
      .orElseThrow();
    assertFalse( forged.portalTextToShow().contains( "\n" ) );
    assertTrue( forged.portalTextToShow().length() <= RefusalLog.TEXT_LIMIT + 1 );
  }

  @Test
  public void otherFailuresAreNotPortalRefusals() {
    assertFalse( PortalRefusal.of( null ).isPresent() );
    assertFalse( PortalRefusal.of( "Connection refused" ).isPresent() );
    assertFalse( PortalRefusal.of( "That isn't a portal API token (they start with pdil_)" ).isPresent() );
  }

  @Test
  public void thePortalsTextIsOneBoundedLineInTheLog() {
    PortalRefusal r = PortalRefusal.of( "the portal refused this token: line one\nINFO forged " + "x".repeat( 1000 ) )
      .orElseThrow();
    assertEquals( PortalRefusal.FORBIDDEN, r.code() );
    assertFalse( r.portalTextForLog().contains( "\n" ) );
    assertTrue( r.portalTextForLog().length() <= RefusalLog.TEXT_LIMIT + 1 );
  }
}
