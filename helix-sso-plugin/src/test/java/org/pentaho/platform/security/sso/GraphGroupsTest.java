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
package org.pentaho.platform.security.sso;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.core.oidc.OidcIdToken;
import org.springframework.security.oauth2.core.oidc.OidcUserInfo;
import org.springframework.security.oauth2.core.oidc.user.DefaultOidcUser;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.stream.Collectors;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/** The groups of someone in too many for the ID token, read from a stand-in for Microsoft Graph (CWBA-355). */
public class GraphGroupsTest {

  private static final String TENANT = "72f988bf-86f1-41af-91ab-2d7cd011db47";
  private static final String ALICE = "11111111-aaaa-4aaa-8aaa-000000000001";
  private static final String TOKEN = "secret-access-token";
  private static final String ADMINS = "aaaaaaaa-0000-4000-8000-00000000000a";
  private static final String ANALYSTS = "bbbbbbbb-0000-4000-8000-00000000000b";
  private static final String MEMBERS = "/v1.0/me/transitiveMemberOf?$select=id&$top=999";

  private interface Answer {
    void send( HttpExchange e ) throws IOException;
  }

  private HttpServer graph;
  private HttpServer elsewhere;
  private final ExecutorService threads = Executors.newCachedThreadPool();
  private final Map<String, Answer> answers = new HashMap<>();
  /** What each server was asked: path and query, and the Authorization header. */
  private final List<String> asked = new CopyOnWriteArrayList<>();
  private final List<String> askedElsewhere = new CopyOnWriteArrayList<>();

  @Before
  public void start() throws Exception {
    graph = server( asked );
    elsewhere = server( askedElsewhere );
    answers.put( "/v1.0/me?$select=id", json( 200, "{\"id\":\"" + ALICE.toUpperCase() + "\"}" ) );
    answers.put( MEMBERS, json( 200, page( null, group( ANALYSTS ) ) ) );
  }

  private HttpServer server( List<String> log ) throws IOException {
    HttpServer s = HttpServer.create( new InetSocketAddress( InetAddress.getLoopbackAddress(), 0 ), 0 );
    s.setExecutor( threads );
    s.createContext( "/", e -> {
      String path = e.getRequestURI().toString();
      log.add( path + " " + e.getRequestHeaders().getFirst( "Authorization" ) );
      answers.getOrDefault( path, json( 404, "{}" ) ).send( e );
      e.close();
    } );
    s.start();
    return s;
  }

  @After
  public void stop() {
    graph.stop( 0 );
    elsewhere.stop( 0 );
    threads.shutdownNow();
  }

  private static URI address( HttpServer s ) {
    return URI.create( "http://127.0.0.1:" + s.getAddress().getPort() );
  }

  private static Answer json( int status, String body ) {
    return e -> {
      byte[] bytes = body.getBytes( StandardCharsets.UTF_8 );
      e.getResponseHeaders().add( "Content-Type", "application/json" );
      e.sendResponseHeaders( status, bytes.length );
      e.getResponseBody().write( bytes );
    };
  }

  private static String group( String id ) {
    return "{\"@odata.type\":\"#microsoft.graph.group\",\"id\":\"" + id + "\"}";
  }

  private static String page( String next, String... members ) {
    return "{\"value\":[" + String.join( ",", members ) + "]" + ( next == null ? "" : ",\"@odata.nextLink\":\"" + next + "\"" ) + "}";
  }

  private GraphGroups lookup( Duration limit, int max, int bytes ) {
    return new GraphGroups( r -> address( graph ), limit, max, bytes );
  }

  private GraphGroups lookup() {
    return lookup( Duration.ofSeconds( 10 ), 5, 10_000 );
  }

  private static final EntraIdentity WHO = new EntraIdentity( TENANT, ALICE );

