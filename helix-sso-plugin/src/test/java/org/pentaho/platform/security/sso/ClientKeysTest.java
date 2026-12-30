/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.security.sso;

import com.nimbusds.jose.crypto.RSASSAVerifier;
import com.nimbusds.jose.jwk.JWK;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.util.Base64URL;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpServer;
import org.apache.commons.logging.Log;
import org.junit.After;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.ClassRule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.springframework.security.oauth2.client.endpoint.OAuth2AuthorizationCodeGrantRequest;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.oauth2.core.OAuth2AuthorizationException;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationExchange;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationResponse;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Proxy;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.FileTime;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.security.cert.Certificate;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/** Signing in to the identity provider with a private key from a PKCS#12 file (CWBA-357). */
public class ClientKeysTest {

  private static final String PASSWORD = "key-file-password";

  @ClassRule
  public static final TemporaryFolder made = new TemporaryFolder();

  private static Path first;
  private static Path second;
  private static Path soon;
  private static Path expired;
  private static Path later;
  private static Path elliptic;
  private static Path small;
  private static Path mixed;
  private static Path certificateOnly;

  /** Key files as an administrator makes them, with the JDK's own tool. */
  private static Path file( String name, String... options ) throws Exception {
    Path out = made.getRoot().toPath().resolve( name + ".p12" );
    List<String> command = new ArrayList<>( List.of( Path.of( System.getProperty( "java.home" ), "bin", "keytool" ).toString(),
      "-genkeypair", "-storetype", "PKCS12", "-alias", "helix", "-dname", "CN=" + name, "-keystore", out.toString(),
      "-storepass", PASSWORD ) );
    command.addAll( List.of( options ) );
    Process p = new ProcessBuilder( command ).redirectErrorStream( true ).start();
    String said = new String( p.getInputStream().readAllBytes(), StandardCharsets.UTF_8 );
    assertEquals( said, 0, p.waitFor() );
    return out;
  }

  private static KeyStore open( Path file ) throws Exception {
    KeyStore store = KeyStore.getInstance( "PKCS12" );
    try ( InputStream in = Files.newInputStream( file ) ) {
      store.load( in, PASSWORD.toCharArray() );
    }
    return store;
  }

  private static void save( KeyStore store, Path file ) throws Exception {
    try ( OutputStream out = Files.newOutputStream( file ) ) {
      store.store( out, PASSWORD.toCharArray() );
    }
  }

  @BeforeClass
  public static void makeKeys() throws Exception {
    String[] rsa = { "-keyalg", "RSA", "-keysize", "2048", "-validity", "365" };
    first = file( "first", rsa );
    second = file( "second", rsa );
    soon = file( "soon", "-keyalg", "RSA", "-keysize", "2048", "-validity", "20" );
    expired = file( "expired", "-keyalg", "RSA", "-keysize", "2048", "-startdate", "-40d", "-validity", "10" );
    later = file( "later", "-keyalg", "RSA", "-keysize", "2048", "-startdate", "+10d", "-validity", "365" );
    elliptic = file( "elliptic", "-keyalg", "EC", "-groupname", "secp256r1", "-validity", "365" );
    small = file( "small", "-keyalg", "RSA", "-keysize", "1024", "-validity", "365" );
    // the first one's key with the second one's certificate
    KeyStore store = KeyStore.getInstance( "PKCS12" );
    store.load( null, null );
    store.setKeyEntry( "helix", open( first ).getKey( "helix", PASSWORD.toCharArray() ), PASSWORD.toCharArray(),
      new Certificate[] { open( second ).getCertificate( "helix" ) } );
    mixed = made.getRoot().toPath().resolve( "mixed.p12" );
    save( store, mixed );
    store = KeyStore.getInstance( "PKCS12" );
    store.load( null, null );
    store.setCertificateEntry( "helix", open( first ).getCertificate( "helix" ) );
    certificateOnly = made.getRoot().toPath().resolve( "certificate.p12" );
    save( store, certificateOnly );
  }

  private final List<String> logged = new ArrayList<>();
  private Instant now = Instant.now();
  private List<Path> served = List.of();
  private Path file;
  private int changes;
  private HttpServer provider;
  private final List<Map<String, String>> requests = new ArrayList<>();

