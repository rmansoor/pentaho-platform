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
 * Allows when any check grants, asking the checks in their order and stopping at the first that grants. Refuses when
 * one refused and none granted, and when none has a say. As Spring Security's {@code AffirmativeBased} decided with
 * {@code allowIfAllAbstainDecisions=false} (CWBA-719); used for addresses.
 */
public class AnyCheckGrants implements AccessDecision {

  private final List<AccessCheck> checks;

  /** @param checks in the order they are asked */
  public AnyCheckGrants( List<AccessCheck> checks ) {
    this.checks = List.copyOf( checks );
  }

  @Override
  public boolean allows( Authentication who, List<String> attributes ) {
    for ( AccessCheck check : checks ) {
      if ( check.vote( who, attributes ) == AccessCheck.Vote.GRANT ) {
        return true;
      }
    }
    return false; // a refusal, or nobody had a say
  }

  @Override
  public boolean supports( String attribute ) {
    return checks.stream().anyMatch( c -> c.supports( attribute ) );
  }

  public List<AccessCheck> getChecks() {
    return checks;
  }
}
