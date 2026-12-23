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

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.function.Consumer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * A server upgraded from a version that shipped an active example provider keeps its sso.properties: exactly that
 * example is left out at start-up; any provider that differs from it is the administrator's own and stays.
 */
public class OldShippedDefaultTest {

  @Rule
  public TemporaryFolder folder = new TemporaryFolder();

  /** sso.properties as earlier versions shipped it (the provider and role map lines). */
  private static Properties oldDefault() {
    Properties p = new Properties();
    p.setProperty( "sso.registrations", "keycloak" );
    p.setProperty( "sso.registration.keycloak.display-name", "Keycloak" );
    p.setProperty( "sso.registration.keycloak.issuer-uri", SsoSettings.OLD_DEFAULT_ISSUER );
    p.setProperty( "sso.registration.keycloak.client-id", SsoSettings.OLD_DEFAULT_CLIENT_ID );
    p.setProperty( "sso.registration.keycloak.client-secret", SsoSettings.OLD_DEFAULT_SECRET );
    p.setProperty( "sso.registration.keycloak.scopes", "openid,profile,email" );
    p.setProperty( "sso.role-map.helix-admins", "Administrator" );
    p.setProperty( "sso.role-map.helix-analysts", "Business Analyst" );
    return p;
  }

  private static SsoSettings settings( Properties p ) {
    return new SsoSettings( p, n -> "env-value", v -> "decrypted" );
  }

  private static Properties with( Consumer<Properties> change ) {
    Properties p = oldDefault();
    change.accept( p );
    return p;
  }

  @Test
  public void theExactOldDefaultIsSkipped() {
    SsoSettings s = settings( oldDefault() );
    assertEquals( List.of(), s.registrations() );
    assertNull( s.registration( "keycloak" ) );
    assertEquals( List.of( "keycloak" ), s.skippedShippedDefaults() );
    // nobody signs in through it, so its groups get no roles
    assertNull( new LazyClientRegistrationRepository( s, uri -> {
      throw new AssertionError( "the skipped provider is never looked up" );
    } ).findByRegistrationId( "keycloak" ) );
  }

  @Test
  public void theOldDefaultIsSkippedBesideTheAdministratorsOwnProvider() {
    Properties p = with( q -> {
      q.setProperty( "sso.registrations", "keycloak,corp" );
      q.setProperty( "sso.registration.corp.issuer-uri", "https://idp.example.com/realms/corp" );
      q.setProperty( "sso.registration.corp.client-id", "helix" );
      q.setProperty( "sso.link.keycloak", "suzy" );
      q.setProperty( "sso.auto-redirect", "false" );
    } );
    SsoSettings s = settings( p );
    assertEquals( List.of( "corp" ), s.registrations().stream().map( r -> r.id ).toList() );
    assertEquals( List.of( "keycloak" ), s.skippedShippedDefaults() );
    // the global map stays for the administrator's own provider
    assertEquals( List.of( "Administrator" ), s.roleMap().get( "helix-admins" ) );
  }

  @Test
  public void eachSingleDifferenceMakesItTheAdministratorsOwn() {
    Map<String, Consumer<Properties>> differences = Map.of(
      "another id", p -> {
        p.setProperty( "sso.registrations", "kc" );
        for ( String key : List.copyOf( p.stringPropertyNames() ) ) {
          if ( key.startsWith( "sso.registration.keycloak." ) ) {
            p.setProperty( key.replace( ".keycloak.", ".kc." ), p.getProperty( key ) );
            p.remove( key );
          }
        }
      },
      "another issuer", p -> p.setProperty( "sso.registration.keycloak.issuer-uri", "http://localhost:8183/realms/helix" ),
      "another client", p -> p.setProperty( "sso.registration.keycloak.client-id", "helix" ),
      "another secret", p -> p.setProperty( "sso.registration.keycloak.client-secret", "something-else" ),
      "a secret from the environment", p -> p.setProperty( "sso.registration.keycloak.client-secret", "env:KC_SECRET" ),
      "an encrypted secret", p -> p.setProperty( "sso.registration.keycloak.client-secret", "ENC:abc" ),
      "no secret (public client)", p -> p.remove( "sso.registration.keycloak.client-secret" ) );
    differences.forEach( ( what, change ) -> {
      SsoSettings s = settings( with( change ) );
      assertEquals( what, 1, s.registrations().size() );
      assertTrue( what, s.skippedShippedDefaults().isEmpty() );
    } );
  }

  @Test
  public void loadingTheOldDefaultStartsWithoutItAndTheConsoleStillListsItForRemoval() throws Exception {
    Path path = folder.getRoot().toPath().resolve( "sso.properties" );
    StringBuilder text = new StringBuilder();
    oldDefault().forEach( ( k, v ) -> text.append( k ).append( '=' ).append( v ).append( '\n' ) );
    Files.writeString( path, text, StandardCharsets.UTF_8 );
    SsoSettings s = SsoSettings.load( path.toString() );
    assertEquals( List.of(), s.registrations() );
    assertFalse( s.skippedShippedDefaults().isEmpty() );
    String listed = (String) new SsoSettingsResource( s, new SsoSettingsFile( path, n -> null, v -> v ), () -> true,
      uri -> new SsoSettingsResource.Fetched( null, "not used" ), v -> v ).get().getEntity();
    assertTrue( listed, listed.contains( "\"id\":\"keycloak\"" ) );
  }
}
