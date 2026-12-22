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

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.TreeSet;
import java.util.Objects;

/**
 * A personal access token as stored: never the token itself, only its SHA-256 hash. A token lets
 * desktop and command-line tools (PDI, Report Designer, import/export) sign in with Basic
 * authentication as {@code <user>:<token>}.
 */
public final class AccessToken {

  private final String id;
  private final String user;
  private final String name;
  private final String hash;
  private final Instant created;
  private final Instant expires;
  private final Instant lastUsed;
  private final String binding;
  private final List<String> scopes;

  public AccessToken( String id, String user, String name, String hash, Instant created, Instant expires, Instant lastUsed ) {
    this( id, user, name, hash, created, expires, lastUsed, null );
  }

  public AccessToken( String id, String user, String name, String hash, Instant created, Instant expires, Instant lastUsed,
                      String binding ) {
    this( id, user, name, hash, created, expires, lastUsed, binding, null );
  }

  /**
   * @param scopes what the token may be used for (for example {@code scheduler:run-now}); null or empty: whatever its
   *               user may do
   */
  public AccessToken( String id, String user, String name, String hash, Instant created, Instant expires, Instant lastUsed,
                      String binding, Collection<String> scopes ) {
    this.id = Objects.requireNonNull( id, "id" );
    this.user = Objects.requireNonNull( user, "user" );
    this.name = name;
    this.hash = Objects.requireNonNull( hash, "hash" );
    this.created = created;
    this.expires = expires;
    this.lastUsed = lastUsed;
    this.binding = binding;
    this.scopes = scopes == null ? List.of() : List.copyOf( new TreeSet<>( scopes ) );
  }

  /**
   * The identity provider account the token's user was bound to when it was made ({@code idp|sub}),
   * or null for a local user. The token stops working if the name is later bound elsewhere.
   */
  public String getBinding() {
    return binding;
  }

  /** What the token may be used for, sorted; empty: whatever its user may do. */
  public List<String> getScopes() {
    return scopes;
  }

  /** True when the token may be used only for its {@link #getScopes() scopes}. */
  public boolean isScoped() {
    return !scopes.isEmpty();
  }

  public String getId() {
    return id;
  }

  public String getUser() {
    return user;
  }

  public String getName() {
    return name;
  }

  public String getHash() {
    return hash;
  }

  public Instant getCreated() {
    return created;
  }

  /** Null: never expires (not offered by the screens, but allowed in storage). */
  public Instant getExpires() {
    return expires;
  }

  public Instant getLastUsed() {
    return lastUsed;
  }

  public boolean isExpired( Instant now ) {
    return expires != null && !now.isBefore( expires );
  }

  AccessToken usedAt( Instant when ) {
    return new AccessToken( id, user, name, hash, created, expires, when, binding, scopes );
  }

  @Override
  public boolean equals( Object o ) {
    if ( this == o ) {
      return true;
    }
    if ( !( o instanceof AccessToken ) ) {
      return false;
    }
    AccessToken t = (AccessToken) o;
    return id.equals( t.id ) && user.equals( t.user ) && Objects.equals( name, t.name ) && hash.equals( t.hash )
      && Objects.equals( created, t.created ) && Objects.equals( expires, t.expires ) && Objects.equals( lastUsed, t.lastUsed )
      && Objects.equals( binding, t.binding ) && scopes.equals( t.scopes );
  }

  @Override
  public int hashCode() {
    return Objects.hash( id, user, name, hash, created, expires, lastUsed, binding, scopes );
  }

  @Override
  public String toString() {
    return "AccessToken{id='" + id + "', user='" + user + "', name='" + name + "'}";
  }
}
