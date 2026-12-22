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

package org.pentaho.platform.repository2.unified;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.pentaho.platform.api.engine.IAuthorizationPolicy;
import org.pentaho.platform.api.engine.ISecurityHelper;
import org.pentaho.platform.api.repository2.unified.IUnifiedRepository;
import org.pentaho.platform.api.repository2.unified.RepositoryFile;
import org.pentaho.platform.api.repository2.unified.RepositoryFileAcl;
import org.pentaho.platform.api.repository2.unified.RepositoryFilePermission;
import org.pentaho.platform.api.repository2.unified.RepositoryFileSid;
import org.pentaho.platform.api.repository2.unified.RepositoryRequest;
import org.pentaho.platform.api.repository2.unified.data.node.DataNode;
import org.pentaho.platform.api.repository2.unified.data.node.NodeRepositoryFileData;
import org.pentaho.platform.api.repository2.unified.data.simple.SimpleRepositoryFileData;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.engine.security.SecurityHelper;

import java.io.Serializable;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.Callable;

import static org.junit.Assert.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

/** The repository that every caller gets goes by the permissions of the data source a file belongs to. */
public class DataSourcePermissionsTest {
  private static final String SCHEMA = "/etc/mondrian/Ref/schema.xml";
  private static final Class<SimpleRepositoryFileData> SIMPLE = SimpleRepositoryFileData.class;

  private final IUnifiedRepository stored = mock( IUnifiedRepository.class );
  private final IUnifiedRepository repository = new ExceptionLoggingDecorator( stored, Map.of() );
  private Set<RepositoryFilePermission> granted = Set.of();

  @Before
  public void setUp() throws Exception {
    ISecurityHelper security = mock( ISecurityHelper.class );
    when( security.runAsSystem( any() ) ).thenAnswer( call -> ( (Callable<?>) call.getArgument( 0 ) ).call() );
    SecurityHelper.setMockInstance( security );
    PentahoSystem.registerObject( mock( IAuthorizationPolicy.class ) );
    for ( String path : List.of( "/etc/mondrian", "/etc/mondrian/Ref", SCHEMA, "/etc/mondrian/Open/schema.xml",
      "/etc/mondrian/Open", "/etc/metadata", "/etc/metadata/domain", "/etc/metadata/texts", "/public/schema.xml" ) ) {
      RepositoryFile file = file( path );
      if ( path.endsWith( "Ref" ) || path.endsWith( "Open" ) ) {
        file = new RepositoryFile.Builder( file ).folder( true ).build();
      }
      when( stored.getFile( path ) ).thenReturn( file );
      when( stored.getFileById( path ) ).thenReturn( file );
    }
    when( stored.getFileMetadata( any( Serializable.class ) ) ).thenReturn( Map.of() );
    when( stored.getFileMetadata( "/etc/metadata/domain" ) ).thenReturn(
      Map.of( "domain-id", "Sales", "file-type", "domain" ) );
    when( stored.getFileMetadata( "/etc/metadata/texts" ) ).thenReturn(
      Map.of( "domain-id", "Sales", "file-type", "locale" ) );
    List<RepositoryFile> domainFiles = List.of( file( "/etc/metadata/domain" ), file( "/etc/metadata/texts" ) );
    when( stored.getChildren( "/etc/metadata" ) ).thenReturn( domainFiles );
    permissionsOf( "/etc/mondrian/Ref" );
    permissionsOf( "/etc/metadata/domain" );
  }

  @After
  public void tearDown() {
    SecurityHelper.setMockInstance( null );
    PentahoSystem.clearObjectFactory();
  }

  private static RepositoryFile file( String path ) {
    return new RepositoryFile.Builder( path, path.substring( path.lastIndexOf( '/' ) + 1 ) ).path( path ).build();
  }

  private void permissionsOf( String path ) {
    DataNode data = new DataNode( "acl node" );
    data.setProperty( "IS_ACL_NODE", true );
    RepositoryFile node = new RepositoryFile.Builder( "acl", "acl" ).path( "/acl" ).build();
    when( stored.getReferrers( path ) ).thenReturn( List.of( node ) );
    when( stored.getDataForRead( "acl", NodeRepositoryFileData.class ) ).thenReturn( new NodeRepositoryFileData( data ) );
    when( stored.getFileById( "acl" ) ).thenAnswer( call -> granted.isEmpty() ? null : node );
    when( stored.getAcl( "acl" ) ).thenReturn(
      new RepositoryFileAcl.Builder( "acl", "admin", RepositoryFileSid.Type.USER ).build() );
    when( stored.hasAccess( eq( "/acl" ), any() ) ).thenAnswer(
      call -> granted.containsAll( (EnumSet<?>) call.getArgument( 1 ) ) );
  }

  private static void refused( Runnable call ) {
    assertThrows( DataSourceFileRefusedException.class, call::run );
  }