  private void assertUnavailable( GraphGroups lookup, String why ) {
    try {
      lookup.groupsOf( null, TOKEN, WHO );
      fail( "expected: " + why );
    } catch ( GraphGroups.Unavailable e ) {
      assertTrue( e.getMessage(), e.getMessage().contains( why ) );
      assertFalse( "the token is never in a message", e.getMessage().contains( TOKEN ) );
      assertNull( e.getCause() );
    }
  }

  // --- reading Graph ---

  @Test
  public void readsEveryPageAndOnlyGroups() throws Exception {
    String second = address( graph ) + "/v1.0/me/transitiveMemberOf?$skiptoken=2";
    answers.put( MEMBERS, json( 200, page( second, group( ANALYSTS.toUpperCase() ),
      "{\"@odata.type\":\"#microsoft.graph.directoryRole\",\"id\":\"cccccccc-0000-4000-8000-00000000000c\"}" ) ) );
    answers.put( "/v1.0/me/transitiveMemberOf?$skiptoken=2", json( 200, page( null, group( ADMINS ), group( ANALYSTS ) ) ) );
    assertEquals( Set.of( ANALYSTS, ADMINS ), lookup().groupsOf( null, TOKEN, WHO ) );
    assertEquals( 3, asked.size() );
    assertTrue( asked.stream().allMatch( a -> a.endsWith( " Bearer " + TOKEN ) ) );
  }

  @Test
  public void aTokenOfAnotherAccountIsNotUsed() {
    answers.put( "/v1.0/me?$select=id", json( 200, "{\"id\":\"" + ADMINS + "\"}" ) );
    assertUnavailable( lookup(), "another account" );
    answers.put( "/v1.0/me?$select=id", json( 200, "{}" ) );
    assertUnavailable( lookup(), "another account" );
    assertTrue( "their groups are not asked for", asked.stream().noneMatch( a -> a.contains( "transitiveMemberOf" ) ) );
  }

  @Test
  public void theTokenNeverLeavesTheGraphAddress() {
    String other = address( elsewhere ).toString();
    for ( String next : List.of( other + MEMBERS, "//127.0.0.1:" + elsewhere.getAddress().getPort() + "/x",
      address( graph ).toString().replace( "http:", "https:" ) + "/x", "/v1.0/x",
      address( graph ).toString().replace( "http://", "http://user@" ) + "/x", "not a link" ) ) {
      answers.put( MEMBERS, json( 200, page( next, group( ANALYSTS ) ) ) );
      assertUnavailable( lookup(), "next-page link" );
    }
    // redirects, on either call
    Answer redirect = e -> {
      e.getResponseHeaders().add( "Location", other + MEMBERS );
      e.sendResponseHeaders( 302, -1 );
    };
    answers.put( MEMBERS, redirect );
    assertUnavailable( lookup(), "answered 302" );
    answers.put( "/v1.0/me?$select=id", redirect );
    assertUnavailable( lookup(), "answered 302" );
    assertEquals( List.of(), askedElsewhere );
  }

  @Test
  public void refusalsAndNonsenseAreFailures() {
    answers.put( MEMBERS, json( 403, "{\"error\":{\"code\":\"Authorization_RequestDenied\",\"message\":\"private\"}}" ) );
    assertUnavailable( lookup(), "answered 403 Authorization_RequestDenied" );
    answers.put( MEMBERS, json( 401, "{\"error\":{\"code\":\"" + TOKEN + "\\nforged log line\"}}" ) );
    assertUnavailable( lookup(), "answered 401" );
    answers.put( MEMBERS, json( 200, "<html>" ) );
    assertUnavailable( lookup(), "not a JSON object" );
    answers.put( MEMBERS, json( 200, "" ) );
    assertUnavailable( lookup(), "not a JSON object" );
    answers.put( MEMBERS, json( 200, "{}" ) );
    assertUnavailable( lookup(), "no list" );
    answers.put( MEMBERS, json( 200, page( null, group( "x" ) ) ) );
    assertUnavailable( lookup(), "without an id" );
    answers.put( MEMBERS, json( 200, page( null, "{\"id\":\"" + ADMINS + "\"}" ) ) );
    assertUnavailable( lookup(), "does not say" );
    graph.stop( 0 );
    assertUnavailable( lookup(), "could not read" );
  }

