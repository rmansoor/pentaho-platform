/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.repository2.unified.jcr.backend.oak.security.login;

import java.util.Set;

/**
 * Where Pentaho's users and roles come from (CWBA-121): Spring Security on a server (the role of
 * SpringSecurityPrincipalProvider on Jackrabbit 2), an in-memory set in tests. Names are tenant-qualified, as the
 * repository sees them ({@code suzy-/pentaho/tenant0}, {@code Authenticated_/pentaho/tenant0}).
 */
public interface PentahoPrincipalSource {

  /** What a principal name stands for. */
  enum Kind { USER, ROLE, UNKNOWN }

  /** @return whether the name is an existing user, a role, or neither */
  Kind kind( String principalName );

  /** @return the roles of an existing user (tenant-qualified role names); empty for unknown users */
  Set<String> roles( String userName );
}
