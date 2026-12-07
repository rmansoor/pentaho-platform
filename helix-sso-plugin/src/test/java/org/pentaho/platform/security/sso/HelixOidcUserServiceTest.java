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
}
