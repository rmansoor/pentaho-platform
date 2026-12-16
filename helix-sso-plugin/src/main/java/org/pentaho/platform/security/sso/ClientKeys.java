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
import com.nimbusds.jose.jwk.JWK;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.util.Base64URL;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.pentaho.platform.api.engine.IApplicationContext;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.springframework.security.oauth2.client.endpoint.NimbusJwtClientAuthenticationParametersConverter;
import org.springframework.security.oauth2.client.endpoint.OAuth2AuthorizationCodeGrantRequest;
import org.springframework.security.oauth2.client.endpoint.RestClientAuthorizationCodeTokenResponseClient;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.nio.file.attribute.PosixFilePermission;
import java.security.GeneralSecurityException;
import java.security.Key;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.security.cert.Certificate;
import java.security.cert.X509Certificate;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

/**
 * The private keys Helix signs in to identity providers with, {@code client-auth=private_key_jwt}, instead
 * of a client secret (CWBA-357). Each comes from a PKCS#12 file on the server.
 * <p>
 * A file is read again when it has changed, and its key used once it is known to be good: a certificate
 * that is valid now and fits the key. Until then the key in use stays. Without any usable key the provider
 * is unavailable; nothing else is tried in its place.
 * <p>
 * Keys stay in here and in Spring's signer. {@link JWK#toString} prints the private key, so a key, the
 * password or the cause of a failure never goes into a message.
 */
public class ClientKeys {

  /** Why a key file cannot be used; the message is safe to log. */
  static final class Unusable extends Exception {
    private static final long serialVersionUID = 1L;

    Unusable( String message ) {
      super( message );
    }
  }

  static final Duration EXPIRES_SOON = Duration.ofDays( 30 );
  private static final int MAX_FILE_BYTES = 1 << 20;
  private static final int MIN_KEY_BITS = 2048;

  /** What tells a changed file from the one read before; the file key notices a swapped link, as in Kubernetes. */
  private record Stamp( FileTime modified, long size, Object fileKey ) {
  }

  /** Not a record: those print their fields. */
  private static final class Held {
    private final SsoSettings.ClientKey file;
    private Stamp stamp;
    private JWK key;
    private Instant expires;
    private LocalDate warned;
    /** The problem with the file as it is now, if any; kept because the file is not read again for it. */
    private String problem;
    /** When a certificate that is not valid yet becomes so; else null. */
    private Instant validFrom;
    private String reported;

    private Held( SsoSettings.ClientKey file ) {
      this.file = file;
    }
  }

  private final Log log;
  private final SsoSettings settings;
  private final Clock clock;
  private final Supplier<List<Path>> served;
  private final Map<String, Held> held = new HashMap<>();

  public ClientKeys( SsoSettings settings ) {
    this( settings, Clock.systemUTC(), ClientKeys::foldersOfTheServer, LogFactory.getLog( ClientKeys.class ) );
    // say at start-up, and when settings are saved, what would otherwise show at someone's sign-in
    checkAll();
    settings.onChange( this::checkAll );
  }

  ClientKeys( SsoSettings settings, Clock clock, Supplier<List<Path>> served, Log log ) {
    this.log = log;
    this.settings = settings;
    this.clock = clock;
    this.served = served;
  }

  /** Folders with files the server may hand out: no place for a key. */
  private static List<Path> foldersOfTheServer() {
    IApplicationContext context = PentahoSystem.getApplicationContext();
    if ( context == null ) {
      return List.of();
    }
    List<Path> out = new ArrayList<>();
    for ( String folder : Arrays.asList( context.getSolutionPath( "system" ), context.getApplicationPath( "" ) ) ) {
      if ( folder != null && !folder.isBlank() ) {
        out.add( Path.of( folder ) );
      }
    }
    return out;
  }

  private synchronized void checkAll() {
    held.keySet().removeIf( id -> settings.registration( id ) == null || settings.registration( id ).clientKey == null );
    for ( SsoSettings.Registration r : settings.registrations() ) {
      if ( r.clientKey != null ) {
        keyFor( r );
      }
    }
  }

