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

package org.pentaho.platform.engine.security.authorization;

import java.util.List;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;

/**
 * Grants a rule when the person has one of its attributes as an authority (a role), after a prefix; refuses it when
 * the check has a say on an attribute but no authority matches; has no say otherwise. As
 * {@code PentahoSubstringRoleVoter} decided (CWBA-719): with the prefix {@code ""} it has a say on every attribute,
 * {@code VOTE_AUTHZ_POLICY_...} ones included, and the match is exact.
 */
public class RoleCheck implements AccessCheck {

  private final String prefix;

  public RoleCheck( String prefix ) {
    this.prefix = prefix == null ? "" : prefix;
  }

  @Override
  public boolean supports( String attribute ) {
    return attribute != null && attribute.startsWith( prefix );
  }

  @Override
  public Vote vote( Authentication who, List<String> attributes ) {
    Vote result = Vote.ABSTAIN;
    for ( String attribute : attributes ) {
      if ( supports( attribute ) ) {
        result = Vote.DENY;
        String role = attribute.substring( prefix.length() );
        for ( GrantedAuthority authority : who.getAuthorities() ) {
          if ( role.equals( authority.getAuthority() ) ) {
            return Vote.GRANT;
          }
        }
      }
    }
    return result;
  }
}
