/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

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

  private static SsoSettings settings( boolean bearer, String... extra ) {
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
    for ( int i = 0; i < extra.length; i += 2 ) {
      p.setProperty( "sso.registration.kc." + extra[ i ], extra[ i + 1 ] );
    }
    return new SsoSettings( p, n -> null );
  }

  private BearerTokenAuthenticator authenticator( boolean bearer, String... extra ) throws Exception {
    SsoSettings s = settings( bearer, extra );
    NimbusJwtDecoder decoder = NimbusJwtDecoder.withPublicKey( key.toRSAPublicKey() ).build();
    decoder.setJwtValidator( BearerTokenAuthenticator.validator( s.registration( "kc" ) ) );
    // the settings' own mapper: a provider with its own role map uses that one
    return new BearerTokenAuthenticator( s, new TenantRoles( s, new RoleMapper( s ) ), store, name -> {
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
  public void aProviderHiddenOnTheSignInPageStillTakesBearerTokens() throws Exception {
    // show-on-sign-in only removes its button
    Authentication a = authenticator( true, "show-on-sign-in", "false" ).authenticate( serviceToken() );
    assertEquals( "svc-automation", a.getName() );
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
  public void anEmailUserNameMustBeVerifiedOnTheBearerPathToo() throws Exception {
    BearerTokenAuthenticator a = authenticator( true, "user-name-claim", "email" );
    store.record( "alice@example.com", List.of( "Authenticated" ), "kc", "alice-sub", null );
    JWTClaimsSet.Builder alice = claims().subject( "alice-sub" ).claim( "email", "alice@example.com" );
    assertRefused( a, sign( alice.build(), key ), "no email_verified" );
    assertRefused( a, sign( alice.claim( "email_verified", false ).build(), key ), "email_verified=false" );
    assertEquals( "alice@example.com", a.authenticate( sign( alice.claim( "email_verified", true ).build(), key ) ).getName() );
    // trust-unverified-email lifts the rule, as at browser sign-in
    BearerTokenAuthenticator trusting = authenticator( true, "user-name-claim", "email", "trust-unverified-email", "true" );
    assertEquals( "alice@example.com", trusting.authenticate( sign( claims().subject( "alice-sub" )
      .claim( "email", "alice@example.com" ).build(), key ) ).getName() );
  }

  @Test
  public void aDomainOrTenantRemovedFromTheAllowListLosesApiAccess() throws Exception {
    // alice signed in while her domain and tenant were allowed: her binding stays, the rules still apply
    store.record( "alice", List.of( "Authenticated" ), "kc", "alice-sub", null );
    JWTClaimsSet.Builder alice = claims().subject( "alice-sub" ).claim( "preferred_username", "alice" )
      .claim( "email", "alice@example.com" ).claim( "email_verified", true ).claim( "tid", "tenant-a" );
    String token = sign( alice.build(), key );

    assertEquals( "alice", authenticator( true, "allowed-domains", "example.com" ).authenticate( token ).getName() );
    assertRefused( authenticator( true, "allowed-domains", "example.org" ), token, "domain no longer allowed" );
    assertRefused( authenticator( true, "allowed-domains", "example.com" ),
      sign( alice.claim( "email_verified", false ).build(), key ), "an unverified email's domain does not count" );

    assertEquals( "alice", authenticator( true, "allowed-tenants", "TENANT-A" ).authenticate( token ).getName() );
    assertRefused( authenticator( true, "allowed-tenants", "tenant-b" ), token, "tenant no longer allowed" );
    assertRefused( authenticator( true, "allowed-tenants", "tenant-a" ),
      sign( claims().subject( "alice-sub" ).claim( "preferred_username", "alice" ).build(), key ), "no tid in the token" );
  }

  @Test
  public void anEntraUsersTokenIsMatchedByTenantAndObjectId() throws Exception {
    String tid = "72f988bf-86f1-41af-91ab-2d7cd011db47";
    String oid = "11111111-aaaa-4aaa-8aaa-000000000001";
    BearerTokenAuthenticator a = authenticator( true, "provider", "entra" );
    store.record( "alice@contoso.com", List.of( "Authenticated" ), "kc", "sub-browser", tid, oid, null );
    // renamed in Entra, and a token of another application (another sub): still the same person
    assertEquals( "alice@contoso.com", a.authenticate( sign( claims().claim( "azp", "a-client" ).claim( "scp", "user" ).subject( "sub-cli" ).claim( "tid", tid ).claim( "oid", oid )
      .claim( "preferred_username", "alice.smith@contoso.com" ).build(), key ) ).getName() );
    assertRefused( a, sign( claims().claim( "azp", "a-client" ).claim( "scp", "user" ).subject( "sub-cli" ).claim( "tid", tid )
      .claim( "oid", "22222222-bbbb-4bbb-8bbb-000000000002" ).claim( "preferred_username", "alice@contoso.com" ).build(), key ),
      "the same name, another account" );
    assertRefused( a, sign( claims().claim( "azp", "a-client" ).claim( "scp", "user" ).subject( "sub-browser" ).claim( "tid", tid ).claim( "oid", "x" )
      .claim( "preferred_username", "alice@contoso.com" ).build(), key ), "oid is not a GUID" );
    // a single-tenant access token without oid: the sub still proves who it is
    assertEquals( "alice@contoso.com", a.authenticate( sign( claims().claim( "azp", "a-client" ).claim( "scp", "user" ).subject( "sub-browser" )
      .claim( "preferred_username", "alice@contoso.com" ).build(), key ) ).getName() );

    // a user not moved over yet can call the API, and the call itself changes no binding
    store.record( "bob@contoso.com", List.of( "Authenticated" ), "kc", "sub-bob", null );
    assertEquals( "bob@contoso.com", a.authenticate( sign( claims().claim( "azp", "a-client" ).claim( "scp", "user" ).subject( "sub-bob" ).claim( "tid", tid )
      .claim( "oid", "33333333-cccc-4ccc-8ccc-000000000003" ).claim( "preferred_username", "bob@contoso.com" ).build(), key ) ).getName() );
    org.junit.Assert.assertNull( store.user( "bob@contoso.com" ).getOid() );
  }

  @Test
  public void serviceAccountsAreNotSubjectToTheUserRules() throws Exception {
    // a client-credentials token has no user email or tenant: the admin mapped the client to a Helix user
    assertEquals( "svc-automation", authenticator( true, "allowed-domains", "example.com" ).authenticate( serviceToken() ).getName() );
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

  @Test
  public void aUserTokenIsMappedWithItsProvidersOwnRoleMap() throws Exception {
    // the global map has helix-analysts -> Business Analyst; kc's own map replaces it for kc
    BearerTokenAuthenticator a = authenticator( true, "role-map.kc-admins", "Administrator" );
    store.record( "alice", List.of( "Authenticated" ), "kc", "alice-sub", null );
    Authentication global = a.authenticate( sign( claims().subject( "alice-sub" ).claim( "preferred_username", "alice" )
      .claim( "groups", List.of( "helix-analysts" ) ).build(), key ) );
    assertEquals( Set.of( "Authenticated" ), roles( global ) );
    Authentication own = a.authenticate( sign( claims().subject( "alice-sub" ).claim( "preferred_username", "alice" )
      .claim( "groups", List.of( "kc-admins" ) ).build(), key ) );
    assertEquals( Set.of( "Administrator", "Authenticated" ), roles( own ) );
  }

  /** CWBA-1389: the browser sign-in's rule, for API tokens: no role from the groups, no access, once it is on. */
  @Test
  public void requireMappedGroupRefusesATokenWhoseGroupsGiveNoRole() throws Exception {
    store.record( "alice", List.of( "Authenticated" ), "kc", "alice-sub", null );
    String unmapped = sign( claims().subject( "alice-sub" ).claim( "preferred_username", "alice" )
      .claim( "groups", List.of( "staff" ) ).build(), key );
    String mapped = sign( claims().subject( "alice-sub" ).claim( "preferred_username", "alice" )
      .claim( "groups", List.of( "helix-analysts" ) ).build(), key );
    assertEquals( Set.of( "Authenticated" ), roles( authenticator( true ).authenticate( unmapped ) ) );

    BearerTokenAuthenticator strict = authenticator( true, "require-mapped-group", "true" );
    try {
      strict.authenticate( unmapped );
      fail( "expected a refusal" );
    } catch ( BearerTokenAuthenticator.NoMappedGroup e ) {
      assertEquals( "alice", e.userName );
      assertEquals( "kc", e.registrationId );
      assertFalse( e.getMessage().contains( unmapped ) );
    }
    assertEquals( Set.of( "Business Analyst", "Authenticated" ), roles( strict.authenticate( mapped ) ) );
    // a service account acts as its Helix user, whose roles are its own: the rule is for people
    assertEquals( Set.of( "Report Author", "Authenticated" ), roles( strict.authenticate( serviceToken() ) ) );
  }

  /** CWBA-1389: a role by name (user-roles, Google only) lets a token in, as it lets in the browser sign-in that granted it. */
  @Test
  public void requireMappedGroupLetsInATokenWhoseUserHasARoleByName() throws Exception {
    String gina = "gina@example.com";
    String google = "https://accounts.google.com";
    // the browser sign-in granted the role by name (its address checks passed then)
    store.record( gina, List.of( "Report Author", "Authenticated" ), "google", "g-1", gina );
    Instant now = Instant.now();
    String token = sign( new JWTClaimsSet.Builder().issuer( google ).audience( "helix-server" ).subject( "g-1" )
      .claim( "email", gina ).claim( "email_verified", true ).claim( "hd", "example.com" )
      .issueTime( Date.from( now ) ).expirationTime( Date.from( now.plusSeconds( 300 ) ) ).build(), key );
    assertEquals( gina, googleAuthenticator( "user-roles." + gina, "Report Author" ).authenticate( token ).getName() );

    // the entry removed from user-roles: no role by name any more, so refused
    try {
      googleAuthenticator().authenticate( token );
      fail( "expected a refusal" );
    } catch ( BearerTokenAuthenticator.NoMappedGroup e ) {
      assertEquals( gina, e.userName );
    }
    // a role by name the sign-in didn't grant (its address checks refused it) doesn't count
    store.record( gina, List.of( "Authenticated" ), "google", "g-1", gina );
    try {
      googleAuthenticator( "user-roles." + gina, "Report Author" ).authenticate( token );
      fail( "expected a refusal" );
    } catch ( BearerTokenAuthenticator.NoMappedGroup e ) {
      assertEquals( gina, e.userName );
    }
  }

  private BearerTokenAuthenticator googleAuthenticator( String... extra ) {
    Properties p = new Properties();
    p.setProperty( "sso.registrations", "google" );
    p.setProperty( "sso.registration.google.issuer-uri", "https://accounts.google.com" );
    p.setProperty( "sso.registration.google.client-id", "helix-server" );
    p.setProperty( "sso.registration.google.bearer-audience", "helix-server" );
    p.setProperty( "sso.registration.google.allowed-domains", "example.com" );
    p.setProperty( "sso.registration.google.user-name-claim", "email" );
    p.setProperty( "sso.registration.google.require-mapped-group", "true" );
    for ( int i = 0; i < extra.length; i += 2 ) {
      p.setProperty( "sso.registration.google." + extra[ i ], extra[ i + 1 ] );
    }
    SsoSettings s = new SsoSettings( p, n -> null );
    NimbusJwtDecoder decoder;
    try {
      decoder = NimbusJwtDecoder.withPublicKey( key.toRSAPublicKey() ).build();
    } catch ( com.nimbusds.jose.JOSEException e ) {
      throw new IllegalStateException( e );
    }
    decoder.setJwtValidator( BearerTokenAuthenticator.validator( s.registration( "google" ) ) );
    return new BearerTokenAuthenticator( s, new TenantRoles( s, new RoleMapper( s ) ), store, name -> {
      throw new UsernameNotFoundException( name );
    }, r -> decoder );
  }
}
