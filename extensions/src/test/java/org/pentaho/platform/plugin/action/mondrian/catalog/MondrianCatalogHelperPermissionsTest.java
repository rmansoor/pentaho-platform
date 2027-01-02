/* SPDX-FileCopyrightText: 2027 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.plugin.action.mondrian.catalog;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.MockedStatic;
import org.pentaho.platform.api.engine.ICacheManager;
import org.pentaho.platform.api.engine.IPentahoSession;
import org.pentaho.platform.api.repository2.unified.IAclNodeHelper;
import org.pentaho.platform.api.repository2.unified.IUnifiedRepository;
import org.pentaho.platform.api.repository2.unified.RepositoryFile;
import org.pentaho.platform.api.repository2.unified.RepositoryFileAcl;
import org.pentaho.platform.api.repository2.unified.RepositoryFilePermission;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.plugin.action.olap.IOlapService;
import org.pentaho.platform.plugin.services.importexport.legacy.MondrianCatalogRepositoryHelper;

import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * CWBA-549 on helix-10.1: an analysis model's catalog follows the permissions of its files. Replacing a catalog takes
 * its earlier schema away, so it needs the rights to change and to delete it; removing one needs the right to delete;
 * and a catalog added without a permission list keeps the list it has. CWBA-1076: a catalog added or removed here
 * leaves the OLAP service's list of catalogs at once.
 */
public class MondrianCatalogHelperPermissionsTest {

  private static final String NAME = "Sales";

  private MockedStatic<PentahoSystem> system;
  private final IPentahoSession session = mock( IPentahoSession.class );
  private final MondrianCatalogRepositoryHelper repository = mock( MondrianCatalogRepositoryHelper.class );
  private MondrianCatalogHelper helper;
  private MondrianCatalog catalog;
  private final IOlapService olap = mock( IOlapService.class );

  @Before
  public void setUp() {
    catalog = new MondrianCatalog( NAME, "Provider=mondrian;DataSource=Sales", "mondrian:/" + NAME,
      new MondrianSchema( NAME, new ArrayList<>() ) );
    // the catalog cache already has the catalog: addCatalog doesn't load anything
    MondrianCatalogCache cache = new MondrianCatalogCache();
    cache.putCatalog( NAME, catalog );
    ICacheManager cacheManager = mock( ICacheManager.class );
    when( cacheManager.cacheEnabled( anyString() ) ).thenReturn( true );
    when( cacheManager.getFromRegionCache( anyString(), any() ) ).thenReturn( cache );
    system = mockStatic( PentahoSystem.class );
    system.when( () -> PentahoSystem.getCacheManager( any() ) ).thenReturn( cacheManager );
    system.when( () -> PentahoSystem.get( eq( IOlapService.class ), eq( "IOlapService" ), any() ) ).thenReturn( olap );

    helper = spy( new MondrianCatalogHelper() );
    doReturn( repository ).when( helper ).getMondrianCatalogRepositoryHelper();
    doReturn( List.of() ).when( helper ).getCatalogs( any() );
    doReturn( false ).when( helper ).catalogExists( any(), any() );
    doReturn( catalog ).when( helper ).getCatalog( eq( NAME ), any() );
  }

  @After
  public void tearDown() {
    system.close();
  }

  private void rights( boolean write, boolean delete ) {
    doReturn( true ).when( helper ).hasAccess( any(), eq( RepositoryFilePermission.READ ) );
    doReturn( write ).when( helper ).hasAccess( any(), eq( RepositoryFilePermission.WRITE ) );
    doReturn( delete ).when( helper ).hasAccess( any(), eq( RepositoryFilePermission.DELETE ) );
  }

  private MondrianCatalogServiceException replace() {
    return assertThrows( MondrianCatalogServiceException.class,
      () -> helper.addCatalog( new ByteArrayInputStream( new byte[ 0 ] ), catalog, true, null, session ) );
  }

  @Test
  public void replacingACatalogNeedsTheRightsToChangeAndToDeleteIt() throws Exception {
    when( repository.getMondrianCatalogFile( NAME ) ).thenReturn( mock( RepositoryFile.class ) );
    rights( true, false );
    assertEquals( MondrianCatalogServiceException.Reason.ACCESS_DENIED, replace().getReason() );
    rights( false, true );
    assertEquals( MondrianCatalogServiceException.Reason.ACCESS_DENIED, replace().getReason() );
    verify( repository, never() ).addHostedCatalog( any(), anyString(), any() );
    verify( olap, never() ).forgetCatalogList( any() );
  }

  @Test
  public void aNewCatalogNeedsNoRightsOnAnEarlierOne() throws Exception {
    when( repository.getMondrianCatalogFile( NAME ) ).thenReturn( null );
    rights( false, false );
    doNothing().when( helper ).setAclFor( anyString(), any() );
    helper.addCatalog( new ByteArrayInputStream( new byte[ 0 ] ), catalog, true, null, session );
    verify( repository ).addHostedCatalog( any(), eq( NAME ), any() );
    // CWBA-1076: the OLAP service lists it from now on
    verify( olap ).forgetCatalogList( session );
  }

  @Test
  public void withoutANewPermissionListTheCatalogKeepsItsOwn() throws Exception {
    when( repository.getMondrianCatalogFile( NAME ) ).thenReturn( null );
    rights( true, true );
    doNothing().when( helper ).setAclFor( anyString(), any() );
    helper.addCatalog( new ByteArrayInputStream( new byte[ 0 ] ), catalog, true, null, session );
    verify( helper, never() ).setAclFor( anyString(), any() );
    RepositoryFileAcl acl = mock( RepositoryFileAcl.class );
    helper.addCatalog( new ByteArrayInputStream( new byte[ 0 ] ), catalog, true, acl, session );
    verify( helper ).setAclFor( NAME, acl );
  }

  @Test
  public void removingACatalogNeedsTheRightToDeleteIt() {
    rights( true, false );
    MondrianCatalogServiceException e = assertThrows( MondrianCatalogServiceException.class,
      () -> helper.removeCatalog( NAME, session ) );
    assertEquals( MondrianCatalogServiceException.Reason.ACCESS_DENIED, e.getReason() );
  }

  // CWBA-1076: a removed catalog leaves the OLAP service's list too
  @Test
  public void removingACatalogForgetsTheOlapCatalogList() {
    rights( true, true );
    IUnifiedRepository files = mock( IUnifiedRepository.class );
    RepositoryFile folder = new RepositoryFile.Builder( "id", NAME ).path( "/etc/mondrian/" + NAME ).folder( true )
      .build();
    when( files.getFile( "/etc/mondrian/" + NAME ) ).thenReturn( folder );
    doReturn( files ).when( helper ).getRepository();
    doReturn( mock( IAclNodeHelper.class ) ).when( helper ).getAclHelper();
    helper.removeCatalog( NAME, session );
    verify( files ).deleteFile( "id", true, "" );
    verify( olap ).forgetCatalogList( session );
  }

  // A list that can't be forgotten is logged; the catalog change itself stands
  @Test
  public void aFailureToForgetTheOlapCatalogListIsOnlyLogged() {
    doThrow( new IllegalStateException( "no cache" ) ).when( olap ).forgetCatalogList( any() );
    helper.forgetOlapCatalogList( session );
    verify( olap ).forgetCatalogList( session );
  }
}
