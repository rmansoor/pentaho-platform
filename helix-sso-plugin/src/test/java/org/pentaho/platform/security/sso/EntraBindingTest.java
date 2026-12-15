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

import org.junit.Test;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.oidc.OidcIdToken;
import org.springframework.security.oauth2.core.oidc.OidcUserInfo;
import org.springframework.security.oauth2.core.oidc.user.DefaultOidcUser;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/** Microsoft Entra ID users are bound to their tenant and object id, not to the name they send (CWBA-368). */
public class EntraBindingTest {

  private static final String HOME = "72f988bf-86f1-41af-91ab-2d7cd011db47";
  private static final String FOREIGN = "0bad0bad-0000-4000-8000-000000000bad";
  private static final String ALICE = "11111111-aaaa-4aaa-8aaa-000000000001";
  private static final String MALLORY = "66666666-ffff-4fff-8fff-000000000666";
  private static final String NAME = "alice@contoso.com";

  private final InMemoryPersistence repo = new InMemoryPersistence();
  private FederatedUserStore store = new FederatedUserStore( repo, null, true, java.time.Clock.systemUTC() );
  private final Set<String> localAccounts = new java.util.HashSet<>( Set.of( "suzy@contoso.com", "suzy" ) );

  /** A multi-tenant registration "ms"; extra settings as name, value under sso.registration.ms. */
  private HelixOidcUserService multi( String allowedTenants, String... extra ) {
    return service( "organizations", allowedTenants, extra );
  }

  private HelixOidcUserService single( String... extra ) {
    return service( HOME, null, extra );
  }

  private HelixOidcUserService service( String tenant, String allowedTenants, String... extra ) {
    Properties p = new Properties();
    p.setProperty( "sso.registrations", "ms" );
    p.setProperty( "sso.registration.ms.provider", "entra" );
    p.setProperty( "sso.registration.ms.tenant", tenant );
    p.setProperty( "sso.registration.ms.client-id", "helix" );
    if ( allowedTenants != null ) {
      p.setProperty( "sso.registration.ms.allowed-tenants", allowedTenants );
    }
    for ( int i = 0; i < extra.length; i += 2 ) {
      p.setProperty( extra[ i ].startsWith( "sso." ) ? extra[ i ] : "sso.registration.ms." + extra[ i ], extra[ i + 1 ] );
    }
    SsoSettings settings = new SsoSettings( p, n -> null );
    return new HelixOidcUserService( settings, new RoleMapper( settings ), store, localAccounts::contains );
  }

  private static OidcUser token( String sub, String tid, String oid, String name ) {
    Map<String, Object> claims = new HashMap<>();
    claims.put( "sub", sub );
    claims.put( "preferred_username", name );
    if ( tid != null ) {
      claims.put( "tid", tid );
    }
    if ( oid != null ) {
      claims.put( "oid", oid );
    }
    return new DefaultOidcUser( List.of(), new OidcIdToken( "token", Instant.now(), Instant.now().plusSeconds( 60 ), claims ), "sub" );
  }

  private static OidcUser alice( String name ) {
    return token( "sub-alice", HOME, ALICE, name );
  }

  private static OidcUser mallory( String name ) {
    return token( "sub-mallory", FOREIGN, MALLORY, name );
  }

  private static String signIn( HelixOidcUserService service, OidcUser user ) {
    return service.toPentahoUser( user, "ms" ).getName();
  }

  private static void assertRefused( String code, HelixOidcUserService service, OidcUser user ) {
    try {
      signIn( service, user );
      fail( "expected " + code );
    } catch ( OAuth2AuthenticationException e ) {
      assertEquals( code, e.getError().getErrorCode() );
    }
  }

  private void boundBySubOnly( String name, String sub ) {
    store.record( name, List.of( "Business Analyst" ), "ms", sub, null );
  }

  // --- a foreign tenant sending someone else's name ---

