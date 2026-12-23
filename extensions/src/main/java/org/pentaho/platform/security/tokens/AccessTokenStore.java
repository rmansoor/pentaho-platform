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
package org.pentaho.platform.security.tokens;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

/**
 * Personal access tokens: made here, kept by an {@link AccessTokenPersistence} (the repository) as a
 * SHA-256 hash, and checked from memory on every Basic sign-in.
 * <p>
 * A token is {@code hlx_} followed by 32 random bytes (base64url); it is returned once, at creation.
 * The copy in memory is reloaded every minute, and at once when an unknown token is presented, so a
 * token made or revoked on another server sharing the repository is seen within a minute; on this
 * server it is immediate. The last-used time is written at most once an hour per token.
 */
public class AccessTokenStore {

  /** helix-sso's prefix, the default. */
  public static final String PREFIX = "hlx_";

  public static final Duration RELOAD_EVERY = Duration.ofMinutes( 1 );
  public static final Duration RELOAD_ON_MISS_AFTER = Duration.ofSeconds( 5 );
  public static final Duration TOUCH_EVERY = Duration.ofHours( 1 );

  private static final Log logger = LogFactory.getLog( AccessTokenStore.class );
  private static final Base64.Encoder URL = Base64.getUrlEncoder().withoutPadding();

  /** A new token: what is stored, and the secret, shown to its owner once. */
  public static final class Created {
    public final AccessToken token;
    public final String secret;

    Created( AccessToken token, String secret ) {
      this.token = token;
      this.secret = secret;
    }
  }

  private final AccessTokenPersistence persistence;
  private final String prefix;
  private final Clock clock;
  private final SecureRandom random;
  private final Map<String, AccessToken> byId = new HashMap<>();
  private final Map<String, AccessToken> byHash = new HashMap<>();
  private Instant loadedAt;

  public AccessTokenStore( AccessTokenPersistence persistence ) {
    this( persistence, PREFIX );
  }

  /** A store whose tokens start with {@code prefix} (e.g. {@code hlx_}); each kind of token has its own. */
  public AccessTokenStore( AccessTokenPersistence persistence, String prefix ) {
    this( persistence, prefix, Clock.systemUTC(), new SecureRandom() );
  }

  public AccessTokenStore( AccessTokenPersistence persistence, Clock clock, SecureRandom random ) {
    this( persistence, PREFIX, clock, random );
  }

  public AccessTokenStore( AccessTokenPersistence persistence, String prefix, Clock clock, SecureRandom random ) {
    if ( prefix == null || !prefix.matches( "[a-z]{2,8}_" ) ) {
      throw new IllegalArgumentException( "A token prefix is a few lower-case letters and '_': " + prefix );
    }
    this.persistence = persistence;
    this.prefix = prefix;
    this.clock = clock;
    this.random = random;
  }

  /** Makes a token for a user; every token has an expiry. */
  public synchronized Created create( String user, String name, Duration validFor ) throws Exception {
    return create( user, name, validFor, null );
  }

  /** Makes a token bound to the user's identity provider account ({@code idp|sub}; null for a local user). */
  public synchronized Created create( String user, String name, Duration validFor, String binding ) throws Exception {
    return create( user, name, validFor, binding, null );
  }

  /** Makes a token that may be used only for its scopes (null or empty: whatever the user may do). */
  public synchronized Created create( String user, String name, Duration validFor, String binding,
                                      Collection<String> scopes ) throws Exception {
    if ( validFor == null || validFor.isNegative() || validFor.isZero() ) {
      throw new IllegalArgumentException( "An access token needs an expiry" );
    }
    load( false );
    byte[] secretBytes = new byte[ 32 ];
    random.nextBytes( secretBytes );
    String secret = prefix + URL.encodeToString( secretBytes );
    byte[] idBytes = new byte[ 9 ];
    random.nextBytes( idBytes );
    Instant now = clock.instant();
    AccessToken token = new AccessToken( URL.encodeToString( idBytes ), user, name, hash( secret ), now,
      now.plus( validFor ), null, binding, scopes );
    persistence.save( token );
    put( token );
    logger.info( "Access token '" + name + "' (" + token.getId() + ") created for " + user
      + ( token.isScoped() ? ", for " + String.join( " ", token.getScopes() ) + " only" : "" ) );
    return new Created( token, secret );
  }

