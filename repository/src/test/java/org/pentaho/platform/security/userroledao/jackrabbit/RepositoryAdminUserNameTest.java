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

package org.pentaho.platform.security.userroledao.jackrabbit;

import org.junit.Test;
import org.pentaho.platform.api.engine.security.userroledao.AlreadyExistsException;
import org.pentaho.platform.api.mt.ITenant;
import org.pentaho.platform.core.mt.Tenant;

import javax.jcr.Session;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

/**
 * CWBA-183: the repository leaves the repository admin's name untenanted and logs it in as its admin principal (on
 * Jackrabbit 2 and Oak), so the user DAO refuses that name, in any case, before it writes anything.
 */
public class RepositoryAdminUserNameTest {

  @Test
  public void createUserRefusesTheRepositoryAdminName() throws Exception {
    AbstractJcrBackedUserRoleDao dao = mock( AbstractJcrBackedUserRoleDao.class );
    doCallRealMethod().when( dao ).createUser( nullable( Session.class ), nullable( ITenant.class ),
      nullable( String.class ), nullable( String.class ), nullable( String.class ), nullable( String[].class ) );
    doCallRealMethod().when( dao ).isRepositoryAdminUsername( nullable( String.class ) );
    dao.repositoryAdminUsername = "pentahoRepoAdmin";
    Session session = mock( Session.class );

    for ( String name : new String[] { "pentahoRepoAdmin", "PENTAHOREPOADMIN", " pentahoRepoAdmin " } ) {
      try {
        dao.createUser( session, new Tenant( "/pentaho/tenant0", true ), name, "password", "", new String[ 0 ] );
        fail( "created " + name );
      } catch ( AlreadyExistsException expected ) {
        assertTrue( expected.getMessage(), expected.getMessage().contains( "reserved" ) );
      }
    }
    verifyNoInteractions( session );
  }

  @Test
  public void otherNamesAreNotReserved() {
    AbstractJcrBackedUserRoleDao dao = mock( AbstractJcrBackedUserRoleDao.class );
    doCallRealMethod().when( dao ).isRepositoryAdminUsername( nullable( String.class ) );
    dao.repositoryAdminUsername = "pentahoRepoAdmin";
    assertFalse( dao.isRepositoryAdminUsername( "admin" ) );
    assertFalse( dao.isRepositoryAdminUsername( "pentahoRepoAdmin2" ) );
    assertFalse( dao.isRepositoryAdminUsername( null ) );
  }
}
