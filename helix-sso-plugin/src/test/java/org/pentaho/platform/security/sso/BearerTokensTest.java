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

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import org.apache.commons.logging.impl.NoOpLog;
import org.junit.BeforeClass;
import org.junit.Test;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

import java.time.Clock;
import java.time.Instant;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/** Access tokens as Entra, Cognito, Google and others issue them for an API (CWBA-356). */
public class BearerTokensTest {

  private static final String HOME = "72f988bf-86f1-41af-91ab-2d7cd011db47";
  private static final String PARTNER = "0a0a0a0a-0000-4000-8000-00000000000a";
  private static final String STRANGER = "0bad0bad-0000-4000-8000-000000000bad";
  private static final String OID = "11111111-aaaa-4aaa-8aaa-000000000001";
  private static final String ROBOT = "99999999-0000-4000-8000-000000000009";
  private static final String POOL = "https://cognito-idp.eu-west-1.amazonaws.com/eu-west-1_Pool1";
  private static final Set<String> SERVICE = Set.of( "Service Role" );

  private static RSAKey key;

  private final FederatedUserStore store = new FederatedUserStore( new InMemoryPersistence(), null, true, Clock.systemUTC() );

  @BeforeClass
  public static void keys() throws Exception {
    key = new RSAKeyGenerator( 2048 ).keyID( "k1" ).generate();
  }

  /** One registration "idp", with a service account for each kind of client id used here; extra settings as name, value. */
  private static Properties properties( String... extra ) {
    Properties p = new Properties();
    p.setProperty( "sso.registrations", "idp" );
    p.setProperty( "sso.registration.idp.client-id", "helix" );
    p.setProperty( "sso.role-map.admins", "Administrator" );
    p.setProperty( "sso.role-map.authors", "Report Author" );
    for ( int i = 0; i < extra.length; i += 2 ) {
      p.setProperty( extra[ i ].startsWith( "sso." ) ? extra[ i ] : "sso.registration.idp." + extra[ i ], extra[ i + 1 ] );
    }
    return p;
  }

  private BearerTokenAuthenticator authenticator( Properties p ) throws Exception {
    SsoSettings settings = new SsoSettings( p, n -> null );
    Map<String, NimbusJwtDecoder> decoders = new HashMap<>();
    for ( SsoSettings.Registration r : settings.registrations() ) {
      NimbusJwtDecoder decoder = NimbusJwtDecoder.withPublicKey( key.toRSAPublicKey() ).build();
      decoder.setJwtValidator( BearerTokenAuthenticator.validator( r ) );
      decoders.put( r.id, decoder );
    }
    TenantRoles roles = new TenantRoles( settings, new RoleMapper( settings ), role -> false, Clock.systemUTC(), new NoOpLog() );
    return new BearerTokenAuthenticator( settings, roles, store,
      name -> User.withUsername( name ).password( "x" ).authorities( "Service Role" ).build(), r -> decoders.get( r.id ) );
  }

  private static String token( Object... claims ) throws Exception {
    Instant now = Instant.now();
    JWTClaimsSet.Builder b = new JWTClaimsSet.Builder().issueTime( Date.from( now ) ).expirationTime( Date.from( now.plusSeconds( 300 ) ) );
    for ( int i = 0; i < claims.length; i += 2 ) {
      b.claim( (String) claims[ i ], claims[ i + 1 ] );
    }
    SignedJWT jwt = new SignedJWT( new JWSHeader.Builder( JWSAlgorithm.RS256 ).keyID( "k1" ).build(), b.build() );
    jwt.sign( new RSASSASigner( key ) );
    return jwt.serialize();
  }

  private static Set<String> roles( Authentication a ) {
    return a.getAuthorities().stream().map( GrantedAuthority::getAuthority ).collect( Collectors.toSet() );
  }

  private static void assertRefused( BearerTokenAuthenticator a, String why, Object... claims ) throws Exception {
    try {
      a.authenticate( token( claims ) );
      fail( "expected: " + why );
    } catch ( BadCredentialsException e ) {
      assertTrue( e.getMessage(), e.getMessage().contains( why ) );
    }
  }