  @Test
  public void aForeignTenantCannotUseABoundName() {
    HelixOidcUserService s = multi( "*", "allow-unlisted-domains", "true" );
    assertEquals( NAME, signIn( s, alice( NAME ) ) );
    assertEquals( HOME, store.user( NAME ).getTid() );
    assertEquals( ALICE, store.user( NAME ).getOid() );
    FederatedUser before = store.user( NAME );
    assertRefused( HelixOidcUserService.BOUND_ELSEWHERE, s, mallory( NAME ) );
    assertEquals( "a refused sign-in changes nothing", before, store.user( NAME ) );
    assertEquals( before, repo.saved.get( NAME ) );
  }

  @Test
  public void aForeignTenantCannotClaimANameNobodyHasUsedYet() {
    for ( String allowed : List.of( "*", HOME + "," + FOREIGN ) ) {
      assertRefused( HelixOidcUserService.NAME_NOT_OWNED, multi( allowed ), mallory( NAME ) );
      assertRefused( HelixOidcUserService.NAME_NOT_OWNED, multi( allowed, "tenant-domains." + HOME, "contoso.com" ), mallory( NAME ) );
      // the opt-out is for domains nobody owns only
      assertRefused( HelixOidcUserService.NAME_NOT_OWNED, multi( allowed, "tenant-domains." + HOME, "contoso.com",
        "allow-unlisted-domains", "true" ), mallory( "Alice@CONTOSO.com" ) );
    }
    assertTrue( store.allUsers().isEmpty() );
    // the real alice can still sign in for the first time
    assertEquals( NAME, signIn( multi( "*", "tenant-domains." + HOME, "contoso.de, @Contoso.com" ), alice( NAME ) ) );
  }

  @Test
  public void aForeignTenantCannotClaimALinkedLocalAccount() {
    String[] open = { "sso.link.ms", "*", "allow-unlisted-domains", "true" };
    assertRefused( HelixOidcUserService.NAME_NOT_OWNED, multi( "*", open ), mallory( "suzy@contoso.com" ) );
    assertRefused( HelixOidcUserService.NAME_NOT_OWNED, multi( "*", open ), mallory( "suzy" ) );
    assertRefused( HelixOidcUserService.NAME_NOT_OWNED, multi( "*", "sso.link.ms", "*", "tenant-domains." + HOME, "contoso.com" ),
      mallory( "suzy@contoso.com" ) );
    // without a link nobody gets it, the owning tenant included
    assertRefused( HelixOidcUserService.LOCAL_USER_NAME, multi( "*", "tenant-domains." + HOME, "contoso.com" ),
      token( "sub-suzy", HOME, "55555555-aaaa-4aaa-8aaa-000000000005", "suzy@contoso.com" ) );
    assertTrue( store.allUsers().isEmpty() );
    assertEquals( "suzy@contoso.com", signIn( multi( "*", "sso.link.ms", "*", "tenant-domains." + HOME, "contoso.com" ),
      token( "sub-suzy", HOME, "55555555-aaaa-4aaa-8aaa-000000000005", "suzy@contoso.com" ) ) );
  }

  @Test
  public void withOneAllowedTenantNothingElseNeedsSetting() {
    assertEquals( NAME, signIn( multi( HOME ), alice( NAME ) ) );
    assertRefused( HelixOidcUserService.TENANT_NOT_ALLOWED, multi( HOME ), mallory( "bob@contoso.com" ) );
    assertRefused( "listed for another tenant", HelixOidcUserService.NAME_NOT_OWNED,
      multi( HOME, "tenant-domains." + FOREIGN, "fabrikam.com" ), token( "g", HOME, MALLORY, "guest@fabrikam.com" ) );
  }

  private static void assertRefused( String why, String code, HelixOidcUserService service, OidcUser user ) {
    assertRefused( code, service, user );
  }

