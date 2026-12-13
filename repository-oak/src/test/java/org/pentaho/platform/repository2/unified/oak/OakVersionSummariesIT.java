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

import java.util.List;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.pentaho.platform.api.mt.ITenant;
import org.pentaho.platform.api.repository2.unified.RepositoryFile;
import org.pentaho.platform.api.repository2.unified.VersionSummary;
import org.pentaho.platform.api.repository2.unified.data.sample.SampleRepositoryFileData;
import org.pentaho.platform.repository2.ClientRepositoryPaths;
import org.pentaho.platform.repository2.unified.DefaultUnifiedRepositoryBase;
import org.springframework.test.context.junit4.SpringJUnit4ClassRunner;

/**
 * Oak (CWDI-210): every version of a file is listed, in the order it was made. The version history was walked through
 * Version.getSuccessors() from the root version, which on Oak's full versioning stopped after the first version.
 */
@RunWith( SpringJUnit4ClassRunner.class )
public class OakVersionSummariesIT extends DefaultUnifiedRepositoryBase {

  private RepositoryFile file;

  @Override
  @Before
  public void setUp() throws Exception {
    super.initialize( Boolean.TRUE );
    org.pentaho.platform.api.repository2.unified.IRepositoryVersionManager versioning =
      org.mockito.Mockito.mock( org.pentaho.platform.api.repository2.unified.IRepositoryVersionManager.class );
    org.mockito.Mockito.when( versioning.isVersioningEnabled( org.mockito.ArgumentMatchers.anyString() ) )
      .thenReturn( true );
    org.pentaho.platform.repository2.unified.jcr.JcrRepositoryFileUtils.setRepositoryVersionManager( versioning );
    loginAsSysTenantAdmin();
    ITenant acme = tenantManager.createTenant( systemTenant, TENANT_ID_ACME, tenantAdminRoleName,
      tenantAuthenticatedRoleName, ANONYMOUS_ROLE_NAME );
    userRoleDao.createUser( acme, USERNAME_ADMIN, PASSWORD, "", new String[] { tenantAdminRoleName } );
    login( USERNAME_ADMIN, acme, new String[] { tenantAdminRoleName, tenantAuthenticatedRoleName } );
    userRoleDao.createUser( acme, USERNAME_SUZY, PASSWORD, "", null );
    login( USERNAME_SUZY, acme, new String[] { tenantAuthenticatedRoleName } );
    file = createSampleFile( ClientRepositoryPaths.getUserHomeFolderPath( USERNAME_SUZY ), "versions.sample", "one",
      true, 1, true );
  }

  private List<String> messages() {
    return repo.getVersionSummaries( file.getId() ).stream().map( VersionSummary::getMessage ).toList();
  }

  @Test
  public void everySaveIsListedInOrder() throws Exception {
    java.util.Date created = repo.getFileById( file.getId() ).getCreatedDate();
    Thread.sleep( 20 );
    file = repo.updateFile( file, new SampleRepositoryFileData( "two", true, 2 ), "second" );
    file = repo.updateFile( file, new SampleRepositoryFileData( "three", true, 3 ), "third" );
    List<VersionSummary> all = repo.getVersionSummaries( file.getId() );
    assertEquals( 3, all.size() );
    assertEquals( java.util.Arrays.asList( null, "second", "third" ), messages() );
    // No entry for the root version: every listed version has content.
    for ( VersionSummary v : all ) {
      repo.getDataAtVersionForRead( file.getId(), v.getId(), SampleRepositoryFileData.class );
    }
    // content saves are not ACL-only changes, and each is dated when it was made (CWDI-210)
    for ( VersionSummary v : all ) {
      org.junit.Assert.assertFalse( v.getMessage(), v.isAclOnlyChange() );
    }
    org.junit.Assert.assertTrue( all.get( 0 ).getDate().getTime() <= all.get( 1 ).getDate().getTime() );
    org.junit.Assert.assertTrue( all.get( 1 ).getDate().getTime() <= all.get( 2 ).getDate().getTime() );
    // not the file's created date, as every version had before the fix
    org.junit.Assert.assertTrue( all.get( 2 ).getDate() + " after " + created, all.get( 2 ).getDate().after( created ) );
  }

  /** PDI-13724: a caller may still date a revision through the file's created date. */
  @Test
  public void aRequestedDateStillDatesTheVersion() {
    java.util.Date then = new java.util.Date( 1_500_000_000_000L );
    file = repo.updateFile( new RepositoryFile.Builder( file ).createdDate( then ).build(),
      new SampleRepositoryFileData( "two", true, 2 ), "dated" );
    List<VersionSummary> all = repo.getVersionSummaries( file.getId() );
    assertEquals( then, all.get( all.size() - 1 ).getDate() );
  }

  @Test
  public void aRestoreIsListedAfterTheVersionsBeforeIt() {
    file = repo.updateFile( file, new SampleRepositoryFileData( "two", true, 2 ), "second" );
    file = repo.updateFile( file, new SampleRepositoryFileData( "three", true, 3 ), "third" );
    java.io.Serializable first = (java.io.Serializable) repo.getVersionSummaries( file.getId() ).get( 0 ).getId();
    repo.restoreFileAtVersion( file.getId(), first, "restored" );
    assertEquals( java.util.Arrays.asList( null, "second", "third", "restored" ), messages() );
    assertEquals( "one", repo.getDataForRead( file.getId(), SampleRepositoryFileData.class ).getSampleString() );
  }
}