  @Before
  public void start() throws Exception {
    file = made.newFolder().toPath().toRealPath().resolve( "client.p12" );
    provider = HttpServer.create( new InetSocketAddress( InetAddress.getLoopbackAddress(), 0 ), 0 );
    provider.createContext( "/token", e -> {
      Map<String, String> form = new HashMap<>();
      for ( String pair : new String( e.getRequestBody().readAllBytes(), StandardCharsets.UTF_8 ).split( "&" ) ) {
        form.put( pair.substring( 0, pair.indexOf( '=' ) ), URLDecoder.decode( pair.substring( pair.indexOf( '=' ) + 1 ), StandardCharsets.UTF_8 ) );
      }
      form.put( "authorization header", String.valueOf( e.getRequestHeaders().getFirst( "Authorization" ) ) );
      requests.add( form );
      byte[] answer = "{\"access_token\":\"at\",\"token_type\":\"Bearer\",\"expires_in\":60}".getBytes( StandardCharsets.UTF_8 );
      e.getResponseHeaders().add( "Content-Type", "application/json" );
      e.sendResponseHeaders( 200, answer.length );
      e.getResponseBody().write( answer );
      e.close();
    } );
    provider.start();
  }

  @After
  public void stop() {
    provider.stop( 0 );
  }

  /** Puts a key file in place, as an administrator replacing it would; each has another time. */
  private void put( Path source ) throws IOException {
    put( Files.readAllBytes( source ) );
  }

  private void put( byte[] content ) throws IOException {
    Path next = file.resolveSibling( "next" );
    Files.write( next, content );
    Files.setPosixFilePermissions( next, PosixFilePermissions.fromString( "r--------" ) );
    Files.setLastModifiedTime( next, FileTime.from( Instant.parse( "2026-12-01T00:00:00Z" ).plusSeconds( ++changes ) ) );
    Files.move( next, file, StandardCopyOption.REPLACE_EXISTING );
  }

  private Properties properties( String... extra ) {
    Properties p = new Properties();
    p.setProperty( "sso.registrations", "idp,other" );
    p.setProperty( "sso.registration.idp.issuer-uri", "https://idp.example" );
    p.setProperty( "sso.registration.idp.client-id", "helix" );
    p.setProperty( "sso.registration.idp.client-auth", "private_key_jwt" );
    p.setProperty( "sso.registration.idp.client-key", file.toString() );
    p.setProperty( "sso.registration.idp.client-key-password", "env:KEY_PASSWORD" );
    p.setProperty( "sso.registration.other.issuer-uri", "https://other.example" );
    p.setProperty( "sso.registration.other.client-id", "helix" );
    p.setProperty( "sso.registration.other.client-secret", "other-secret" );
    for ( int i = 0; i < extra.length; i += 2 ) {
      if ( extra[ i + 1 ] == null ) {
        p.remove( "sso.registration.idp." + extra[ i ] );
      } else {
        p.setProperty( "sso.registration.idp." + extra[ i ], extra[ i + 1 ] );
      }
    }
    return p;
  }

  private SsoSettings settings( String... extra ) {
    return new SsoSettings( properties( extra ), n -> "KEY_PASSWORD".equals( n ) ? PASSWORD : null );
  }

  private ClientKeys keys( SsoSettings settings ) {
    Log log = (Log) Proxy.newProxyInstance( getClass().getClassLoader(), new Class<?>[] { Log.class }, ( p, method, args ) -> {
      if ( args != null ) {
        logged.add( method.getName() + " " + String.join( " ", java.util.Arrays.stream( args ).map( String::valueOf ).toList() ) );
      }
      return method.getReturnType() == boolean.class ? Boolean.TRUE : null;
    } );
    Clock clock = new Clock() {
      @Override
      public ZoneOffset getZone() {
        return ZoneOffset.UTC;
      }

      @Override
      public Clock withZone( java.time.ZoneId zone ) {
        return this;
      }

      @Override
      public Instant instant() {
        return now;
      }
    };
    return new ClientKeys( settings, clock, () -> served, log );
  }

  private static RSAKey publicKey( Path file ) throws Exception {
    return new RSAKey.Builder( (java.security.interfaces.RSAPublicKey) open( file ).getCertificate( "helix" ).getPublicKey() ).build();
  }

  private static void assertKey( Path expected, JWK key ) throws Exception {
    assertNotNull( key );
    assertEquals( publicKey( expected ).getModulus(), ( (RSAKey) key ).getModulus() );
  }

  private long count( String level, String text ) {
    return logged.stream().filter( l -> l.startsWith( level ) && l.contains( text ) ).count();
  }