  @Test
  public void unlistedDomainsAreFirstComeOnlyWhenSaidExplicitly() {
    OidcUser visitor = mallory( "visitor@fabrikam.com" );
    assertRefused( HelixOidcUserService.NAME_NOT_OWNED, multi( "*", "tenant-domains." + HOME, "contoso.com" ), visitor );
    assertEquals( "visitor@fabrikam.com", signIn( multi( "*", "tenant-domains." + HOME, "contoso.com",
      "allow-unlisted-domains", "true" ), visitor ) );
    assertEquals( FOREIGN, store.user( "visitor@fabrikam.com" ).getTid() );
  }

  // --- renamed in Entra ---

  @Test
  public void aPersonRenamedInEntraKeepsTheirAccount() {
    for ( HelixOidcUserService s : List.of( multi( "*", "tenant-domains." + HOME, "contoso.com" ), single() ) ) {
      assertEquals( NAME, signIn( s, alice( NAME ) ) );
      assertEquals( NAME, signIn( s, alice( "alice.smith@contoso.com" ) ) );
      // also into a domain nobody owns, and into a name that is reserved or someone's local account
      assertEquals( NAME, signIn( s, alice( "alice@fabrikam.com" ) ) );
      assertEquals( NAME, signIn( s, alice( "admin" ) ) );
      assertEquals( NAME, signIn( s, alice( "suzy" ) ) );
      assertEquals( List.of( NAME ), store.allUsers() );
      // the old name given to a new colleague does not open alice's account
      assertRefused( HelixOidcUserService.BOUND_ELSEWHERE, s, token( "sub-new", HOME, MALLORY, NAME ) );
    }
  }

  @Test
  public void aReservedNameStaysClosedToItsOldUser() {
    assertEquals( NAME, signIn( single(), alice( NAME ) ) );
    assertRefused( HelixOidcUserService.RESERVED_USER_NAME, single( "sso.reserved-user-names", NAME ), alice( "other@contoso.com" ) );
  }

  // --- users bound by sub before this change ---

  @Test
  public void anExistingBindingIsMovedOverByTheSameSub() {
    boundBySubOnly( NAME, "sub-alice" );
    HelixOidcUserService s = multi( "*" );
    // the foreign tenant comes first with the same name: refused, and the record stays alice's
    assertRefused( HelixOidcUserService.BOUND_ELSEWHERE, s, mallory( NAME ) );
    assertNull( store.user( NAME ).getOid() );
    // no new setting is needed for someone who already signs in
    assertEquals( NAME, signIn( s, alice( NAME ) ) );
    assertEquals( HOME, repo.saved.get( NAME ).getTid() );
    assertEquals( ALICE, repo.saved.get( NAME ).getOid() );
    assertRefused( HelixOidcUserService.BOUND_ELSEWHERE, s, mallory( NAME ) );
    // from now on tid and oid decide, not sub
    assertRefused( HelixOidcUserService.BOUND_ELSEWHERE, s, token( "sub-alice", FOREIGN, MALLORY, NAME ) );
  }

  @Test
  public void aPersonRenamedBeforeTheMoveKeepsTheirAccount() {
    boundBySubOnly( NAME, "sub-alice" );
    assertEquals( NAME, signIn( multi( "*" ), alice( "alice.smith@contoso.com" ) ) );
    assertEquals( ALICE, store.user( NAME ).getOid() );
  }

  @Test
  public void aPersonWithTwoUsersFromAnEarlierRenameKeepsTheCurrentOne() {
    boundBySubOnly( NAME, "sub-alice" );
    boundBySubOnly( "alice.smith@contoso.com", "sub-alice" );
    HelixOidcUserService s = single();
    assertEquals( "alice.smith@contoso.com", signIn( s, alice( "alice.smith@contoso.com" ) ) );
    assertEquals( "alice.smith@contoso.com", signIn( s, alice( NAME ) ) );
    assertNull( store.user( NAME ).getOid() );
  }

