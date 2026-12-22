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

package org.pentaho.platform.repository2.unified.webservices;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import org.pentaho.platform.api.engine.IAuthorizationPolicy;
import org.pentaho.platform.api.repository2.unified.IUnifiedRepository;
import org.pentaho.platform.api.repository2.unified.RepositoryFile;
import org.pentaho.platform.api.repository2.unified.data.node.DataNode;
import org.pentaho.platform.api.repository2.unified.data.node.NodeRepositoryFileData;
import org.pentaho.platform.api.repository2.unified.webservices.DataPropertyDto;
import org.pentaho.platform.api.repository2.unified.webservices.NodeRepositoryFileDataDto;
import org.pentaho.platform.api.repository2.unified.webservices.RepositoryFileDto;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.security.policy.rolebased.actions.AdministerSecurityAction;
import org.pentaho.platform.security.policy.rolebased.actions.UseSharedConnectionsAction;

import java.util.List;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Shared connections through the repository web service: their passwords go only to those who may use them. */
public class SharedConnectionPasswordsTest {
  private static final String CONNECTION = "c1";
  private static final String REPORT = "r1";
  private static final String STORED = "Encrypted 2be98afc86aa7f2e4cb79ce10be86a4c7";

  private final IUnifiedRepository repository = mock( IUnifiedRepository.class );
  private final IAuthorizationPolicy policy = mock( IAuthorizationPolicy.class );
  private DefaultUnifiedRepositoryWebService service;

  @Before
  public void setUp() {
    PentahoSystem.registerObject( policy );
    service = new DefaultUnifiedRepositoryWebService( repository, null );
    file( CONNECTION, "/etc/pdi/databases/warehouse.kdb" );
    file( REPORT, "/etc/pdi/other/warehouse.kdb" );
    when( repository.getDataForRead( any(), eq( NodeRepositoryFileData.class ) ) )
      .thenAnswer( call -> connection( STORED ) );
    when( repository.getDataAtVersionForRead( any(), any(), eq( NodeRepositoryFileData.class ) ) )
      .thenAnswer( call -> connection( STORED ) );
    when( repository.updateFile( any(), any(), any() ) ).thenAnswer( call -> call.getArgument( 0 ) );
  }

  @After
  public void tearDown() {
    PentahoSystem.clearObjectFactory();
  }

  private void file( String id, String path ) {
    String name = path.substring( path.lastIndexOf( '/' ) + 1 );
    when( repository.getFileById( id ) ).thenReturn( new RepositoryFile.Builder( id, name ).path( path ).build() );
  }

  private void allowed( String... actions ) {
    Set<String> allowed = Set.of( actions );
    when( policy.isAllowed( anyString() ) ).thenAnswer( call -> allowed.contains( call.<String>getArgument( 0 ) ) );
  }

  private static NodeRepositoryFileData connection( String password ) {
    DataNode node = new DataNode( "databaseMeta" );
    node.setProperty( "HOST_NAME", "db.example" );
    node.setProperty( "USERNAME", "etl" );
    if ( password != null ) {
      node.setProperty( "PASSWORD", password );
    }
    return new NodeRepositoryFileData( node );
  }

  private static String password( NodeRepositoryFileDataDto data ) {
    return data.getNode().getChildProperties().stream().filter( p -> "PASSWORD".equals( p.getName() ) )
      .map( DataPropertyDto::getValue ).findFirst().orElse( null );
  }

  private static String password( NodeRepositoryFileData data ) {
    return data.getNode().hasProperty( "PASSWORD" ) ? data.getNode().getProperty( "PASSWORD" ).getString() : null;
  }

  private RepositoryFileDto dto( String id ) {
    RepositoryFileDto file = new RepositoryFileDto();
    file.setId( id );
    file.setName( "warehouse.kdb" );
    file.setPath( "/etc/pdi/databases/warehouse.kdb" );
    return file;
  }

  /** What a save stored. */
  private NodeRepositoryFileData saved( String password ) {
    service.updateFile( dto( CONNECTION ), new NodeRepositoryFileDataAdapter().marshal( connection( password ) ), null );
    ArgumentCaptor<NodeRepositoryFileData> data = ArgumentCaptor.forClass( NodeRepositoryFileData.class );
    verify( repository ).updateFile( any(), data.capture(), any() );
    return data.getValue();
  }

  @Test
  public void withoutThePermissionAConnectionComesWithoutItsPassword() {
    allowed();
    NodeRepositoryFileDataDto data = service.getDataAsNodeForRead( CONNECTION );
    assertNull( password( data ) );
    assertEquals( 2, data.getNode().getChildProperties().size() );
    assertNull( password( service.getDataAsNodeForReadAtVersion( CONNECTION, "1.0" ) ) );
    RepositoryFileDto file = dto( CONNECTION );
    RepositoryFileDto old = dto( CONNECTION );
    old.setVersionId( "1.0" );
    for ( NodeRepositoryFileDataDto each : service.getDataAsNodeForReadInBatch( List.of( file, old ) ) ) {
      assertNull( password( each ) );
    }
  }

  @Test
  public void withThePermissionOrAsAnAdministratorItComesWithIt() {
    allowed( UseSharedConnectionsAction.NAME );
    assertEquals( STORED, password( service.getDataAsNodeForRead( CONNECTION ) ) );
    allowed( AdministerSecurityAction.NAME );
    assertEquals( STORED, password( service.getDataAsNodeForRead( CONNECTION ) ) );
    assertEquals( STORED, password( service.getDataAsNodeForReadInBatch( List.of( dto( CONNECTION ) ) ).get( 0 ) ) );
  }

  @Test
  public void otherFilesAreNotAffected() {
    allowed();
    assertEquals( STORED, password( service.getDataAsNodeForRead( REPORT ) ) );
  }

  @Test
  public void aSaveWithoutAPasswordKeepsTheStoredOne() {
    allowed();
    assertEquals( STORED, password( saved( null ) ) );
  }

  @Test
  public void anEmptyPasswordAsPdiWritesItKeepsTheStoredOne() {
    allowed();
    assertEquals( STORED, password( saved( "Encrypted " ) ) );
  }

  @Test
  public void aBlankPasswordKeepsTheStoredOne() {
    allowed();
    assertEquals( STORED, password( saved( "" ) ) );
  }

  @Test
  public void aNewPasswordIsStored() {
    allowed();
    assertEquals( "Encrypted 2be98afc86aa7f2e4cb79ce10be86a4c8", password( saved( "Encrypted 2be98afc86aa7f2e4cb79ce10be86a4c8" ) ) );
  }

  @Test
  public void withThePermissionAnEmptyPasswordIsStoredAsSent() {
    allowed( UseSharedConnectionsAction.NAME );
    assertEquals( "Encrypted ", password( saved( "Encrypted " ) ) );
    verify( repository, never() ).getDataForRead( any(), any() );
  }

  @Test
  public void aConnectionWithoutAStoredPasswordStaysWithout() {
    allowed();
    when( repository.getDataForRead( any(), eq( NodeRepositoryFileData.class ) ) ).thenAnswer( call -> connection( null ) );
    assertNull( password( saved( null ) ) );
  }
}
