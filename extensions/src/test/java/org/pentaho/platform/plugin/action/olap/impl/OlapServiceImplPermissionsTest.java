/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.plugin.action.olap.impl;

import mondrian.olap.MondrianServer;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.Mock;
import org.mockito.MockedConstruction;
import org.mockito.junit.MockitoJUnitRunner;
import org.pentaho.platform.api.engine.IPentahoSession;
import org.pentaho.platform.api.repository2.unified.IAclNodeHelper;
import org.pentaho.platform.api.repository2.unified.IUnifiedRepository;
import org.pentaho.platform.api.repository2.unified.RepositoryFile;
import org.pentaho.platform.api.repository2.unified.RepositoryFilePermission;
import org.pentaho.platform.api.repository2.unified.UnifiedRepositoryException;
import org.pentaho.platform.engine.core.system.PentahoSessionHolder;
import org.pentaho.platform.engine.core.system.StandaloneSession;
import org.pentaho.platform.plugin.action.olap.IOlapServiceException;
import org.pentaho.platform.plugin.services.importexport.legacy.MondrianCatalogRepositoryHelper;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Properties;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mockConstruction;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.pentaho.platform.api.repository2.unified.RepositoryFilePermission.DELETE;
import static org.pentaho.platform.api.repository2.unified.RepositoryFilePermission.READ;
import static org.pentaho.platform.api.repository2.unified.RepositoryFilePermission.WRITE;

/**
 * The service goes by the permissions of a catalog's folder and by those set for the data source.
 */
@RunWith( MockitoJUnitRunner.Silent.class )
public class OlapServiceImplPermissionsTest {

  private static final String DATA_SOURCE_INFO = "Provider=mondrian;DataSource=SampleData";

  @Mock private IUnifiedRepository repository;
  @Mock private MondrianServer server;
  @Mock private MondrianCatalogRepositoryHelper helper;

  private final IPentahoSession user = new StandaloneSession( "suzy" );
  private final IPentahoSession caller = new StandaloneSession( "caller" );

  /** What the user may do with the data source "sales" */
  private final Set<RepositoryFilePermission> sales = new HashSet<>();
  private OlapServiceImpl service;

  @Before
  public void setUp() {
    PentahoSessionHolder.setSession( caller );

    when( helper.getHostedCatalogs() ).thenReturn( Arrays.asList( "open", "sales" ) );
    when( helper.getOlap4jServers() ).thenReturn( Collections.singletonList( "remote" ) );
    when( helper.hasAccess( anyString(), any(), any() ) ).thenReturn( true );
    for ( String name : helper.getHostedCatalogs() ) {
      when( helper.getMondrianCatalogFile( name ) ).thenReturn( file( name ) );
    }

    service = new OlapServiceImpl( repository, server );
    service.setHelper( helper );
    service.setAclHelper( new DataSources() );
  }

  @After
  public void tearDown() {
    PentahoSessionHolder.removeSession();
  }

  private static RepositoryFile file( String name ) {
    return new RepositoryFile.Builder( name, name ).path( "/etc/mondrian/" + name ).folder( true ).build();
  }

  private class DataSources implements IAclNodeHelper {
    @Override public boolean canAccess( RepositoryFile file, EnumSet<RepositoryFilePermission> permissions ) {
      assertSame( "asked as somebody else", user, PentahoSessionHolder.getSession() );
      return !file.getName().equals( "sales" ) || sales.containsAll( permissions );
    }

    @Override public org.pentaho.platform.api.repository2.unified.RepositoryFileAcl getAclFor( RepositoryFile file ) {
      throw new UnsupportedOperationException();
    }

    @Override public void setAclFor( RepositoryFile file,
                                     org.pentaho.platform.api.repository2.unified.RepositoryFileAcl acl ) {
      throw new UnsupportedOperationException();
    }

    @Override public void removeAclFor( RepositoryFile file ) {
      throw new UnsupportedOperationException();
    }
  }

  private static InputStream schema() {
    return new ByteArrayInputStream( new byte[ 0 ] );
  }

  private void assertDenied( Runnable action ) {
    try {
      action.run();
      fail( "allowed" );
    } catch ( IOlapServiceException e ) {
      assertEquals( IOlapServiceException.Reason.ACCESS_DENIED, e.getReason() );
      assertTrue( e.getMessage(), e.getMessage().contains( "necessary permission for the data source sales" ) );
    }
  }

