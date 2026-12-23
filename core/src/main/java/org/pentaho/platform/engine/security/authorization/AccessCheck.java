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

/**
 * One check in an access decision (CWBA-719): for a rule's access attributes it grants, refuses or has no say. The
 * checks of a decision are asked in a fixed order; see {@link AnyCheckGrants} and {@link EveryAttributeGranted}.
 *
 * <p>These replace Spring Security's access decision voters, which Spring Security 7 no longer has in its core.
 * {@code RoleCheck} decides as {@code PentahoSubstringRoleVoter} did and {@code PermissionCheck} as
 * {@code AuthorizationPolicyVoter} did.</p>
 */
public interface AccessCheck {

  enum Vote { GRANT, ABSTAIN, DENY }

  /** Whether this check has a say on an attribute. */
  boolean supports( String attribute );

  /** The check's vote on a rule's attributes, for someone signed in. */
  Vote vote( Authentication who, List<String> attributes );
}
