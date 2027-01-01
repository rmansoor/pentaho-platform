/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.security.sso;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.oidc.OidcIdToken;
import org.springframework.security.oauth2.core.oidc.user.DefaultOidcUser;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class HelixOidcUserServiceTest {

  @Rule
  public TemporaryFolder folder = new TemporaryFolder();

  private FederatedUserStore store;
  private HelixOidcUserService service;
  private final Set<String> localAccounts = new java.util.HashSet<>( Set.of( "suzy", "pat", "breakglass" ) );

  @Before
  public void setUp() throws Exception {
    service = service( new Properties() );
  }

  private HelixOidcUserService service( Properties extra ) {
    Properties p = new Properties();
    p.setProperty( "sso.registrations", "kc,entra" );
    for ( String id : List.of( "kc", "entra" ) ) {
      p.setProperty( "sso.registration." + id + ".issuer-uri", "https://idp.example/" + id );
      p.setProperty( "sso.registration." + id + ".client-id", "helix" );
    }
    p.setProperty( "sso.role-map.analysts", "Business Analyst" );
    p.setProperty( "sso.reserved-user-names", "admin,breakglass" );
    p.putAll( extra );
    SsoSettings settings = new SsoSettings( p, n -> null );
    if ( store == null ) {
      store = new FederatedUserStore( new InMemoryPersistence(), null, true, java.time.Clock.systemUTC() );
    }
    return new HelixOidcUserService( settings, new RoleMapper( settings.roleMap(), settings.defaultRole() ), store,
      localAccounts::contains );
  }

  private static OidcUser idpUser( Map<String, Object> extra ) {
    Map<String, Object> claims = new HashMap<>();
    claims.put( "sub", "f81d4fae" );
    claims.putAll( extra );
    OidcIdToken token = new OidcIdToken( "token", Instant.now(), Instant.now().plusSeconds( 60 ), claims );
    return new DefaultOidcUser( List.of(), token, "sub" );
  }

  private static Set<String> roles( OidcUser user ) {
    return user.getAuthorities().stream().map( GrantedAuthority::getAuthority ).collect( Collectors.toSet() );
  }

  private void assertRefused( Map<String, Object> claims, String code ) {
    assertRefused( service, claims, "kc", code );
  }

  private static void assertRefused( HelixOidcUserService service, Map<String, Object> claims, String idp, String code ) {
    try {
      service.toPentahoUser( idpUser( claims ), idp );
      fail( "expected " + code );
    } catch ( OAuth2AuthenticationException e ) {
      assertEquals( code, e.getError().getErrorCode() );
    }
  }

  @Test
  public void mapsNameAndRolesAndRecordsTheUser() {
    OidcUser user = service.toPentahoUser(
      idpUser( Map.of( "preferred_username", "alice", "groups", List.of( "/analysts", "other" ), "email", "a@example.test" ) ), "kc" );
    assertEquals( "alice", user.getName() );
    assertEquals( Set.of( "Business Analyst", "Authenticated" ), roles( user ) );
    assertTrue( store.knows( "alice" ) );
    assertEquals( List.of( "Business Analyst", "Authenticated" ), store.rolesFor( "alice" ) );
  }

  // --- CWBA-1389: require-mapped-group

  @Test
  public void withoutRequireMappedGroupSomeoneInNoMappedGroupGetsTheDefaultRole() {
    OidcUser user = service.toPentahoUser( idpUser( Map.of( "preferred_username", "uma", "groups", List.of( "other" ) ) ), "kc" );
    assertEquals( Set.of( "Authenticated" ), roles( user ) );
  }

  @Test
  public void requireMappedGroupRefusesSomeoneWhoseGroupsGiveNoRoleAndRecordsNothing() {
    Properties on = new Properties();
    on.setProperty( "sso.registration.kc.require-mapped-group", "true" );
    HelixOidcUserService strict = service( on );
    for ( Map<String, Object> claims : List.<Map<String, Object>>of(
      Map.of( "preferred_username", "uma", "groups", List.of( "other", "/staff" ) ),
      Map.of( "preferred_username", "uma" ) ) ) {
      try {
        strict.toPentahoUser( idpUser( claims ), "kc" );
        fail( "expected a refusal" );
      } catch ( HelixOidcUserService.NoMappedGroup e ) {
        assertEquals( HelixOidcUserService.NO_MAPPED_GROUP, e.getError().getErrorCode() );
        assertEquals( "uma", e.userName() );
        assertEquals( "kc", e.registrationId() );
        assertFalse( "the refusal never carries the groups: " + e.getMessage(), String.valueOf( e.getError().getDescription() )
          .contains( "other" ) );
      }
    }
    assertFalse( store.knows( "uma" ) );

    OidcUser mapped = strict.toPentahoUser( idpUser( Map.of( "preferred_username", "alice", "groups", List.of( "analysts" ) ) ), "kc" );
    assertEquals( Set.of( "Business Analyst", "Authenticated" ), roles( mapped ) );
    // the setting is per provider
    assertEquals( Set.of( "Authenticated" ), roles( strict.toPentahoUser( idpUser( Map.of( "preferred_username", "uma",
      "groups", List.of( "other" ) ) ), "entra" ) ) );
  }

  @Test
  public void requireMappedGroupIsOffUnlessSaidAndReadPerProvider() {
    Properties on = new Properties();
    on.setProperty( "sso.registration.kc.require-mapped-group", "true" );
    SsoSettings settings = new SsoSettings( withProviders( on ), n -> null );
    assertTrue( settings.registration( "kc" ).requireMappedGroup );
    assertFalse( settings.registration( "entra" ).requireMappedGroup );
  }

  private static Properties withProviders( Properties extra ) {
    Properties p = new Properties();
    p.setProperty( "sso.registrations", "kc,entra" );
    for ( String id : List.of( "kc", "entra" ) ) {
      p.setProperty( "sso.registration." + id + ".issuer-uri", "https://idp.example/" + id );
      p.setProperty( "sso.registration." + id + ".client-id", "helix" );
    }
    p.putAll( extra );
    return p;
  }

  @Test
  public void aSingleGroupStringIsAccepted() {
    OidcUser user = service.toPentahoUser( idpUser( Map.of( "preferred_username", "bob", "groups", "analysts" ) ), "kc" );
    assertEquals( Set.of( "Business Analyst", "Authenticated" ), roles( user ) );
  }

  @Test
  public void missingNameClaimIsRefusedNotReplacedBySub() {
    assertRefused( Map.of( "email", "a@example.test" ), HelixOidcUserService.MISSING_USER_NAME );
    assertFalse( store.knows( "f81d4fae" ) );
  }

  @Test
  public void reservedNamesAreRefused() {
    assertRefused( Map.of( "preferred_username", "Admin" ), HelixOidcUserService.RESERVED_USER_NAME );
    assertRefused( Map.of( "preferred_username", "breakglass" ), HelixOidcUserService.RESERVED_USER_NAME );
    assertFalse( store.knows( "Admin" ) );
  }

  @Test
  public void unusableNamesAreRefused() {
    for ( String name : List.of( "a/b", "a\\b", "a:b", " alice", "alice ", "..", "tab\there" ) ) {
      assertRefused( Map.of( "preferred_username", name ), HelixOidcUserService.INVALID_USER_NAME );
    }
  }

  @Test
  public void emailStyleNamesAreAccepted() {
    assertEquals( "alice@example.test",
      service.toPentahoUser( idpUser( Map.of( "preferred_username", "alice@example.test" ) ), "kc" ).getName() );
  }

  // --- account ownership (review of #35)

  @Test
  public void anExistingLocalAccountIsRefused() {
    assertRefused( Map.of( "preferred_username", "suzy" ), HelixOidcUserService.LOCAL_USER_NAME );
    assertFalse( store.knows( "suzy" ) );
  }

  @Test
  public void anExplicitlyLinkedLocalAccountIsAcceptedAndBound() {
    Properties link = new Properties();
    link.setProperty( "sso.link.kc", "suzy" );
    HelixOidcUserService linked = service( link );
    assertEquals( "suzy", linked.toPentahoUser( idpUser( Map.of( "preferred_username", "suzy", "sub", "s-1" ) ), "kc" ).getName() );
    // bound now: another subject or provider cannot claim it, even with the link
    assertRefused( linked, Map.of( "preferred_username", "suzy", "sub", "s-2" ), "kc", HelixOidcUserService.BOUND_ELSEWHERE );
    assertRefused( linked, Map.of( "preferred_username", "suzy", "sub", "s-1" ), "entra", HelixOidcUserService.BOUND_ELSEWHERE );
    // a link for one name does not open others
    assertRefused( linked, Map.of( "preferred_username", "pat" ), "kc", HelixOidcUserService.LOCAL_USER_NAME );
  }

  @Test
  public void theSameNameFromASecondProviderIsRefused() {
    service.toPentahoUser( idpUser( Map.of( "preferred_username", "alice", "sub", "a-1" ) ), "kc" );
    assertRefused( service, Map.of( "preferred_username", "alice", "sub", "a-1" ), "entra", HelixOidcUserService.BOUND_ELSEWHERE );
  }

  @Test
  public void theSameNameWithAnotherSubjectIsRefused() {
    service.toPentahoUser( idpUser( Map.of( "preferred_username", "alice", "sub", "a-1" ) ), "kc" );
    assertRefused( service, Map.of( "preferred_username", "alice", "sub", "a-2" ), "kc", HelixOidcUserService.BOUND_ELSEWHERE );
    assertEquals( "alice", service.toPentahoUser( idpUser( Map.of( "preferred_username", "alice", "sub", "a-1" ) ), "kc" ).getName() );
  }

  @Test
  public void anOlderRecordWithoutSubjectIsBoundAtTheNextSignIn() {
    store.record( "alice", List.of( "Authenticated" ), "kc", null, null );
    service.toPentahoUser( idpUser( Map.of( "preferred_username", "alice", "sub", "a-1" ) ), "kc" );
    assertEquals( "a-1", store.binding( "alice" ).sub );
    assertRefused( service, Map.of( "preferred_username", "alice", "sub", "a-2" ), "kc", HelixOidcUserService.BOUND_ELSEWHERE );
  }

  @Test
  public void linkingEveryLocalAccountStillBindsAndKeepsReservedNamesOut() {
    Properties all = new Properties();
    all.setProperty( "sso.link.kc", "*" );
    HelixOidcUserService linkAll = service( all );
    assertEquals( "pat", linkAll.toPentahoUser( idpUser( Map.of( "preferred_username", "pat", "sub", "p-1" ) ), "kc" ).getName() );
    assertEquals( "p-1", store.binding( "pat" ).sub );
    assertRefused( linkAll, Map.of( "preferred_username", "pat", "sub", "p-2" ), "kc", HelixOidcUserService.BOUND_ELSEWHERE );
    assertRefused( linkAll, Map.of( "preferred_username", "breakglass" ), "kc", HelixOidcUserService.RESERVED_USER_NAME );
    // the switch is per provider
    assertRefused( linkAll, Map.of( "preferred_username", "suzy" ), "entra", HelixOidcUserService.LOCAL_USER_NAME );
  }

  @Test
  public void aFailingLocalCheckRefusesTheSignIn() {
    Properties p = new Properties();
    p.setProperty( "sso.registrations", "kc" );
    p.setProperty( "sso.registration.kc.issuer-uri", "https://idp.example/kc" );
    p.setProperty( "sso.registration.kc.client-id", "helix" );
    SsoSettings settings = new SsoSettings( p, n -> null );
    HelixOidcUserService failing = new HelixOidcUserService( settings, new RoleMapper( settings.roleMap(), settings.defaultRole() ),
      store, name -> {
        throw new IllegalStateException( "LDAP down" );
      } );
    assertRefused( failing, Map.of( "preferred_username", "alice" ), "kc", HelixOidcUserService.CHECK_FAILED );
    assertFalse( store.knows( "alice" ) );
  }

  @Test
  public void theUserIsEvictedFromThePlatformCacheAfterEachSignIn() {
    Properties p = new Properties();
    p.setProperty( "sso.registrations", "kc" );
    p.setProperty( "sso.registration.kc.issuer-uri", "https://idp.example/kc" );
    p.setProperty( "sso.registration.kc.client-id", "helix" );
    SsoSettings settings = new SsoSettings( p, n -> null );
    List<String> evicted = new java.util.ArrayList<>();
    List<String> order = new java.util.ArrayList<>();
    HelixOidcUserService s = new HelixOidcUserService( settings, new RoleMapper( settings.roleMap(), settings.defaultRole() ),
      store, name -> {
        order.add( "check " + name );
        return false;
      }, name -> {
        order.add( "evict " + name + " known=" + store.knows( name ) );
        evicted.add( name );
      } );
    s.toPentahoUser( idpUser( Map.of( "preferred_username", "newbie", "sub", "n-1" ) ), "kc" );
    assertEquals( List.of( "newbie" ), evicted );
    // evicted after the user is recorded, so the next lookup finds them
    assertEquals( List.of( "check newbie", "evict newbie known=true" ), order );
  }

  // --- provider presets, per-provider claims and sign-in restrictions ---

  private static final String TENANT = "72f988bf-86f1-41af-91ab-2d7cd011db47";

  private HelixOidcUserService withProviders() {
    Properties p = new Properties();
    p.setProperty( "sso.registrations", "kc,entra,google,cognito,ms" );
    p.setProperty( "sso.registration.google.provider", "google" );
    p.setProperty( "sso.registration.google.client-id", "helix" );
    p.setProperty( "sso.registration.google.allowed-domains", "example.com" );
    p.setProperty( "sso.registration.cognito.provider", "cognito" );
    p.setProperty( "sso.registration.cognito.user-pool-id", "eu-west-1_Pool1" );
    p.setProperty( "sso.registration.cognito.client-id", "helix" );
    p.setProperty( "sso.registration.ms.provider", "entra" );
    p.setProperty( "sso.registration.ms.tenant", "organizations" );
    p.setProperty( "sso.registration.ms.allowed-tenants", TENANT );
    p.setProperty( "sso.registration.ms.client-id", "helix" );
    p.setProperty( "sso.registration.kc.groups-claim", "realm_access.roles" );
    return service( p );
  }

  @Test
  public void googleSignsInByVerifiedEmailFromAnAllowedWorkspace() {
    HelixOidcUserService s = withProviders();
    OidcUser user = s.toPentahoUser( idpUser( Map.of( "sub", "g-1", "email", "gina@example.com", "email_verified", true,
      "hd", "example.com" ) ), "google" );
    assertEquals( "gina@example.com", user.getName() );
    assertRefused( s, Map.of( "sub", "g-2", "email", "eve@example.com", "email_verified", false, "hd", "example.com" ),
      "google", HelixOidcUserService.UNVERIFIED_EMAIL );
    assertRefused( s, Map.of( "sub", "g-3", "email", "eve@gmail.com", "email_verified", true ),
      "google", HelixOidcUserService.COMPANY_ACCOUNT_NEEDED );
    assertRefused( s, Map.of( "sub", "g-4", "email", "eve@example.com", "email_verified", true, "hd", "other.com" ),
      "google", HelixOidcUserService.COMPANY_ACCOUNT_NEEDED );
    assertFalse( store.knows( "eve@example.com" ) );
  }

  // --- Google: only accounts an allowed Workspace runs (CWBA-414) ---

  /** Google by its preset ("google") and by its issuer alone ("g2"). */
  private HelixOidcUserService google( String allowedDomains ) {
    Properties p = new Properties();
    p.setProperty( "sso.registrations", "kc,entra,google,g2" );
    p.setProperty( "sso.registration.google.provider", "google" );
    p.setProperty( "sso.registration.g2.issuer-uri", "https://accounts.google.com" );
    p.setProperty( "sso.registration.g2.user-name-claim", "email" );
    for ( String id : List.of( "google", "g2" ) ) {
      p.setProperty( "sso.registration." + id + ".client-id", "helix" );
      p.setProperty( "sso.registration." + id + ".allowed-domains", allowedDomains );
    }
    p.setProperty( "sso.registration.kc.allowed-domains", "example.com" );
    return service( p );
  }

  private static Map<String, Object> googleAccount( String sub, String email, String workspace ) {
    Map<String, Object> claims = new HashMap<>( Map.of( "sub", sub, "email", email, "email_verified", true ) );
    if ( workspace != null ) {
      claims.put( "hd", workspace );
    }
    return claims;
  }

  @Test
  public void aPersonalGoogleAccountWithACompanyAddressIsRefused() {
    HelixOidcUserService s = google( "example.com" );
    for ( String idp : List.of( "google", "g2" ) ) {
      for ( String workspace : new String[] { null, "", " ", "other.com" } ) {
        assertRefused( s, googleAccount( "p-1", "gone@example.com", workspace ), idp, HelixOidcUserService.COMPANY_ACCOUNT_NEEDED );
      }
    }
    assertFalse( store.knows( "gone@example.com" ) );
    assertEquals( "gina@example.com", s.toPentahoUser( idpUser( googleAccount( "g-1", "gina@example.com", "Example.COM" ) ), "google" ).getName() );
    assertEquals( "gus@example.com", s.toPentahoUser( idpUser( googleAccount( "g-2", "gus@example.com", "example.com" ) ), "g2" ).getName() );
  }

  @Test
  public void someoneWhoSignedInBeforeWithAPersonalAccountIsRefusedToo() {
    store.record( "gone@example.com", List.of( "Authenticated" ), "google", "p-1", null );
    assertRefused( google( "example.com" ), googleAccount( "p-1", "gone@example.com", null ), "google",
      HelixOidcUserService.COMPANY_ACCOUNT_NEEDED );
  }

  @Test
  public void theWorkspaceIsReadFromTheIdTokenOnly() {
    OidcUser personal = idpUser( googleAccount( "p-1", "gone@example.com", null ) );
    OidcUser claiming = new DefaultOidcUser( List.of(), personal.getIdToken(),
      new org.springframework.security.oauth2.core.oidc.OidcUserInfo( Map.of( "sub", "p-1", "hd", "example.com" ) ), "sub" );
    try {
      google( "example.com" ).toPentahoUser( claiming, "google" );
      fail( "the userinfo answer is not signed" );
    } catch ( OAuth2AuthenticationException e ) {
      assertEquals( HelixOidcUserService.COMPANY_ACCOUNT_NEEDED, e.getError().getErrorCode() );
    }
  }

  @Test
  public void gmailInTheListAllowsPersonalGmailAccountsOnly() {
    HelixOidcUserService s = google( "example.com,gmail.com" );
    assertEquals( "eve@gmail.com", s.toPentahoUser( idpUser( googleAccount( "e-1", "eve@gmail.com", null ) ), "google" ).getName() );
    assertEquals( "gina@example.com", s.toPentahoUser( idpUser( googleAccount( "g-1", "gina@example.com", "example.com" ) ), "google" ).getName() );
    for ( String email : List.of( "gone@example.com", "x@gmail.com.example.com", "x@notgmail.com" ) ) {
      assertRefused( s, googleAccount( "p-1", email, null ), "google", HelixOidcUserService.COMPANY_ACCOUNT_NEEDED );
    }
    assertRefused( s, googleAccount( "p-2", "x@gmail.com", "other.com" ), "google", HelixOidcUserService.COMPANY_ACCOUNT_NEEDED );
  }

  @Test
  public void anyGoogleAccountWhenSaidExplicitlyAndOtherProvidersByTheirAddress() {
    assertEquals( "gone@example.com", google( "*" ).toPentahoUser( idpUser( googleAccount( "p-1", "gone@example.com", null ) ), "google" ).getName() );
    // not Google: the verified address's domain, and an hd claim means nothing
    HelixOidcUserService s = google( "example.com" );
    Map<String, Object> kim = new HashMap<>( googleAccount( "k-1", "kim@example.com", null ) );
    kim.put( "preferred_username", "kim" );
    assertEquals( "kim", s.toPentahoUser( idpUser( kim ), "kc" ).getName() );
    kim.putAll( Map.of( "email", "kim@other.com", "hd", "example.com" ) );
    assertRefused( s, kim, "kc", HelixOidcUserService.DOMAIN_NOT_ALLOWED );
  }

  @Test
  public void theSignInPageSaysWhyOnlyForTheCompanyAccount() throws Exception {
    Map<String, String> pages = Map.of( HelixOidcUserService.COMPANY_ACCOUNT_NEEDED, "company_account",
      HelixOidcUserService.DOMAIN_NOT_ALLOWED, "refused", HelixOidcUserService.BOUND_ELSEWHERE, "refused" );
    for ( Map.Entry<String, String> page : pages.entrySet() ) {
      org.springframework.mock.web.MockHttpServletRequest request = new org.springframework.mock.web.MockHttpServletRequest();
      request.setContextPath( "/pentaho" );
      org.springframework.mock.web.MockHttpServletResponse response = new org.springframework.mock.web.MockHttpServletResponse();
      new SsoFailureHandler().onAuthenticationFailure( request, response,
        new OAuth2AuthenticationException( new org.springframework.security.oauth2.core.OAuth2Error( page.getKey(), "why", null ) ) );
      assertEquals( "/pentaho/Login?sso_error=" + page.getValue(), response.getRedirectedUrl() );
    }
  }

  @Test
  public void cognitoNamesAndGroups() {
    HelixOidcUserService s = withProviders();
    OidcUser user = s.toPentahoUser( idpUser( Map.of( "sub", "c-1", "cognito:username", "carl",
      "cognito:groups", List.of( "analysts" ) ) ), "cognito" );
    assertEquals( "carl", user.getName() );
    assertEquals( Set.of( "Business Analyst", "Authenticated" ), roles( user ) );
  }

  @Test
  public void nestedGroupsClaim() {
    HelixOidcUserService s = withProviders();
    OidcUser user = s.toPentahoUser( idpUser( Map.of( "sub", "k-1", "preferred_username", "kim",
      "realm_access", Map.of( "roles", List.of( "analysts", "offline_access" ) ) ) ), "kc" );
    assertEquals( Set.of( "Business Analyst", "Authenticated" ), roles( user ) );
  }

  @Test
  public void entraMultiTenantChecksTheTenant() {
    HelixOidcUserService s = withProviders();
    OidcUser user = s.toPentahoUser( idpUser( Map.of( "sub", "m-1", "preferred_username", "max@contoso.com",
      "tid", TENANT, "oid", "11111111-aaaa-4aaa-8aaa-000000000001" ) ), "ms" );
    assertEquals( "max@contoso.com", user.getName() );
    assertRefused( s, Map.of( "sub", "m-2", "preferred_username", "mallory@contoso.com",
      "tid", "0000aaaa-0000-0000-0000-000000000000" ), "ms", HelixOidcUserService.TENANT_NOT_ALLOWED );
    assertRefused( s, Map.of( "sub", "m-3", "preferred_username", "mallory@contoso.com" ), "ms",
      HelixOidcUserService.TENANT_NOT_ALLOWED );
    assertFalse( store.knows( "mallory@contoso.com" ) );
  }

  @Test
  public void anEmailUserNameMustBeVerifiedUnlessTrusted() {
    Properties p = new Properties();
    p.setProperty( "sso.registration.kc.user-name-claim", "email" );
    assertRefused( service( p ), Map.of( "email", "ann@example.test" ), "kc", HelixOidcUserService.UNVERIFIED_EMAIL );
    p.setProperty( "sso.registration.kc.trust-unverified-email", "true" );
    assertEquals( "ann@example.test", service( p ).toPentahoUser( idpUser( Map.of( "email", "ann@example.test" ) ), "kc" ).getName() );
  }

  @Test
  public void onlyAnAddressTheProviderVerifiedIsGivenOutForMail() {
    // CWBA-810: a missing or false email_verified claim records the address as not verified
    service.toPentahoUser( idpUser( Map.of( "preferred_username", "una", "email", "una@example.test" ) ), "kc" );
    service.toPentahoUser( idpUser( Map.of( "preferred_username", "fay", "email", "fay@example.test", "email_verified", false ) ), "kc" );
    service.toPentahoUser( idpUser( Map.of( "preferred_username", "vic", "email", "vic@example.test", "email_verified", true ) ), "kc" );
    VerifiedEmailLookup lookup = new VerifiedEmailLookup( store );
    assertNull( lookup.apply( "una" ) );
    assertNull( lookup.apply( "fay" ) );
    assertEquals( "vic@example.test", lookup.apply( "vic" ) );
    assertEquals( "una@example.test", store.user( "una" ).getEmail() );
    assertFalse( store.user( "una" ).isEmailVerified() );
    assertNull( lookup.apply( "nobody" ) );
    assertNull( lookup.apply( null ) );
    assertNull( lookup.apply( " " ) );
    // trusting unverified addresses as user names doesn't make them verified for mail
    Properties p = new Properties();
    p.setProperty( "sso.registration.kc.user-name-claim", "email" );
    p.setProperty( "sso.registration.kc.trust-unverified-email", "true" );
    service( p ).toPentahoUser( idpUser( Map.of( "email", "ann@example.test" ) ), "kc" );
    assertNull( lookup.apply( "ann@example.test" ) );
    // a later sign-in without the claim takes the verification away
    service.toPentahoUser( idpUser( Map.of( "preferred_username", "vic", "email", "vic@example.test" ) ), "kc" );
    assertNull( lookup.apply( "vic" ) );
  }

  @Test
  public void aNestedUserNameClaimNamesTheUser() {
    Properties p = new Properties();
    p.setProperty( "sso.registration.kc.user-name-claim", "ext.login" );
    OidcUser user = service( p ).toPentahoUser( idpUser( Map.of( "ext", Map.of( "login", "nina" ) ) ), "kc" );
    assertEquals( "nina", user.getName() );
    // a claim by the name Helix once used for this cannot take its place
    OidcUser forged = service( p ).toPentahoUser( idpUser( Map.of( "ext", Map.of( "login", "nina" ), "helix_user_name", "admin" ) ), "kc" );
    assertEquals( "nina", forged.getName() );
  }

  @Test
  public void anUnknownProviderIsRefused() {
    assertRefused( service, Map.of( "preferred_username", "zed" ), "gone", HelixOidcUserService.UNKNOWN_PROVIDER );
  }

  // --- a role map per identity provider (CWBA-359) ---

  @Test
  public void aProviderWithItsOwnRoleMapUsesOnlyThatOne() {
    Properties p = new Properties();
    p.setProperty( "sso.registrations", "kc,entra" );
    for ( String id : List.of( "kc", "entra" ) ) {
      p.setProperty( "sso.registration." + id + ".issuer-uri", "https://idp.example/" + id );
      p.setProperty( "sso.registration." + id + ".client-id", "helix" );
    }
    p.setProperty( "sso.role-map.helix-admins", "Administrator" );
    p.setProperty( "sso.registration.entra.role-map.6f1d-admins", "Administrator" );
    p.setProperty( "sso.registration.entra.role-map.6f1d-analysts", "Business Analyst,Report Author" );
    SsoSettings settings = new SsoSettings( p, n -> null );
    store = new FederatedUserStore( new InMemoryPersistence(), null, true, java.time.Clock.systemUTC() );
    HelixOidcUserService s = new HelixOidcUserService( settings, new RoleMapper( settings ), store, localAccounts::contains );

    // kc has no map of its own: the global one applies
    assertEquals( Set.of( "Administrator", "Authenticated" ), roles( s.toPentahoUser( idpUser( Map.of( "sub", "k1",
      "preferred_username", "kim", "groups", List.of( "helix-admins" ) ) ), "kc" ) ) );
    // a group named like a global one, sent by entra, gets nothing: entra has its own map
    assertEquals( Set.of( "Authenticated" ), roles( s.toPentahoUser( idpUser( Map.of( "sub", "e1",
      "preferred_username", "eve", "groups", List.of( "helix-admins" ) ) ), "entra" ) ) );
    assertEquals( Set.of( "Business Analyst", "Report Author", "Authenticated" ), roles( s.toPentahoUser( idpUser( Map.of(
      "sub", "e2", "preferred_username", "ana", "groups", List.of( "6f1d-analysts" ) ) ), "entra" ) ) );
    assertEquals( "kc alone uses the global map", List.of(), settings.sharingTheGlobalRoleMap() );
  }
}
