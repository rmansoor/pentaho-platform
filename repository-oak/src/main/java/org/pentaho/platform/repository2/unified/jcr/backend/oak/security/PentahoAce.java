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

package org.pentaho.platform.repository2.unified.jcr.backend.oak.security;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;

/**
 * One access control entry: a principal, whether it allows or denies, and the privileges it covers. Privileges are
 * leaf names (aggregates such as {@code jcr:all} expanded), so entries can be compared and merged as sets.
 */
public final class PentahoAce {

  private final String principal;

  private final boolean allow;

  private final Set<String> privileges;

  public PentahoAce( String principal, boolean allow, Set<String> privileges ) {
    this.principal = Objects.requireNonNull( principal );
    this.allow = allow;
    this.privileges = Collections.unmodifiableSet( new LinkedHashSet<>( privileges ) );
  }

  public String getPrincipal() {
    return principal;
  }

  public boolean isAllow() {
    return allow;
  }

  public Set<String> getPrivileges() {
    return privileges;
  }

  @Override
  public String toString() {
    return ( allow ? "allow " : "deny " ) + principal + " " + privileges;
  }
}