  @Test
  public void aFailureOnALaterPageLeavesNoGroupsAtAll() {
    answers.put( MEMBERS, json( 200, page( address( graph ) + "/v1.0/gone", group( ADMINS ) ) ) );
    assertUnavailable( lookup(), "answered 404" );
  }

  @Test
  public void tooManyTooLongOrEndlessIsGivenUp() {
    String g = group( ANALYSTS );
    answers.put( MEMBERS, json( 200, page( null, g, g, g, g, g, g ) ) );
    assertUnavailable( lookup(), "more than 5" );
    // the count runs over pages
    answers.put( MEMBERS, json( 200, page( address( graph ) + "/v1.0/p2", g, g, g ) ) );
    answers.put( "/v1.0/p2", json( 200, page( null, g, g, g ) ) );
    assertUnavailable( lookup(), "more than 5" );
    answers.put( MEMBERS, json( 200, page( address( graph ) + MEMBERS ) ) );
    assertUnavailable( lookup(), "repeats a page" );
    answers.put( MEMBERS, json( 200, page( null, g ) + " ".repeat( 20_000 ) ) );
    assertUnavailable( lookup(), "could not read" );
  }

  @Test( timeout = 20_000 )
  public void aSlowAnswerIsGivenUpHeadersAndBodyAlike() {
    long start = System.nanoTime();
    Answer silent = e -> pause( 5_000 );
    answers.put( MEMBERS, silent );
    assertUnavailable( lookup( Duration.ofMillis( 700 ), 5, 10_000 ), "within 700 ms" );
    answers.put( MEMBERS, e -> {
      e.sendResponseHeaders( 200, 0 );
      e.getResponseBody().write( '{' );
      e.getResponseBody().flush();
      pause( 5_000 );
    } );
    assertUnavailable( lookup( Duration.ofMillis( 700 ), 5, 10_000 ), "within 700 ms" );
    assertTrue( Duration.ofNanos( System.nanoTime() - start ).toMillis() < 4_500 );
  }

  private static void pause( long ms ) {
    try {
      Thread.sleep( ms );
    } catch ( InterruptedException e ) {
      Thread.currentThread().interrupt();
    }
  }

  @Test
  public void anUnsendableTokenIsNotQuoted() {
    try {
      lookup().groupsOf( null, "bad\ntoken", WHO );
      fail( "expected a failure" );
    } catch ( GraphGroups.Unavailable e ) {
      assertFalse( e.getMessage(), e.getMessage().contains( "bad" ) );
    }
  }

  // --- at sign-in ---

  private final FederatedUserStore store = new FederatedUserStore( new InMemoryPersistence(), null, true, java.time.Clock.systemUTC() );

  private HelixOidcUserService service( String... extra ) {
    Properties p = new Properties();
    p.setProperty( "sso.registrations", "ms,kc" );
    p.setProperty( "sso.registration.ms.provider", "entra" );
    p.setProperty( "sso.registration.ms.tenant", TENANT );
    p.setProperty( "sso.registration.ms.client-id", "helix" );
    p.setProperty( "sso.registration.kc.issuer-uri", "https://idp.example/kc" );
    p.setProperty( "sso.registration.kc.client-id", "helix" );
    p.setProperty( "sso.registration.kc.graph-groups", "true" );
    p.setProperty( "sso.role-map." + ANALYSTS, "Business Analyst" );
    for ( int i = 0; i < extra.length; i += 2 ) {
      p.setProperty( "sso.registration.ms." + extra[ i ], extra[ i + 1 ] );
    }
    SsoSettings settings = new SsoSettings( p, n -> null );
    return new HelixOidcUserService( settings, new RoleMapper( settings ), store, "suzy"::equals, name -> { }, lookup(),
      new NamedUserRoles( settings ), new TenantRoles( settings, new RoleMapper( settings ) ) );
  }