  // --- the request to the provider ---

  private OAuth2AuthorizationCodeGrantRequest codeFor( String id, ClientAuthenticationMethod method, String secret ) {
    return codeFor( id, method, secret, null );
  }

  private OAuth2AuthorizationCodeGrantRequest codeFor( String id, ClientAuthenticationMethod method, String secret,
                                                       String verifier ) {
    String token = "http://127.0.0.1:" + provider.getAddress().getPort() + "/token";
    ClientRegistration.Builder client = ClientRegistration.withRegistrationId( id ).clientId( "helix" )
      .clientAuthenticationMethod( method ).authorizationGrantType( AuthorizationGrantType.AUTHORIZATION_CODE )
      .redirectUri( "https://helix.example/cb" ).authorizationUri( "https://idp.example/a" ).tokenUri( token );
    if ( secret != null ) {
      client.clientSecret( secret );
    }
    return new OAuth2AuthorizationCodeGrantRequest( client.build(), new OAuth2AuthorizationExchange(
      OAuth2AuthorizationRequest.authorizationCode().clientId( "helix" ).authorizationUri( "https://idp.example/a" )
        .redirectUri( "https://helix.example/cb" ).state( "s" )
        .attributes( a -> {
          if ( verifier != null ) {
            a.put( org.springframework.security.oauth2.core.endpoint.PkceParameterNames.CODE_VERIFIER, verifier );
          }
        } ).build(),
      OAuth2AuthorizationResponse.success( "the-code" ).redirectUri( "https://helix.example/cb" ).state( "s" ).build() ) );
  }

  private SignedJWT assertionSent( SsoSettings settings ) throws Exception {
    keys( settings ).tokenClient().getTokenResponse( codeFor( "idp", ClientAuthenticationMethod.PRIVATE_KEY_JWT, null ) );
    Map<String, String> form = requests.get( requests.size() - 1 );
    assertEquals( "urn:ietf:params:oauth:client-assertion-type:jwt-bearer", form.get( "client_assertion_type" ) );
    assertFalse( "no secret beside the assertion", form.containsKey( "client_secret" ) );
    assertEquals( "null", form.get( "authorization header" ) );
    return SignedJWT.parse( form.get( "client_assertion" ) );
  }

  @Test
  public void theAssertionIsSignedShortLivedAndMadeForTheTokenAddress() throws Exception {
    put( first );
    SignedJWT jwt = assertionSent( settings() );
    assertTrue( jwt.verify( new RSASSAVerifier( publicKey( first ).toRSAPublicKey() ) ) );
    assertEquals( "RS256", jwt.getHeader().getAlgorithm().getName() );
    assertEquals( "JWT", jwt.getHeader().getType().getType() );
    assertNull( jwt.getHeader().getKeyID() );
    assertEquals( Base64URL.encode( MessageDigest.getInstance( "SHA-256" ).digest( open( first ).getCertificate( "helix" ).getEncoded() ) ),
      jwt.getHeader().getX509CertSHA256Thumbprint() );
    assertEquals( "helix", jwt.getJWTClaimsSet().getIssuer() );
    assertEquals( "helix", jwt.getJWTClaimsSet().getSubject() );
    assertEquals( List.of( "http://127.0.0.1:" + provider.getAddress().getPort() + "/token" ), jwt.getJWTClaimsSet().getAudience() );
    long life = jwt.getJWTClaimsSet().getExpirationTime().getTime() - jwt.getJWTClaimsSet().getIssueTime().getTime();
    assertTrue( "lives " + life + " ms", life > 0 && life <= 60_000 );
    String id = jwt.getJWTClaimsSet().getJWTID();
    assertNotNull( id );
    assertNotEquals( "a new id each time", id, assertionSent( settings() ).getJWTClaimsSet().getJWTID() );
  }

