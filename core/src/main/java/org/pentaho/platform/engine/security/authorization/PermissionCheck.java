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

import org.pentaho.platform.api.engine.IAuthorizationPolicy;
import org.springframework.security.core.Authentication;
import org.springframework.util.Assert;

/**
 * Decides a rule by the first of its attributes that names a permission ({@code <prefix><action>}, for example
 * {@code VOTE_AUTHZ_POLICY_org.pentaho.repository.read}): grants it when the authorization policy allows the action
 * for the person signed in, refuses it otherwise. Has no say on a rule without such an attribute. As
 * {@code AuthorizationPolicyVoter} decided (CWBA-719).
 */
public class PermissionCheck implements AccessCheck {

  private final IAuthorizationPolicy policy;
  private final String prefix;

  public PermissionCheck( IAuthorizationPolicy policy, String prefix ) {
    Assert.notNull( policy, "The authorization policy must not be null. Ensure a valid policy instance is provided." );
    Assert.notNull( prefix, "The prefix must not be null. Ensure a valid prefix is provided." );
    this.policy = policy;
    this.prefix = prefix;
  }

  @Override
  public boolean supports( String attribute ) {
    return attribute != null && attribute.startsWith( prefix );
  }

  @Override
  public Vote vote( Authentication who, List<String> attributes ) {
    for ( String attribute : attributes ) {
      if ( supports( attribute ) ) {
        return policy.isAllowed( attribute.substring( prefix.length() ) ) ? Vote.GRANT : Vote.DENY;
      }
    }
    return Vote.ABSTAIN;
  }
}