  /** The token request's client, which signs with these keys where a registration says so. */
  public RestClientAuthorizationCodeTokenResponseClient tokenClient() {
    NimbusJwtClientAuthenticationParametersConverter<OAuth2AuthorizationCodeGrantRequest> assertion =
      new NimbusJwtClientAuthenticationParametersConverter<>( client -> {
        SsoSettings.Registration r = settings.registration( client.getRegistrationId() );
        // null: Spring refuses the sign-in
        return r == null || r.clientKey == null ? null : keyFor( r );
      } );
    // Spring's own: iss and sub = the client id, aud = the token address, a new jti each time, 60 seconds
    assertion.setJwtClientAssertionCustomizer( context -> {
      context.getHeaders().type( "JWT" );
      SsoSettings.Registration r = settings.registration(
        context.getAuthorizationGrantRequest().getClientRegistration().getRegistrationId() );
      if ( r != null && r.kind == IdentityProviders.Kind.AUTH0 ) {
        // Auth0 wants its own address there, as it names itself: with the final slash
        context.getClaims().audience( List.of( r.issuerUri ) );
      }
    } );
    RestClientAuthorizationCodeTokenResponseClient client = new RestClientAuthorizationCodeTokenResponseClient();
    client.addParametersConverter( assertion );
    return client;
  }

  /**
   * The key to sign with now, or null when there is none to use, which is logged. Looks at the file's
   * time and size at each call, and reads it only when they changed.
   */
  synchronized JWK keyFor( SsoSettings.Registration r ) {
    Held h = held.get( r.id );
    if ( h == null || !h.file.equals( r.clientKey ) ) {
      Held next = new Held( r.clientKey );
      if ( h != null && h.file.path.equals( r.clientKey.path ) ) {
        // the same file with another password or key id: what it gave so far is good until it can be read
        next.key = h.key;
        next.expires = h.expires;
      }
      held.put( r.id, next );
      h = next;
    }
    String start = "SSO: client key of '" + r.id + "' (" + r.clientKey.path + ")";
    try {
      Path file = checked( r.clientKey.path );
      Stamp now = stamp( file );
      if ( !now.equals( h.stamp ) || h.validFrom != null && !clock.instant().isBefore( h.validFrom ) ) {
        h.problem = null;
        h.validFrom = null;
        try {
          read( r, file, h );
          log.info( start + ": in use, certificate valid until " + h.expires );
          if ( readableByGroup( file ) ) {
            log.warn( start + ": its group may read the file too. Allow only the server's account where you can (chmod 400)." );
          }
        } catch ( Unusable e ) {
          h.problem = e.getMessage();
        }
        // written while it was read: look again next time
        h.stamp = now.equals( stamp( file ) ) ? now : null;
      }
      if ( h.problem != null ) {
        throw new Unusable( h.problem );
      }
    } catch ( Unusable e ) {
      report( h, start + " cannot be used: " + e.getMessage() + ". "
        + ( h.key != null ? "The key read before stays in use." : "Nobody can sign in through '" + r.id + "'." ) );
    }
    if ( h.key != null ) {
      warnBeforeExpiry( h, start );
    }
    return h.key;
  }

  /** While another key works, the same problem is logged once a day; when sign-in fails, each time. */
  private void report( Held h, String message ) {
    String today = LocalDate.ofInstant( clock.instant(), ZoneOffset.UTC ) + message;
    if ( h.key == null || !today.equals( h.reported ) ) {
      log.error( message );
      h.reported = today;
    }
  }

  private void warnBeforeExpiry( Held h, String start ) {
    Instant now = clock.instant();
    LocalDate today = LocalDate.ofInstant( now, ZoneOffset.UTC );
    if ( now.plus( EXPIRES_SOON ).isBefore( h.expires ) || today.equals( h.warned ) ) {
      return;
    }
    h.warned = today;
    if ( now.isAfter( h.expires ) ) {
      log.error( start + ": the certificate in use expired on " + h.expires + ". Replace the file." );
    } else {
      log.warn( start + ": the certificate in use expires on " + h.expires + ", in " + Duration.between( now, h.expires ).toDays()
        + " days. Register a new one at the identity provider, then replace the file." );
    }
  }

  private static Stamp stamp( Path file ) throws Unusable {
    try {
      BasicFileAttributes a = Files.readAttributes( file, BasicFileAttributes.class );
      if ( !a.isRegularFile() ) {
        throw new Unusable( "it is not a file" );
      }
      return new Stamp( a.lastModifiedTime(), a.size(), a.fileKey() );
    } catch ( IOException e ) {
      throw new Unusable( "the file is not there, or the server's account may not read it" );
    }
  }