  private void changesAreRefused() {
    RepositoryFileAcl acl =
      new RepositoryFileAcl.Builder( SCHEMA, "someone", RepositoryFileSid.Type.USER ).build();
    refused( () -> repository.createFile( "/etc/mondrian/Ref", file( "/new" ), null, null ) );
    refused( () -> repository.createFolder( "/etc/mondrian/Ref", file( "/new" ), null ) );
    refused( () -> repository.updateFile( file( SCHEMA ), null, null ) );
    refused( () -> repository.updateAcl( acl ) );
    refused( () -> repository.setFileMetadata( SCHEMA, Map.of() ) );
    refused( () -> repository.setLocalePropertiesForFileByPath( SCHEMA, "en", new Properties() ) );
    refused( () -> repository.restoreFileAtVersion( SCHEMA, "1", null ) );
    refused( () -> repository.moveFile( SCHEMA, "/home/someone", null ) );
    refused( () -> repository.deleteFile( SCHEMA, null ) );
    refused( () -> repository.deleteFile( "/etc/mondrian/Ref", true, null ) );
  }

  @Test
  public void aClosedModelCantBeReadOrChanged() {
    refused( () -> repository.getDataForRead( SCHEMA, SIMPLE ) );
    refused( () -> repository.getDataForExecute( SCHEMA, SIMPLE ) );
    refused( () -> repository.getDataAtVersionForRead( SCHEMA, "1", SIMPLE ) );
    refused( () -> repository.getDataForReadInBatch( List.of( file( "/public/schema.xml" ), file( SCHEMA ) ), SIMPLE ) );
    refused( () -> repository.copyFile( SCHEMA, "/home/someone", null ) );
    changesAreRefused();
    verify( stored, never() ).getDataForRead( SCHEMA, SIMPLE );
    verify( stored, never() ).moveFile( any(), any(), any() );
  }

  @Test
  public void readPermissionIsForReadingOnly() {
    granted = Set.of( RepositoryFilePermission.READ );
    repository.getDataForRead( SCHEMA, SIMPLE );
    verify( stored ).getDataForRead( SCHEMA, SIMPLE );
    changesAreRefused();
  }

  @Test
  public void changingAndDeletingTakeTheirOwnPermission() {
    granted = Set.of( RepositoryFilePermission.READ, RepositoryFilePermission.WRITE );
    repository.updateFile( file( SCHEMA ), null, null );
    refused( () -> repository.deleteFile( SCHEMA, null ) );
    granted = Set.of( RepositoryFilePermission.DELETE );
    repository.deleteFile( SCHEMA, true, null );
    verify( stored ).deleteFile( SCHEMA, true, null );
    refused( () -> repository.deleteFile( SCHEMA, null ) ); // it could be read in the trash
  }

  @Test
  public void movingKeepsThePermissions() {
    granted = Set.of( RepositoryFilePermission.values() );
    for ( String path : List.of( SCHEMA, "/etc/mondrian/Ref", "/etc/metadata/domain", "/etc/metadata/texts" ) ) {
      for ( String place : List.of( "/home/someone", "/home/someone/new", "/etc/mondrian/Open" ) ) {
        refused( () -> repository.moveFile( path, place, null ) );
      }
    }
    verify( stored, never() ).moveFile( any(), any(), any() );
    repository.moveFile( "/etc/mondrian/Ref", "/etc/mondrian/Ref2", null );
    repository.moveFile( "/etc/mondrian/Open/schema.xml", "/home/someone", null );
    granted = Set.of( RepositoryFilePermission.READ );
    refused( () -> repository.moveFile( "/public/schema.xml", "/etc/mondrian/Ref", null ) );
    refused( () -> repository.copyFile( "/public/schema.xml", SCHEMA, null ) );
  }

  @Test
  public void aDataSourceIsClosedWhenItsPermissionsCantBeRead() {
    granted = Set.of( RepositoryFilePermission.values() );
    when( stored.getReferrers( "/etc/mondrian/Ref" ) ).thenThrow( new IllegalStateException( "no answer" ) );
    refused( () -> repository.getDataForRead( SCHEMA, SIMPLE ) );
    changesAreRefused();
  }

  @Test
  public void otherFilesCostOneLookUpAndListingsNone() {
    clearInvocations( stored );
    repository.getDataForRead( "/public/schema.xml", SIMPLE );
    // one look-up for the data sources' rule, one for the system folders' rule
    verify( stored, times( 2 ) ).getFileById( "/public/schema.xml" );
    verify( stored ).getDataForRead( "/public/schema.xml", SIMPLE );
    when( stored.getFileById( "/public" ) ).thenReturn( file( "/public" ) );
    repository.getChildren( "/public" );
    verify( stored ).getChildren( any( RepositoryRequest.class ) );
    verify( stored ).getFileById( "/public" ); // the system folders' rule looks at the folder listed; this rule doesn't
    verifyNoMoreInteractions( stored );
  }