  @Test
  public void aNameClaimedByTheWrongTenantEarlierIsNotMovedOver() {
    boundBySubOnly( NAME, "sub-mallory" );
    HelixOidcUserService s = multi( "*", "tenant-domains." + HOME, "contoso.com" );
    assertRefused( HelixOidcUserService.NAME_NOT_OWNED, s, mallory( NAME ) );
    assertRefused( HelixOidcUserService.BOUND_ELSEWHERE, s, alice( NAME ) );
    // the administrator removes the user: the owner gets the name
    store.remove( NAME );
    assertRefused( HelixOidcUserService.NAME_NOT_OWNED, s, mallory( NAME ) );
    assertEquals( NAME, signIn( s, alice( NAME ) ) );
  }

  @Test
  public void aRecordWithoutSubjectProvesNothingWhenSeveralTenantsMaySignIn() {
    boundBySubOnly( NAME, null );
    assertRefused( HelixOidcUserService.NAME_NOT_OWNED, multi( "*", "allow-unlisted-domains", "true" ), mallory( NAME ) );
    assertNull( store.user( NAME ).getSub() );
    assertEquals( NAME, signIn( multi( "*", "tenant-domains." + HOME, "contoso.com" ), alice( NAME ) ) );
    assertEquals( ALICE, store.user( NAME ).getOid() );
  }

  @Test
  public void aNewAppRegistrationGivesNewSubsButTheSameAccounts() {
    signIn( single(), alice( NAME ) );
    assertEquals( NAME, signIn( single(), token( "sub-alice-new-app", HOME, ALICE, NAME ) ) );
    assertEquals( "sub-alice-new-app", store.user( NAME ).getSub() );
  }

  // --- tid or oid missing, or not a GUID ---

  @Test
  public void malformedIdsAreRefusedEverywhere() {
    boundBySubOnly( NAME, "sub-alice" );
    for ( HelixOidcUserService s : List.of( multi( "*" ), single() ) ) {
      for ( String bad : List.of( "", "alice", ALICE + "0", "{" + ALICE + "}", "------------------------------------" ) ) {
        assertRefused( HelixOidcUserService.INVALID_ENTRA_IDENTITY, s, token( "sub-alice", HOME, bad, NAME ) );
        assertRefused( HelixOidcUserService.INVALID_ENTRA_IDENTITY, s, token( "sub-alice", bad, ALICE, NAME ) );
      }
    }
    assertNull( store.user( NAME ).getOid() );
  }

  @Test
  public void withoutOidMultiTenantLetsInOnlyPeopleAlreadyBoundBySub() {
    boundBySubOnly( NAME, "sub-alice" );
    HelixOidcUserService s = multi( "*", "tenant-domains." + HOME, "contoso.com" );
    assertEquals( NAME, signIn( s, token( "sub-alice", HOME, null, NAME ) ) );
    assertNull( store.user( NAME ).getTid() );
    assertRefused( HelixOidcUserService.INVALID_ENTRA_IDENTITY, s, token( "sub-bob", HOME, null, "bob@contoso.com" ) );
    signIn( s, alice( NAME ) );
    assertRefused( HelixOidcUserService.BOUND_ELSEWHERE, s, token( "sub-alice", HOME, null, NAME ) );
    assertEquals( ALICE, store.user( NAME ).getOid() );
  }

  @Test
  public void withoutOidSingleTenantUsesSubAndKeepsWhatIsRecorded() {
    assertEquals( NAME, signIn( single(), token( "sub-alice", null, null, NAME ) ) );
    assertEquals( NAME, signIn( single(), alice( NAME ) ) );
    assertEquals( NAME, signIn( single(), token( "sub-alice", null, null, NAME ) ) );
    assertEquals( HOME, store.user( NAME ).getTid() );
    assertEquals( ALICE, store.user( NAME ).getOid() );
    assertRefused( HelixOidcUserService.BOUND_ELSEWHERE, single(), token( "sub-other", null, null, NAME ) );
  }

  private static OidcUser withUserinfo( OidcUser user, Map<String, Object> userinfo ) {
    return new DefaultOidcUser( List.of(), user.getIdToken(), new OidcUserInfo( userinfo ), "sub" );
  }

