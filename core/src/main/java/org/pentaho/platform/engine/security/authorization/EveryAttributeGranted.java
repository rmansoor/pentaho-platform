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
 * Asks every check about each attribute on its own, in the order of the attributes and then of the checks: any
 * refusal refuses; otherwise allows when at least one check granted, and refuses when none had a say. As Spring
 * Security's {@code UnanimousBased} decided with {@code allowIfAllAbstainDecisions=false} (CWBA-719); used for the
 * repository's methods.
 */
public class EveryAttributeGranted implements AccessDecision {

  private final List<AccessCheck> checks;

  /** @param checks in the order they are asked */
  public EveryAttributeGranted( List<AccessCheck> checks ) {
    this.checks = List.copyOf( checks );
  }

  @Override
  public boolean allows( Authentication who, List<String> attributes ) {
    int granted = 0;
    for ( String attribute : attributes ) {
      List<String> one = List.of( attribute );
      for ( AccessCheck check : checks ) {
        AccessCheck.Vote vote = check.vote( who, one );
        if ( vote == AccessCheck.Vote.DENY ) {
          return false;
        }
        if ( vote == AccessCheck.Vote.GRANT ) {
          granted++;
        }
      }
    }
    return granted > 0;
  }

  @Override
  public boolean supports( String attribute ) {
    return checks.stream().anyMatch( c -> c.supports( attribute ) );
  }

  public List<AccessCheck> getChecks() {
    return checks;
  }
}