  private static Object[] with( Object[] claims, Object... more ) {
    Object[] out = java.util.Arrays.copyOf( claims, claims.length + more.length );
    System.arraycopy( more, 0, out, claims.length, more.length );
    return out;
  }

  private static String v1( String tenant ) {
    return "https://sts.windows.net/" + tenant + "/";
  }

  private static String v2( String tenant ) {
    return "https://login.microsoftonline.com/" + tenant + "/v2.0";
  }

  // --- Entra, one tenant ---

  private BearerTokenAuthenticator oneTenant( String... extra ) throws Exception {
    String[] own = { "provider", "entra", "tenant", HOME, "bearer-audience", "api://helix", "service-account." + ROBOT, "svc" };
    String[] all = java.util.Arrays.copyOf( own, own.length + extra.length );
    System.arraycopy( extra, 0, all, own.length, extra.length );
    return authenticator( properties( all ) );
  }

  @Test
  public void entraTokensOfBothVersionsAreAccepted() throws Exception {
    store.record( "eva@contoso.com", List.of( "Authenticated" ), "idp", "sub-browser", HOME, OID, null );
    BearerTokenAuthenticator a = oneTenant();
    // version 1 names the client appid and has no preferred_username
    Authentication eva = a.authenticate( token( "iss", v1( HOME ), "aud", "api://helix", "tid", HOME, "oid", OID, "sub", "sub-api",
      "appid", "some-app", "scp", "user_impersonation", "groups", List.of( "authors" ) ) );
    assertEquals( "eva@contoso.com", eva.getName() );
    assertEquals( Set.of( "Report Author", "Authenticated" ), roles( eva ) );
    assertEquals( "svc", a.authenticate( token( "iss", v1( HOME ), "aud", "api://helix", "tid", HOME, "oid", "o", "sub", "o",
      "appid", ROBOT ) ).getName() );
    assertRefused( a, "from issuer", "iss", v1( PARTNER ), "aud", "api://helix", "tid", PARTNER, "appid", ROBOT );
    assertRefused( a, "not meant for", "iss", v1( HOME ), "aud", "api://other", "tid", HOME, "appid", ROBOT );
  }

  @Test
  public void aPersonsTokenNeverActsAsTheServiceAccountOfItsClient() throws Exception {
    // someone used the service's client themselves; their token has no user name
    Object[] person = { "iss", v1( HOME ), "aud", "api://helix", "tid", HOME, "oid", OID, "sub", "sub-api", "appid", ROBOT, "scp", "user" };
    assertRefused( oneTenant(), "has not signed in to Helix", person );
    store.record( "eva@contoso.com", List.of( "Authenticated" ), "idp", "sub-browser", HOME, OID, null );
    Authentication eva = oneTenant().authenticate( token( person ) );
    assertEquals( "as herself", "eva@contoso.com", eva.getName() );
    assertFalse( roles( eva ).contains( "Service Role" ) );
    assertRefused( oneTenant(), "has not signed in", "iss", v2( HOME ), "aud", "api://helix", "tid", HOME, "oid", ROBOT, "sub", "o", "azp", ROBOT,
      "idtyp", "user" );

    BearerTokenAuthenticator cognito = cognito();
    assertRefused( cognito, "has not signed in", "iss", POOL, "client_id", "app", "token_use", "access", "sub", "person", "username", "carl" );
    assertRefused( cognito, "names no user", "iss", POOL, "client_id", "app", "token_use", "access", "sub", "person" );
    BearerTokenAuthenticator other = authenticator( properties( "issuer-uri", "https://idp.example", "bearer-audience", "helix", "service-account.app", "svc" ) );
    assertRefused( other, "names no user", "iss", "https://idp.example", "aud", "helix", "azp", "app", "sub", "person" );
  }