  /** What this store's tokens start with. */
  public String prefix() {
    return prefix;
  }

  /** The user's tokens, newest first. */
  public synchronized List<AccessToken> tokensOf( String user ) {
    load( false );
    List<AccessToken> out = new ArrayList<>();
    for ( AccessToken t : byId.values() ) {
      if ( t.getUser().equals( user ) ) {
        out.add( t );
      }
    }
    out.sort( Comparator.comparing( AccessToken::getCreated, Comparator.nullsLast( Comparator.reverseOrder() ) ) );
    return out;
  }

  /** Every token, by user then newest first. */
  public synchronized List<AccessToken> all() {
    load( false );
    List<AccessToken> out = new ArrayList<>( byId.values() );
    out.sort( Comparator.comparing( AccessToken::getUser )
      .thenComparing( AccessToken::getCreated, Comparator.nullsLast( Comparator.reverseOrder() ) ) );
    return out;
  }

  public synchronized AccessToken get( String id ) {
    load( false );
    return byId.get( id );
  }

  /** Revokes a token; false when there is none with that id. */
  public synchronized boolean revoke( String id ) throws Exception {
    load( false );
    AccessToken t = byId.remove( id );
    if ( t == null ) {
      return false;
    }
    byHash.remove( t.getHash() );
    persistence.delete( id );
    logger.info( "Access token '" + t.getName() + "' (" + id + ") of " + t.getUser() + " revoked" );
    return true;
  }

  /** Revokes every token of a user (e.g. when an administrator removes them); how many. */
  public synchronized int revokeAllOf( String user ) throws Exception {
    int n = 0;
    for ( AccessToken t : tokensOf( user ) ) {
      if ( revoke( t.getId() ) ) {
        n++;
      }
    }
    return n;
  }

  /**
   * The token a Basic sign-in presents, when it is this user's, known and not expired; null otherwise.
   * Not token-shaped (no {@code hlx_} prefix): null without looking.
   */
  public synchronized AccessToken authenticate( String user, String presented ) {
    if ( user == null || presented == null || !presented.startsWith( prefix ) ) {
      return null;
    }
    load( false );
    String hash = hash( presented );
    AccessToken t = byHash.get( hash );
    if ( t == null && loadedAt != null && Duration.between( loadedAt, clock.instant() ).compareTo( RELOAD_ON_MISS_AFTER ) >= 0 ) {
      load( true ); // perhaps made on another server
      t = byHash.get( hash );
    }
    Instant now = clock.instant();
    if ( t == null || !t.getUser().equals( user ) || t.isExpired( now ) ) {
      return null;
    }
    if ( t.getLastUsed() == null || Duration.between( t.getLastUsed(), now ).compareTo( TOUCH_EVERY ) >= 0 ) {
      AccessToken used = t.usedAt( now );
      try {
        persistence.save( used );
        put( used );
        logger.info( "Access token '" + t.getName() + "' (" + t.getId() + ") used by " + user );
      } catch ( Exception e ) {
        logger.warn( "Could not record the use of access token " + t.getId(), e );
      }
      return used;
    }
    return t;
  }

  private void put( AccessToken t ) {
    AccessToken old = byId.put( t.getId(), t );
    if ( old != null ) {
      byHash.remove( old.getHash() );
    }
    byHash.put( t.getHash(), t );
  }

  private void load( boolean force ) {
    Instant now = clock.instant();
    if ( !force && loadedAt != null && Duration.between( loadedAt, now ).compareTo( RELOAD_EVERY ) < 0 ) {
      return;
    }
    try {
      List<AccessToken> stored = persistence.loadAll();
      byId.clear();
      byHash.clear();
      for ( AccessToken t : stored ) {
        put( t );
      }
      loadedAt = now;
    } catch ( Exception e ) {
      // repository not ready yet: answer from memory, retry on the next call
      logger.debug( "Could not load access tokens yet", e );
    }
  }

  public static String hash( String secret ) {
    try {
      return HexFormat.of().formatHex( MessageDigest.getInstance( "SHA-256" ).digest( secret.getBytes( StandardCharsets.UTF_8 ) ) );
    } catch ( NoSuchAlgorithmException e ) {
      throw new IllegalStateException( e );
    }
  }
}
