/*! ******************************************************************************
 *
 * Pentaho
 *
 * Copyright (C) 2024 - 2026 by Pentaho Canada Inc. : http://www.pentaho.com
 *
 * Use of this software is governed by the Business Source License included
 * in the LICENSE.TXT file.
 *
 * Change Date: 2030-06-15
 ******************************************************************************/

package org.pentaho.platform.repository2.unified;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Collections;

import org.junit.Before;
import org.junit.Test;
import org.pentaho.platform.api.engine.IAuthorizationPolicy;
import org.pentaho.platform.api.engine.IPentahoSession;
import org.pentaho.platform.api.repository2.unified.IRepositoryAccessVoter;
import org.pentaho.platform.security.policy.rolebased.actions.AdministerSecurityAction;

public class RepositoryAccessVoterManagerTest {

  private static final String REPO_ADMIN = "pentahoRepoAdmin";

  private IAuthorizationPolicy policy;
  private IPentahoSession userSession;

  @Before
  public void setUp() {
    policy = mock( IAuthorizationPolicy.class );
    userSession = mock( IPentahoSession.class );
    when( userSession.getName() ).thenReturn( "suzy" );
  }

  @Test
  public void aclNotRequiredWithoutVoters() {
    assertFalse( new RepositoryAccessVoterManager( policy, REPO_ADMIN ).isAclRequired( userSession ) );
    assertFalse( new RepositoryAccessVoterManager( Collections.emptyList(), policy, REPO_ADMIN )
      .isAclRequired( userSession ) );
  }

  @Test
  public void aclRequiredWhenVotersRunForUser() {
    assertTrue( managerWithVoter().isAclRequired( userSession ) );
  }

  @Test
  public void aclNotRequiredForSecurityAdministrator() {
    when( policy.isAllowed( AdministerSecurityAction.NAME ) ).thenReturn( true );
    assertFalse( managerWithVoter().isAclRequired( userSession ) );
  }

  @Test
  public void aclNotRequiredForRepositoryAdmin() {
    when( userSession.getName() ).thenReturn( REPO_ADMIN );
    assertFalse( managerWithVoter().isAclRequired( userSession ) );
  }

  @Test
  public void hasAccessUnchangedWithoutVoters() {
    assertTrue( new RepositoryAccessVoterManager( policy, REPO_ADMIN ).hasAccess( null, null, null, userSession ) );
  }

  private RepositoryAccessVoterManager managerWithVoter() {
    return new RepositoryAccessVoterManager( Collections.singletonList( mock( IRepositoryAccessVoter.class ) ),
      policy, REPO_ADMIN );
  }
}
