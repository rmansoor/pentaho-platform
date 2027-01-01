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



package org.pentaho.platform.repository;

import junit.framework.Assert;
import org.junit.After;
import org.junit.AfterClass;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;
import org.junit.Rule;
import org.junit.rules.ExpectedException;
import org.junit.runner.RunWith;
import org.mockito.junit.MockitoJUnitRunner;
import org.pentaho.database.model.DatabaseAccessType;
import org.pentaho.database.model.DatabaseConnection;
import org.pentaho.database.model.IDatabaseConnection;
import org.pentaho.database.model.IDatabaseType;
import org.pentaho.database.service.DatabaseDialectService;
import org.pentaho.database.service.IDatabaseDialectService;
import com.crosswalkdata.platform.secrets.ConnectorSecrets;
import org.pentaho.platform.api.data.IConnectorDialect;
import org.pentaho.di.core.KettleEnvironment;
import org.pentaho.platform.api.repository.datasource.DatasourceMgmtServiceException;
import org.pentaho.platform.api.repository.datasource.IDatasourceMgmtService;
import org.pentaho.platform.api.repository2.unified.IUnifiedRepository;
import org.pentaho.platform.api.repository2.unified.RepositoryFile;
import org.pentaho.platform.api.repository2.unified.UnifiedRepositoryException;
import org.pentaho.platform.api.repository2.unified.data.node.DataNode;
import org.pentaho.platform.api.repository2.unified.data.node.NodeRepositoryFileData;

import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.hamcrest.MockitoHamcrest.argThat;
import static org.pentaho.platform.repository2.unified.UnifiedRepositoryTestUtils.*;

@SuppressWarnings( "nls" )
@RunWith( MockitoJUnitRunner.class )
public class JcrBackedDatasourceMgmtServiceTest {

  // ~ Instance fields
  // =================================================================================================

  // ~ Static fields/initializers
  // ======================================================================================

  private static final String EXP_FILE_ID = "456";

  private static final String EXP_DBMETA_NAME = "haha";

  private static final String EXP_DBMETA_HOSTNAME = "acme";

  private static final String EXP_DBMETA_PORT = "10521";

  private static final String EXP_UPDATED_DBMETA_NAME = "hahaUpdated";

  private static final String EXP_UPDATED_DBMETA_HOSTNAME = "acmeUpdated";

  private static final String EXP_UPDATED_DBMETA_PORT = "10522";

  private static final List<Character> reservedChars = Collections.emptyList();

  public JcrBackedDatasourceMgmtServiceTest() {
    super();
  }

  @BeforeClass
  public static void setUpClass() throws Exception {
  }

  @AfterClass
  public static void tearDownClass() throws Exception {
  }

  @Before
  public void setUp() throws Exception {
    KettleEnvironment.init();
    if ( !KettleEnvironment.isInitialized() ) {
      throw new Exception( "Kettle Environment not initialized" );
    }
    // CWBA-1285: the service finds the connector secrets through the platform
    connectorSecrets = org.pentaho.platform.engine.core.system.PentahoSystem.registerObject(
      new ConnectorSecrets.Provider(), org.pentaho.platform.api.data.IConnectorSecrets.class );
  }

  private org.pentaho.platform.api.engine.IPentahoObjectRegistration connectorSecrets;

  @After
  public void tearDown() throws Exception {
    connectorSecrets.remove();
  }

  /**
   * CWBA-1285: with nothing providing the connector secrets, a connector connection isn't saved (fail closed), and the
   * message says the service is missing rather than blaming the key file.
   */
  @Test
  public void withoutConnectorSecretsAConnectorConnectionIsNotSaved() throws Exception {
    connectorSecrets.remove();
    try {
      IUnifiedRepository repo = mock( IUnifiedRepository.class );
      doReturn( new RepositoryFile.Builder( "123", "databases" ).folder( true ).build() ).when( repo ).getFile(
        "/etc/pdi/databases" );
      doReturn( reservedChars ).when( repo ).getReservedChars();
      IConnectorDialect dialect = mock( IConnectorDialect.class );
      IDatabaseDialectService dialects = mock( IDatabaseDialectService.class );
      IDatabaseConnection c = connectorConnection( "pw-plain-123" );
      org.mockito.Mockito.lenient().when( dialects.getDatabaseTypes() ).thenReturn( List.of( c.getDatabaseType() ) );
      org.mockito.Mockito.lenient().when( dialects.getDialect( any( IDatabaseConnection.class ) ) ).thenReturn( dialect );
      JcrBackedDatasourceMgmtService spy = spy( new JcrBackedDatasourceMgmtService( repo, dialects ) );
      when( spy.hasDataAccessPermission() ).thenReturn( true );
      try {
        spy.createDatasource( c );
        Assert.fail( "saved without a connector secrets service" );
      } catch ( DatasourceMgmtServiceException e ) {
        Assert.assertTrue( e.getMessage(), e.getMessage().contains( "no connector secrets service" ) );
        Assert.assertTrue( e.getMessage(), e.getMessage().contains( "IConnectorSecrets" ) );
      }
      verify( repo, org.mockito.Mockito.never() ).createFile( any(), any(), any(), any() );
    } finally {
      connectorSecrets = org.pentaho.platform.engine.core.system.PentahoSystem.registerObject(
        new ConnectorSecrets.Provider(), org.pentaho.platform.api.data.IConnectorSecrets.class );
    }
  }

