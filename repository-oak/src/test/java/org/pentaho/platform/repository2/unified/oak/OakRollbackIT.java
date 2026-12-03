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
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.util.EnumSet;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.pentaho.platform.api.mt.ITenant;
import org.pentaho.platform.api.repository2.unified.RepositoryFile;
import org.pentaho.platform.api.repository2.unified.RepositoryFileAcl;
import org.pentaho.platform.api.repository2.unified.RepositoryFilePermission;
import org.pentaho.platform.api.repository2.unified.RepositoryFileSid;
import org.pentaho.platform.repository2.ClientRepositoryPaths;
import org.pentaho.platform.repository2.unified.DefaultUnifiedRepositoryBase;
import org.springframework.test.context.junit4.SpringJUnit4ClassRunner;

/**
 * Oak only (CWBA-124): repository writes that Jackrabbit 2 rolled back with its XA transaction are saved at once on
 * Oak, so they register undo steps; a failing transaction must leave the repository as it was.
 */
@RunWith( SpringJUnit4ClassRunner.class )
public class OakRollbackIT extends DefaultUnifiedRepositoryBase {

  private ITenant acme;

  private RepositoryFile file;

  @Override
  @Before
  public void setUp() throws Exception {
    super.initialize( Boolean.TRUE );
    // versioning on, as in the repository's content ITs
    org.pentaho.platform.api.repository2.unified.IRepositoryVersionManager versioning =
      org.mockito.Mockito.mock( org.pentaho.platform.api.repository2.unified.IRepositoryVersionManager.class );
    org.mockito.Mockito.when( versioning.isVersioningEnabled( org.mockito.ArgumentMatchers.anyString() ) )
      .thenReturn( true );
    org.pentaho.platform.repository2.unified.jcr.JcrRepositoryFileUtils.setRepositoryVersionManager( versioning );
    loginAsSysTenantAdmin();
    acme = tenantManager.createTenant( systemTenant, TENANT_ID_ACME, tenantAdminRoleName, tenantAuthenticatedRoleName,
      ANONYMOUS_ROLE_NAME );
    userRoleDao.createUser( acme, USERNAME_ADMIN, PASSWORD, "", new String[] { tenantAdminRoleName } );
    login( USERNAME_ADMIN, acme, new String[] { tenantAdminRoleName, tenantAuthenticatedRoleName } );
    userRoleDao.createUser( acme, USERNAME_SUZY, PASSWORD, "", null );
    login( USERNAME_SUZY, acme, new String[] { tenantAuthenticatedRoleName } );
    file = createSampleFile( ClientRepositoryPaths.getUserHomeFolderPath( USERNAME_SUZY ), "rollback.sample", "s",
      true, 1, true );
  }

  /** Runs the body in one transaction that then fails. */
  private void inFailingTransaction( Runnable body ) {
    try {
      jcrTransactionTemplate.execute( status -> {
        body.run();
        throw new IllegalStateException( "fail after the write" );
      } );
      fail( "the transaction should have failed" );
    } catch ( IllegalStateException expected ) {
      // rolled back
    }
  }

  @Test
  public void aRolledBackLockIsReleased() {
    inFailingTransaction( () -> repo.lockFile( file.getId(), "locked" ) );
    assertFalse( repo.getFileById( file.getId() ).isLocked() );
    // no token left behind: the file can be locked and unlocked again
    repo.lockFile( file.getId(), "again" );
    assertTrue( repo.getFileById( file.getId() ).isLocked() );
    repo.unlockFile( file.getId() );
    assertFalse( repo.getFileById( file.getId() ).isLocked() );
  }

  @Test
  public void aRolledBackDeleteLeavesTheFileInPlace() {
    inFailingTransaction( () -> repo.deleteFile( file.getId(), null ) );
    assertEquals( file.getPath(), repo.getFileById( file.getId() ).getPath() );
    assertEquals( 0, repo.getDeletedFiles().size() );
  }

  @Test
  public void aRolledBackUndeleteLeavesTheFileInTheTrash() {
    repo.deleteFile( file.getId(), null );
    inFailingTransaction( () -> repo.undeleteFile( file.getId(), null ) );
    assertEquals( 1, repo.getDeletedFiles().size() );
  }

  @Test
  public void aRolledBackAclChangeLeavesTheAclAsItWas() {
    RepositoryFileAcl before = repo.getAcl( file.getId() );
    inFailingTransaction( () -> repo.updateAcl( new RepositoryFileAcl.Builder( before ).entriesInheriting( false )
      .ace( new RepositoryFileSid( userNameUtils.getPrincipleId( acme, USERNAME_SUZY ) ),
        RepositoryFilePermission.READ ).build() ) );
    RepositoryFileAcl after = repo.getAcl( file.getId() );
    assertEquals( before.isEntriesInheriting(), after.isEntriesInheriting() );
    assertEquals( before.getAces(), after.getAces() );
    assertEquals( before.getOwner(), after.getOwner() );
  }

  /** Jackrabbit 2 decided on committed state, so this always worked; on Oak the ACL applies at its save. */
  @Test
  public void anOwnerCanTakeAwayTheirOwnWriteAccess() {
    int versions = repo.getVersionSummaries( file.getId() ).size();
    repo.updateAcl( new RepositoryFileAcl.Builder( file.getId(),
      new RepositoryFileSid( userNameUtils.getPrincipleId( acme, USERNAME_ADMIN ) ) ).entriesInheriting( false )
      .ace( new RepositoryFileSid( userNameUtils.getPrincipleId( acme, USERNAME_SUZY ) ),
        EnumSet.of( RepositoryFilePermission.READ ) ).build() );
    assertFalse( repo.hasAccess( file.getPath(), EnumSet.of( RepositoryFilePermission.WRITE ) ) );
    assertEquals( versions + 1, repo.getVersionSummaries( file.getId() ).size() );
  }
}