  @Test
  public void aClosedCatalogIsNotListed() {
    assertEquals( Arrays.asList( "open", "remote" ), service.getCatalogNames( user ) );
    assertSame( "the caller's session is back", caller, PentahoSessionHolder.getSession() );

    sales.add( READ );
    assertEquals( Arrays.asList( "open", "remote", "sales" ), service.getCatalogNames( user ) );

    // taken away while the user is signed in
    sales.clear();
    assertEquals( Arrays.asList( "open", "remote" ), service.getCatalogNames( user ) );
  }

  @Test
  public void aClosedCatalogIsNotOpened() {
    sales.addAll( EnumSet.of( WRITE, DELETE ) );
    assertDenied( () -> service.getConnection( "sales", user ) );
    verifyNoInteractions( server );
  }

  @Test
  public void replacingNeedsWrite() throws Exception {
    sales.addAll( EnumSet.of( READ, DELETE ) );
    assertDenied( () -> service.addHostedCatalog( "sales", DATA_SOURCE_INFO, schema(), true, user ) );
    assertDenied( () -> service.addOlap4jCatalog( "sales", "c", "u", "u", "p", new Properties(), true, user ) );
    verify( helper, never() ).addHostedCatalog( any(), any(), any() );
    verify( helper, never() ).addOlap4jServer( any(), any(), any(), any(), any(), any() );

    sales.add( WRITE );
    assertEquals( "sales", publishedAs( () -> service.addHostedCatalog( "sales", DATA_SOURCE_INFO, schema(), true,
      user ) ) );
  }

  /**
   * 10.1 stores a catalog through a helper of its own instead of the one set for the service.
   *
   * @return the name the catalog was stored under
   */
  private String publishedAs( Runnable action ) throws Exception {
    try ( MockedConstruction<MondrianCatalogRepositoryHelper> made =
            mockConstruction( MondrianCatalogRepositoryHelper.class ) ) {
      action.run();
      assertEquals( 1, made.constructed().size() );
      final org.mockito.ArgumentCaptor<String> name = org.mockito.ArgumentCaptor.forClass( String.class );
      verify( made.constructed().get( 0 ) ).addHostedCatalog( any(), name.capture(), eq( DATA_SOURCE_INFO ) );
      return name.getValue();
    }
  }

  @Test
  public void deletingNeedsDelete() {
    sales.addAll( EnumSet.of( READ, WRITE ) );
    assertDenied( () -> service.removeCatalog( "sales", user ) );
    verify( helper, never() ).deleteCatalog( any() );

    sales.add( DELETE );
    service.removeCatalog( "sales", user );
    verify( helper ).deleteCatalog( "sales" );
  }

  @Test
  public void theFolderStillCounts() {
    sales.addAll( EnumSet.allOf( RepositoryFilePermission.class ) );
    when( helper.hasAccess( eq( "sales" ), any(), any() ) ).thenReturn( false );
    assertFalse( service.getCatalogNames( user ).contains( "sales" ) );
    assertDenied( () -> service.getConnection( "sales", user ) );
    assertDenied( () -> service.addHostedCatalog( "sales", DATA_SOURCE_INFO, schema(), true, user ) );
    assertDenied( () -> service.removeCatalog( "sales", user ) );
  }

  @Test
  public void aNewCatalogNeedsOnlyTheFoldersPermission() throws Exception {
    assertEquals( "new", publishedAs( () -> service.addHostedCatalog( "new", DATA_SOURCE_INFO, schema(), false,
      user ) ) );
  }

  @Test
  public void aCatalogWithUnreadablePermissionsIsClosedAndTheOthersStay() {
    when( helper.hasAccess( eq( "sales" ), any(), any() ) ).thenThrow( new IOlapServiceException( "broken" ) );
    assertEquals( Arrays.asList( "open", "remote" ), service.getCatalogNames( user ) );
    assertDenied( () -> service.getConnection( "sales", user ) );
  }

  @Test
  public void aCatalogThatCannotBeLookedUpIsClosed() {
    sales.add( READ );
    when( helper.getMondrianCatalogFile( "sales" ) ).thenThrow( new UnifiedRepositoryException( "broken" ) );
    assertEquals( Arrays.asList( "open", "remote" ), service.getCatalogNames( user ) );
  }

  @Test
  public void theServerItselfHasNoSession() {
    final List<String> names = service.getCatalogNames( null );
    assertEquals( Arrays.asList( "open", "remote", "sales" ), names );
  }
}
