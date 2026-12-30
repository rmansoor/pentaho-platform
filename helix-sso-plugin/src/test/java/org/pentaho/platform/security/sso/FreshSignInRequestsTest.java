/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.security.sso;

import org.junit.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.InMemoryClientRegistrationRepository;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;
import org.springframework.security.oauth2.core.oidc.OidcIdToken;
import org.springframework.security.oauth2.core.oidc.user.DefaultOidcUser;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** CWBA-836: a fresh sign-in at the identity provider, and when it happened. */
public class FreshSignInRequestsTest {

  private static final ClientRegistration KC = ClientRegistration.withRegistrationId( "kc" )
    .clientId( "helix-server" )
    .clientSecret( "not-used" )
    .authorizationGrantType( AuthorizationGrantType.AUTHORIZATION_CODE )
    .redirectUri( "{baseUrl}/login/oauth2/code/{registrationId}" )
    .scope( "openid" )
    .authorizationUri( "https://idp.example/auth" )
    .tokenUri( "https://idp.example/token" )
    .build();

  private static final Instant NOW = Instant.parse( "2026-12-26T12:00:00Z" );
  private static final Clock CLOCK = Clock.fixed( NOW, ZoneOffset.UTC );

  private static MockHttpServletRequest request( String path, String query ) {
    MockHttpServletRequest request = new MockHttpServletRequest( "GET", "/pentaho" + path );
    request.setScheme( "https" );
    request.setServerName( "bi.example" );
    request.setServerPort( 443 );
    request.setContextPath( "/pentaho" );
    request.setServletPath( path );
    if ( query != null ) {
      request.setQueryString( query );
      for ( String pair : query.split( "&" ) ) {
        String[] kv = pair.split( "=", 2 );
        request.addParameter( kv[ 0 ], kv.length > 1 ? java.net.URLDecoder.decode( kv[ 1 ], java.nio.charset.StandardCharsets.UTF_8 ) : "" );
      }
    }
    return request;
  }

  private static FreshSignInRequests.Resolver resolver() {
    return new FreshSignInRequests.Resolver( new org.springframework.security.oauth2.client.web.DefaultOAuth2AuthorizationRequestResolver(
      new InMemoryClientRegistrationRepository( KC ), FreshSignInRequests.START ), CLOCK );
  }

  // ---- PKCE (CWBA-953)

  private static SsoSettings settings( String pkce ) {
    java.util.Properties p = new java.util.Properties();
    p.setProperty( "sso.registrations", "kc" );
    p.setProperty( "sso.registration.kc.issuer-uri", "https://idp.example/realms/helix" );
    p.setProperty( "sso.registration.kc.client-id", "helix-server" );
    p.setProperty( "sso.registration.kc.client-secret", "not-used" );
    if ( pkce != null ) {
      p.setProperty( "sso.registration.kc.pkce", pkce );
    }
    return new SsoSettings( p, n -> null );
  }

  private static FreshSignInRequests.Resolver pkceResolver( SsoSettings settings, ClientRegistration... clients ) {
    return new FreshSignInRequests.Resolver( FreshSignInRequests.Resolver.withPkce(
      new org.springframework.security.oauth2.client.web.DefaultOAuth2AuthorizationRequestResolver(
        new InMemoryClientRegistrationRepository( clients ), FreshSignInRequests.START ), settings ), CLOCK );
  }

  private static void assertPkce( OAuth2AuthorizationRequest r ) throws Exception {
    String verifier = (String) r.getAttributes().get( org.springframework.security.oauth2.core.endpoint.PkceParameterNames.CODE_VERIFIER );
    assertNotNull( "the verifier is kept for the code exchange", verifier );
    assertEquals( "S256", r.getAdditionalParameters().get( "code_challenge_method" ) );
    String challenge = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString( java.security.MessageDigest
      .getInstance( "SHA-256" ).digest( verifier.getBytes( java.nio.charset.StandardCharsets.US_ASCII ) ) );
    assertEquals( challenge, r.getAdditionalParameters().get( "code_challenge" ) );
    assertTrue( r.getAuthorizationRequestUri(), r.getAuthorizationRequestUri().contains( "code_challenge=" + challenge ) );
    assertTrue( r.getAuthorizationRequestUri(), r.getAuthorizationRequestUri().contains( "code_challenge_method=S256" ) );
  }

