/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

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
