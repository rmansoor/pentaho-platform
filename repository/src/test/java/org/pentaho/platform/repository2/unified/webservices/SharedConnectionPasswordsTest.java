/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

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
import org.pentaho.platform.api.repository2.unified.webservices.DataNodeDto;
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
import static org.junit.Assert.assertTrue;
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

  /** CWBA-1155: the plugin access the server always publishes, guarding nothing here. */
  private org.pentaho.platform.api.engine.IPentahoObjectRegistration nothingGuarded;

  @Before
  public void setUp() {
    nothingGuarded = com.crosswalkdata.platform.repository.NothingGuarded.register();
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
    nothingGuarded.remove();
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

  private static final String SLAVE = "s1";
  private static final String WITH_OPTIONS = "c2";
  private static final String STORED_OPTION = "Encrypted 2be98afc86aa7f2e4cb79ce10be86a4c8";

  /** A connection with extra options and attributes, some of which hold secrets. */
  private static NodeRepositoryFileData withOptions( String password, String optionPassword ) {
    NodeRepositoryFileData data = connection( password );
    DataNode extra = data.getNode().addNode( "extraOptions" );
    extra.setProperty( "EXTRA_OPTION_MYSQL.useSSL", "true" );
    extra.setProperty( "EXTRA_OPTION_MYSQL.defaultFetchSize", "500" );
    if ( optionPassword != null ) {
      extra.setProperty( "EXTRA_OPTION_MYSQL.trustCertificateKeyStorePassword", optionPassword );
    }
    DataNode attributes = data.getNode().addNode( "attributes" );
    attributes.setProperty( "PORT_NUMBER", "3306" );
    attributes.setProperty( "SECRET_ACCESS_KEY", "stored-key" );
    return data;
  }

  private static DataNodeDto node( NodeRepositoryFileDataDto data, String name ) {
    return data.getNode().getChildNodes().stream().filter( n -> name.equals( n.getName() ) ).findFirst().orElse( null );
  }

  private static String value( DataNodeDto node, String name ) {
    return node == null || node.getChildProperties() == null ? null : node.getChildProperties().stream()
      .filter( p -> name.equals( p.getName() ) ).map( DataPropertyDto::getValue ).findFirst().orElse( null );
  }

  private void optionsStored() {
    file( WITH_OPTIONS, "/etc/pdi/databases/secure.kdb" );
    when( repository.getDataForRead( eq( WITH_OPTIONS ), eq( NodeRepositoryFileData.class ) ) )
      .thenAnswer( call -> withOptions( STORED, STORED_OPTION ) );
  }

  @Test
  public void aSlaveServerComesWithoutItsPasswordAndASaveKeepsIt() {
    allowed();
    file( SLAVE, "/etc/pdi/slaveServers/worker.kss" );
    assertNull( password( service.getDataAsNodeForRead( SLAVE ) ) );
    RepositoryFileDto slave = dto( SLAVE );
    service.updateFile( slave, new NodeRepositoryFileDataAdapter().marshal( connection( null ) ), null );
    ArgumentCaptor<NodeRepositoryFileData> data = ArgumentCaptor.forClass( NodeRepositoryFileData.class );
    verify( repository ).updateFile( any(), data.capture(), any() );
    assertEquals( STORED, password( data.getValue() ) );
  }

  @Test
  public void withoutThePermissionSecretOptionsAreLeftOutAndOthersKept() {
    allowed();
    optionsStored();
    NodeRepositoryFileDataDto data = service.getDataAsNodeForRead( WITH_OPTIONS );
    assertNull( password( data ) );
    assertEquals( "true", value( node( data, "extraOptions" ), "EXTRA_OPTION_MYSQL.useSSL" ) );
    assertEquals( "500", value( node( data, "extraOptions" ), "EXTRA_OPTION_MYSQL.defaultFetchSize" ) );
    assertNull( value( node( data, "extraOptions" ), "EXTRA_OPTION_MYSQL.trustCertificateKeyStorePassword" ) );
    assertEquals( "3306", value( node( data, "attributes" ), "PORT_NUMBER" ) );
    assertNull( value( node( data, "attributes" ), "SECRET_ACCESS_KEY" ) );
  }

  @Test
  public void withThePermissionSecretOptionsComeAsStored() {
    allowed( UseSharedConnectionsAction.NAME );
    optionsStored();
    NodeRepositoryFileDataDto data = service.getDataAsNodeForRead( WITH_OPTIONS );
    assertEquals( STORED_OPTION,
      value( node( data, "extraOptions" ), "EXTRA_OPTION_MYSQL.trustCertificateKeyStorePassword" ) );
    assertEquals( "stored-key", value( node( data, "attributes" ), "SECRET_ACCESS_KEY" ) );
  }

  @Test
  public void aSaveWithoutSecretOptionsKeepsTheStoredOnesAndNewOnesAreStored() {
    allowed();
    optionsStored();
    NodeRepositoryFileData sent = withOptions( null, "Encrypted " );
    sent.getNode().getNode( "attributes" ).setProperty( "SECRET_ACCESS_KEY", "new-key" );
    service.updateFile( dto( WITH_OPTIONS ), new NodeRepositoryFileDataAdapter().marshal( sent ), null );
    ArgumentCaptor<NodeRepositoryFileData> data = ArgumentCaptor.forClass( NodeRepositoryFileData.class );
    verify( repository ).updateFile( any(), data.capture(), any() );
    DataNode saved = data.getValue().getNode();
    assertEquals( STORED, saved.getProperty( "PASSWORD" ).getString() );
    assertEquals( STORED_OPTION,
      saved.getNode( "extraOptions" ).getProperty( "EXTRA_OPTION_MYSQL.trustCertificateKeyStorePassword" ).getString() );
    assertEquals( "new-key", saved.getNode( "attributes" ).getProperty( "SECRET_ACCESS_KEY" ).getString() );
    assertEquals( "500", saved.getNode( "extraOptions" ).getProperty( "EXTRA_OPTION_MYSQL.defaultFetchSize" ).getString() );
  }

  @Test
  public void aSaveWithoutTheOptionsNodeGetsTheStoredSecretsBack() {
    allowed();
    optionsStored();
    service.updateFile( dto( WITH_OPTIONS ), new NodeRepositoryFileDataAdapter().marshal( connection( null ) ), null );
    ArgumentCaptor<NodeRepositoryFileData> data = ArgumentCaptor.forClass( NodeRepositoryFileData.class );
    verify( repository ).updateFile( any(), data.capture(), any() );
    DataNode saved = data.getValue().getNode();
    assertTrue( saved.hasNode( "extraOptions" ) );
    assertEquals( STORED_OPTION,
      saved.getNode( "extraOptions" ).getProperty( "EXTRA_OPTION_MYSQL.trustCertificateKeyStorePassword" ).getString() );
    assertTrue( !saved.getNode( "extraOptions" ).hasProperty( "EXTRA_OPTION_MYSQL.useSSL" ) );
    assertTrue( !saved.getNode( "extraOptions" ).hasProperty( "EXTRA_OPTION_MYSQL.defaultFetchSize" ) );
  }

  @Test
  public void secretNamesAreRecognised() {
    for ( String name : List.of( "EXTRA_OPTION_MYSQL.password", "sslKeyPassword", "EXTRA_OPTION_SNOWFLAKE.private_key",
      "apiKey", "oauthToken", "clientSecret", "pwd" ) ) {
      assertTrue( name, SharedConnectionPasswords.isSecret( name ) );
    }
    for ( String name : List.of( "EXTRA_OPTION_MYSQL.useSSL", "EXTRA_OPTION_MYSQL.defaultFetchSize", "PORT_NUMBER", "SUPPORTS_BOOLEAN_DATA_TYPE",
      "PRESERVE_RESERVED_WORD_CASE" ) ) {
      assertTrue( name, !SharedConnectionPasswords.isSecret( name ) );
    }
  }
}