  @Test
  public void aClientWithASecretSendsAPkceChallenge() throws Exception {
    OAuth2AuthorizationRequest r = pkceResolver( settings( null ), KC ).resolve( request( "/oauth2/authorization/kc", null ) );
    assertPkce( r );
    assertNotNull( r.getAttributes().get( "nonce" ) );
    OAuth2AuthorizationRequest again = pkceResolver( settings( null ), KC ).resolve( request( "/oauth2/authorization/kc", null ) );
    assertFalse( "a new verifier for each sign-in", again.getAdditionalParameters().get( "code_challenge" )
      .equals( r.getAdditionalParameters().get( "code_challenge" ) ) );
  }

  @Test
  public void aFreshSignInKeepsItsPkceChallenge() throws Exception {
    OAuth2AuthorizationRequest r = pkceResolver( settings( "true" ), KC )
      .resolve( request( "/oauth2/authorization/kc", "reauth=1" ) );
    assertPkce( r );
    assertEquals( "login", r.getAdditionalParameters().get( "prompt" ) );
    assertEquals( "0", r.getAdditionalParameters().get( "max_age" ) );
  }

  @Test
  public void pkceCanBeTurnedOffForAProviderThatRefusesIt() {
    OAuth2AuthorizationRequest r = pkceResolver( settings( "false" ), KC ).resolve( request( "/oauth2/authorization/kc", null ) );
    assertNotNull( r );
    assertFalse( r.getAdditionalParameters().containsKey( "code_challenge" ) );
    assertFalse( r.getAuthorizationRequestUri().contains( "code_challenge" ) );
  }

  @Test
  public void aPublicClientAlwaysHasPkce() throws Exception {
    ClientRegistration open = ClientRegistration.withClientRegistration( KC ).clientSecret( null )
      .clientAuthenticationMethod( org.springframework.security.oauth2.core.ClientAuthenticationMethod.NONE ).build();
    assertPkce( pkceResolver( settings( "false" ), open ).resolve( request( "/oauth2/authorization/kc", null ) ) );
  }

  @Test
  public void thePkceSettingIsTrueOrFalse() {
    assertTrue( settings( null ).registration( "kc" ).pkce );
    assertTrue( settings( " TRUE " ).registration( "kc" ).pkce );
    assertFalse( settings( "false" ).registration( "kc" ).pkce );
    try {
      settings( "no" );
      org.junit.Assert.fail( "pkce=no was accepted" );
    } catch ( IllegalStateException e ) {
      assertTrue( e.getMessage(), e.getMessage().contains( "sso.registration.kc.pkce must be true or false" ) );
    }
  }

  // ---- asking the provider

  @Test
  public void anOrdinarySignInIsAsBefore() {
    OAuth2AuthorizationRequest r = resolver().resolve( request( "/oauth2/authorization/kc", null ) );
    assertNotNull( r );
    assertFalse( r.getAdditionalParameters().containsKey( "prompt" ) );
    assertFalse( r.getAuthorizationRequestUri().contains( "prompt=" ) );
  }

  @Test
  public void reauthAsksForAFreshSignInAndRemembersWhereToComeBack() {
    MockHttpServletRequest request = request( "/oauth2/authorization/kc", "reauth=1&return=%2Fpentaho%2Fplugin%2Fstudio-dashboards%2Fapi%2Fx%3Fpath%3D%2Fpublic%2FSales.xboard" );
    OAuth2AuthorizationRequest r = resolver().resolve( request );
    assertEquals( "login", r.getAdditionalParameters().get( "prompt" ) );
    assertEquals( "0", r.getAdditionalParameters().get( "max_age" ) );
    assertTrue( r.getAuthorizationRequestUri(), r.getAuthorizationRequestUri().contains( "prompt=login" ) );
    assertTrue( r.getAuthorizationRequestUri(), r.getAuthorizationRequestUri().contains( "max_age=0" ) );
    assertEquals( ( NOW.toEpochMilli() + FreshSignInRequests.RETURN_MS ) + "|/pentaho/plugin/studio-dashboards/api/x?path=/public/Sales.xboard",
      request.getSession().getAttribute( FreshSignInRequests.RETURN_ATTRIBUTE ) );
  }