  /** CWBA-759: without /etc/pdi/databases the server lists no connections instead of failing its start. */
  @Test
  public void aMissingDatabasesFolderListsNoConnections() throws Exception {
    IUnifiedRepository repo = mock( IUnifiedRepository.class );
    doReturn( null ).when( repo ).getFile( "/etc/pdi/databases" );
    doReturn( reservedChars ).when( repo ).getReservedChars();
    JcrBackedDatasourceMgmtService service = new JcrBackedDatasourceMgmtService( repo, new DatabaseDialectService() );
    assertFalse( service.missingFolderLogged() );
    assertTrue( service.getDatasources().isEmpty() );
    assertTrue( "logged at the first call", service.missingFolderLogged() );
    assertTrue( service.getDatasourceIds().isEmpty() );

    // not cached as missing: once the folder is there, it is found
    doReturn( new RepositoryFile.Builder( "123", "databases" ).folder( true ).build() ).when( repo ).getFile(
      "/etc/pdi/databases" );
    service.getDatasources();
    verify( repo ).getChildren( eq( "123" ), anyString() );
  }

  /** Whether a connection is readable asks the repository for its file (which checks read access), not its data. */
  @Test
  public void isReadableLooksAtTheFileOnly() throws Exception {
    IUnifiedRepository repo = mock( IUnifiedRepository.class );
    doReturn( reservedChars ).when( repo ).getReservedChars();
    doReturn( new RepositoryFile.Builder( "f1", "Sales.kdb" ).build() ).when( repo ).getFile( "/etc/pdi/databases/Sales.kdb" );
    doReturn( null ).when( repo ).getFile( "/etc/pdi/databases/Hidden.kdb" );
    JcrBackedDatasourceMgmtService service = new JcrBackedDatasourceMgmtService( repo, new DatabaseDialectService() );
    assertTrue( service.isReadable( "Sales" ) );
    assertFalse( service.isReadable( "Hidden" ) );
    verify( repo, never() ).getDataForRead( any(), any() );
  }

  /** CWBA-759: creating a connection without the folder is refused in words, not with a NullPointerException. */
  @Test
  public void creatingAConnectionWithoutTheFolderIsRefusedInWords() throws Exception {
    IUnifiedRepository repo = mock( IUnifiedRepository.class );
    doReturn( null ).when( repo ).getFile( "/etc/pdi/databases" );
    doReturn( reservedChars ).when( repo ).getReservedChars();
    JcrBackedDatasourceMgmtService spy = spy( new JcrBackedDatasourceMgmtService( repo, new DatabaseDialectService() ) );
    when( spy.hasDataAccessPermission() ).thenReturn( true );
    try {
      spy.createDatasource( createDatabaseConnection( EXP_DBMETA_NAME ) );
      fail( "created without a folder" );
    } catch ( DatasourceMgmtServiceException e ) {
      assertTrue( e.getMessage(), e.getMessage().contains( "/etc/pdi/databases" ) );
    }
    verify( repo, never() ).createFile( any(), any(), any( NodeRepositoryFileData.class ), nullable( String.class ) );
  }

  @Test
  public void testCreateDatasource() throws Exception {
    final String parentFolderId = "123";
    IUnifiedRepository repo = mock( IUnifiedRepository.class );
    // stub out get parent folder
    doReturn( new RepositoryFile.Builder( parentFolderId, "databases" ).folder( true ).build() ).when( repo ).getFile(
      "/etc/pdi/databases" );
    doReturn( reservedChars ).when( repo ).getReservedChars();

    JcrBackedDatasourceMgmtService spy = spy( new JcrBackedDatasourceMgmtService( repo, new DatabaseDialectService() ) );
    when( spy.hasDataAccessPermission() ).thenReturn( true );

    IDatabaseConnection databaseConnection = createDatabaseConnection( EXP_DBMETA_NAME );
    spy.createDatasource( databaseConnection );

    verify( repo ).createFile( eq( parentFolderId ),
      argThat( isLikeFile( new RepositoryFile.Builder( EXP_DBMETA_NAME + ".kdb" ).build() ) ),
      argThat( hasData( pathPropertyPair( "/databaseMeta/HOST_NAME", EXP_DBMETA_HOSTNAME ) ) ), nullable( String.class ) );
  }