  @Test
  public void anEntraTokenWhoseSubjectIsNotItsObjectIsNotTheClientsOwn() throws Exception {
    // no scp, for whatever reason, but oid and sub differ as they do for a person
    Object[] odd = { "iss", v2( HOME ), "aud", "api://helix", "tid", HOME, "oid", OID, "azp", ROBOT };
    assertRefused( oneTenant(), "has not signed in", with( odd, "sub", "sub-api" ) );
    assertRefused( several( HOME + "," + PARTNER ), "has not signed in", with( odd, "sub", "sub-api" ) );
    assertEquals( "svc", oneTenant().authenticate( token( with( odd, "sub", OID ) ) ).getName() );
    assertEquals( "only when both are there", "svc", oneTenant().authenticate( token( odd ) ).getName() );
  }

  @Test
  public void anEntraIdTokenIsNotAnAccessToken() throws Exception {
    store.record( "eva@contoso.com", List.of( "Authenticated" ), "idp", "s", HOME, OID, null );
    assertRefused( oneTenant(), "not an access token", "iss", v2( HOME ), "aud", "api://helix", "tid", HOME, "oid", OID, "sub", "s",
      "preferred_username", "eva@contoso.com" );
  }

  @Test
  public void otherIssuersCountOnlyWhenNamed() throws Exception {
    Object[] token = { "iss", "https://sts.chinacloudapi.cn/" + HOME + "/", "aud", "api://helix", "tid", HOME, "sub", "o", "appid", ROBOT };
    String[] china = { "issuer-uri", "https://login.partner.microsoftonline.cn/" + HOME + "/v2.0" };
    assertRefused( oneTenant( china ), "from issuer", token );
    assertRefused( oneTenant( china ), "from issuer", "iss", v1( HOME ), "aud", "api://helix", "tid", HOME, "sub", "o", "appid", ROBOT );
    assertEquals( "svc", oneTenant( china[ 0 ], china[ 1 ], "bearer-issuers", "https://sts.chinacloudapi.cn/" + HOME + "/" )
      .authenticate( token( token ) ).getName() );
  }

  // --- Entra, several tenants ---

  private BearerTokenAuthenticator several( String allowed, String... extra ) throws Exception {
    String[] own = { "provider", "entra", "tenant", "organizations", "allowed-tenants", allowed, "bearer-audience", "api://helix",
      "service-account." + ROBOT, "svc" };
    String[] all = java.util.Arrays.copyOf( own, own.length + extra.length );
    System.arraycopy( extra, 0, all, own.length, extra.length );
    return authenticator( properties( all ) );
  }

  private static Object[] person( String issuer, String tenant ) {
    return new Object[] { "iss", issuer, "aud", "api://helix", "tid", tenant, "oid", OID, "sub", "s", "azp", "app", "scp", "user",
      "groups", List.of( "admins", "authors" ) };
  }

  @Test
  public void withSeveralTenantsEachTokenIsCheckedAgainstItsOwn() throws Exception {
    store.record( "home", List.of(), "idp", "s", HOME, OID, null );
    store.record( "partner", List.of(), "idp", "s2", PARTNER, OID, null );
    BearerTokenAuthenticator a = several( HOME + "," + PARTNER, "admin-tenants", HOME );
    for ( String issuer : List.of( v1( HOME ), v2( HOME ) ) ) {
      Authentication home = a.authenticate( token( person( issuer, HOME ) ) );
      assertEquals( "home", home.getName() );
      assertEquals( Set.of( "Administrator", "Report Author", "Authenticated" ), roles( home ) );
    }
    Authentication partner = a.authenticate( token( person( v2( PARTNER ), PARTNER ) ) );
    assertEquals( "partner", partner.getName() );
    assertEquals( "as at a browser sign-in: no administrator roles from another tenant", Set.of( "Report Author", "Authenticated" ), roles( partner ) );
    // the tenant and the issuer must agree, and the tenant must be allowed
    assertRefused( a, "from issuer", person( v2( PARTNER ), HOME ) );
    assertRefused( a, "from issuer", person( v2( "organizations" ), HOME ) );
    assertRefused( a, "from issuer", person( "https://login.microsoftonline.com/{tenantid}/v2.0", HOME ) );
    assertRefused( a, "from issuer", "iss", v2( HOME ), "aud", "api://helix", "azp", ROBOT );
    assertRefused( a, "allowed-tenants", person( v2( STRANGER ), STRANGER ) );
    assertRefused( several( "*" ), "has not signed in", person( v2( STRANGER ), STRANGER ) );
  }

