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

/** A decision over a rule's access attributes, made by {@link AccessCheck}s in a fixed order (CWBA-719). */
public interface AccessDecision {

  /** Whether {@code who} (signed in) may pass a rule with these attributes. */
  boolean allows( Authentication who, List<String> attributes );

  /** Whether one of the checks has a say on the attribute: a rule naming an attribute nobody decides is a mistake. */
  boolean supports( String attribute );
}
