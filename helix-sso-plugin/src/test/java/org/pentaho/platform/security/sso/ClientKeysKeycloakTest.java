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

import org.junit.Assume;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.springframework.security.oauth2.client.endpoint.OAuth2AuthorizationCodeGrantRequest;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.core.OAuth2AuthorizationException;
import org.springframework.security.oauth2.core.endpoint.OAuth2AccessTokenResponse;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationExchange;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationResponse;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.FileTime;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Instant;
import java.util.Properties;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * private_key_jwt against a real Keycloak, from the sign-in page to the tokens. Skipped unless the test
 * identity provider's issuer is given (README.md):
 * {@code -Dsso.keycloak.issuer=http://localhost:8180/realms/helix -Dsso.keycloak.helix=http://localhost:8080}.
 */
public class ClientKeysKeycloakTest {

  private static final Path HARNESS = Path.of( "src/test/keycloak" );

  @Rule
  public final TemporaryFolder folder = new TemporaryFolder();

  private final String issuer = System.getProperty( "sso.keycloak.issuer" );
  private final String helix = System.getProperty( "sso.keycloak.helix", "http://localhost:8080" );
  private Path file;
  private int changes;

  @Before
  public void onlyWithAKeycloak() {
    Assume.assumeTrue( issuer != null && !issuer.isBlank() );
    file = folder.getRoot().toPath().resolve( "client.p12" );
  }

  private void put( Path source ) throws Exception {
    Path next = file.resolveSibling( "next" );
    Files.copy( source, next, StandardCopyOption.REPLACE_EXISTING );
    Files.setPosixFilePermissions( next, PosixFilePermissions.fromString( "rw-------" ) );
    Files.setLastModifiedTime( next, FileTime.from( Instant.now().plusSeconds( ++changes ) ) );
    Files.move( next, file, StandardCopyOption.REPLACE_EXISTING );
  }

  /** Signs alice in on Keycloak's own page and returns the code it sends back. */
  private OAuth2AuthorizationCodeGrantRequest signIn( ClientRegistration client ) throws Exception {
    HttpClient browser = HttpClient.newBuilder().followRedirects( HttpClient.Redirect.NEVER ).build();
    String state = UUID.randomUUID().toString();
    String back = helix + "/pentaho/login/oauth2/code/kc";
    String start = client.getProviderDetails().getAuthorizationUri() + "?response_type=code&scope=openid&client_id=" + client.getClientId()
      + "&state=" + state + "&redirect_uri=" + URLEncoder.encode( back, StandardCharsets.UTF_8 );
    HttpResponse<String> page = browser.send( HttpRequest.newBuilder( URI.create( start ) ).build(), HttpResponse.BodyHandlers.ofString() );
    String cookies = page.headers().allValues( "set-cookie" ).stream().map( c -> c.substring( 0, c.indexOf( ';' ) ) )
      .collect( Collectors.joining( "; " ) );
    Matcher form = Pattern.compile( "action=\"([^\"]+)\"" ).matcher( page.body() );
    assertTrue( "Keycloak's sign-in page, answer " + page.statusCode(), form.find() );
    HttpResponse<String> answer = browser.send( HttpRequest.newBuilder( URI.create( form.group( 1 ).replace( "&amp;", "&" ) ) )
      .header( "Cookie", cookies ).header( "Content-Type", "application/x-www-form-urlencoded" )
      .POST( HttpRequest.BodyPublishers.ofString( "username=alice&password=alice-e2e-pw" ) ).build(), HttpResponse.BodyHandlers.ofString() );
    Matcher code = Pattern.compile( "[?&]code=([^&]+)" ).matcher( answer.headers().firstValue( "location" ).orElse( "" ) );
    assertTrue( "sent back with a code, answer " + answer.statusCode(), code.find() );
    return new OAuth2AuthorizationCodeGrantRequest( client, new OAuth2AuthorizationExchange(
      OAuth2AuthorizationRequest.authorizationCode().clientId( client.getClientId() ).redirectUri( back ).state( state )
        .authorizationUri( client.getProviderDetails().getAuthorizationUri() ).build(),
      OAuth2AuthorizationResponse.success( code.group( 1 ) ).redirectUri( back ).state( state ).build() ) );
  }

  @Test
  public void signsInWithTheKeyAndRefusesAnother() throws Exception {
    String password = Files.readString( HARNESS.resolve( ".client-secret" ) ).trim();
    Path other = folder.getRoot().toPath().resolve( "other.p12" );
    ProcessBuilder keytool = new ProcessBuilder( Path.of( System.getProperty( "java.home" ), "bin", "keytool" ).toString(),
      "-genkeypair", "-storetype", "PKCS12", "-alias", "x", "-dname", "CN=other", "-keyalg", "RSA", "-keysize", "2048",
      "-validity", "30", "-keystore", other.toString(), "-storepass:env", "OTHER" ).inheritIO();
    keytool.environment().put( "OTHER", password );
    assertEquals( 0, keytool.start().waitFor() );

    put( HARNESS.resolve( ".client-key.p12" ) );
    Properties settings = new Properties();
    settings.setProperty( "sso.registrations", "kc" );
    settings.setProperty( "sso.registration.kc.issuer-uri", issuer );
    settings.setProperty( "sso.registration.kc.client-id", "helix-server-key" );
    settings.setProperty( "sso.registration.kc.client-auth", "private_key_jwt" );
    settings.setProperty( "sso.registration.kc.client-key", file.toString() );
    settings.setProperty( "sso.registration.kc.client-key-password", "env:KEY" );
    SsoSettings sso = new SsoSettings( settings, n -> password );
    ClientKeys keys = new ClientKeys( sso );
    LazyClientRegistrationRepository clients = new LazyClientRegistrationRepository( sso, keys );

    OAuth2AccessTokenResponse tokens = keys.tokenClient().getTokenResponse( signIn( clients.findByRegistrationId( "kc" ) ) );
    assertNotNull( tokens.getAdditionalParameters().get( "id_token" ) );

    // another key, good in itself: taken from the replaced file without a restart, and Keycloak doesn't know it
    put( other );
    try {
      keys.tokenClient().getTokenResponse( signIn( clients.findByRegistrationId( "kc" ) ) );
      fail( "Keycloak must refuse a key it does not know" );
    } catch ( OAuth2AuthorizationException e ) {
      System.out.println( "Keycloak's refusal: " + e.getError().getErrorCode() );
    }

    put( HARNESS.resolve( ".client-key.p12" ) );
    assertNotNull( keys.tokenClient().getTokenResponse( signIn( clients.findByRegistrationId( "kc" ) ) ).getAccessToken() );
  }
}