  @Test
  public void aServiceOfATenantNobodyNamedIsRefused() throws Exception {
    Object[] robot = { "aud", "api://helix", "sub", "o", "oid", "o", "azp", ROBOT };
    assertEquals( "svc", several( "*," + PARTNER ).authenticate( token( with( robot, "iss", v2( PARTNER ), "tid", PARTNER ) ) ).getName() );
    assertRefused( several( "*," + PARTNER ), "does not name", with( robot, "iss", v2( STRANGER ), "tid", STRANGER ) );
    assertRefused( several( HOME ), "allowed-tenants", with( robot, "iss", v2( STRANGER ), "tid", STRANGER ) );
    assertEquals( "svc", several( HOME ).authenticate( token( with( robot, "iss", v2( HOME ), "tid", HOME ) ) ).getName() );
  }

  @Test
  public void aTokenGoesToTheRegistrationItIsMeantFor() throws Exception {
    Properties p = properties( "provider", "entra", "tenant", "organizations", "allowed-tenants", "*", "bearer-audience", "api://many",
      "sso.registrations", "idp,one,two" );
    for ( String id : List.of( "one", "two" ) ) {
      p.setProperty( "sso.registration." + id + ".provider", "entra" );
      p.setProperty( "sso.registration." + id + ".tenant", HOME );
      p.setProperty( "sso.registration." + id + ".client-id", "helix" );
      p.setProperty( "sso.registration." + id + ".bearer-audience", "api://" + id );
      p.setProperty( "sso.registration." + id + ".service-account." + ROBOT, "svc-" + id );
    }
    BearerTokenAuthenticator a = authenticator( p );
    for ( String id : List.of( "one", "two" ) ) {
      assertEquals( "svc-" + id, a.authenticate( token( "iss", v2( HOME ), "aud", "api://" + id, "tid", HOME, "sub", "o", "azp", ROBOT ) ).getName() );
    }
    assertRefused( a, "not meant for", "iss", v2( HOME ), "aud", "api://three", "tid", HOME, "sub", "o", "azp", ROBOT );
  }

  // --- Cognito ---

  private BearerTokenAuthenticator cognito() throws Exception {
    return authenticator( properties( "provider", "cognito", "user-pool-id", "eu-west-1_Pool1", "bearer-audience", "app",
      "service-account.app", "svc", "service-account.robot", "svc" ) );
  }

  @Test
  public void cognitoAccessTokensNameTheirClientInsteadOfAnAudience() throws Exception {
    store.record( "carl", List.of(), "idp", "c-1", null );
    Object[] carl = { "iss", POOL, "client_id", "app", "sub", "c-1", "username", "carl", "cognito:groups", List.of( "authors" ) };
    Authentication a = cognito().authenticate( token( with( carl, "token_use", "access" ) ) );
    assertEquals( "carl", a.getName() );
    assertEquals( Set.of( "Report Author", "Authenticated" ), roles( a ) );
    assertEquals( SERVICE, roles( cognito().authenticate( token( "iss", POOL, "client_id", "app", "sub", "app", "token_use", "access" ) ) ) );
    assertRefused( cognito(), "not meant for", "iss", POOL, "client_id", "robot", "sub", "robot", "token_use", "access" );
    assertRefused( cognito(), "not meant for", "iss", POOL, "client_id", "app", "aud", "https://other.example", "sub", "app", "token_use", "access" );
    // ID tokens have the audience but are not for an API
    assertRefused( cognito(), "token_use", "iss", POOL, "aud", "app", "sub", "c-1", "cognito:username", "carl", "token_use", "id" );
    assertRefused( cognito(), "token_use", carl );
    // only Cognito names its audience that way
    assertRefused( authenticator( properties( "issuer-uri", "https://idp.example", "bearer-audience", "app", "service-account.app", "svc" ) ),
      "not meant for", "iss", "https://idp.example", "client_id", "app", "sub", "app" );
  }

