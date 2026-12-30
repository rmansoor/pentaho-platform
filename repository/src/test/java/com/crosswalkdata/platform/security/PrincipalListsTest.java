/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.security;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.junit.After;
import org.junit.Test;
import org.pentaho.platform.api.engine.IAuthorizationPolicy;
import org.pentaho.platform.api.engine.IPentahoObjectRegistration;
import org.pentaho.platform.api.engine.IPentahoSession;
import org.pentaho.platform.engine.core.system.PentahoSessionHolder;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.security.policy.rolebased.actions.AdministerSecurityAction;

/** CWBA-952: who reads the full name lists, and what a search answers. */
public class PrincipalListsTest {

  private static final List<String> NAMES = Arrays.asList( "suzy", "Sue", "bob", "superman", "Sales (EMEA)", null );

  private IPentahoObjectRegistration registration;

  @After
  public void tearDown() {
    if ( registration != null ) {
      registration.remove();
    }
    PentahoSessionHolder.removeSession();
  }

  @Test
  public void aSearchNeedsTwoCharactersAndMatchesTheStartOfNames() {
    assertEquals( Collections.emptyList(), PrincipalLists.search( NAMES, "s", false, false ) );
    assertEquals( Collections.emptyList(), PrincipalLists.search( NAMES, " ", false, false ) );
    assertEquals( Collections.emptyList(), PrincipalLists.search( NAMES, null, false, false ) );
    assertEquals( Arrays.asList( "Sue", "superman", "suzy" ), PrincipalLists.search( NAMES, "SU", false, false ) );
    assertEquals( Collections.singletonList( "Sales (EMEA)" ), PrincipalLists.search( NAMES, " sa ", false, false ) );
    assertEquals( "not anywhere in the name", Collections.emptyList(),
      PrincipalLists.search( NAMES, "zy", false, false ) );
  }

  @Test
  public void aSearchAnswersAtMostTwentyNames() {
    List<String> many = new ArrayList<>();
    for ( int i = 0; i < 50; i++ ) {
      many.add( "user" + i );
    }
    assertEquals( PrincipalLists.MAX_RESULTS, PrincipalLists.search( many, "us", false, false ).size() );
    assertEquals( "the same cap for those who manage security", PrincipalLists.MAX_RESULTS,
      PrincipalLists.search( many, "", true, false ).size() );
  }

  @Test
  public void exactMatchesOnlyWholeNamesExceptForThoseWhoManageSecurity() {
    assertEquals( Collections.emptyList(), PrincipalLists.search( NAMES, "su", false, true ) );
    assertEquals( Collections.singletonList( "suzy" ), PrincipalLists.search( NAMES, "SUZY", false, true ) );
    assertEquals( Arrays.asList( "Sue", "superman", "suzy" ), PrincipalLists.search( NAMES, "su", true, true ) );
  }

  @Test
  public void theFullListsNeedReadCreateAndAdministerSecurity() {
    assertFalse( "no policy, no list", PrincipalLists.mayListAll() );
    IAuthorizationPolicy policy = mock( IAuthorizationPolicy.class );
    when( policy.isAllowed( anyString() ) ).thenReturn( true );
    registration = PentahoSystem.registerObject( policy );
    assertTrue( PrincipalLists.mayListAll() );
    when( policy.isAllowed( AdministerSecurityAction.NAME ) ).thenReturn( false );
    assertFalse( PrincipalLists.mayListAll() );
  }

  @Test
  public void aSignedInUserMaySearch() {
    assertFalse( PrincipalLists.maySearch() );
    IPentahoSession session = mock( IPentahoSession.class );
    PentahoSessionHolder.setSession( session );
    assertFalse( "not signed in", PrincipalLists.maySearch() );
    when( session.isAuthenticated() ).thenReturn( true );
    assertTrue( PrincipalLists.maySearch() );
  }

  @Test
  public void searchIsByPrefixUnlessTheSiteSaysExact() {
    assertFalse( "no setting: prefix", PrincipalLists.exactOnly() );
  }
}
