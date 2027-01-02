/* SPDX-FileCopyrightText: 2027 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.repository2.unified.webservices;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.pentaho.platform.api.engine.IPentahoObjectRegistration;
import org.pentaho.platform.api.engine.IPentahoRegistrableObjectFactory;
import org.pentaho.platform.api.repository2.unified.IUnifiedRepository;
import org.pentaho.platform.api.repository2.unified.RepositoryFile;
import org.pentaho.platform.api.repository2.unified.webservices.NodeRepositoryFileDataDto;
import org.pentaho.platform.api.repository2.unified.webservices.RepositoryFileDto;
import org.pentaho.platform.engine.core.system.PentahoSystem;

import java.util.List;

/**
 * CWBA-1155 review (b7caed95e1): the repository web service checks the plugin-guarded type of a new name, and refuses
 * what it can't check. These tests of that commit use Mockito, which helix-10.1's DefaultUnifiedRepositoryWebServiceTest
 * (a TestCase over MockUnifiedRepository) doesn't, so they are a class of their own here.
 */
public class DefaultUnifiedRepositoryWebServicePluginTypesTest {

  /** The server always publishes its plugin access; here, one with nothing guarded. */
  private IPentahoObjectRegistration pluginAccess;

  @Before
  public void setUp() {
    pluginAccess = PentahoSystem.registerObject(
      (com.crosswalkdata.platform.api.permissions.IPluginAccess) ( user, file ) -> java.util.Optional.empty(),
      IPentahoRegistrableObjectFactory.Types.INTERFACES );
  }

  @After
  public void tearDown() {
    pluginAccess.remove();
  }

  // CWBA-1155 review: a new name can give a file a guarded type

  /** ktr guarded; this user may view it but not edit it. */
  private static final com.crosswalkdata.platform.api.permissions.IPluginAccess VIEW_ONLY =
    new com.crosswalkdata.platform.api.permissions.IPluginAccess() {
      @Override
      public java.util.Optional<Missing> missingToRun( String userName, String filePath ) {
        return java.util.Optional.empty();
      }

      @Override
      public java.util.Set<String> guardedTypes() {
        return java.util.Set.of( "ktr" );
      }

      @Override
      public java.util.Optional<Missing> missingForCurrentUser( String filePath, String action ) {
        return filePath.endsWith( ".ktr" ) && action.equals( "edit" )
          ? java.util.Optional.of( new Missing( "pipelines.design", "Design pipelines", "studio-pipelines" ) )
          : java.util.Optional.empty();
      }
    };

  private static DefaultUnifiedRepositoryWebService viewOnly( IUnifiedRepository repo ) {
    return new DefaultUnifiedRepositoryWebService( repo ) {
      @Override
      protected com.crosswalkdata.platform.repository.PluginFileTypes pluginTypes() {
        return new com.crosswalkdata.platform.repository.PluginFileTypes( repo, VIEW_ONLY, () -> false );
      }
    };
  }

  @Test
  public void testMovingOrCopyingToANewNameOfAGuardedTypeNeedsItsEditPermission() {
    IUnifiedRepository repositoryMock = mock( IUnifiedRepository.class );
    when( repositoryMock.getFileById( "notes" ) )
      .thenReturn( new RepositoryFile.Builder( "notes", "notes.txt" ).path( "/public/notes.txt" ).build() );
    DefaultUnifiedRepositoryWebService ws = viewOnly( repositoryMock );
    for ( Runnable call : List.<Runnable>of( () -> ws.moveFile( "notes", "/public/x.ktr", "msg" ),
      () -> ws.copyFile( "notes", "/public/x.ktr", "msg" ) ) ) {
      try {
        call.run();
        fail( "a .ktr made by a new name needs edit" );
      } catch ( org.pentaho.platform.api.repository2.unified.UnifiedRepositoryAccessDeniedException e ) {
        assertEquals( "You need the Design pipelines permission", e.getMessage() );
      }
    }
    verify( repositoryMock, never() ).moveFile( any(), anyString(), anyString() );
    verify( repositoryMock, never() ).copyFile( any(), anyString(), anyString() );
    ws.moveFile( "notes", "/public/notes2.txt", "msg" );
    verify( repositoryMock ).moveFile( "notes", "/public/notes2.txt", "msg" );
  }

  @Test
  public void testSavingAFileUnderANameOfAGuardedTypeNeedsItsEditPermission() {
    IUnifiedRepository repositoryMock = mock( IUnifiedRepository.class );
    when( repositoryMock.getFileById( "notes" ) )
      .thenReturn( new RepositoryFile.Builder( "notes", "notes.txt" ).path( "/public/notes.txt" ).build() );
    DefaultUnifiedRepositoryWebService ws = viewOnly( repositoryMock );
    RepositoryFileDto renamed =
      new RepositoryFileAdapter().marshal( new RepositoryFile.Builder( "notes", "x.ktr" ).build() );
    try {
      ws.updateFile( renamed, new NodeRepositoryFileDataDto(), "msg" );
      fail( "a save that renames to .ktr needs edit" );
    } catch ( org.pentaho.platform.api.repository2.unified.UnifiedRepositoryAccessDeniedException e ) {
      assertEquals( "You need the Design pipelines permission", e.getMessage() );
    }
    verify( repositoryMock, never() ).updateFile( any(), any(), anyString() );
  }

  @Test
  public void testWithoutThePluginAccessFilesAreRefusedToNonAdministrators() {
    pluginAccess.remove();
    pluginAccess = PentahoSystem.registerObject( new Object() );
    IUnifiedRepository repositoryMock = mock( IUnifiedRepository.class );
    when( repositoryMock.getFileById( "notes" ) )
      .thenReturn( new RepositoryFile.Builder( "notes", "notes.txt" ).path( "/public/notes.txt" ).build() );
    DefaultUnifiedRepositoryWebService ws =
      new DefaultUnifiedRepositoryWebService( repositoryMock );
    try {
      ws.getDataAsNodeForRead( "notes" );
      fail( "refused: can't be checked" );
    } catch ( org.pentaho.platform.api.repository2.unified.UnifiedRepositoryAccessDeniedException e ) {
      assertTrue( e.getMessage(), e.getMessage().contains( "can't be checked" ) );
    }
    verify( repositoryMock, never() ).getDataForRead( any(), any() );
  }
}