  @Test
  public void theIdsComeFromTheIdTokenNotFromUserinfo() {
    HelixOidcUserService s = multi( "*", "allow-unlisted-domains", "true" );
    signIn( s, alice( NAME ) );
    assertRefused( HelixOidcUserService.BOUND_ELSEWHERE, s,
      withUserinfo( mallory( NAME ), Map.of( "sub", "sub-mallory", "tid", HOME, "oid", ALICE ) ) );
    // an ID token without oid: one that only the unsigned userinfo answer has does not count
    assertRefused( HelixOidcUserService.INVALID_ENTRA_IDENTITY, s, withUserinfo(
      token( "sub-mallory", FOREIGN, null, "new@fabrikam.com" ), Map.of( "sub", "sub-mallory", "oid", MALLORY ) ) );
    assertRefused( HelixOidcUserService.BOUND_ELSEWHERE, s, withUserinfo(
      token( "sub-mallory", HOME, null, NAME ), Map.of( "sub", "sub-mallory", "oid", ALICE ) ) );
  }

  @Test
  public void noClaimCanReplaceTheNameThatWasChecked() {
    HelixOidcUserService s = multi( "*", "allow-unlisted-domains", "true" );
    signIn( s, mallory( "mallory@fabrikam.com" ) );
    // renamed, so the name no longer comes from preferred_username; the token brings the claim once used inside
    Map<String, Object> claims = new HashMap<>( mallory( "m2@fabrikam.com" ).getIdToken().getClaims() );
    claims.put( "helix_user_name", "admin" );
    OidcUser forged = new DefaultOidcUser( List.of(),
      new OidcIdToken( "token", Instant.now(), Instant.now().plusSeconds( 60 ), claims ), "sub" );
    assertEquals( "mallory@fabrikam.com", signIn( s, forged ) );
  }

  @Test
  public void idsAreComparedWithoutCase() {
    signIn( single(), token( "a", HOME.toUpperCase(), ALICE.toUpperCase(), NAME ) );
    assertEquals( NAME, signIn( single(), token( "b", HOME, ALICE, "renamed@contoso.com" ) ) );
  }

  // --- the store ---

  @Test
  public void whenTheUsersCannotBeReadNobodyNewGetsIn() {
    repo.saved.put( NAME, new FederatedUser( NAME, List.of(), "ms", "sub-alice", HOME, ALICE, null, null ) );
    repo.down = true;
    HelixOidcUserService s = multi( "*", "allow-unlisted-domains", "true" );
    assertRefused( HelixOidcUserService.CHECK_FAILED, s, mallory( NAME ) );
    repo.down = false;
    assertRefused( HelixOidcUserService.BOUND_ELSEWHERE, s, mallory( NAME ) );
  }

  @Test
  public void aNameJustBoundOnAnotherServerIsSeen() {
    HelixOidcUserService s = multi( "*", "allow-unlisted-domains", "true" );
    assertFalse( store.knows( NAME ) );
    repo.saved.put( NAME, new FederatedUser( NAME, List.of(), "ms", "sub-alice", HOME, ALICE, null, Instant.now().minusSeconds( 1 ) ) );
    assertRefused( HelixOidcUserService.BOUND_ELSEWHERE, s, mallory( NAME ) );
  }

