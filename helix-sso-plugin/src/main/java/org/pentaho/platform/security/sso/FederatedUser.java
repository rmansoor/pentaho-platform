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
 * bound to the identity provider ({@code idp}) and subject ({@code sub}) that first signed in with it.
 */
public final class FederatedUser {

  private final String name;
  private final List<String> roles;
  private final String idp;
  private final String sub;
  private final String email;
  private final Instant lastSignIn;

  public FederatedUser( String name, List<String> roles, String idp, String sub, String email, Instant lastSignIn ) {
    this.name = Objects.requireNonNull( name, "name" );
    this.roles = roles == null ? List.of() : List.copyOf( roles );
    this.idp = idp;
    this.sub = sub;
    this.email = email;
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

  public String getEmail() {
    return email;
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
      && Objects.equals( email, that.email ) && Objects.equals( lastSignIn, that.lastSignIn );
  }

  @Override
  public int hashCode() {
    return Objects.hash( name, roles, idp, sub, email, lastSignIn );
  }

  @Override
  public String toString() {
    return "FederatedUser{name='" + name + "', roles=" + roles + ", idp='" + idp + "'}";
  }
}
