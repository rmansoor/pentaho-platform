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

import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.PlainJWT;
import com.nimbusds.jwt.SignedJWT;
import org.junit.BeforeClass;
import org.junit.Test;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

import java.time.Clock;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class BearerTokenAuthenticatorTest {

  private static final String ISSUER = "https://idp.example/realms/helix";
  private static RSAKey key;
  private static RSAKey otherKey;

  private final FederatedUserStore store = new FederatedUserStore( new InMemoryPersistence(), null, true, Clock.systemUTC() );
  private final Map<String, UserDetails> users = Map.of(
    "svc-automation", User.withUsername( "svc-automation" ).password( "x" ).authorities( "Report Author", "Authenticated" ).build() );

  @BeforeClass
  public static void keys() throws Exception {
    key = new RSAKeyGenerator( 2048 ).keyID( "k1" ).generate();
    otherKey = new RSAKeyGenerator( 2048 ).keyID( "k2" ).generate();
  }

  private static SsoSettings settings( boolean bearer ) {
    Properties p = new Properties();
    p.setProperty( "sso.registrations", "kc" );
    p.setProperty( "sso.registration.kc.issuer-uri", ISSUER );
    p.setProperty( "sso.registration.kc.client-id", "helix-server" );
    p.setProperty( "sso.role-map.helix-analysts", "Business Analyst" );
    p.setProperty( "sso.reserved-user-names", "admin" );
    if ( bearer ) {
      p.setProperty( "sso.registration.kc.bearer-audience", "helix-server" );
      p.setProperty( "sso.registration.kc.service-account.helix-automation", "svc-automation" );
    }
    return new SsoSettings( p, n -> null );
  }

  private BearerTokenAuthenticator authenticator( boolean bearer ) throws Exception {
    SsoSettings s = settings( bearer );
    NimbusJwtDecoder decoder = NimbusJwtDecoder.withPublicKey( key.toRSAPublicKey() ).build();
    decoder.setJwtValidator( new DelegatingOAuth2TokenValidator<>( JwtValidators.createDefaultWithIssuer( ISSUER ),
      BearerTokenAuthenticator.audience( "helix-server" ) ) );
    return new BearerTokenAuthenticator( s, new RoleMapper( s.roleMap(), s.defaultRole() ), store, name -> {
      UserDetails u = users.get( name );
      if ( u == null ) {
        throw new UsernameNotFoundException( name );
      }
      return u;
    }, r -> decoder );
  }

  private static JWTClaimsSet.Builder claims() {
    Instant now = Instant.now();
    return new JWTClaimsSet.Builder().issuer( ISSUER ).audience( "helix-server" ).issueTime( Date.from( now ) )
      .expirationTime( Date.from( now.plusSeconds( 300 ) ) );
  }

  private static String sign( JWTClaimsSet claims, RSAKey with ) throws Exception {
    SignedJWT jwt = new SignedJWT( new JWSHeader.Builder( JWSAlgorithm.RS256 ).keyID( with.getKeyID() ).type( JOSEObjectType.JWT ).build(), claims );
    jwt.sign( new RSASSASigner( with ) );
    return jwt.serialize();
  }

  private static String serviceToken() throws Exception {
    return sign( claims().subject( "svc-sub" ).claim( "azp", "helix-automation" )
      .claim( "preferred_username", "service-account-helix-automation" ).build(), key );
  }

  private static Set<String> roles( Authentication a ) {
    return a.getAuthorities().stream().map( GrantedAuthority::getAuthority ).collect( Collectors.toSet() );
  }

  private void assertRefused( BearerTokenAuthenticator a, String token, String why ) {
    try {
      a.authenticate( token );
      fail( "expected a refusal: " + why );
    } catch ( BadCredentialsException expected ) {
      assertFalse( "the token is never in the message", expected.getMessage().contains( token ) );
    }
  }

  @Test
  public void aServiceAccountActsAsItsHelixUserWithThatUsersRoles() throws Exception {
    Authentication a = authenticator( true ).authenticate( serviceToken() );
    assertEquals( "svc-automation", a.getName() );
    assertEquals( Set.of( "Report Author", "Authenticated" ), roles( a ) );
    assertTrue( BearerTokenAuthenticator.signedInWithBearer( a ) );
  }

  @Test
  public void badTokensAreRefused() throws Exception {
    BearerTokenAuthenticator a = authenticator( true );
    assertRefused( a, sign( claims().audience( "someone-else" ).claim( "azp", "helix-automation" ).build(), key ), "wrong audience" );
    assertRefused( a, sign( claims().expirationTime( Date.from( Instant.now().minusSeconds( 3600 ) ) )
      .claim( "azp", "helix-automation" ).build(), key ), "expired" );
    assertRefused( a, new PlainJWT( claims().claim( "azp", "helix-automation" ).build() ).serialize(), "unsigned" );
    assertRefused( a, sign( claims().claim( "azp", "helix-automation" ).build(), otherKey ), "signed with another key" );
    assertRefused( a, sign( claims().issuer( "https://evil.example" ).claim( "azp", "helix-automation" ).build(), key ), "unknown issuer" );
    assertRefused( a, "not-a-jwt", "garbage" );
    assertRefused( a, sign( claims().subject( "x" ).claim( "azp", "unknown-client" ).build(), key ), "unmapped client, no user" );
  }

  @Test
  public void aUserTokenNeedsAUserWhoSignedInThroughThisProvider() throws Exception {
    BearerTokenAuthenticator a = authenticator( true );
    String alice = sign( claims().subject( "alice-sub" ).claim( "preferred_username", "alice" ).claim( "azp", "helix-cli" )
      .claim( "groups", List.of( "helix-analysts" ) ).build(), key );
    assertRefused( a, alice, "never signed in" );

    store.record( "alice", List.of( "Authenticated" ), "kc", "alice-sub", null );
    Authentication ok = a.authenticate( alice );
    assertEquals( "alice", ok.getName() );
    assertEquals( Set.of( "Business Analyst", "Authenticated" ), roles( ok ) );

    store.record( "bob", List.of( "Authenticated" ), "kc", "bob-sub", null );
    assertRefused( a, sign( claims().subject( "someone-else" ).claim( "preferred_username", "bob" ).build(), key ), "another subject" );
    assertRefused( a, sign( claims().subject( "a" ).claim( "preferred_username", "admin" ).build(), key ), "reserved name" );
  }

  @Test
  public void bearerTokensAreOffUntilAnAudienceIsSet() throws Exception {
    BearerTokenAuthenticator off = authenticator( false );
    assertFalse( off.enabled() );
    assertRefused( off, serviceToken(), "no provider takes bearer tokens" );
    assertTrue( authenticator( true ).enabled() );
  }

  @Test
  public void issuersMatchWithOrWithoutATrailingSlash() {
    assertTrue( BearerTokenAuthenticator.sameIssuer( ISSUER, ISSUER + "/" ) );
    assertFalse( BearerTokenAuthenticator.sameIssuer( ISSUER, ISSUER + "x" ) );
  }
}