  @Test
  public void withoutAUserStoreEverySignInNeedsTheTenantThatOwnsTheName() {
    store = new FederatedUserStore( repo, null, false, java.time.Clock.systemUTC() );
    OidcUser suzy = token( "s", HOME, ALICE, "suzy@contoso.com" );
    for ( String allowed : List.of( "*", HOME + "," + FOREIGN ) ) {
      // nothing says whose name it is: refused, a new name and a linked local account alike, from any tenant
      HelixOidcUserService open = multi( allowed, "sso.user-store", "none", "sso.link.ms", "*" );
      assertRefused( HelixOidcUserService.NAME_NOT_OWNED, open, mallory( NAME ) );
      assertRefused( HelixOidcUserService.NAME_NOT_OWNED, open, mallory( "suzy@contoso.com" ) );
      assertRefused( HelixOidcUserService.NAME_NOT_OWNED, open, suzy );
      // the opt-out is for new names, never for an existing account
      HelixOidcUserService optOut = multi( allowed, "sso.user-store", "none", "sso.link.ms", "*", "allow-unlisted-domains", "true" );
      assertEquals( NAME, signIn( optOut, alice( NAME ) ) );
      assertRefused( HelixOidcUserService.NAME_NOT_OWNED, optOut, mallory( "suzy@contoso.com" ) );
      // with the owner named, the owner's account signs in, every time
      HelixOidcUserService ruled = multi( allowed, "sso.user-store", "none", "sso.link.ms", "*",
        "tenant-domains." + HOME, "contoso.com" );
      assertEquals( "suzy@contoso.com", signIn( ruled, suzy ) );
      assertEquals( "suzy@contoso.com", signIn( ruled, suzy ) );
      assertRefused( HelixOidcUserService.NAME_NOT_OWNED, ruled, mallory( "suzy@contoso.com" ) );
    }
    assertEquals( "suzy@contoso.com", signIn( multi( HOME, "sso.user-store", "none", "sso.link.ms", "*" ), suzy ) );
  }

  private static List<String> reportedAtStart( String tenant, String... extra ) {
    Properties p = new Properties();
    p.setProperty( "sso.registrations", "ms" );
    p.setProperty( "sso.registration.ms.provider", "entra" );
    p.setProperty( "sso.registration.ms.tenant", tenant );
    p.setProperty( "sso.registration.ms.client-id", "helix" );
    for ( int i = 0; i < extra.length; i += 2 ) {
      p.setProperty( extra[ i ].startsWith( "sso." ) ? extra[ i ] : "sso.registration.ms." + extra[ i ], extra[ i + 1 ] );
    }
    return new SsoSettings( p, n -> null ).refusingEveryoneWithoutTenantDomains();
  }

  @Test
  public void aRegistrationThatRefusesEveryoneIsReportedAtStartUp() {
    String[] none = { "sso.user-store", "none" };
    assertEquals( List.of( "ms" ), reportedAtStart( "organizations", "allowed-tenants", "*", none[ 0 ], none[ 1 ] ) );
    assertEquals( List.of( "ms" ), reportedAtStart( "common", "allowed-tenants", HOME + "," + FOREIGN, none[ 0 ], none[ 1 ] ) );
    assertEquals( List.of(), reportedAtStart( "organizations", "allowed-tenants", "*" ) );
    assertEquals( List.of(), reportedAtStart( "organizations", "allowed-tenants", HOME, none[ 0 ], none[ 1 ] ) );
    assertEquals( List.of(), reportedAtStart( HOME, none ) );
    assertEquals( List.of(), reportedAtStart( "organizations", "allowed-tenants", "*", none[ 0 ], none[ 1 ],
      "tenant-domains." + HOME, "contoso.com" ) );
    assertEquals( List.of(), reportedAtStart( "organizations", "allowed-tenants", "*", none[ 0 ], none[ 1 ],
      "allow-unlisted-domains", "true" ) );
  }

  // --- settings ---

  @Test
  public void tenantDomainsAreChecked() {
    for ( String[] bad : List.of( new String[] { "tenant-domains.contoso", "contoso.com" },
      new String[] { "tenant-domains." + HOME, "*" }, new String[] { "tenant-domains." + HOME, "contoso" },
      new String[] { "tenant-domains." + HOME, "contoso.com", "tenant-domains." + FOREIGN, "CONTOSO.com" } ) ) {
      try {
        multi( "*", bad );
        fail( "expected a refusal of " + String.join( " ", bad ) );
      } catch ( IllegalStateException e ) {
        assertTrue( e.getMessage(), e.getMessage().contains( "tenant-domains" ) );
      }
    }
  }
}
