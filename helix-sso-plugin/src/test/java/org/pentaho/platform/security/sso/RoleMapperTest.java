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

package org.pentaho.platform.security.sso;

import org.junit.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertEquals;

public class RoleMapperTest {

  private final RoleMapper mapper = new RoleMapper(
    Map.of( "helix-admins", List.of( "Administrator" ), "helix-analysts", List.of( "Business Analyst", "Report Author" ) ),
    "Authenticated" );

  @Test
  public void mapsGroupsAndAddsDefaultRole() {
    assertEquals( Set.of( "Business Analyst", "Report Author", "Authenticated" ), mapper.map( List.of( "helix-analysts" ) ) );
  }

  @Test
  public void acceptsFullGroupPaths() {
    assertEquals( Set.of( "Administrator", "Authenticated" ), mapper.map( List.of( "/org/helix-admins" ) ) );
  }

  @Test
  public void unmappedGroupGivesOnlyDefaultRole() {
    assertEquals( Set.of( "Authenticated" ), mapper.map( List.of( "marketing" ) ) );
    assertEquals( Set.of( "Authenticated" ), mapper.map( null ) );
  }
}