  @Test
  public void eachProviderGetsWhatItAsksFor() throws Exception {
    put( first );
    SignedJWT entra = assertionSent( settings( "issuer-uri", null, "provider", "entra", "tenant", "72f988bf-86f1-41af-91ab-2d7cd011db47" ) );
    assertEquals( "PS256", entra.getHeader().getAlgorithm().getName() );
    assertNotNull( entra.getHeader().getX509CertSHA256Thumbprint() );
    assertTrue( entra.verify( new RSASSAVerifier( publicKey( first ).toRSAPublicKey() ) ) );
    SignedJWT auth0 = assertionSent( settings( "issuer-uri", null, "provider", "auth0", "domain", "example.eu.auth0.com" ) );
    assertEquals( List.of( "https://example.eu.auth0.com/" ), auth0.getJWTClaimsSet().getAudience() );
    SignedJWT okta = assertionSent( settings( "issuer-uri", null, "provider", "okta", "domain", "example.okta.com", "client-key-id", "my-kid" ) );
    assertEquals( "RS256", okta.getHeader().getAlgorithm().getName() );
    assertEquals( "my-kid", okta.getHeader().getKeyID() );
  }

  /** CWBA-953: the PKCE verifier of the sign-in goes with the code, beside a secret and beside a key alike. */
  @Test
  public void theCodeExchangeSendsThePkceVerifier() throws Exception {
    put( first );
    keys( settings() ).tokenClient().getTokenResponse( codeFor( "other", ClientAuthenticationMethod.CLIENT_SECRET_BASIC,
      "other-secret", "verifier-with-secret" ) );
    assertEquals( "verifier-with-secret", requests.get( requests.size() - 1 ).get( "code_verifier" ) );
    keys( settings() ).tokenClient().getTokenResponse( codeFor( "idp", ClientAuthenticationMethod.PRIVATE_KEY_JWT, null,
      "verifier-with-key" ) );
    Map<String, String> form = requests.get( requests.size() - 1 );
    assertEquals( "verifier-with-key", form.get( "code_verifier" ) );
    assertTrue( form.containsKey( "client_assertion" ) );
    keys( settings() ).tokenClient().getTokenResponse( codeFor( "other", ClientAuthenticationMethod.CLIENT_SECRET_BASIC,
      "other-secret" ) );
    assertFalse( "no verifier when the sign-in had none", requests.get( requests.size() - 1 ).containsKey( "code_verifier" ) );
  }

  @Test
  public void otherRegistrationsKeepTheirSecret() throws Exception {
    put( first );
    keys( settings() ).tokenClient().getTokenResponse( codeFor( "other", ClientAuthenticationMethod.CLIENT_SECRET_BASIC, "other-secret" ) );
    assertFalse( requests.get( 0 ).containsKey( "client_assertion" ) );
    assertTrue( requests.get( 0 ).get( "authorization header" ).startsWith( "Basic " ) );
  }

  @Test
  public void withoutAUsableKeyNothingIsSent() throws Exception {
    put( "not a key file".getBytes( StandardCharsets.UTF_8 ) );
    try {
      keys( settings() ).tokenClient().getTokenResponse( codeFor( "idp", ClientAuthenticationMethod.PRIVATE_KEY_JWT, null ) );
      fail( "must not sign in" );
    } catch ( OAuth2AuthorizationException expected ) {
      assertEquals( List.of(), requests );
    }
    assertEquals( 1, count( "error", "Nobody can sign in through 'idp'" ) );
  }

  @Test
  public void theProviderIsUnavailableWithoutAKeyAndTheOthersAreNot() throws Exception {
    put( expired );
    SsoSettings settings = settings( "issuer-uri", null, "provider", "entra", "tenant", "organizations", "allowed-tenants", "*" );
    Map<String, Object> discovery = new HashMap<>( Map.of( "issuer", "https://login.microsoftonline.com/{tenantid}/v2.0",
      "authorization_endpoint", "https://login.microsoftonline.com/a", "token_endpoint", "https://login.microsoftonline.com/t",
      "jwks_uri", "https://login.microsoftonline.com/k", "response_types_supported", List.of( "code" ),
      "subject_types_supported", List.of( "pairwise" ), "id_token_signing_alg_values_supported", List.of( "RS256" ) ) );
    LazyClientRegistrationRepository clients = new LazyClientRegistrationRepository( settings, uri -> discovery, keys( settings ) );
    assertNull( clients.findByRegistrationId( "idp" ) );
    put( first );
    ClientRegistration client = clients.findByRegistrationId( "idp" );
    assertEquals( ClientAuthenticationMethod.PRIVATE_KEY_JWT, client.getClientAuthenticationMethod() );
    assertEquals( "", client.getClientSecret() );
  }

  // --- replacing the file ---

