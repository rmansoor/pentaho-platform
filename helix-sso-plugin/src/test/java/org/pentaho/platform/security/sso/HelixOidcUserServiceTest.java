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

  @Before
  public void setUp() throws Exception {
    Properties p = new Properties();
    p.setProperty( "sso.role-map.analysts", "Business Analyst" );
    p.setProperty( "sso.reserved-user-names", "admin,breakglass" );
    SsoSettings settings = new SsoSettings( p, n -> null );
    store = new FederatedUserStore( folder.getRoot().toPath().resolve( "users.properties" ).toString() );
    service = new HelixOidcUserService( settings, new RoleMapper( settings.roleMap(), settings.defaultRole() ), store );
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
    try {
      service.toPentahoUser( idpUser( claims ), "kc" );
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
}
