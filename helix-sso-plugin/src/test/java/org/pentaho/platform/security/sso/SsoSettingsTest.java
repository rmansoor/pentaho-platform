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

import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class SsoSettingsTest {

  private static Properties base() {
    Properties p = new Properties();
    p.setProperty( "sso.registrations", "kc" );
    p.setProperty( "sso.registration.kc.issuer-uri", "https://idp.example.com/realms/helix" );
    p.setProperty( "sso.registration.kc.client-id", "helix" );
    p.setProperty( "sso.registration.kc.client-secret", "s3cret" );
    return p;
  }

  private static SsoSettings settings( Properties p ) {
    return new SsoSettings( p, name -> name.equals( "KC_SECRET" ) ? "from-env" : null );
  }

  private static void assertRefused( Properties p, String messagePart ) {
    try {
      settings( p );
      fail( "expected a configuration error mentioning " + messagePart );
    } catch ( IllegalStateException e ) {
      assertTrue( e.getMessage(), e.getMessage().contains( messagePart ) );
    }
  }

  @Test
  public void defaults() {
    SsoSettings s = settings( base() );
    assertEquals( "preferred_username", s.userNameClaim() );
    assertEquals( "groups", s.groupsClaim() );
    assertEquals( "Authenticated", s.defaultRole() );
    assertEquals( "/console/home", s.postLoginUrl() );
    SsoSettings.Registration r = s.registration( "kc" );
    assertEquals( "kc", r.displayName );
    assertEquals( Set.of( "openid", "profile", "email" ), r.scopes );
    assertEquals( "oauth2/authorization/kc", r.startUrl() );
    assertNull( s.registration( "other" ) );
    assertTrue( s.isReservedUserName( "Admin" ) );
    assertTrue( s.userStoreEnabled() );
    assertFalse( s.isReservedUserName( "alice" ) );
  }

  @Test
  public void noRegistrationsIsAllowed() {
    assertEquals( List.of(), settings( new Properties() ).registrations() );
  }

  @Test
  public void roleMapAndReservedNames() {
    Properties p = base();
    p.setProperty( "sso.role-map.data team", "Report Author, Business Analyst" );
    p.setProperty( "sso.reserved-user-names", "admin, BreakGlass" );
    SsoSettings s = settings( p );
    assertEquals( Map.of( "data team", List.of( "Report Author", "Business Analyst" ) ), s.roleMap() );
    assertTrue( s.isReservedUserName( "breakglass" ) );
  }

  @Test
  public void secretFromEnvironment() {
    Properties p = base();
    p.setProperty( "sso.registration.kc.client-secret", "env:KC_SECRET" );
    assertEquals( "from-env", settings( p ).registration( "kc" ).clientSecret );
    p.setProperty( "sso.registration.kc.client-secret", "env:MISSING" );
    assertRefused( p, "MISSING" );
  }

  @Test
  public void publicClientHasNoSecret() {
    Properties p = base();
    p.remove( "sso.registration.kc.client-secret" );
    assertNull( settings( p ).registration( "kc" ).clientSecret );
  }

  @Test
  public void mistakesAreRefused() {
    Properties p = base();
    p.setProperty( "sso.registrations", "kc,bad id" );
    assertRefused( p, "bad id" );

    p = base();
    p.setProperty( "sso.registrations", "kc,kc" );
    assertRefused( p, "twice" );

    p = base();
    p.remove( "sso.registration.kc.client-id" );
    assertRefused( p, "client-id is required" );

    p = base();
    p.setProperty( "sso.registration.kc.issuer-uri", "ftp://idp.example.com" );
    assertRefused( p, "issuer-uri" );

    p = base();
    p.setProperty( "sso.registration.kc.scopes", "profile,email" );
    assertRefused( p, "openid" );

    p = base();
    p.setProperty( "sso.user-store", "file" );
    assertRefused( p, "sso.user-store" );

    for ( String url : List.of( "https://evil.example", "//evil.example", "Home", "/a/../b" ) ) {
      p = base();
      p.setProperty( "sso.post-login-url", url );
      assertRefused( p, "post-login-url" );
    }
  }

  @Test
  public void links() {
    Properties p = base();
    p.setProperty( "sso.link.kc", "suzy, pat" );
    SsoSettings s = settings( p );
    assertTrue( s.isLinked( "kc", "suzy" ) );
    assertFalse( s.isLinked( "kc", "bob" ) );
    assertFalse( s.isLinked( "other", "suzy" ) );
    assertEquals( List.of(), s.linkingAllLocalUsers() );
    p.setProperty( "sso.link.kc", "*" );
    assertTrue( settings( p ).isLinked( "kc", "anyone" ) );
    assertEquals( List.of( "kc" ), settings( p ).linkingAllLocalUsers() );
    p.setProperty( "sso.link.unknown", "suzy" );
    assertRefused( p, "sso.link.unknown" );
  }

  @Test
  public void userStoreCanBeTurnedOff() {
    Properties p = base();
    p.setProperty( "sso.user-store", "None" );
    assertFalse( settings( p ).userStoreEnabled() );
  }

  @Test
  public void autoRedirectNeedsExactlyOneProvider() {
    Properties p = base();
    assertFalse( settings( p ).autoRedirect() );
    p.setProperty( "sso.auto-redirect", "true" );
    assertTrue( settings( p ).autoRedirect() );
    p.setProperty( "sso.registrations", "kc,other" );
    p.setProperty( "sso.registration.other.issuer-uri", "https://idp.example/other" );
    p.setProperty( "sso.registration.other.client-id", "helix" );
    assertRefused( p, "sso.auto-redirect" );
  }

  @Test
  public void tokenSettings() {
    SsoSettings s = settings( base() );
    assertTrue( s.tokensEnabled() );
    assertEquals( 90, s.tokenDefaultDays() );
    assertEquals( 365, s.tokenMaxDays() );
    assertEquals( 10, s.tokenMaxPerUser() );
    Properties p = base();
    p.setProperty( "sso.tokens.max-days", "30" );
    assertEquals( 30, settings( p ).tokenDefaultDays() );
    p.setProperty( "sso.tokens.default-days", "60" );
    assertRefused( p, "sso.tokens.default-days" );
    p = base();
    p.setProperty( "sso.tokens.max-per-user", "lots" );
    assertRefused( p, "sso.tokens.max-per-user" );
  }

  @Test
  public void bearerSettings() {
    Properties p = base();
    assertEquals( null, settings( p ).registration( "kc" ).bearerAudience );
    p.setProperty( "sso.registration.kc.bearer-audience", "helix-server" );
    p.setProperty( "sso.registration.kc.service-account.etl", "svc-etl" );
    SsoSettings.Registration r = settings( p ).registration( "kc" );
    assertEquals( "helix-server", r.bearerAudience );
    assertEquals( Map.of( "etl", "svc-etl" ), r.serviceAccounts );
    p.remove( "sso.registration.kc.bearer-audience" );
    assertRefused( p, "bearer-audience" );
  }

  @Test
  public void eachProviderMayHaveItsOwnRoleMap() {
    java.util.Properties p = new java.util.Properties();
    p.setProperty( "sso.registrations", "a,b" );
    for ( String id : List.of( "a", "b" ) ) {
      p.setProperty( "sso.registration." + id + ".issuer-uri", "https://idp.example/" + id );
      p.setProperty( "sso.registration." + id + ".client-id", "helix" );
    }
    SsoSettings none = new SsoSettings( p, n -> null );
    assertEquals( List.of(), none.sharingTheGlobalRoleMap() );

    p.setProperty( "sso.role-map.admins", "Administrator" );
    SsoSettings shared = new SsoSettings( p, n -> null );
    assertEquals( List.of( "a", "b" ), shared.sharingTheGlobalRoleMap() );
    assertEquals( Map.of( "admins", List.of( "Administrator" ) ), shared.roleMapFor( "b" ) );

    p.setProperty( "sso.registration.b.role-map.b-admins", "Administrator, Power User" );
    SsoSettings own = new SsoSettings( p, n -> null );
    assertEquals( Map.of( "b-admins", List.of( "Administrator", "Power User" ) ), own.roleMapFor( "b" ) );
    assertEquals( Map.of( "admins", List.of( "Administrator" ) ), own.roleMapFor( "a" ) );
    assertEquals( own.roleMap(), own.roleMapFor( null ) );
    assertEquals( "only a uses the global map: nothing is shared", List.of(), own.sharingTheGlobalRoleMap() );

    p.setProperty( "sso.registration.a.role-map.a-admins", "Administrator" );
    assertEquals( List.of(), new SsoSettings( p, n -> null ).sharingTheGlobalRoleMap() );
    p.setProperty( "sso.registrations", "a" );
    p.remove( "sso.registration.a.role-map.a-admins" );
    assertEquals( "one provider shares with no one", List.of(), new SsoSettings( p, n -> null ).sharingTheGlobalRoleMap() );
  }

  @Test
  public void showOnSignInIsTrueWithoutTheKeyAndMustBeTrueOrFalse() {
    Properties p = base();
    SsoSettings s = settings( p );
    String id = s.registrations().get( 0 ).id;
    assertTrue( s.showOnSignIn( id ) );
    // a provider without a display name is named by its id
    assertEquals( id, s.registration( id ).displayName );
    p.setProperty( "sso.registration." + id + ".show-on-sign-in", "false" );
    assertFalse( settings( p ).showOnSignIn( id ) );
    p.setProperty( "sso.registration." + id + ".show-on-sign-in", "no" );
    assertRefused( p, "show-on-sign-in must be true or false" );
  }

  @Test
  public void autoRedirectCountsOnlyTheShownProviders() {
    Properties p = base();
    String first = settings( p ).registrations().get( 0 ).id;
    p.setProperty( "sso.registrations", first + ",other" );
    p.setProperty( "sso.registration.other.issuer-uri", "https://idp.example.com/other" );
    p.setProperty( "sso.registration.other.client-id", "helix" );
    p.setProperty( "sso.auto-redirect", "true" );
    assertRefused( p, "exactly one identity provider shown" );
    p.setProperty( "sso.registration.other.show-on-sign-in", "false" );
    assertTrue( settings( p ).autoRedirect() );
  }
}