  @Test
  public void aReplacedFileIsUsedWithoutARestart() throws Exception {
    put( first );
    SsoSettings settings = settings();
    ClientKeys keys = keys( settings );
    JWK before = keys.keyFor( settings.registration( "idp" ) );
    assertKey( first, before );
    assertTrue( "not read again while it is the same", before == keys.keyFor( settings.registration( "idp" ) ) );
    put( second );
    assertKey( second, keys.keyFor( settings.registration( "idp" ) ) );
    assertEquals( 2, count( "info", "in use, certificate valid until" ) );
  }

  @Test
  public void aBadReplacementLeavesTheKeyInUse() throws Exception {
    Map<Path, String> bad = new HashMap<>();
    bad.put( expired, "expired on" );
    bad.put( later, "valid only from" );
    bad.put( mixed, "does not belong" );
    bad.put( elliptic, "RSA private key" );
    bad.put( small, "shorter than 2048" );
    bad.put( certificateOnly, "no private key" );
    for ( Map.Entry<Path, String> e : bad.entrySet() ) {
      logged.clear();
      put( first );
      SsoSettings settings = settings();
      ClientKeys keys = keys( settings );
      assertKey( first, keys.keyFor( settings.registration( "idp" ) ) );
      put( e.getKey() );
      for ( int i = 0; i < 3; i++ ) {
        assertKey( first, keys.keyFor( settings.registration( "idp" ) ) );
      }
      assertEquals( "once a day: " + logged, 1, count( "error", e.getValue() ) );
      assertEquals( 1, count( "error", "The key read before stays in use" ) );
      now = now.plus( Duration.ofDays( 1 ) );
      keys.keyFor( settings.registration( "idp" ) );
      assertEquals( 2, count( "error", e.getValue() ) );
      now = now.minus( Duration.ofDays( 1 ) );
      // and as the first file there is no key at all
      assertNull( keys( settings ).keyFor( settings.registration( "idp" ) ) );
    }
  }

  @Test
  public void aHalfWrittenOrMissingFileLeavesTheKeyInUseUntilTheWholeOneIsThere() throws Exception {
    put( first );
    SsoSettings settings = settings();
    ClientKeys keys = keys( settings );
    keys.keyFor( settings.registration( "idp" ) );
    byte[] whole = Files.readAllBytes( second );
    put( java.util.Arrays.copyOf( whole, whole.length / 2 ) );
    assertKey( first, keys.keyFor( settings.registration( "idp" ) ) );
    Files.delete( file );
    assertKey( first, keys.keyFor( settings.registration( "idp" ) ) );
    put( second );
    assertKey( second, keys.keyFor( settings.registration( "idp" ) ) );
  }

  @Test
  public void aCertificateThatIsNotValidYetIsUsedFromItsDayOn() throws Exception {
    put( first );
    SsoSettings settings = settings();
    ClientKeys keys = keys( settings );
    keys.keyFor( settings.registration( "idp" ) );
    put( later );
    assertKey( first, keys.keyFor( settings.registration( "idp" ) ) );
    now = now.plus( Duration.ofDays( 11 ) );
    assertKey( later, keys.keyFor( settings.registration( "idp" ) ) );
  }

  @Test
  public void aNewPasswordThatDoesNotFitLeavesTheKeyInUseButAnotherPathDoesNot() throws Exception {
    put( first );
    SsoSettings settings = settings();
    ClientKeys keys = keys( settings );
    keys.keyFor( settings.registration( "idp" ) );
    settings.replaceWith( settings( "client-key-password", "wrong-password" ) );
    assertKey( first, keys.keyFor( settings.registration( "idp" ) ) );
    assertEquals( 1, count( "error", "client-key-password does not open it" ) );
    settings.replaceWith( settings( "client-key", file + ".elsewhere" ) );
    assertNull( "the administrator named another key", keys.keyFor( settings.registration( "idp" ) ) );
  }

  // --- before it expires ---

  @Test
  public void warnsOnceADayBeforeTheCertificateExpires() throws Exception {
    put( soon );
    SsoSettings settings = settings();
    ClientKeys keys = keys( settings );
    keys.keyFor( settings.registration( "idp" ) );
    keys.keyFor( settings.registration( "idp" ) );
    assertEquals( logged.toString(), 1, count( "warn", "expires on" ) );
    now = now.plus( Duration.ofDays( 1 ) );
    keys.keyFor( settings.registration( "idp" ) );
    assertEquals( 2, count( "warn", "expires on" ) );
    now = now.plus( Duration.ofDays( 30 ) );
    assertKey( soon, keys.keyFor( settings.registration( "idp" ) ) );
    assertEquals( 1, count( "error", "the certificate in use expired on" ) );
    put( first );
    logged.clear();
    keys.keyFor( settings.registration( "idp" ) );
    assertEquals( "a year left: no warning", 0, count( "warn", "" ) );
  }