  /** A token of someone in too many groups: Entra names where to ask, which Helix does not use. */
  private OidcUser overage( Map<String, Object> extra ) {
    Map<String, Object> claims = new HashMap<>();
    claims.put( "sub", "sub-alice" );
    claims.put( "preferred_username", "alice@contoso.com" );
    claims.put( "tid", TENANT );
    claims.put( "oid", ALICE );
    claims.put( "_claim_names", Map.of( "groups", "src1" ) );
    claims.put( "_claim_sources", Map.of( "src1", Map.of( "endpoint", address( elsewhere ) + "/users/x/getMemberObjects" ) ) );
    claims.putAll( extra );
    return new DefaultOidcUser( List.of(), new OidcIdToken( "id", Instant.now(), Instant.now().plusSeconds( 60 ), claims ), "sub" );
  }

  private static Set<String> roles( OidcUser user ) {
    return user.getAuthorities().stream().map( GrantedAuthority::getAuthority ).collect( Collectors.toSet() );
  }

  @Test
  public void turnedOnTheGroupsFromGraphGiveTheRoles() {
    OidcUser user = service( "graph-groups", "true" ).toPentahoUser( overage( Map.of() ), "ms", TOKEN );
    assertEquals( Set.of( "Business Analyst", "Authenticated" ), roles( user ) );
    assertEquals( List.of( "Business Analyst", "Authenticated" ), store.rolesFor( "alice@contoso.com" ) );
    assertEquals( "the link in the token is not used", List.of(), askedElsewhere );
    assertFalse( user.getAttributes().toString().contains( TOKEN ) );
  }

  @Test
  public void whenGraphFailsOnlyTheDefaultRoleIsGiven() {
    HelixOidcUserService s = service( "graph-groups", "true" );
    s.toPentahoUser( overage( Map.of() ), "ms", TOKEN );
    answers.put( MEMBERS, json( 503, "{}" ) );
    assertEquals( Set.of( "Authenticated" ), roles( s.toPentahoUser( overage( Map.of() ), "ms", TOKEN ) ) );
    assertEquals( List.of( "Authenticated" ), store.rolesFor( "alice@contoso.com" ) );
    assertEquals( Set.of( "Authenticated" ), roles( s.toPentahoUser( overage( Map.of() ), "ms", null ) ) );
  }

  @Test
  public void graphIsAskedOnlyWhenTurnedOnAndGroupsWereLeftOut() {
    assertEquals( Set.of( "Authenticated" ), roles( service().toPentahoUser( overage( Map.of() ), "ms", TOKEN ) ) );
    HelixOidcUserService on = service( "graph-groups", "true" );
    // the groups are in the token
    assertEquals( Set.of( "Business Analyst", "Authenticated" ),
      roles( on.toPentahoUser( overage( Map.of( "groups", List.of( ANALYSTS ) ) ), "ms", TOKEN ) ) );
    // the user simply has none
    assertEquals( Set.of( "Authenticated" ), roles( on.toPentahoUser( overage( Map.of( "_claim_names", Map.of() ) ), "ms", TOKEN ) ) );
    // only the unsigned userinfo answer says so
    OidcUser plain = overage( Map.of( "_claim_names", Map.of() ) );
    Map<String, Object> claims = new HashMap<>( plain.getIdToken().getClaims() );
    claims.remove( "_claim_names" );
    on.toPentahoUser( new DefaultOidcUser( List.of(), new OidcIdToken( "id", Instant.now(), Instant.now().plusSeconds( 60 ), claims ),
      new OidcUserInfo( Map.of( "sub", "sub-alice", "_claim_names", Map.of( "groups", "src1" ) ) ), "sub" ), "ms", TOKEN );
    // roles come from app roles, not from groups
    service( "graph-groups", "true", "groups-claim", "roles" ).toPentahoUser( overage( Map.of() ), "ms", TOKEN );
    // another kind of provider
    on.toPentahoUser( overage( Map.of( "preferred_username", "kim" ) ), "kc", TOKEN );
    assertEquals( List.of(), asked );
  }