  // --- Google and others ---

  @Test
  public void aGoogleServiceAccountIsKnownByItsIdNotByItsAddress() throws Exception {
    BearerTokenAuthenticator a = authenticator( properties( "provider", "google", "allowed-domains", "example.com",
      "bearer-audience", "https://helix.example", "service-account.112233", "svc" ) );
    Object[] robot = { "iss", "https://accounts.google.com", "aud", "https://helix.example", "email", "robot@project.iam.gserviceaccount.com", "email_verified", true };
    assertEquals( "svc", a.authenticate( token( with( robot, "sub", "112233", "azp", "112233" ) ) ).getName() );
    assertRefused( a, "is not one of", with( robot, "sub", "445566", "azp", "445566" ) );
    assertRefused( a, "refused", with( robot, "sub", "person", "azp", "112233" ) );
    store.record( "gina@example.com", List.of(), "idp", "g-1", null );
    assertEquals( "gina@example.com", a.authenticate( token( "iss", "https://accounts.google.com", "aud", "https://helix.example", "sub", "g-1",
      "azp", "app", "email", "gina@example.com", "email_verified", true, "hd", "example.com" ) ).getName() );
  }

  @Test
  public void auth0OktaAndKeycloakServices() throws Exception {
    BearerTokenAuthenticator a = authenticator( properties( "issuer-uri", "https://idp.example", "bearer-audience", "helix", "service-account.app", "svc" ) );
    Object[] base = { "iss", "https://idp.example/", "aud", "helix", "azp", "app" };
    assertEquals( "svc", a.authenticate( token( with( base, "sub", "app@clients" ) ) ).getName() );
    // Okta names the client cid; a person's sub is their own
    assertEquals( "svc", a.authenticate( token( "iss", "https://idp.example", "aud", "helix", "cid", "app", "sub", "app" ) ).getName() );
    assertRefused( a, "names no user", "iss", "https://idp.example", "aud", "helix", "cid", "app", "sub", "pat@example.com", "uid", "00u1" );
    assertEquals( "svc", a.authenticate( token( with( base, "sub", "a-uuid", "preferred_username", "service-account-app" ) ) ).getName() );
    assertRefused( a, "has not signed in", with( base, "sub", "a-uuid", "preferred_username", "service-account-other" ) );
  }

  @Test
  public void anIssuerCannotForgeALineInTheLog() throws Exception {
    assertRefused( oneTenant(), "from issuer x??forged", "iss", "x\r\nforged", "aud", "api://helix" );
  }

  // --- settings ---

  @Test
  public void moreIssuersAreChecked() {
    String[] single = { "provider", "entra", "tenant", HOME };
    String[] multi = { "provider", "entra", "tenant", "common", "allowed-tenants", "*" };
    for ( Object[] bad : new Object[][] { { single, "bearer-issuers", "https://x.example" },
      { single, "bearer-audience", "a", "bearer-issuers", "x.example" },
      { single, "bearer-audience", "a", "bearer-issuers", "https://x.example/{tenantid}/" },
      { multi, "bearer-audience", "a", "bearer-issuers", "https://x.example/" } } ) {
      String[] base = (String[]) bad[ 0 ];
      String[] all = java.util.Arrays.copyOf( base, base.length + bad.length - 1 );
      for ( int i = 1; i < bad.length; i++ ) {
        all[ base.length + i - 1 ] = (String) bad[ i ];
      }
      try {
        new SsoSettings( properties( all ), n -> null );
        fail( "expected a refusal of " + String.join( " ", all ) );
      } catch ( IllegalStateException e ) {
        assertTrue( e.getMessage(), e.getMessage().contains( "bearer-issuers" ) );
      }
    }
  }
}