  @Test( expected = DatasourceMgmtServiceException.class )
  public void testCreateDatasourceNoAccess() throws Exception {
    final String parentFolderId = "123";
    IUnifiedRepository repo = mock( IUnifiedRepository.class );
    // stub out get parent folder
    doReturn( new RepositoryFile.Builder( parentFolderId, "databases" ).folder( true ).build() ).when( repo ).getFile(
      "/etc/pdi/databases" );
    doReturn( reservedChars ).when( repo ).getReservedChars();

    IDatasourceMgmtService datasourceMgmtService =
      new JcrBackedDatasourceMgmtService( repo, new DatabaseDialectService() );

    IDatabaseConnection databaseConnection = createDatabaseConnection( EXP_DBMETA_NAME );
    datasourceMgmtService.createDatasource( databaseConnection );

    verify( repo ).createFile( eq( parentFolderId ),
      argThat( isLikeFile( new RepositoryFile.Builder( EXP_DBMETA_NAME + ".kdb" ).build() ) ),
      argThat( hasData( pathPropertyPair( "/databaseMeta/HOST_NAME", EXP_DBMETA_HOSTNAME ) ) ),
      nullable( String.class ) );
  }

  @Rule
  public ExpectedException datasourceException = ExpectedException.none();

  @Test
  public void testDeleteDatasourceWithName() throws Exception {
    testDeleteDatasourceWithName(false );
  }

  @Test
  public void testDeleteDatasourceWithNameExceptionNullFile() throws Exception {
    testDeleteDatasourceWithName(true );
  }

  @Test( expected = DatasourceMgmtServiceException.class )
  public void testDeleteDatasourceWithNameNoAccess() throws Exception {
    testDeleteDatasourceWithNameNoAccess( false );
  }

  private void testDeleteDatasourceWithName( boolean throwException ) throws Exception {
    final String fileId = "456";
    final String databasesFolderPath = "/etc/pdi/databases";
    final String dotKdb = ".kdb";
    IUnifiedRepository repo = mock( IUnifiedRepository.class );
    // stub out get parent folder
    doReturn( new RepositoryFile.Builder( "123", "databases" ).folder( true ).build() ).when( repo ).getFile(
      databasesFolderPath );
    doReturn( reservedChars ).when( repo ).getReservedChars();
    // stub out get file to delete
    doReturn( new RepositoryFile.Builder( fileId, EXP_DBMETA_NAME + dotKdb ).build() ).when( repo ).getFile(
      databasesFolderPath + RepositoryFile.SEPARATOR + EXP_DBMETA_NAME + dotKdb );
    JcrBackedDatasourceMgmtService spy = spy( new JcrBackedDatasourceMgmtService( repo, new DatabaseDialectService() ) );
    when( spy.hasDataAccessPermission() ).thenReturn( true );
    if ( throwException ) {
      deleteDatasourceWithNameThrowException( repo );
    }
    spy.deleteDatasourceByName( EXP_DBMETA_NAME );
    verify( repo ).deleteFile( eq( fileId ), eq( true ), nullable( String.class ) );
  }

  private void testDeleteDatasourceWithNameNoAccess( boolean throwException ) throws Exception {
    final String fileId = "456";
    final String databasesFolderPath = "/etc/pdi/databases";
    final String dotKdb = ".kdb";
    IUnifiedRepository repo = mock( IUnifiedRepository.class );
    // stub out get parent folder
    doReturn( new RepositoryFile.Builder( "123", "databases" ).folder( true ).build() ).when( repo ).getFile(
      databasesFolderPath );
    doReturn( reservedChars ).when( repo ).getReservedChars();
    // stub out get file to delete
    doReturn( new RepositoryFile.Builder( fileId, EXP_DBMETA_NAME + dotKdb ).build() ).when( repo ).getFile(
      databasesFolderPath + RepositoryFile.SEPARATOR + EXP_DBMETA_NAME + dotKdb );
    IDatasourceMgmtService datasourceMgmtService =
      new JcrBackedDatasourceMgmtService( repo, new DatabaseDialectService() );
    if ( throwException ) {
      deleteDatasourceWithNameThrowException( repo );
    }
    datasourceMgmtService.deleteDatasourceByName( EXP_DBMETA_NAME );
    verify( repo ).deleteFile( eq( fileId ), eq( true ), nullable( String.class ) );
  }

  @Test
  public void testDeleteDatasourceWithId() throws Exception {
    testDeleteDatasourceWithId( false );
  }

  @Test
  public void testDeleteDatasourceWithIdNullFile() throws Exception {
    testDeleteDatasourceWithId( true );
  }

  @Test( expected = DatasourceMgmtServiceException.class )
  public void testDeleteDatasourceWithIdNoAccess() throws Exception {
    testDeleteDatasourceWithIdNoAccess( false );
  }

