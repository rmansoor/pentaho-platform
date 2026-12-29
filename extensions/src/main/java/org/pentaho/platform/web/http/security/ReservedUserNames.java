/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.web.http.security;

import org.springframework.util.Assert;

/**
 * The user name the platform keeps for itself: the repository admin's ({@code repositoryAdminUsername}, default
 * {@code pentahoRepoAdmin}). The repository leaves that name untenanted and logs a session of that name in as its admin
 * principal, which bypasses every ACL. Pentaho's own startup work runs under that name; no person may sign in with it,
 * whichever directory (JCR, LDAP, JDBC, SSO) the account comes from (CWBA-183).
 */
public class ReservedUserNames {

  private final String repositoryAdminUsername;

  public ReservedUserNames( String repositoryAdminUsername ) {
    Assert.hasText( repositoryAdminUsername, "repositoryAdminUsername must not be empty" );
    this.repositoryAdminUsername = repositoryAdminUsername.trim();
  }

  /** True when {@code userName} is the reserved name, in any case and ignoring surrounding spaces. */
  public boolean isReserved( String userName ) {
    return userName != null && userName.trim().equalsIgnoreCase( repositoryAdminUsername );
  }
}
