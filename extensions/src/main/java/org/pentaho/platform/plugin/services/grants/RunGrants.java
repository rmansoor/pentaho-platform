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


package org.pentaho.platform.plugin.services.grants;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import org.pentaho.helix.grants.GrantRequestVerifier;
import org.pentaho.helix.grants.GrantScope;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Run grants (CWBA-624d): how a pipeline run on a Tray or Carte worker uses the server's connections as the run's owner,
 * without the worker ever holding a session or a password of the owner.
 *
 * <ol>
 *   <li><b>Mint.</b> When the server submits a run to Tray, it mints a grant for the run's id, its owner (who started
 *   it, or the schedule's owner) and its scope, worked out from the run's pipelines ({@link GrantScans}). The grant
 *   goes to the worker with the run as the variable {@code HELIX_RUN_GRANT}.</li>
 *   <li><b>Bind.</b> Within {@link #BIND_WITHIN} the worker binds it to a key it made for the run. Binding consumes the
 *   grant: a second bind with the same grant is refused, so a grant seen later in a log or a copy is worth nothing.</li>
 *   <li><b>Use.</b> Every call is signed with the run's key and verified ({@link #verify}): the grant must be bound, not
 *   expired or revoked, and must cover the connection and access asked for. The call then runs as the owner, with the
 *   owner's current roles, so a removed share or permission stops the next call.</li>
 *   <li><b>End.</b> The grant is revoked when the run ends, however it ends; it expires after {@link #lifetime()} at
 *   the latest (24 hours unless {@code helix.grants.max-hours} says otherwise), and {@link #renew} extends it only
 *   within that.</li>
 * </ol>
 *
 * <p>Grants live in this server's memory only: a restart of the server ends them, and the runs still going on workers
 * lose access to the server's connections. Unknown, expired, revoked and badly signed grants are refused alike. The
 * grant itself is never stored (only its SHA-256), never logged, and never in an audit line; audit lines on
 * {@code org.pentaho.helix.audit.grants} name the run, the owner, the connection and the client.
 */
public final class RunGrants {

  public static final String AUDIT = "org.pentaho.helix.audit.grants";
  /** The run variables a submitter sets for the worker. */
  public static final String VAR_GRANT = "HELIX_RUN_GRANT";
  public static final String VAR_RUN = "HELIX_RUN_ID";
  public static final String VAR_SERVER = "HELIX_SERVER_URL";
  static final Duration BIND_WITHIN = Duration.ofMinutes( 10 );
  /** How long a bound grant lasts before it must be renewed. */
  static final Duration TERM = Duration.ofHours( 1 );
  static final String PREFIX = "hg1.";

  private static final Logger audit = LoggerFactory.getLogger( AUDIT );
  private static final SecureRandom RANDOM = new SecureRandom();
  private static final RunGrants INSTANCE = new RunGrants( Clock.systemUTC(), lifetimeSetting() );

  private final Clock clock;
  private final Duration lifetime;
  private final GrantRequestVerifier verifier;
  /** Unbound grants, by the SHA-256 of the grant. */
  private final Map<String, Grant> unbound = new ConcurrentHashMap<>();
  /** Bound grants, by grant id. */
  private final Map<String, Grant> bound = new ConcurrentHashMap<>();

  public static RunGrants get() {
    return INSTANCE;
  }

  RunGrants( Clock clock, Duration lifetime ) {
    this.clock = clock;
    this.lifetime = lifetime;
    this.verifier = new GrantRequestVerifier( clock );
  }

  static Duration lifetimeSetting() {
    try {
      long h = Long.parseLong( System.getProperty( "helix.grants.max-hours", "24" ).trim() );
      return Duration.ofHours( Math.max( 1, Math.min( h, 24 * 7 ) ) );
    } catch ( NumberFormatException e ) {
      return Duration.ofHours( 24 );
    }
  }

  /** The longest a grant can last. */
  public Duration lifetime() {
    return lifetime;
  }

  /** One grant's state. Never holds the grant itself. */
  static final class Grant {
    final String runId;
    final String owner;
    final GrantScope scope;
    final long minted;
    final String id;
    volatile PublicKey key;
    volatile long expires;
    volatile boolean revoked;

    Grant( String runId, String owner, GrantScope scope, long minted, String id ) {
      this.runId = runId;
      this.owner = owner;
      this.scope = scope;
      this.minted = minted;
      this.id = id;
    }
  }

  /** Why a call was refused, and what the caller may be told. */
  public static final class Refused extends Exception {
    /** {@code GRANT}: unknown, expired, revoked, used, or badly signed, all alike. */
    public static final String GRANT = "GRANT";
    public static final String NOT_COVERED = "NOT_COVERED";

    private final String code;
    private final String detail;

    Refused( String code, String message, String detail ) {
      super( message );
      this.code = code;
      this.detail = detail;
    }

    static Refused grant( String detail ) {
      return new Refused( GRANT, "this run's grant can't be used", detail );
    }

    public String code() {
      return code;
    }

    /** For the server's audit line only. */
    public String detail() {
      return detail;
    }
  }

  /** A grant that was used: whose run it is. */
  public record Use( String runId, String owner ) {
  }

  /**
   * Mints a grant for a run. The answer is the grant, to send to the worker with the run as {@link #VAR_GRANT}; it is
   * not kept here.
   */
  public String mint( String runId, String owner, GrantScope scope ) {
    Objects.requireNonNull( runId, "runId" );
    Objects.requireNonNull( owner, "owner" );
    Objects.requireNonNull( scope, "scope" );
    byte[] b = new byte[ 32 ];
    RANDOM.nextBytes( b );
    String grant = PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString( b );
    byte[] id = new byte[ 18 ];
    RANDOM.nextBytes( id );
    Grant g = new Grant( runId, owner, scope, clock.millis(), Base64.getUrlEncoder().withoutPadding().encodeToString( id ) );
    g.expires = g.minted + BIND_WITHIN.toMillis();
    unbound.put( sha( grant ), g );
    audit.info( "run grant minted: run={} owner={} scope={}", runId, owner, scope );
    return grant;
  }

  /**
   * Binds a grant to the run's key and consumes it. The caller has checked that the bind request is signed by that key.
   *
   * @return the grant id the worker uses from now on
   */
  public String bind( String grant, PublicKey key, String client ) throws Refused {
    Grant g = grant == null ? null : unbound.remove( sha( grant ) );
    long now = clock.millis();
    if ( g == null || g.revoked || now > g.expires ) {
      audit.info( "run grant bind refused: client={} reason={}", client, g == null ? "unknown or used" : g.revoked ? "revoked" : "expired" );
      throw Refused.grant( g == null ? "unknown or used" : "expired or revoked" );
    }
    g.key = key;
    g.expires = Math.min( now + TERM.toMillis(), g.minted + lifetime.toMillis() );
    bound.put( g.id, g );
    audit.info( "run grant bound: run={} owner={} client={}", g.runId, g.owner, client );
    return g.id;
  }

  /**
   * A worker's bind call: the public key it sends, and its signature with that key, which proves it holds the private
   * half. A grant whose bind call doesn't verify is still consumed.
   */
  public String bind( String grant, String publicKey, String method, String rawPath, String rawQuery,
                      String signature, String bodyHash, String client ) throws Refused {
    PublicKey key;
    try {
      key = org.pentaho.helix.grants.GrantSignatures.decodeKey( publicKey );
      verifier.verify( key, method, rawPath, rawQuery, signature, bodyHash );
    } catch ( IllegalArgumentException | GrantRequestVerifier.Refused e ) {
      Grant g = grant == null ? null : unbound.remove( sha( grant ) );
      audit.info( "run grant bind refused: run={} client={} reason=bad key or signature", g == null ? "-" : g.runId,
        client );
      throw Refused.grant( "bad key or signature" );
    }
    return bind( grant, key, client );
  }

  /** The key a bound grant was bound to, to check a call's signature; empty when unknown, expired or revoked. */
  java.util.Optional<Grant> active( String grantId ) {
    Grant g = grantId == null ? null : bound.get( grantId );
    if ( g == null || g.revoked || clock.millis() > g.expires ) {
      return java.util.Optional.empty();
    }
    return java.util.Optional.of( g );
  }

  /**
   * Verifies one signed call and that the grant covers it.
   *
   * @param kind   the kind of connection asked for, or null for calls about the grant itself (renew)
   * @param name   the connection's name
   * @param access what the call does with it
   */
  public Use verify( String grantId, String method, String rawPath, String rawQuery, String signature,
                     String bodyHash, GrantScope.Kind kind, String name, GrantScope.Access access, String client )
    throws Refused {
    Grant g = active( grantId ).orElse( null );
    if ( g == null ) {
      audit.info( "run grant refused: client={} reason=unknown, expired or revoked", client );
      throw Refused.grant( "unknown, expired or revoked" );
    }
    try {
      verifier.verify( g.key, method, rawPath, rawQuery, signature, bodyHash );
    } catch ( GrantRequestVerifier.Refused e ) {
      audit.info( "run grant refused: run={} client={} reason={}", g.runId, client, e.reason() );
      throw Refused.grant( e.reason().name() );
    }
    if ( kind != null && !g.scope.covers( kind, name, access ) ) {
      audit.info( "run grant refused: run={} owner={} {}={} access={} client={} reason=not covered", g.runId, g.owner,
        kind.id(), name, access, client );
      throw new Refused( Refused.NOT_COVERED, "this run's grant doesn't cover the " + kind.id() + " connection " + name
        + ( access == GrantScope.Access.WRITE ? " for writing" : "" ), "not covered" );
    }
    if ( kind != null ) {
      audit.info( "run grant used: run={} owner={} {}={} access={} client={}", g.runId, g.owner, kind.id(), name,
        access, client );
    }
    return new Use( g.runId, g.owner );
  }

  /** Extends a bound grant by one term, never past its lifetime. */
  public void renew( String grantId, String client ) {
    Grant g = bound.get( grantId );
    if ( g != null && !g.revoked ) {
      g.expires = Math.min( clock.millis() + TERM.toMillis(), g.minted + lifetime.toMillis() );
      audit.info( "run grant renewed: run={} client={}", g.runId, client );
    }
  }

  /** Revokes every grant of a run, bound or not: when the run ends, however it ends. */
  public void revoke( String runId ) {
    int n = 0;
    for ( Map<String, Grant> m : java.util.List.of( unbound, bound ) ) {
      for ( var it = m.entrySet().iterator(); it.hasNext(); ) {
        Grant g = it.next().getValue();
        if ( g.runId.equals( runId ) ) {
          g.revoked = true;
          it.remove();
          n++;
        }
      }
    }
    if ( n > 0 ) {
      audit.info( "run grant revoked: run={}", runId );
    }
    sweep();
  }

  /** Forgets grants that can no longer be used. */
  void sweep() {
    long now = clock.millis();
    unbound.values().removeIf( g -> now > g.expires );
    bound.values().removeIf( g -> now > g.expires );
  }

  /** Grants held, for tests and metrics. */
  int size() {
    return unbound.size() + bound.size();
  }

  static String sha( String s ) {
    try {
      return HexFormat.of().formatHex( MessageDigest.getInstance( "SHA-256" ).digest( s.getBytes( StandardCharsets.UTF_8 ) ) );
    } catch ( NoSuchAlgorithmException e ) {
      throw new IllegalStateException( e );
    }
  }
}