  private void testDeleteDatasourceWithId( boolean throwException ) throws Exception {
    final String dotKdb = ".kdb";
    IUnifiedRepository repo = mock( IUnifiedRepository.class );
    // stub out get parent folder
    doReturn( new RepositoryFile.Builder( "123", "databases" ).folder( true ).build() ).when( repo ).getFileById(
      EXP_FILE_ID );
    doReturn( reservedChars ).when( repo ).getReservedChars();
    // stub out get file to delete
    doReturn( new RepositoryFile.Builder( EXP_FILE_ID, EXP_DBMETA_NAME + dotKdb ).build() ).when( repo ).getFileById(
      EXP_FILE_ID);
    JcrBackedDatasourceMgmtService spy = spy( new JcrBackedDatasourceMgmtService( repo, new DatabaseDialectService() ) );
    when( spy.hasDataAccessPermission() ).thenReturn( true );
    if ( throwException ) {
      deleteDatasourceWithIdThrowException( repo );
    }
    spy.deleteDatasourceById( EXP_FILE_ID );
    verify( repo ).deleteFile( eq( EXP_FILE_ID ), eq( true ), nullable( String.class ) );
  }

  private void testDeleteDatasourceWithIdNoAccess( boolean throwException ) throws Exception {
    final String dotKdb = ".kdb";
    IUnifiedRepository repo = mock( IUnifiedRepository.class );
    // stub out get parent folder
    doReturn( new RepositoryFile.Builder( "123", "databases" ).folder( true ).build() ).when( repo ).getFileById(
      EXP_FILE_ID );
    doReturn( reservedChars ).when( repo ).getReservedChars();
    // stub out get file to delete
    doReturn( new RepositoryFile.Builder( EXP_FILE_ID, EXP_DBMETA_NAME + dotKdb ).build() ).when( repo ).getFileById(
      EXP_FILE_ID );
    IDatasourceMgmtService datasourceMgmtService =
      new JcrBackedDatasourceMgmtService( repo, new DatabaseDialectService() );
    if ( throwException ) {
      deleteDatasourceWithIdThrowException( repo );
    }
    datasourceMgmtService.deleteDatasourceById( EXP_FILE_ID );
    verify( repo ).deleteFile( eq( EXP_FILE_ID ), eq( true ), nullable( String.class ) );
  }

  @Test
  public void testgetDatasourceById() throws Exception {
    testgetDatasourceById( false );
  }

  @Test
  public void testgetDatasourceByIdException() throws Exception {
    testgetDatasourceById( true );
  }

  private void testgetDatasourceById( boolean throwException ) throws Exception {
    final String dotKdb = ".kdb";
    IUnifiedRepository repo = mock( IUnifiedRepository.class );
    NodeRepositoryFileData nodeRep = mock ( NodeRepositoryFileData.class );
    DataNode dataNode = mock( DataNode.class );
    // stub out get parent folder
    doReturn( new RepositoryFile.Builder( "123", "databases" ).folder( true ).build() ).when( repo ).getFileById(
      EXP_FILE_ID );
    doReturn( reservedChars ).when( repo ).getReservedChars();
    // stub out get file to delete
    doReturn( new RepositoryFile.Builder( EXP_FILE_ID, EXP_DBMETA_NAME + dotKdb ).build() ).when( repo ).getFileById(
      EXP_FILE_ID);
    doReturn( nodeRep ).when(repo).getDataForRead( any(), any() );
    doReturn( dataNode ).when( nodeRep ).getNode();
    IDatasourceMgmtService datasourceMgmtService =
      new JcrBackedDatasourceMgmtService( repo, new DatabaseDialectService() );

    if( throwException ) {
      getDatasourceWithIdThrowException( repo );
    }
    assertNotNull( datasourceMgmtService.getDatasourceById( EXP_FILE_ID ) );
  }

  private void deleteDatasourceWithIdThrowException( IUnifiedRepository repo ) {
    when( repo.getFileById( nullable( String.class ) ) ).thenThrow( UnifiedRepositoryException.class );
    datasourceException.expect(DatasourceMgmtServiceException.class);
    datasourceException.expectMessage("DatasourceMgmtService.ERROR_0002 - Error occurred during deleting the datasource " + EXP_FILE_ID + ". Cause: null");
  }

  private void getDatasourceWithIdThrowException( IUnifiedRepository repo ) {
    when( repo.getFileById( nullable( String.class ) ) ).thenThrow( UnifiedRepositoryException.class );
    datasourceException.expect(DatasourceMgmtServiceException.class);
    datasourceException.expectMessage("DatasourceMgmtService.ERROR_0004 - Error occurred during retrieving the datasource " + EXP_FILE_ID + ". Cause: {1}");
  }