  @Test
  public void theTextsOfADomainGoByItsPermissions() {
    refused( () -> repository.getDataForRead( "/etc/metadata/domain", SIMPLE ) );
    refused( () -> repository.getDataForRead( "/etc/metadata/texts", SIMPLE ) );
    RepositoryFile annotations = new RepositoryFile.Builder( "annotations", "annotations" ).path( "/etc/metadata/d1-annotations" ).build();
    when( stored.getFileById( "annotations" ) ).thenReturn( annotations );
    when( stored.getFile( "/etc/metadata/d1-annotations" ) ).thenReturn( annotations );
    RepositoryFile domain = stored.getFile( "/etc/metadata/domain" );
    when( stored.getFileById( "d1" ) ).thenReturn( domain );
    refused( () -> repository.getDataForRead( "annotations", SIMPLE ) );
    refused( () -> repository.getDataAtVersionForRead( "/etc/metadata/domain", "1", SIMPLE ) );
    refused( () -> repository.copyFile( "/etc/metadata/domain", "/home/someone", null ) );
    refused( () -> repository.updateFile( file( "/etc/metadata/domain" ), null, null ) );
    refused( () -> repository.restoreFileAtVersion( "/etc/metadata/domain", "1", null ) );
    refused( () -> repository.deleteFile( "/etc/metadata/domain", true, null ) );
    granted = Set.of( RepositoryFilePermission.READ );
    repository.getDataForRead( "/etc/metadata/texts", SIMPLE );
    refused( () -> repository.updateFile( file( "/etc/metadata/domain" ), null, null ) );
    refused( () -> repository.updateFile( file( "/etc/metadata/texts" ), null, null ) );
    refused( () -> repository.deleteFile( "/etc/metadata/domain", true, null ) );
    granted = Set.of( RepositoryFilePermission.READ, RepositoryFilePermission.WRITE );
    repository.updateFile( file( "/etc/metadata/domain" ), null, null );
    repository.deleteFile( "/etc/metadata/domain", true, null );
  }

  @Test
  public void aModelWithoutPermissionsOfItsOwnAndOtherFilesAreOpen() {
    repository.getDataForRead( "/etc/mondrian/Open/schema.xml", SIMPLE );
    repository.deleteFile( "/etc/mondrian/Open/schema.xml", null );
    repository.getDataForRead( "/public/schema.xml", SIMPLE );
    repository.createFile( "/etc/mondrian", file( "/New" ), null, null );
  }

  @Test
  public void aDatasetFileForAdministratorsIsKeptForThem() {
    String lineage = "/etc/datasets/lineage.json";
    String dataset = "/etc/datasets/d1/dataset.json";
    for ( String path : List.of( lineage, dataset ) ) {
      when( stored.getFile( path ) ).thenReturn( file( path ) );
      when( stored.getFileById( path ) ).thenReturn( file( path ) );
    }
    when( stored.getAcl( lineage ) ).thenReturn( new RepositoryFileAcl.Builder( lineage, "admin", RepositoryFileSid.Type.USER )
      .entriesInheriting( false ).ace( "Administrator", RepositoryFileSid.Type.ROLE, RepositoryFilePermission.ALL ).build() );
    when( stored.getAcl( dataset ) ).thenReturn( new RepositoryFileAcl.Builder( dataset, "suzy", RepositoryFileSid.Type.USER ).build() );
    // Through the repository, all of /etc/datasets is now kept for the system (SystemFolders refuses first), so this
    // rule of its own is checked directly.
    DataSourceFiles rule = new DataSourceFiles( stored );
    refused( () -> rule.checkRead( lineage ) );
    refused( () -> rule.checkCopy( lineage, "/home/someone" ) );
    refused( () -> rule.checkWrite( lineage ) );
    assertThrows( SystemFolderRefusedException.class, () -> repository.getDataForRead( lineage, SIMPLE ) );
    rule.checkRead( dataset ); // with permissions that let others in
    String empty = "/etc/datasets/d1/runs.json";
    when( stored.getFile( empty ) ).thenReturn( file( empty ) );
    when( stored.getFileById( empty ) ).thenReturn( file( empty ) );
    when( stored.getAcl( empty ) ).thenReturn( new RepositoryFileAcl.Builder( empty, "suzy", RepositoryFileSid.Type.USER )
      .entriesInheriting( false ).build() );
    rule.checkRead( empty ); // no entries at all: not one kept for administrators
    IAuthorizationPolicy administrator = mock( IAuthorizationPolicy.class );
    when( administrator.isAllowed( any() ) ).thenReturn( true );
    PentahoSystem.clearObjectFactory();
    PentahoSystem.registerObject( administrator );
    repository.getDataForRead( lineage, SIMPLE );
    verify( stored ).getDataForRead( lineage, SIMPLE );
  }
}
