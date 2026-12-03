/*! ******************************************************************************
 *
 * Pentaho
 *
 * Copyright (C) 2024 - 2026 by Pentaho Canada Inc. : http://www.pentaho.com
 *
 * Use of this software is governed by the Business Source License included
 * in the LICENSE.TXT file.
 *
 * Change Date: 2030-06-15
 ******************************************************************************/

package org.pentaho.platform.repository2.unified.jcr.backend.oak.security.login;

import java.security.Principal;
import java.util.Collections;
import java.util.Enumeration;
import java.util.Objects;

import org.apache.jackrabbit.api.security.principal.GroupPrincipal;
import org.apache.jackrabbit.oak.spi.security.principal.AdminPrincipal;

/** The principals a Pentaho session gets on Oak: its user, its roles (as groups), or the repository admin. */
public final class PentahoPrincipals {

  private PentahoPrincipals() {
  }

  private abstract static class Named implements Principal {
    private final String name;

    Named( String name ) {
      this.name = Objects.requireNonNull( name );
    }

    @Override
    public String getName() {
      return name;
    }

    @Override
    public boolean equals( Object o ) {
      return o != null && o.getClass() == getClass() && ( (Named) o ).name.equals( name );
    }

    @Override
    public int hashCode() {
      return name.hashCode();
    }

    @Override
    public String toString() {
      return getClass().getSimpleName() + "[" + name + "]";
    }
  }

  /** A Pentaho user. */
  public static final class User extends Named {
    public User( String name ) {
      super( name );
    }
  }

  /**
   * A Pentaho role. Membership is decided by the principal source when a user logs in, so the role itself does not
   * list members. It is a SpringSecurityRolePrincipal, as on Jackrabbit 2, because Pentaho's ACL code tells role
   * entries from user entries by that class (JcrRepositoryFileAclDao#toAce); and a GroupPrincipal, as Oak expects.
   */
  public static final class Role
    extends org.pentaho.platform.repository2.unified.jcr.jackrabbit.security.SpringSecurityRolePrincipal
    implements GroupPrincipal {
    public Role( String name ) {
      super( name );
    }

    @Override
    public boolean isMember( Principal member ) {
      return false;
    }

    @Override
    public Enumeration<? extends Principal> members() {
      return Collections.emptyEnumeration();
    }
  }

  /** The repository admin Pentaho logs in as (adminId, {@code pentahoRepoAdmin} by default): full access. */
  public static final class Admin extends Named implements AdminPrincipal {
    public Admin( String name ) {
      super( name );
    }
  }
}
