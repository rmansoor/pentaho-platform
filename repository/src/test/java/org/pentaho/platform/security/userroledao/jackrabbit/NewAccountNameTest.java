/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.security.userroledao.jackrabbit;

import com.crosswalkdata.platform.security.AccountNames;
import com.crosswalkdata.platform.security.InvalidAccountNameException;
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

import static org.junit.Assert.assertEquals;

/**
 * CWBA-951: the user DAO refuses a new user or role whose name isn't plain text, before it writes anything, whichever
 * way it is called (REST, SOAP, import, start-up).
 */
public class NewAccountNameTest {

  private static AbstractJcrBackedUserRoleDao dao() throws Exception {
    AbstractJcrBackedUserRoleDao dao = mock( AbstractJcrBackedUserRoleDao.class );
    doCallRealMethod().when( dao ).createUser( nullable( Session.class ), nullable( ITenant.class ),
      nullable( String.class ), nullable( String.class ), nullable( String.class ), nullable( String[].class ) );
    doCallRealMethod().when( dao ).createRole( nullable( Session.class ), nullable( ITenant.class ),
      nullable( String.class ), nullable( String.class ), nullable( String[].class ) );
    doCallRealMethod().when( dao ).isRepositoryAdminUsername( nullable( String.class ) );
    dao.repositoryAdminUsername = "pentahoRepoAdmin";
    return dao;
  }

  @Test
  public void aNewUserWithAMarkupNameIsRefused() throws Exception {
    AbstractJcrBackedUserRoleDao dao = dao();
    Session session = mock( Session.class );
    for ( String name : new String[] { "<img src=x onerror=alert(1)>", "o'brien", "a b", "a/b" } ) {
      try {
        dao.createUser( session, new Tenant( "/pentaho/tenant0", true ), name, "password", "", new String[ 0 ] );
        fail( "created " + name );
      } catch ( InvalidAccountNameException expected ) {
        assertEquals( AccountNames.USER_RULE, expected.getMessage() );
      }
    }
    verifyNoInteractions( session );
  }

  @Test
  public void aNewRoleWithAMarkupNameIsRefused() throws Exception {
    AbstractJcrBackedUserRoleDao dao = dao();
    Session session = mock( Session.class );
    for ( String name : new String[] { "<script>", "R&D", "Power  User" } ) {
      try {
        dao.createRole( session, new Tenant( "/pentaho/tenant0", true ), name, "", new String[ 0 ] );
        fail( "created " + name );
      } catch ( InvalidAccountNameException expected ) {
        assertEquals( AccountNames.ROLE_RULE, expected.getMessage() );
      }
    }
    verifyNoInteractions( session );
  }
}
