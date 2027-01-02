/*!
 *
 * This program is free software; you can redistribute it and/or modify it under the
 * terms of the GNU General Public License, version 2 as published by the Free Software
 * Foundation.
 *
 * You should have received a copy of the GNU General Public License along with this
 * program; if not, you can obtain a copy at http://www.gnu.org/licenses/gpl-2.0.html
 * or from the Free Software Foundation, Inc.,
 * 51 Franklin Street, Fifth Floor, Boston, MA 02110-1301 USA.
 *
 * This program is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY;
 * without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.
 * See the GNU General Public License for more details.
 *
 *
 * Copyright (c) 2002-2020 Hitachi Vantara. All rights reserved.
 *
 */

package org.pentaho.platform.repository2.unified.webservices;

import junit.framework.TestCase;
import org.pentaho.platform.api.repository2.unified.IUnifiedRepository;
import org.pentaho.platform.api.repository2.unified.RepositoryFile;
import org.pentaho.platform.api.repository2.unified.data.simple.SimpleRepositoryFileData;
import org.pentaho.platform.api.repository2.unified.webservices.StringKeyStringValueDto;
import org.pentaho.test.platform.repository2.unified.MockUnifiedRepository;

import java.io.ByteArrayInputStream;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Test class for DefaultUnifiedRepositoryWebService
 * 
 * @author <a href="mailto:dkincade@pentaho.com">David M. Kincade</a>
 */
public class DefaultUnifiedRepositoryWebServiceTest extends TestCase {
  private IUnifiedRepository repository;
  private IUnifiedRepositoryWebService repositoryWS;

  /** CWBA-1155: the server always publishes its plugin access; here, one with nothing guarded. */
  private org.pentaho.platform.api.engine.IPentahoObjectRegistration pluginAccess;

  public void setUp() throws Exception {
    pluginAccess = org.pentaho.platform.engine.core.system.PentahoSystem.registerObject(
      (com.crosswalkdata.platform.api.permissions.IPluginAccess) ( user, file ) -> java.util.Optional.empty(),
      org.pentaho.platform.api.engine.IPentahoRegistrableObjectFactory.Types.INTERFACES );
    repository = new MockUnifiedRepository( new MockUserProvider() );
    repositoryWS = new DefaultUnifiedRepositoryWebService( repository );
  }