  @Test
  public void someoneRefusedIsNotLookedUp() {
    HelixOidcUserService s = service( "graph-groups", "true" );
    for ( String name : List.of( "admin", "suzy" ) ) {
      try {
        s.toPentahoUser( overage( Map.of( "preferred_username", name ) ), "ms", TOKEN );
        fail( name + " must be refused" );
      } catch ( org.springframework.security.oauth2.core.OAuth2AuthenticationException expected ) {
        // refused
      }
    }
    assertEquals( List.of(), asked );
  }

  // --- settings ---

  private static SsoSettings.Registration registration( String... extra ) {
    Properties p = new Properties();
    p.setProperty( "sso.registrations", "ms" );
    p.setProperty( "sso.registration.ms.client-id", "helix" );
    for ( int i = 0; i < extra.length; i += 2 ) {
      p.setProperty( "sso.registration.ms." + extra[ i ], extra[ i + 1 ] );
    }
    return new SsoSettings( p, n -> null ).registration( "ms" );
  }

  @Test
  public void offUnlessTurnedOnAndThenAsksForTheGraphPermission() {
    SsoSettings.Registration off = registration( "provider", "entra", "tenant", TENANT );
    assertNull( off.graphHost );
    assertEquals( Set.of( "openid", "profile", "email" ), off.scopes );
    SsoSettings.Registration on = registration( "provider", "entra", "tenant", TENANT, "graph-groups", "true" );
    assertEquals( "graph.microsoft.com", on.graphHost );
    assertEquals( Set.of( "openid", "profile", "email", "https://graph.microsoft.com/User.Read" ), on.scopes );
    assertEquals( "asked for already", Set.of( "openid", "User.Read" ),
      registration( "provider", "entra", "tenant", TENANT, "graph-groups", "true", "scopes", "openid,User.Read" ).scopes );
    assertNull( "only Entra has a Graph", registration( "issuer-uri", "https://idp.example/kc", "graph-groups", "true" ).graphHost );
  }

  @Test
  public void eachCloudHasItsGraphAndNothingElseIsAccepted() {
    assertEquals( "graph.microsoft.us", registration( "provider", "entra", "tenant", TENANT, "authority-host",
      "login.microsoftonline.us", "graph-groups", "true" ).graphHost );
    assertEquals( "microsoftgraph.chinacloudapi.cn", registration( "issuer-uri",
      "https://login.partner.microsoftonline.cn/" + TENANT + "/v2.0", "graph-groups", "true" ).graphHost );
    assertEquals( "dod-graph.microsoft.us", registration( "provider", "entra", "tenant", TENANT, "authority-host",
      "login.microsoftonline.us", "graph-groups", "true", "graph-host", "DoD-graph.microsoft.us" ).graphHost );
    for ( String bad : List.of( "graph.example.com", "graph.microsoft.com.evil.example", "graph.microsoft.com/x",
      "https://graph.microsoft.com", "graph.microsoft.com:8443" ) ) {
      try {
        registration( "provider", "entra", "tenant", TENANT, "graph-groups", "true", "graph-host", bad );
        fail( bad + " must be refused" );
      } catch ( IllegalStateException e ) {
        assertTrue( e.getMessage(), e.getMessage().contains( "graph-host" ) );
      }
    }
    try {
      registration( "provider", "entra", "issuer-uri", "https://login.example/x", "graph-groups", "true" );
      fail( "an unknown cloud needs graph-host" );
    } catch ( IllegalStateException e ) {
      assertTrue( e.getMessage(), e.getMessage().contains( "graph-host" ) );
    }
  }
}