  private void deleteDatasourceWithNameThrowException( IUnifiedRepository repo ) {
    when( repo.getFile( nullable( String.class ) ) ).thenThrow( UnifiedRepositoryException.class );
    datasourceException.expect( DatasourceMgmtServiceException.class );
    datasourceException.expectMessage("DatasourceMgmtService.ERROR_0002 - Error occurred during deleting the datasource " + EXP_DBMETA_NAME + ". Cause: null");
  }

  @Test
  public void testUpdateDatasourceWithName() throws Exception {
    final String fileId = "456";
    final String databasesFolderPath = "/etc/pdi/databases";
    final String dotKdb = ".kdb";
    IUnifiedRepository repo = mock( IUnifiedRepository.class );
    // stub out get parent folder
    doReturn( new RepositoryFile.Builder( "123", "databases" ).folder( true ).build() ).when( repo ).getFile(
      databasesFolderPath );
    doReturn( reservedChars ).when( repo ).getReservedChars();
    // stub out get file to update
    RepositoryFile f =
      new RepositoryFile.Builder( fileId, EXP_DBMETA_NAME + dotKdb ).path(
        databasesFolderPath + RepositoryFile.SEPARATOR + EXP_DBMETA_NAME + dotKdb ).build();
    doReturn( f ).when( repo ).getFile( databasesFolderPath + RepositoryFile.SEPARATOR + EXP_DBMETA_NAME + dotKdb );
    // stub out update file which requires a file to be returned
    doReturn( f ).when( repo )
      .updateFile( nullable( RepositoryFile.class ), nullable( NodeRepositoryFileData.class ), nullable( String.class ) );
    JcrBackedDatasourceMgmtService spy = spy( new JcrBackedDatasourceMgmtService( repo, new DatabaseDialectService() ) );

    IDatabaseConnection databaseConnection = createDatabaseConnection( EXP_DBMETA_NAME );
    when( spy.hasDataAccessPermission() ).thenReturn( true );
    updateDatabaseConnection( databaseConnection );
    spy.updateDatasourceByName( EXP_DBMETA_NAME, databaseConnection );

    verify( repo ).updateFile( argThat( isLikeFile( new RepositoryFile.Builder( EXP_DBMETA_NAME + ".kdb" ).build() ) ),
      argThat( hasData( pathPropertyPair( "/databaseMeta/HOST_NAME", EXP_UPDATED_DBMETA_HOSTNAME ) ) ), nullable( String.class ) );
  }

  @Test( expected = DatasourceMgmtServiceException.class )
  public void testUpdateDatasourceWithNameNoAccess() throws Exception {
    final String fileId = "456";
    final String databasesFolderPath = "/etc/pdi/databases";
    final String dotKdb = ".kdb";
    IUnifiedRepository repo = mock( IUnifiedRepository.class );
    // stub out get parent folder
    doReturn( new RepositoryFile.Builder( "123", "databases" ).folder( true ).build() ).when( repo ).getFile(
      databasesFolderPath );
    doReturn( reservedChars ).when( repo ).getReservedChars();
    // stub out get file to update
    RepositoryFile f =
      new RepositoryFile.Builder( fileId, EXP_DBMETA_NAME + dotKdb ).path(
        databasesFolderPath + RepositoryFile.SEPARATOR + EXP_DBMETA_NAME + dotKdb ).build();
    doReturn( f ).when( repo ).getFile( databasesFolderPath + RepositoryFile.SEPARATOR + EXP_DBMETA_NAME + dotKdb );
    // stub out update file which requires a file to be returned
    doReturn( f ).when( repo )
      .updateFile( nullable( RepositoryFile.class ), nullable( NodeRepositoryFileData.class ), nullable( String.class ) );
    IDatasourceMgmtService datasourceMgmtService =
      new JcrBackedDatasourceMgmtService( repo, new DatabaseDialectService() );

    IDatabaseConnection databaseConnection = createDatabaseConnection( EXP_DBMETA_NAME );
    updateDatabaseConnection( databaseConnection );
    datasourceMgmtService.updateDatasourceByName( EXP_DBMETA_NAME, databaseConnection );

    verify( repo ).updateFile( argThat( isLikeFile( new RepositoryFile.Builder( EXP_DBMETA_NAME + ".kdb" ).build() ) ),
      argThat( hasData( pathPropertyPair( "/databaseMeta/HOST_NAME", EXP_UPDATED_DBMETA_HOSTNAME ) ) ), nullable( String.class ) );
  }

