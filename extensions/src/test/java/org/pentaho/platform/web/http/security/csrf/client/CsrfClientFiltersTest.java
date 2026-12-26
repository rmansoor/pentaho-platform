/* Copyright (c) 2026 CrossWalk Data. All rights reserved. */

package org.pentaho.platform.web.http.security.csrf.client;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import jakarta.ws.rs.client.Client;
import jakarta.ws.rs.client.ClientBuilder;
import jakarta.ws.rs.client.Entity;
import jakarta.ws.rs.core.Response;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

/**
 * Runs the Jersey 3 filters of our CSRF layer against a small server which behaves like the gate and the token
 * endpoint: a session cookie, a token endpoint for {@code /api/repo/files/import}, and a refusal without the token.
 */
public class CsrfClientFiltersTest {

  private HttpServer server;
  private String base;
  private volatile boolean protection;
  private volatile String sessionId;
  private volatile String token;
  private final List<String> requests = Collections.synchronizedList( new ArrayList<>() );

  @Before
  public void setUp() throws IOException {
    protection = true;
    server = HttpServer.create( new InetSocketAddress( "127.0.0.1", 0 ), 0 );
    server.createContext( "/pentaho", this::handle );
    server.start();
    base = "http://127.0.0.1:" + server.getAddress().getPort() + "/pentaho";
  }

  @After
  public void tearDown() {
    server.stop( 0 );
  }

  private void handle( HttpExchange exchange ) throws IOException {
    String path = exchange.getRequestURI().getRawPath();
    requests.add( exchange.getRequestMethod() + " " + path );
    exchange.getRequestBody().readAllBytes();
    String cookie = exchange.getRequestHeaders().getFirst( "Cookie" );
    boolean inSession = sessionId != null && cookie != null && cookie.contains( "JSESSIONID=" + sessionId );

    int status;
    if ( path.equals( "/pentaho/api/csrf/token" ) ) {
      String url = URLDecoder.decode( exchange.getRequestURI().getRawQuery().substring( 4 ), StandardCharsets.UTF_8 );
      if ( protection && url.contains( "/api/repo/files/import" ) ) {
        if ( !inSession ) {
          sessionId = UUID.randomUUID().toString();
          token = UUID.randomUUID().toString();
          exchange.getResponseHeaders().add( "Set-Cookie", "JSESSIONID=" + sessionId + "; Path=/pentaho; HttpOnly" );
        }
        exchange.getResponseHeaders().add( "X-CSRF-HEADER", "X-CSRF-TOKEN" );
        exchange.getResponseHeaders().add( "X-CSRF-PARAM", "_csrf" );
        exchange.getResponseHeaders().add( "X-CSRF-TOKEN", token );
        status = 200;
      } else {
        status = 204;
      }
    } else if ( protection && path.equals( "/pentaho/api/repo/files/import" ) ) {
      status = inSession && token.equals( exchange.getRequestHeaders().getFirst( "X-CSRF-TOKEN" ) ) ? 200 : 403;
    } else {
      status = 200;
    }
    exchange.sendResponseHeaders( status, -1 );
    exchange.close();
  }

  private Client client( boolean withToken ) {
    ClientBuilder builder = ClientBuilder.newBuilder();
    SessionCookieClientFilter cookies = new SessionCookieClientFilter();
    builder.register( cookies );
    if ( withToken ) {
      builder.register( new CsrfTokenClientFilter( base, cookies ) );
    }
    return builder.build();
  }

  private int post( Client client, String path ) {
    try ( Response response = client.target( base + path ).request().post( Entity.text( "x" ) ) ) {
      return response.getStatus();
    }
  }

  @Test
  public void testProtectedPostSucceedsWithTheFilters() {
    Client client = client( true );
    try {
      assertEquals( 200, post( client, "/api/repo/files/import" ) );
      assertEquals( 200, post( client, "/api/repo/files/import" ) );
    } finally {
      client.close();
    }
  }

  @Test
  public void testProtectedPostIsRefusedWithoutTheTokenFilter() {
    Client client = client( false );
    try {
      assertEquals( 403, post( client, "/api/repo/files/import" ) );
    } finally {
      client.close();
    }
  }

  @Test
  public void testCookiesAreKeptAcrossRequests() {
    Client client = client( true );
    try {
      post( client, "/api/repo/files/import" );
      assertNotNull( sessionId );
    } finally {
      client.close();
    }

    SessionCookieClientFilter cookies = new SessionCookieClientFilter();
    Client plain = ClientBuilder.newBuilder().register( cookies ).build();
    try {
      assertNull( cookies.getCookie( "JSESSIONID" ) );
      post( plain, "/api/repo/files/import" );
      post( plain, "/api/repo/files/import" );
      assertEquals( null, cookies.getCookie( "JSESSIONID" ) );

      // a token request starts a session, which the next request then carries
      plain.target( base + "/api/csrf/token" ).queryParam( "url", base + "/api/repo/files/import" ).request().get()
        .close();
      assertEquals( sessionId, cookies.getCookie( "JSESSIONID" ) );
    } finally {
      plain.close();
    }
  }

  @Test
  public void testUnprotectedRequestAndProtectionOffNeedNoToken() {
    Client client = client( true );
    try {
      assertEquals( 200, post( client, "/api/repo/files/tree" ) );
      protection = false;
      assertEquals( 200, post( client, "/api/repo/files/import" ) );
    } finally {
      client.close();
    }
  }

  @Test
  public void testTokenRequestsAreNotRepeatedForTheTokenRequest() {
    Client client = client( true );
    try {
      post( client, "/api/repo/files/import" );
    } finally {
      client.close();
    }
    assertEquals( 1, requests.stream().filter( r -> r.endsWith( "/api/csrf/token" ) ).count() );
  }
}