  @Test
  public void aReturnOffThisServerIsIgnored() {
    for ( String bad : List.of( "https://evil.example/", "//evil.example/x", "/\\evil.example", "/other-app/x", "javascript:alert(1)",
      "/pentaho/x\r\nSet-Cookie:a=b", "" ) ) {
      assertNull( bad, FreshSignInRequests.safeReturn( bad, "/pentaho" ) );
    }
    assertEquals( "/pentaho/Home", FreshSignInRequests.safeReturn( "/pentaho/Home", "/pentaho" ) );
    MockHttpServletRequest request = request( "/oauth2/authorization/kc", "reauth=1&return=https%3A%2F%2Fevil.example%2F" );
    OAuth2AuthorizationRequest r = resolver().resolve( request );
    assertEquals( "still a fresh sign-in", "login", r.getAdditionalParameters().get( "prompt" ) );
    assertNull( request.getSession( false ) );
  }

  @Test( expected = IllegalArgumentException.class )
  public void anUnknownProviderIsRefusedAsBefore() {
    // as Spring's own resolver does; SsoStartFilter sends the browser back to the sign-in page before this
    resolver().resolve( request( "/oauth2/authorization/other", "reauth=1" ) );
  }

  // ---- coming back

  private static MockHttpServletResponse succeed( MockHttpServletRequest request, Clock clock ) throws Exception {
    FreshSignInRequests.SuccessHandler h = new FreshSignInRequests.SuccessHandler( clock );
    h.setDefaultTargetUrl( "/Home" );
    MockHttpServletResponse response = new MockHttpServletResponse();
    h.onAuthenticationSuccess( request, response, UsernamePasswordAuthenticationToken.authenticated( "alice", null, List.of() ) );
    return response;
  }

  @Test
  public void aFreshSignInGoesBackToItsPageOnce() throws Exception {
    MockHttpServletRequest request = request( "/login/oauth2/code/kc", null );
    MockHttpSession session = new MockHttpSession();
    session.setAttribute( FreshSignInRequests.RETURN_ATTRIBUTE, ( NOW.toEpochMilli() + 1000 ) + "|/pentaho/plugin/x?a=1" );
    request.setSession( session );
    assertEquals( "/pentaho/plugin/x?a=1", succeed( request, CLOCK ).getRedirectedUrl() );
    assertNull( session.getAttribute( FreshSignInRequests.RETURN_ATTRIBUTE ) );
    assertEquals( "/pentaho/Home", succeed( request, CLOCK ).getRedirectedUrl() );
  }

  @Test
  public void anOldOrTamperedReturnIsIgnored() throws Exception {
    for ( String v : List.of( ( NOW.toEpochMilli() - 1 ) + "|/pentaho/plugin/x", ( NOW.toEpochMilli() + 1000 ) + "|https://evil.example/",
      "soon|/pentaho/x", "/pentaho/x" ) ) {
      MockHttpServletRequest request = request( "/login/oauth2/code/kc", null );
      request.getSession().setAttribute( FreshSignInRequests.RETURN_ATTRIBUTE, v );
      assertEquals( v, "/pentaho/Home", succeed( request, CLOCK ).getRedirectedUrl() );
    }
  }

  // ---- when the person signed in

  private static OAuth2AuthenticationToken signedIn( Map<String, Object> claims ) {
    OidcIdToken token = new OidcIdToken( "id-token-value", NOW.minusSeconds( 5 ), NOW.plusSeconds( 300 ), claims );
    DefaultOidcUser user = new DefaultOidcUser( List.of( new SimpleGrantedAuthority( "Authenticated" ) ), token );
    return new OAuth2AuthenticationToken( user, user.getAuthorities(), "kc" );
  }

  @Test
  public void theVerifiedTokensAuthTimeIsRecorded() {
    Map<String, String> d = HelixOidcLoginFilter.details( signedIn( Map.of( "sub", "alice", "auth_time", NOW.getEpochSecond() - 30 ) ) );
    assertEquals( "kc", d.get( HelixOidcLoginFilter.DETAIL_REGISTRATION ) );
    assertEquals( "id-token-value", d.get( HelixOidcLoginFilter.DETAIL_ID_TOKEN ) );
    assertEquals( String.valueOf( ( NOW.getEpochSecond() - 30 ) * 1000 ), d.get( HelixOidcLoginFilter.DETAIL_AUTH_TIME ) );
  }

  @Test
  public void noAuthTimeIsRecordedWhenTheProviderSentNone() {
    Map<String, String> d = HelixOidcLoginFilter.details( signedIn( Map.of( "sub", "alice" ) ) );
    assertFalse( d.containsKey( HelixOidcLoginFilter.DETAIL_AUTH_TIME ) );
  }
}