  @Override
  public void tearDown() throws Exception {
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

  private static DefaultUnifiedRepositoryWebService viewOnly( IUnifiedRepository repo,
                                                              IPlatformMimeResolver mimeResolver ) {
    return new DefaultUnifiedRepositoryWebService( repo, mimeResolver ) {
      @Override
      protected com.crosswalkdata.platform.repository.PluginFileTypes pluginTypes() {
        return new com.crosswalkdata.platform.repository.PluginFileTypes( repo, VIEW_ONLY, () -> false );
      }
    };
  }

  public void testMovingOrCopyingToANewNameOfAGuardedTypeNeedsItsEditPermission() {
    IUnifiedRepository repositoryMock = mock( IUnifiedRepository.class );
    IPlatformMimeResolver mimeResolver = mock( IPlatformMimeResolver.class );
    when( mimeResolver.resolveMimeForFileName( anyString() ) ).thenReturn( "text/plain" );
    when( repositoryMock.getFileById( "notes" ) )
      .thenReturn( new RepositoryFile.Builder( "notes", "notes.txt" ).path( "/public/notes.txt" ).build() );
    DefaultUnifiedRepositoryWebService ws = viewOnly( repositoryMock, mimeResolver );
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

  public void testSavingAFileUnderANameOfAGuardedTypeNeedsItsEditPermission() {
    IUnifiedRepository repositoryMock = mock( IUnifiedRepository.class );
    IPlatformMimeResolver mimeResolver = mock( IPlatformMimeResolver.class );
    when( repositoryMock.getFileById( "notes" ) )
      .thenReturn( new RepositoryFile.Builder( "notes", "notes.txt" ).path( "/public/notes.txt" ).build() );
    DefaultUnifiedRepositoryWebService ws = viewOnly( repositoryMock, mimeResolver );
    RepositoryFileDto renamed =
      new RepositoryFileAdapter().marshal( new RepositoryFile.Builder( "notes", "x.ktr" ).build() );
    try {
      ws.updateFile( renamed, createNodeRepositoryFileDataDto(), "msg" );
      fail( "a save that renames to .ktr needs edit" );
    } catch ( org.pentaho.platform.api.repository2.unified.UnifiedRepositoryAccessDeniedException e ) {
      assertEquals( "You need the Design pipelines permission", e.getMessage() );
    }
    verify( repositoryMock, never() ).updateFile( any(), any(), anyString() );
  }

  public void testWithoutThePluginAccessFilesAreRefusedToNonAdministrators() {
    pluginAccess.remove();
    pluginAccess = org.pentaho.platform.engine.core.system.PentahoSystem.registerObject( new Object() );
    IUnifiedRepository repositoryMock = mock( IUnifiedRepository.class );
    when( repositoryMock.getFileById( "notes" ) )
      .thenReturn( new RepositoryFile.Builder( "notes", "notes.txt" ).path( "/public/notes.txt" ).build() );
    DefaultUnifiedRepositoryWebService ws =
      new DefaultUnifiedRepositoryWebService( repositoryMock, mock( IPlatformMimeResolver.class ) );
    try {
      ws.getDataAsNodeForRead( "notes" );
      fail( "refused: can't be checked" );
    } catch ( org.pentaho.platform.api.repository2.unified.UnifiedRepositoryAccessDeniedException e ) {
      assertTrue( e.getMessage(), e.getMessage().contains( "can't be checked" ) );
    }
    verify( repositoryMock, never() ).getDataForRead( any(), any() );
  }

  public void testFileMetadata() throws Exception {
    final RepositoryFile testfile =
        repository.createFile( repository.getFile( "/etc" ).getId(), new RepositoryFile.Builder( "testfile" ).build(),
            new SimpleRepositoryFileData( new ByteArrayInputStream( "test".getBytes() ),
              "UTF-8", "text/plain" ), null );
    //CHECKSTYLE IGNORE AvoidNestedBlocks FOR NEXT 3 LINES
    {
      // Make sure the repository is setup correctly
      assertNotNull( testfile );
      assertNotNull( testfile.getId() );
      final Map<String, Serializable> fileMetadata = repository.getFileMetadata( testfile.getId() );
      assertNotNull( fileMetadata );
      assertEquals( 0, fileMetadata.size() );
    }

    final List<StringKeyStringValueDto> metadata = new ArrayList<StringKeyStringValueDto>();
    metadata.add( new StringKeyStringValueDto( "sample key", "sample value" ) );
    metadata.add( new StringKeyStringValueDto( "complex key?", "\"an even more 'complex' value\"! {and them some}" ) );

    repositoryWS.setFileMetadata( testfile.getId().toString(), metadata );
    //CHECKSTYLE IGNORE AvoidNestedBlocks FOR NEXT 3 LINES
    {
      // Make sure the repository sees the metadata
      assertNotNull( testfile );
      assertNotNull( testfile.getId() );
      final Map<String, Serializable> fileMetadata = repository.getFileMetadata( testfile.getId() );
      assertNotNull( fileMetadata );
      assertEquals( 2, fileMetadata.size() );
    }
    //CHECKSTYLE IGNORE AvoidNestedBlocks FOR NEXT 3 LINES
    {
      // Make sure we can get the same metadata back via the web service
      final List<StringKeyStringValueDto> fileMetadata = repositoryWS.getFileMetadata( testfile.getId().toString() );
      assertNotNull( fileMetadata );
      assertEquals( 2, fileMetadata.size() );
      assertTrue( metadata.get( 0 ).equals( fileMetadata.get( 0 ) ) || metadata.get( 0 )
        .equals( fileMetadata.get( 1 ) ) );
      assertTrue( metadata.get( 1 ).equals( fileMetadata.get( 0 ) ) || metadata.get( 1 )
        .equals( fileMetadata.get( 1 ) ) );
    }
  }

  public void testGetDeletedFiles() throws Exception {

    repository.createFile( repository.getFile( "/etc" ).getId(), new RepositoryFile.Builder( "firstFileToDelete" ).build(),
      new SimpleRepositoryFileData( new ByteArrayInputStream( "test".getBytes() ),
        "UTF-8", "text/plain" ), null );
    repository.createFile( repository.getFile( "/etc" ).getId(), new RepositoryFile.Builder( "secondFileToDelete" ).build(),
      new SimpleRepositoryFileData( new ByteArrayInputStream( "test".getBytes() ),
        "UTF-8", "text/plain" ), null );

    List<RepositoryFile> expectedList = new ArrayList<>();
    expectedList.add( repository.getFile( "/etc/firstFileToDelete" ) );
    expectedList.add( repository.getFile( "/etc/secondFileToDelete" ) );

    repository.deleteFile( repository.getFile( "/etc/secondFileToDelete" ).getId(), null );
    repository.deleteFile( repository.getFile( "/etc/firstFileToDelete" ).getId(), null );

    List<RepositoryFile> list = repository.getDeletedFiles();
    assertEquals( 2, list.size() );
    assertEquals( list, expectedList );
  }

  /**
   * Mock ICurrentUserProvider for testing
   */
  private class MockUserProvider implements MockUnifiedRepository.ICurrentUserProvider {
    @Override
    public String getUser() {
      return MockUnifiedRepository.root().getName();
    }

    @Override
    public List<String> getRoles() {
      return new ArrayList<String>();
    }
  }
}