  // --- where the file is, and who may read it ---

  @Test
  public void aFileOthersCanReadOrChangeIsRefused() throws Exception {
    SsoSettings settings = settings();
    for ( String bad : List.of( "r--r--r--", "r-----r--", "rw--w----", "r------w-" ) ) {
      put( first );
      Files.setPosixFilePermissions( file, PosixFilePermissions.fromString( bad ) );
      assertNull( bad, keys( settings ).keyFor( settings.registration( "idp" ) ) );
    }
    assertEquals( 4, count( "error", "other users of the machine" ) );
    for ( String good : List.of( "r--------", "rw-------", "r--r-----" ) ) {
      put( first );
      Files.setPosixFilePermissions( file, PosixFilePermissions.fromString( good ) );
      assertKey( first, keys( settings ).keyFor( settings.registration( "idp" ) ) );
    }
    assertEquals( "readable by a group: allowed, with a warning", 1, count( "warn", "its group" ) );
  }

  @Test
  public void aFileInTheServersFoldersIsRefusedAlsoThroughALink() throws Exception {
    put( first );
    served = List.of( file.getParent() );
    SsoSettings settings = settings();
    assertNull( keys( settings ).keyFor( settings.registration( "idp" ) ) );
    Path link = made.newFolder().toPath().resolve( "link.p12" );
    Files.createSymbolicLink( link, file );
    SsoSettings linked = settings( "client-key", link.toString() );
    assertNull( keys( linked ).keyFor( linked.registration( "idp" ) ) );
    assertEquals( 2, count( "error", "inside the server's own folder" ) );
    served = List.of();
    assertKey( first, keys( linked ).keyFor( linked.registration( "idp" ) ) );
  }

  // --- never told ---

  @Test
  public void theKeyAndItsPasswordAreNeverLoggedOrPrinted() throws Exception {
    SsoSettings settings = settings();
    ClientKeys keys = keys( settings );
    for ( Path p : List.of( first, mixed, expired, small, elliptic, soon ) ) {
      put( p );
      keys.keyFor( settings.registration( "idp" ) );
    }
    put( "garbage".getBytes( StandardCharsets.UTF_8 ) );
    keys.keyFor( settings.registration( "idp" ) );
    keys.tokenClient().getTokenResponse( codeFor( "idp", ClientAuthenticationMethod.PRIVATE_KEY_JWT, null ) );
    String all = String.join( "\n", logged ) + settings.registration( "idp" ).clientKey + keys;
    assertFalse( logged.isEmpty() );
    assertFalse( all, all.contains( PASSWORD ) );
    assertFalse( all.contains( requests.get( 0 ).get( "client_assertion" ) ) );
    for ( Path p : List.of( first, soon ) ) {
      RSAKey secret = new RSAKey.Builder( publicKey( p ) ).privateKey( (java.security.interfaces.RSAPrivateKey)
        open( p ).getKey( "helix", PASSWORD.toCharArray() ) ).build();
      assertFalse( all.contains( secret.getPrivateExponent().toString() ) );
      assertFalse( all.contains( secret.getModulus().toString() ) );
    }
  }

  // --- settings ---

  @Test
  public void halfDoneSettingsAreMistakesNotFallbacks() {
    for ( String[] bad : new String[][] {
      { "client-auth", "private_key" }, { "client-auth", null }, { "client-auth", "client_secret" }, { "client-secret", "s" },
      { "client-key", null }, { "client-key", "keys/client.p12" }, { "client-key-password", null },
      { "client-key-password", "env:NOT_SET" } } ) {
      try {
        settings( bad );
        fail( "expected a refusal of " + String.join( "=", java.util.Arrays.stream( bad ).map( String::valueOf ).toList() ) );
      } catch ( IllegalStateException e ) {
        assertTrue( e.getMessage(), e.getMessage().contains( "sso.registration.idp.client-" ) );
        assertFalse( e.getMessage().contains( PASSWORD ) );
      }
    }
    assertEquals( Set.of( "idp", "other" ), Set.copyOf( settings().registrations().stream().map( r -> r.id ).toList() ) );
  }
}