  @Test
  public void testDatasourceNotFound() throws Exception {
    final String datasourceName = "not_here";
    final String dotKdb = ".kdb";
    final String fileName = datasourceName + dotKdb;
    final String databasesFolderPath = "/etc/pdi/databases";
    IUnifiedRepository repo = mock( IUnifiedRepository.class );
    // stub out get parent folder
    doReturn( new RepositoryFile.Builder( "123", "databases" ).folder( true ).build() ).when( repo ).getFile(
      databasesFolderPath );
    doReturn( reservedChars ).when( repo ).getReservedChars();
    // stub out get file not found
    doReturn( null ).when( repo ).getFile( databasesFolderPath + RepositoryFile.SEPARATOR + fileName );
    IDatasourceMgmtService datasourceMgmtService =
      new JcrBackedDatasourceMgmtService( repo, new DatabaseDialectService() );

    Assert.assertNull( datasourceMgmtService.getDatasourceByName( datasourceName ) );
  }

  @Test
  public void testGetDatasources() throws Exception {
    final String fileId = "456";
    final String databasesFolderPath = "/etc/pdi/databases";
    final String dotKdb = ".kdb";
    IUnifiedRepository repo = mock( IUnifiedRepository.class );
    // stub out get parent folder
    doReturn( new RepositoryFile.Builder( "123", "databases" ).folder( true ).build() ).when( repo ).getFile(
      databasesFolderPath );
    doReturn( reservedChars ).when( repo ).getReservedChars();
    // stub out get file to update
    RepositoryFile f =
      new RepositoryFile.Builder( fileId, EXP_DBMETA_NAME + dotKdb ).path(
        databasesFolderPath + RepositoryFile.SEPARATOR + EXP_DBMETA_NAME + dotKdb ).build();
    doReturn( f ).when( repo ).getFile( databasesFolderPath + RepositoryFile.SEPARATOR + EXP_DBMETA_NAME + dotKdb );

    final String EXP_HOST_NAME = "hello";
    DataNode rootNode = new DataNode( "databaseMeta" );
    rootNode.setProperty( "TYPE", "Hypersonic" ); // required
    rootNode.setProperty( "HOST_NAME", EXP_HOST_NAME );
    rootNode.addNode( "attributes" ); // required
    doReturn( new NodeRepositoryFileData( rootNode ) ).when( repo ).getDataForRead( eq( fileId ),
      eq( NodeRepositoryFileData.class ) );

    IDatasourceMgmtService datasourceMgmtService =
      new JcrBackedDatasourceMgmtService( repo, new DatabaseDialectService() );
    IDatabaseConnection conn = datasourceMgmtService.getDatasourceByName( EXP_DBMETA_NAME );

    assertEquals( EXP_HOST_NAME, conn.getHostname() );
  }

  private IDatabaseConnection createDatabaseConnection( final String dbName ) throws Exception {
    IDatabaseConnection dbConnection = new DatabaseConnection();
    dbConnection.setName( dbName );
    dbConnection.setHostname( EXP_DBMETA_HOSTNAME );
    dbConnection.setDatabaseType( mockDatabaseType( "Hypersonic" ) );
    dbConnection.setAccessType( DatabaseAccessType.NATIVE );
    dbConnection.setDatabasePort( EXP_DBMETA_PORT );
    return dbConnection;
  }

  private void updateDatabaseConnection( IDatabaseConnection dbConnection ) throws Exception {
    dbConnection.setName( EXP_UPDATED_DBMETA_NAME );
    dbConnection.setHostname( EXP_UPDATED_DBMETA_HOSTNAME );
    dbConnection.setDatabaseType( mockDatabaseType( "Generic database" ) );
    dbConnection.setAccessType( DatabaseAccessType.JNDI );
    dbConnection.setDatabasePort( EXP_UPDATED_DBMETA_PORT );
  }

  private IDatabaseType mockDatabaseType( final String shortName ) {
    IDatabaseType dbType = mock( IDatabaseType.class );
    doReturn( shortName ).when( dbType ).getShortName();
    return dbType;
  }

  // ---- CWBA-620: connector connections' secrets

  private IDatabaseConnection connectorConnection( String password ) {
    DatabaseConnection c = new DatabaseConnection();
    c.setName( "warehouse" );
    c.setHostname( "db.example" );
    c.setDatabaseName( "sales" );
    c.setUsername( "analyst" );
    c.setPassword( password );
    c.setAccessType( DatabaseAccessType.NATIVE );
    c.setDatabaseType( new org.pentaho.database.model.DatabaseType( "Test connector", "CONNECTOR_TEST",
      List.of( DatabaseAccessType.NATIVE ), 1, null ) );
    return c;
  }

