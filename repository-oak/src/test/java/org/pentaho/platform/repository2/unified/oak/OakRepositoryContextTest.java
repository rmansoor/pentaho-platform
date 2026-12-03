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

package org.pentaho.platform.repository2.unified.oak;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.pentaho.platform.api.mt.ITenant;
import org.pentaho.platform.api.repository2.unified.RepositoryFile;
import org.pentaho.platform.repository2.ClientRepositoryPaths;
import org.pentaho.platform.repository2.unified.DefaultUnifiedRepositoryBase;
import org.springframework.test.context.junit4.SpringJUnit4ClassRunner;

/**
 * Pentaho's repository Spring context on Oak (CWBA-124), through the repository ITs' own harness and context
 * (repository.spring.xml and repository-test-override.spring.xml, which in this module imports
 * repository-oak.spring.xml). A tenant, its users and their home folders are set up and used through
 * IUnifiedRepository, as the Jackrabbit 2 ITs do.
 */
@RunWith( SpringJUnit4ClassRunner.class )
@SuppressWarnings( "nls" )
public class OakRepositoryContextTest extends DefaultUnifiedRepositoryBase {

  public OakRepositoryContextTest() throws Exception {
    super();
  }

  @Override
  protected String getSolutionPath() {
    return "../repository/src/test/resources/solution";
  }

  @Override
  @Before
  public void setUp() throws Exception {
    super.initialize( Boolean.TRUE );
  }

  @Test
  public void tenantUsersAndHomeFoldersWorkOnOak() throws Exception {
    loginAsSysTenantAdmin();
    ITenant acme = tenantManager.createTenant( systemTenant, TENANT_ID_ACME, tenantAdminRoleName,
      tenantAuthenticatedRoleName, ANONYMOUS_ROLE_NAME );
    userRoleDao.createUser( acme, USERNAME_ADMIN, PASSWORD, "", new String[] { tenantAdminRoleName } );
    login( USERNAME_ADMIN, acme, new String[] { tenantAdminRoleName, tenantAuthenticatedRoleName } );
    userRoleDao.createUser( acme, USERNAME_SUZY, PASSWORD, "", null );
    userRoleDao.createUser( acme, USERNAME_TIFFANY, PASSWORD, "", null );

    login( USERNAME_SUZY, acme, new String[] { tenantAuthenticatedRoleName } );
    String home = ClientRepositoryPaths.getUserHomeFolderPath( USERNAME_SUZY );
    RepositoryFile homeFolder = repo.getFile( home );
    assertNotNull( "suzy's home folder", homeFolder );
    RepositoryFile folder = repo.createFolder( homeFolder.getId(),
      new RepositoryFile.Builder( "reports" ).folder( true ).build(), null );
    RepositoryFile file = createSampleFile( folder.getPath(), "sales.sample", "x", true, 1 );
    assertEquals( "sales.sample", repo.getFile( file.getPath() ).getName() );
    assertEquals( 1, repo.getChildren( folder.getId() ).size() );

    login( USERNAME_TIFFANY, acme, new String[] { tenantAuthenticatedRoleName } );
    assertNull( "tiffany cannot see suzy's file", repo.getFile( file.getPath() ) );
    assertTrue( "but can see her own home", repo.getFile( ClientRepositoryPaths.getUserHomeFolderPath(
      USERNAME_TIFFANY ) ) != null );
  }
}