  /** The file behind the path, with links followed, if it is in a place and has permissions fit for a key. */
  private Path checked( String path ) throws Unusable {
    Path file;
    Set<PosixFilePermission> permissions = null;
    try {
      file = Path.of( path ).toRealPath();
      for ( Path folder : foldersServed() ) {
        if ( Files.exists( folder ) && file.startsWith( folder.toRealPath() ) ) {
          throw new Unusable( "it is inside the server's own folder " + folder + ", whose files the server may hand out;"
            + " keep it elsewhere" );
        }
      }
      permissions = Files.getPosixFilePermissions( file );
    } catch ( UnsupportedOperationException e ) {
      return Path.of( path ); // Windows: the file system doesn't say it this way
    } catch ( IOException | InvalidPathException e ) {
      throw new Unusable( "the file is not there, or the server's account may not read it" );
    }
    if ( !Collections.disjoint( permissions, Set.of( PosixFilePermission.OTHERS_READ, PosixFilePermission.OTHERS_WRITE,
      PosixFilePermission.GROUP_WRITE ) ) ) {
      throw new Unusable( "other users of the machine may read or change the file; allow only the server's account (chmod 400)" );
    }
    return file;
  }

  private static boolean readableByGroup( Path file ) {
    try {
      return Files.getPosixFilePermissions( file ).contains( PosixFilePermission.GROUP_READ );
    } catch ( UnsupportedOperationException | IOException e ) {
      return false;
    }
  }

  private List<Path> foldersServed() throws Unusable {
    try {
      return served.get();
    } catch ( RuntimeException e ) {
      throw new Unusable( "the server's own folders, where no key may be, could not be looked up" );
    }
  }

  /** Puts the file's key in {@code h}, or leaves {@code h} as it is and says why. */
  private void read( SsoSettings.Registration r, Path file, Held h ) throws Unusable {
    byte[] bytes;
    try {
      if ( Files.size( file ) > MAX_FILE_BYTES ) {
        throw new Unusable( "the file is too big for a PKCS#12 key file" );
      }
      bytes = Files.readAllBytes( file );
    } catch ( IOException e ) {
      throw new Unusable( "the file is not there, or the server's account may not read it" );
    }
    char[] password = r.clientKey.password.toCharArray();
    try {
      KeyStore store = KeyStore.getInstance( "PKCS12" );
      store.load( new ByteArrayInputStream( bytes ), password );
      String alias = null;
      for ( String a : Collections.list( store.aliases() ) ) {
        if ( store.isKeyEntry( a ) ) {
          if ( alias != null ) {
            throw new Unusable( "the file has more than one private key" );
          }
          alias = a;
        }
      }
      if ( alias == null ) {
        throw new Unusable( "the file has no private key" );
      }
      use( r, store.getKey( alias, password ), store.getCertificate( alias ), h );
    } catch ( IOException | GeneralSecurityException e ) {
      // not e's message: what a security provider writes there is not ours to promise
      throw new Unusable( "it is not a PKCS#12 file, or client-key-password does not open it" );
    } finally {
      Arrays.fill( password, '\0' );
      Arrays.fill( bytes, (byte) 0 );
    }
  }

  private void use( SsoSettings.Registration r, Key key, Certificate certificate, Held h )
    throws Unusable, GeneralSecurityException {
    if ( !( key instanceof RSAPrivateKey secret ) || !( certificate instanceof X509Certificate x509 )
      || !( x509.getPublicKey() instanceof RSAPublicKey open ) ) {
      throw new Unusable( "it needs an RSA private key with its certificate" );
    }
    if ( !secret.getModulus().equals( open.getModulus() ) ) {
      throw new Unusable( "the private key does not belong to the certificate" );
    }
    if ( open.getModulus().bitLength() < MIN_KEY_BITS ) {
      throw new Unusable( "the key is shorter than " + MIN_KEY_BITS + " bits" );
    }
    Instant now = clock.instant();
    if ( now.isBefore( x509.getNotBefore().toInstant() ) ) {
      h.validFrom = x509.getNotBefore().toInstant();
      throw new Unusable( "the certificate is valid only from " + x509.getNotBefore().toInstant() );
    }
    if ( now.isAfter( x509.getNotAfter().toInstant() ) ) {
      throw new Unusable( "the certificate expired on " + x509.getNotAfter().toInstant() );
    }
    RSAKey.Builder jwk = new RSAKey.Builder( open ).privateKey( secret ).keyID( r.clientKey.id )
      // Entra documents PS256; Okta's list has no PS256, and every provider takes RS256
      .algorithm( r.entra() ? JWSAlgorithm.PS256 : JWSAlgorithm.RS256 )
      // how Entra finds the certificate; Spring puts it in the header
      .x509CertSHA256Thumbprint( Base64URL.encode( MessageDigest.getInstance( "SHA-256" ).digest( x509.getEncoded() ) ) );
    h.key = jwk.build();
    h.expires = x509.getNotAfter().toInstant();
    h.warned = null;
  }
}