  @Test
  public void aConnectorConnectionIsStoredWithItsPasswordEncrypted() throws Exception {
    System.setProperty( com.crosswalkdata.platform.secrets.ServerSecrets.KEY_FILE_PROPERTY,
      java.nio.file.Files.createTempDirectory( "cwba620" ).resolve( "secrets.key" ).toString() );
    try {
      IUnifiedRepository repo = mock( IUnifiedRepository.class );
      doReturn( new RepositoryFile.Builder( "123", "databases" ).folder( true ).build() ).when( repo ).getFile(
        "/etc/pdi/databases" );
      doReturn( reservedChars ).when( repo ).getReservedChars();
      IConnectorDialect dialect = mock( IConnectorDialect.class );
      org.mockito.Mockito.lenient().when( dialect.secretProperties() ).thenReturn( java.util.Set.of( "password" ) );
      IDatabaseDialectService dialects = mock( IDatabaseDialectService.class );
      IDatabaseConnection c = connectorConnection( "pw-plain-123" );
      org.mockito.Mockito.lenient().when( dialects.getDatabaseTypes() ).thenReturn( List.of( c.getDatabaseType() ) );
      org.mockito.Mockito.lenient().when( dialects.getDialect( any( IDatabaseConnection.class ) ) ).thenReturn( dialect );
      JcrBackedDatasourceMgmtService spy = spy( new JcrBackedDatasourceMgmtService( repo, dialects ) );
      when( spy.hasDataAccessPermission() ).thenReturn( true );

      spy.createDatasource( c );

      org.mockito.ArgumentCaptor<NodeRepositoryFileData> data = org.mockito.ArgumentCaptor.forClass( NodeRepositoryFileData.class );
      verify( repo ).createFile( eq( "123" ), any( RepositoryFile.class ), data.capture(), nullable( String.class ) );
      IDatabaseConnection stored = new DatabaseHelper( dialects ).dataNodeToDatabaseConnection( "1", "warehouse",
        data.getValue().getNode() );
      Assert.assertTrue( ConnectorSecrets.isSealed( stored.getPassword() ) );
      Assert.assertFalse( stored.getPassword().contains( "pw-plain-123" ) );
      Assert.assertNotNull( stored.getAttributes().get( ConnectorSecrets.SECRETS_ID ) );
    } finally {
      System.clearProperty( com.crosswalkdata.platform.secrets.ServerSecrets.KEY_FILE_PROPERTY );
    }
  }

  /**
   * CWBA-999: a connection of a built-in type moved to its connector keeps no Kettle-obfuscated (Encr) password: the
   * stored form holds only the password encrypted with the server's key.
   */
  @Test
  public void anUpgradedConnectionNoLongerStoresItsEncrPassword() throws Exception {
    System.setProperty( com.crosswalkdata.platform.secrets.ServerSecrets.KEY_FILE_PROPERTY,
      java.nio.file.Files.createTempDirectory( "cwba999" ).resolve( "secrets.key" ).toString() );
    try {
      IUnifiedRepository repo = mock( IUnifiedRepository.class );
      doReturn( reservedChars ).when( repo ).getReservedChars();
      IConnectorDialect dialect = mock( IConnectorDialect.class );
      org.mockito.Mockito.lenient().when( dialect.secretProperties() ).thenReturn( java.util.Set.of( "password" ) );
      IDatabaseDialectService dialects = mock( IDatabaseDialectService.class );
      IDatabaseConnection legacy = connectorConnection( "pw-legacy-456" );
      legacy.setDatabaseType( new org.pentaho.database.model.DatabaseType( "PostgreSQL", "POSTGRESQL",
        List.of( DatabaseAccessType.NATIVE ), 5432, null ) );
      IDatabaseConnection upgraded = connectorConnection( "pw-legacy-456" );
      org.mockito.Mockito.lenient().when( dialects.getDatabaseTypes() ).thenReturn( List.of( legacy.getDatabaseType(),
        upgraded.getDatabaseType() ) );
      org.mockito.Mockito.lenient().when( dialects.getDialect( any( IDatabaseConnection.class ) ) ).thenReturn( dialect );
      DatabaseHelper helper = new DatabaseHelper( dialects );
      // as stored before the upgrade: Kettle's Encr form of the password
      org.pentaho.platform.api.repository2.unified.data.node.DataNode before = helper.databaseConnectionToDataNode( legacy );
      String encr = before.getProperty( "PASSWORD" ).getString();
      Assert.assertEquals( org.pentaho.di.core.encryption.Encr.encryptPasswordIfNotUsingVariables( "pw-legacy-456" ), encr );
      RepositoryFile file = new RepositoryFile.Builder( "f1", "warehouse.kdb" ).title( "warehouse" ).versionId( "1" ).build();
      doReturn( file ).when( repo ).getFile( anyString() );
      doReturn( new NodeRepositoryFileData( before ) ).when( repo ).getDataForRead( eq( "f1" ), eq( NodeRepositoryFileData.class ) );
      doReturn( file ).when( repo ).updateFile( any( RepositoryFile.class ), any( NodeRepositoryFileData.class ), nullable( String.class ) );
      JcrBackedDatasourceMgmtService spy = spy( new JcrBackedDatasourceMgmtService( repo, dialects ) );
      when( spy.hasDataAccessPermission() ).thenReturn( true );

      spy.updateDatasourceByName( "warehouse", upgraded );

      org.mockito.ArgumentCaptor<NodeRepositoryFileData> data = org.mockito.ArgumentCaptor.forClass( NodeRepositoryFileData.class );
      verify( repo ).updateFile( any( RepositoryFile.class ), data.capture(), nullable( String.class ) );
      org.pentaho.platform.api.repository2.unified.data.node.DataNode after = data.getValue().getNode();
      String storedPassword = after.getProperty( "PASSWORD" ).getString();
      Assert.assertFalse( encr.equals( storedPassword ) );
      StringBuilder everything = new StringBuilder();
      for ( org.pentaho.platform.api.repository2.unified.data.node.DataProperty prop : after.getProperties() ) {
        everything.append( prop.getName() ).append( '=' ).append( prop.getString() ).append( '\n' );
      }
      for ( org.pentaho.platform.api.repository2.unified.data.node.DataNode child : after.getNodes() ) {
        for ( org.pentaho.platform.api.repository2.unified.data.node.DataProperty prop : child.getProperties() ) {
          everything.append( prop.getName() ).append( '=' ).append( prop.getString() ).append( '\n' );
        }
      }
      Assert.assertFalse( everything.toString(), everything.toString().contains( encr ) );
      Assert.assertFalse( everything.toString(), everything.toString().contains( "pw-legacy-456" ) );
      IDatabaseConnection stored = helper.dataNodeToDatabaseConnection( "f1", "warehouse", after );
      Assert.assertTrue( ConnectorSecrets.isSealed( stored.getPassword() ) );
    } finally {
      System.clearProperty( com.crosswalkdata.platform.secrets.ServerSecrets.KEY_FILE_PROPERTY );
    }
  }

