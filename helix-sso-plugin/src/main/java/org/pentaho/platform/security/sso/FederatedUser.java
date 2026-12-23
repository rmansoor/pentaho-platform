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

import java.time.Instant;
import java.util.List;
import java.util.Objects;

/**
 * A user the identity provider signed in, with the roles mapped at their last sign-in. The name is
 * bound to the identity provider ({@code idp}) and subject ({@code sub}) that first signed in with it; for
 * Microsoft Entra ID to the tenant and object id ({@code tid}, {@code oid}).
 */
public final class FederatedUser {

  private final String name;
  private final List<String> roles;
  private final String idp;
  private final String sub;
  private final String tid;
  private final String oid;
  private final String email;
  private final boolean emailVerified;
  private final Instant lastSignIn;

  public FederatedUser( String name, List<String> roles, String idp, String sub, String email, Instant lastSignIn ) {
    this( name, roles, idp, sub, null, null, email, lastSignIn );
  }

  /** {@code tid} and {@code oid} identify a person only together: one without the other is dropped. */
  public FederatedUser( String name, List<String> roles, String idp, String sub, String tid, String oid, String email,
                        Instant lastSignIn ) {
    this( name, roles, idp, sub, tid, oid, email, false, lastSignIn );
  }

  /** {@code emailVerified}: the identity provider marked the address {@code email_verified} at the last sign-in. */
  public FederatedUser( String name, List<String> roles, String idp, String sub, String tid, String oid, String email,
                        boolean emailVerified, Instant lastSignIn ) {
    this.name = Objects.requireNonNull( name, "name" );
    this.roles = roles == null ? List.of() : List.copyOf( roles );
    this.idp = idp;
    this.sub = sub;
    this.tid = oid == null ? null : tid;
    this.oid = tid == null ? null : oid;
    this.email = email;
    this.emailVerified = emailVerified && email != null;
    this.lastSignIn = lastSignIn;
  }

  public String getName() {
    return name;
  }

  public List<String> getRoles() {
    return roles;
  }

  public String getIdp() {
    return idp;
  }

  /** The identity provider's subject; null for records made before subjects were kept. */
  public String getSub() {
    return sub;
  }

  /** Microsoft Entra ID's directory (tenant) id; null for other providers and for records not yet moved over. */
  public String getTid() {
    return tid;
  }

  /** Microsoft Entra ID's object id of the account in {@link #getTid}; null exactly when that is. */
  public String getOid() {
    return oid;
  }

  public String getEmail() {
    return email;
  }

  /** Whether the identity provider said the address is the user's ({@code email_verified}); false when it didn't say. */
  public boolean isEmailVerified() {
    return emailVerified;
  }

  /** The address when the identity provider verified it, else null. */
  public String getVerifiedEmail() {
    return emailVerified ? email : null;
  }

  public Instant getLastSignIn() {
    return lastSignIn;
  }

  @Override
  public boolean equals( Object o ) {
    if ( this == o ) {
      return true;
    }
    if ( !( o instanceof FederatedUser ) ) {
      return false;
    }
    FederatedUser that = (FederatedUser) o;
    return name.equals( that.name ) && roles.equals( that.roles ) && Objects.equals( idp, that.idp ) && Objects.equals( sub, that.sub )
      && Objects.equals( tid, that.tid ) && Objects.equals( oid, that.oid )
      && Objects.equals( email, that.email ) && emailVerified == that.emailVerified && Objects.equals( lastSignIn, that.lastSignIn );
  }

  @Override
  public int hashCode() {
    return Objects.hash( name, roles, idp, sub, tid, oid, email, emailVerified, lastSignIn );
  }

  @Override
  public String toString() {
    return "FederatedUser{name='" + name + "', roles=" + roles + ", idp='" + idp + "'}";
  }
}
