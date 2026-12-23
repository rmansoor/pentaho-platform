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

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.pentaho.platform.api.engine.IPentahoObjectRegistration;
import org.pentaho.platform.web.http.security.AuthenticationMethod;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;

/**
 * The sso.properties the plugin ships with: no identity provider and no role map, so a fresh install has single
 * sign-on off, and the plugin still starts and lets an administrator add a provider from the console.
 */
public class ShippedSettingsTest {

  private static final ObjectMapper JSON = new ObjectMapper();

  @Rule
  public TemporaryFolder folder = new TemporaryFolder();

  /** The file as packaged into system/helix-sso/ (src/assembly/plugin.xml). */
  private static Path shipped() {
    Path p = Path.of( System.getProperty( "basedir", "." ), "src", "main", "plugin", "sso.properties" );
    assertTrue( "the shipped settings file is missing: " + p.toAbsolutePath(), Files.isRegularFile( p ) );
    return p;
  }

  private static Properties shippedProperties() throws Exception {
    return SsoSettingsFile.parse( Files.readString( shipped(), StandardCharsets.UTF_8 ) );
  }

  @Test
  public void shipsWithNoIdentityProviderAndNoRoleMap() throws Exception {
    Properties p = shippedProperties();
    List<String> offending = new ArrayList<>();
    for ( String key : p.stringPropertyNames() ) {
      if ( key.equals( "sso.registrations" ) || key.startsWith( "sso.registration." ) || key.startsWith( "sso.role-map." )
        || key.startsWith( "sso.link." ) ) {
        offending.add( key );
      }
    }
    assertEquals( "the shipped sso.properties must set up no provider, role map or link", List.of(), offending );

    SsoSettings settings = new SsoSettings( p, n -> null, v -> {
      throw new AssertionError( "nothing in the shipped file is encrypted" );
    } );
    assertEquals( List.of(), settings.registrations() );
    assertTrue( settings.roleMap().isEmpty() );
    assertTrue( settings.sharingTheGlobalRoleMap().isEmpty() );
    // the break-glass administrator stays reserved
    assertTrue( settings.isReservedUserName( "admin" ) );
  }

  @Test
  public void noProviderMeansNoSignInButtonAndNothingToRedirectTo() throws Exception {
    SsoSettings settings = new SsoSettings( shippedProperties(), n -> null );
    List<AuthenticationMethod> published = new ArrayList<>();
    new SsoAuthenticationMethods( settings, m -> {
      published.add( m );
      return mock( IPentahoObjectRegistration.class );
    } );
    assertEquals( List.of(), published );
    assertNull( new LazyClientRegistrationRepository( settings, uri -> {
      throw new AssertionError( "no issuer is looked up" );
    } ).findByRegistrationId( "keycloak" ) );
    // the sign-in service starts with no provider (its start-up checks walk the providers)
    new HelixOidcUserService( settings, new RoleMapper( settings.roleMap(), settings.defaultRole() ),
      new FederatedUserStore( new InMemoryPersistence(), null, true, java.time.Clock.systemUTC() ), name -> false );
  }

  @Test
  public void anAdministratorAddsTheFirstProviderFromTheConsole() throws Exception {
    Path path = folder.getRoot().toPath().resolve( "sso.properties" );
    Files.copy( shipped(), path );
    SsoSettingsFile file = new SsoSettingsFile( path, n -> "HELIX_TEST_SECRET".equals( n ) ? "from-env" : null, v -> v );
    SsoSettings live = new SsoSettings( file.read().properties(), n -> null );
    List<AuthenticationMethod> published = new ArrayList<>();
    new SsoAuthenticationMethods( live, m -> {
      published.add( m );
      return mock( IPentahoObjectRegistration.class );
    } );
    SsoSettingsResource resource = new SsoSettingsResource( live, file, () -> true,
      uri -> new SsoSettingsResource.Fetched( null, "not used" ), v -> "ENC:" + v );

    JsonNode got = JSON.readTree( (String) resource.get().getEntity() );
    assertEquals( 0, got.path( "registrations" ).size() );
    assertEquals( 0, got.path( "roleMap" ).size() );

    String put = "{\"version\":\"" + got.path( "version" ).asText() + "\",\"registrations\":[{\"id\":\"corp\","
      + "\"displayName\":\"Corp\",\"provider\":\"oidc\",\"issuerUri\":\"https://idp.example.com/realms/corp\","
      + "\"clientId\":\"helix\",\"secret\":{\"kind\":\"env\",\"env\":\"HELIX_TEST_SECRET\"}}],"
      + "\"roleMap\":[{\"group\":\"bi-admins\",\"roles\":[\"Administrator\"]}],\"defaultRole\":\"Authenticated\"}";
    JsonNode out = JSON.readTree( (String) resource.put( null, put ).getEntity() );
    assertTrue( out.toString(), out.path( "saved" ).asBoolean() );
    assertEquals( "corp", live.registrations().get( 0 ).id );
    assertEquals( "from-env", live.registrations().get( 0 ).clientSecret );
    assertEquals( List.of( "corp" ), published.stream().map( AuthenticationMethod::getId ).toList() );
    String text = Files.readString( path, StandardCharsets.UTF_8 );
    assertTrue( text, text.contains( "\nsso.registrations=corp" ) );
    assertTrue( text, text.contains( "\nsso.role-map.bi-admins=Administrator" ) );
    // the file's documentation stays
    assertTrue( text, text.contains( "# As shipped, no identity provider is set up" ) );
  }
}