  /** CWBA-801: the refusal stays the cause, so the REST layer answers 422 instead of 500. */
  @Test
  public void aRefusedSecretIsKeptAsTheCause() throws Exception {
    System.setProperty( com.crosswalkdata.platform.secrets.ServerSecrets.KEY_FILE_PROPERTY,
      java.nio.file.Files.createTempDirectory( "cwba801" ).resolve( "secrets.key" ).toString() );
    try {
      IUnifiedRepository repo = mock( IUnifiedRepository.class );
      doReturn( new RepositoryFile.Builder( "123", "databases" ).folder( true ).build() ).when( repo ).getFile(
        "/etc/pdi/databases" );
      doReturn( reservedChars ).when( repo ).getReservedChars();
      IConnectorDialect dialect = mock( IConnectorDialect.class );
      org.mockito.Mockito.lenient().when( dialect.secretProperties() ).thenReturn( java.util.Set.of( "password" ) );
      IDatabaseDialectService dialects = mock( IDatabaseDialectService.class );
      // an encrypted value this new connection never saved
      IDatabaseConnection c = connectorConnection(
        com.crosswalkdata.platform.secrets.ServerSecrets.server().seal( "x", "elsewhere" ) );
      org.mockito.Mockito.lenient().when( dialects.getDatabaseTypes() ).thenReturn( List.of( c.getDatabaseType() ) );
      org.mockito.Mockito.lenient().when( dialects.getDialect( any( IDatabaseConnection.class ) ) ).thenReturn( dialect );
      JcrBackedDatasourceMgmtService spy = spy( new JcrBackedDatasourceMgmtService( repo, dialects ) );
      when( spy.hasDataAccessPermission() ).thenReturn( true );

      try {
        spy.createDatasource( c );
        Assert.fail( "a value it never saved was stored" );
      } catch ( DatasourceMgmtServiceException e ) {
        Assert.assertTrue( String.valueOf( e.getCause() ), e.getCause() instanceof org.pentaho.platform.api.data.IConnectorSecrets.Refused );
      }
      verify( repo, org.mockito.Mockito.never() ).createFile( any(), any(), any(), any() );
    } finally {
      System.clearProperty( com.crosswalkdata.platform.secrets.ServerSecrets.KEY_FILE_PROPERTY );
    }
  }

  @Test
  public void aConnectionOfAConnectorThatIsNotInstalledIsNotStored() throws Exception {
    IUnifiedRepository repo = mock( IUnifiedRepository.class );
    doReturn( reservedChars ).when( repo ).getReservedChars();
    JcrBackedDatasourceMgmtService spy = spy( new JcrBackedDatasourceMgmtService( repo, new DatabaseDialectService() ) );
    when( spy.hasDataAccessPermission() ).thenReturn( true );
    try {
      spy.createDatasource( connectorConnection( "pw-plain-123" ) );
      Assert.fail( "stored without its connector" );
    } catch ( DatasourceMgmtServiceException e ) {
      Assert.assertFalse( e.getMessage().contains( "pw-plain" ) );
    }
    verify( repo, org.mockito.Mockito.never() ).createFile( any(), any(), any(), any() );
  }
}
