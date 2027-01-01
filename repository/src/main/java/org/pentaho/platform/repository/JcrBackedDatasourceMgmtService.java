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

import java.io.Serializable;
import org.pentaho.platform.api.data.IConnectorSecrets;
import java.util.ArrayList;
import java.util.List;

import com.google.common.annotations.VisibleForTesting;
import org.pentaho.database.IDatabaseDialect;
import org.pentaho.database.model.IDatabaseConnection;
import org.pentaho.database.service.IDatabaseDialectService;
import org.pentaho.di.repository.RepositoryObjectType;
import org.pentaho.platform.api.engine.IAuthorizationPolicy;
import org.pentaho.platform.api.engine.IPentahoSession;
import org.pentaho.platform.api.repository.datasource.DatasourceMgmtServiceException;
import org.pentaho.platform.api.repository.datasource.DuplicateDatasourceException;
import org.pentaho.platform.api.repository.datasource.IDatasourceMgmtService;
import org.pentaho.platform.api.repository.datasource.NonExistingDatasourceException;
import org.pentaho.platform.api.repository2.unified.IUnifiedRepository;
import org.pentaho.platform.api.repository2.unified.RepositoryFile;
import org.pentaho.platform.api.repository2.unified.UnifiedRepositoryException;
import org.pentaho.platform.api.repository2.unified.data.node.NodeRepositoryFileData;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.api.data.IConnectorDialect;
import org.pentaho.platform.repository.messages.Messages;
import org.pentaho.platform.repository2.ClientRepositoryPaths;

public class JcrBackedDatasourceMgmtService implements IDatasourceMgmtService {

  private static final org.apache.commons.logging.Log LOG =
    org.apache.commons.logging.LogFactory.getLog( JcrBackedDatasourceMgmtService.class );

  private IUnifiedRepository repository;

  private volatile List<Character> cachedReservedChars; // make sure threads see up-to-date value

  private Serializable cachedDatabaseParentFolderId;

  private static final String FOLDER_PDI = "pdi"; //$NON-NLS-1$

  private static final String FOLDER_DATABASES = "databases"; //$NON-NLS-1$

  private DatabaseHelper databaseHelper;

  private IDatabaseDialectService databaseDialectService;

  private IAuthorizationPolicy policy = PentahoSystem.get( IAuthorizationPolicy.class );

  public JcrBackedDatasourceMgmtService() {
  }

  public JcrBackedDatasourceMgmtService( IUnifiedRepository repository, IDatabaseDialectService databaseDialectService ) {
    super();
    this.repository = repository;
    cachedReservedChars = repository.getReservedChars();
    this.databaseDialectService = databaseDialectService;
    databaseHelper = new DatabaseHelper( databaseDialectService );
  }

  public void init( IPentahoSession session ) {
    repository = PentahoSystem.get( IUnifiedRepository.class, session );
    cachedReservedChars = repository.getReservedChars();
  }

  public String createDatasource( IDatabaseConnection databaseConnection ) throws DuplicateDatasourceException,
    DatasourceMgmtServiceException {
    try {
      // IPasswordService passwordService = PentahoSystem.get(IPasswordService.class,
      // PentahoSessionHolder.getSession());
      // databaseMeta.setPassword(passwordService.encrypt(databaseMeta.getPassword()));
      if ( !hasDataAccessPermission() ) {
        throw new DatasourceMgmtServiceException( "Access Denied" );
      }
      secure( databaseConnection, null );
      RepositoryFile file =
        new RepositoryFile.Builder( RepositoryFilenameUtils.escape( databaseConnection.getName()
          + RepositoryObjectType.DATABASE.getExtension(), cachedReservedChars ) ).title(
          RepositoryFile.DEFAULT_LOCALE, databaseConnection.getName() ).versioned( true ).build();
      file =
        repository.createFile( requireDatabaseParentFolderId(), file, new NodeRepositoryFileData( databaseHelper
          .databaseConnectionToDataNode( databaseConnection ) ), null );
      if ( file != null && file.getId() != null ) {
        return file.getId().toString();
      } else {
        return null;
      }

      // } catch(PasswordServiceException pse) {
      // throw new DatasourceMgmtServiceException(Messages.getInstance().getErrorString(
      //      "DatasourceMgmtService.ERROR_0007_UNABLE_TO_ENCRYPT_PASSWORD"), pse ); //$NON-NLS-1$
    } catch ( UnifiedRepositoryException ure ) {
      if ( ure.getCause().toString().contains( "ItemExistsException" ) ) {
        throw new DuplicateDatasourceException();
      }

      throw new DatasourceMgmtServiceException(
        Messages
          .getInstance()
          .getErrorString(
            "DatasourceMgmtService.ERROR_0001_UNABLE_TO_CREATE_DATASOURCE", databaseConnection.getName(), ure.getLocalizedMessage() ), ure ); //$NON-NLS-1$
    }

  }

  public void deleteDatasourceByName( String name ) throws NonExistingDatasourceException,
    DatasourceMgmtServiceException {
    RepositoryFile fileToDelete = null;
    try {
      if ( !hasDataAccessPermission() ) {
        throw new DatasourceMgmtServiceException( "Access Denied" );
      }
      fileToDelete = repository.getFile( getPath( name ) );
    } catch ( UnifiedRepositoryException ure ) {
      throw new DatasourceMgmtServiceException(
        Messages
          .getInstance()
          .getErrorString(
            "DatasourceMgmtService.ERROR_0002_UNABLE_TO_DELETE_DATASOURCE", fileToDelete != null ? fileToDelete.getName() : name, ure.getLocalizedMessage() ), ure ); //$NON-NLS-1$
    }
    deleteDatasource( fileToDelete );
  }

  public void deleteDatasourceById( String id ) throws NonExistingDatasourceException, DatasourceMgmtServiceException {
    RepositoryFile fileToDelete = null;
    try {
      if ( !hasDataAccessPermission() ) {
        throw new DatasourceMgmtServiceException( "Access Denied" );
      }
      fileToDelete = repository.getFileById( id );
    } catch ( UnifiedRepositoryException ure ) {
      throw new DatasourceMgmtServiceException(
        Messages
          .getInstance()
          .getErrorString(
            "DatasourceMgmtService.ERROR_0002_UNABLE_TO_DELETE_DATASOURCE", fileToDelete != null ? fileToDelete.getName() : id, ure.getLocalizedMessage() ), ure ); //$NON-NLS-1$
    }
    deleteDatasource( fileToDelete );
  }

  private void deleteDatasource( RepositoryFile file ) throws DatasourceMgmtServiceException {
    try {
      if ( file != null ) {
        // Permanently Deletes the File
        repository.deleteFile( file.getId(), true, null );
      } else {
        throw new DatasourceMgmtServiceException( Messages.getInstance().getErrorString(
          "DatasourceMgmtService.ERROR_0002_UNABLE_TO_DELETE_DATASOURCE", "", "" ) ); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
      }
    } catch ( UnifiedRepositoryException ure ) {
      throw new DatasourceMgmtServiceException(
        Messages
          .getInstance()
          .getErrorString(
            "DatasourceMgmtService.ERROR_0002_UNABLE_TO_DELETE_DATASOURCE", file.getName(), ure.getLocalizedMessage() ), ure ); //$NON-NLS-1$
    }
  }

  public IDatabaseConnection getDatasourceByName( String name ) throws DatasourceMgmtServiceException {
    RepositoryFile file = null;
    try {
      file = repository.getFile( getPath( name ) );
    } catch ( UnifiedRepositoryException ure ) {
      throw new DatasourceMgmtServiceException( Messages.getInstance().getErrorString(
        "DatasourceMgmtService.ERROR_0004_UNABLE_TO_RETRIEVE_DATASOURCE", name, ure.getLocalizedMessage() ), ure ); //$NON-NLS-1$
    }
    if ( file != null ) {
      return getDatasource( file );
    }
    return null;
  }

  /** Whether the caller can read the datasource's file (the repository checks); its data isn't read. */
  @Override
  public boolean isReadable( String name ) throws DatasourceMgmtServiceException {
    try {
      return repository.getFile( getPath( name ) ) != null;
    } catch ( UnifiedRepositoryException ure ) {
      throw new DatasourceMgmtServiceException( Messages.getInstance().getErrorString(
        "DatasourceMgmtService.ERROR_0004_UNABLE_TO_RETRIEVE_DATASOURCE", name, ure.getLocalizedMessage() ), ure ); //$NON-NLS-1$
    }
  }

  public IDatabaseConnection getDatasourceById( String id ) throws DatasourceMgmtServiceException {
    RepositoryFile file = null;
    try {
      file = repository.getFileById( id );
    } catch ( UnifiedRepositoryException ure ) {
      throw new DatasourceMgmtServiceException( Messages.getInstance().getErrorString(
        "DatasourceMgmtService.ERROR_0004_UNABLE_TO_RETRIEVE_DATASOURCE", file != null ? file.getName() : id ), ure ); //$NON-NLS-1$
    }
    if ( file != null ) {
      return getDatasource( file );
    }
    return null;
  }

  private IDatabaseConnection getDatasource( RepositoryFile file ) throws DatasourceMgmtServiceException {
    try {
      if ( file != null ) {
        NodeRepositoryFileData data = repository.getDataForRead( file.getId(), NodeRepositoryFileData.class );
        IDatabaseConnection databaseConnection =
          databaseHelper.dataNodeToDatabaseConnection( file.getId(), file.getTitle(), data.getNode() );
        // IPasswordService passwordService = PentahoSystem.get(IPasswordService.class,
        // PentahoSessionHolder.getSession());
        // databaseMeta.setPassword(passwordService.decrypt(databaseMeta.getPassword()));
        return databaseConnection;
      } else {
        throw new DatasourceMgmtServiceException( Messages.getInstance().getErrorString(
          "DatasourceMgmtService.ERROR_0004_UNABLE_TO_RETRIEVE_DATASOURCE", "", "" ) ); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
      }
      // } catch(PasswordServiceException pse) {
      // throw new DatasourceMgmtServiceException(Messages.getInstance()
      //      .getErrorString("DatasourceMgmtService.ERROR_0008_UNABLE_TO_DECRYPT_PASSWORD"), pse ); //$NON-NLS-1$
    } catch ( UnifiedRepositoryException ure ) {
      throw new DatasourceMgmtServiceException(
        Messages
          .getInstance()
          .getErrorString(
            "DatasourceMgmtService.ERROR_0004_UNABLE_TO_RETRIEVE_DATASOURCE", file.getName(), ure.getLocalizedMessage() ), ure ); //$NON-NLS-1$
    }
  }

  public List<IDatabaseConnection> getDatasources() throws DatasourceMgmtServiceException {
    try {
      List<IDatabaseConnection> datasourceList = new ArrayList<IDatabaseConnection>();
      List<RepositoryFile> repositoryFiles = getRepositoryFiles();
      if ( repositoryFiles != null ) {
        for ( RepositoryFile file : repositoryFiles ) {
          NodeRepositoryFileData data = repository.getDataForRead( file.getId(), NodeRepositoryFileData.class );
          IDatabaseConnection databaseConnection =
            databaseHelper.dataNodeToDatabaseConnection( file.getId(), file.getTitle(), data.getNode() );
          // IPasswordService passwordService = PentahoSystem.get(IPasswordService.class,
          // PentahoSessionHolder.getSession());
          // databaseMeta.setPassword(passwordService.decrypt(databaseMeta.getPassword()));
          datasourceList.add( databaseConnection );
        }
      }
      return datasourceList;
      // } catch(PasswordServiceException pse) {
      // throw new DatasourceMgmtServiceException(Messages.getInstance()
      //      .getErrorString("DatasourceMgmtService.ERROR_0008_UNABLE_TO_DECRYPT_PASSWORD"), pse ); //$NON-NLS-1$
    } catch ( UnifiedRepositoryException ure ) {
      throw new DatasourceMgmtServiceException( Messages.getInstance().getErrorString(
        "DatasourceMgmtService.ERROR_0004_UNABLE_TO_RETRIEVE_DATASOURCE", "", ure.getLocalizedMessage() ), ure ); //$NON-NLS-1$ //$NON-NLS-2$
    }
  }

  public List<String> getDatasourceIds() throws DatasourceMgmtServiceException {
    try {
      List<String> datasourceList = new ArrayList<String>();
      List<RepositoryFile> repositoryFiles = getRepositoryFiles();
      if ( repositoryFiles != null ) {
        for ( RepositoryFile file : repositoryFiles ) {
          datasourceList.add( file.getId().toString() );
        }
      }
      return datasourceList;
    } catch ( UnifiedRepositoryException ure ) {
      throw new DatasourceMgmtServiceException( Messages.getInstance().getErrorString(
        "DatasourceMgmtService.ERROR_0004_UNABLE_TO_RETRIEVE_DATASOURCE", "", ure.getLocalizedMessage() ), ure ); //$NON-NLS-1$ //$NON-NLS-2$
    }
  }

  public String updateDatasourceById( String id, IDatabaseConnection databaseConnection )
    throws NonExistingDatasourceException, DatasourceMgmtServiceException {
    RepositoryFile file = null;
    try {
      if ( !hasDataAccessPermission() ) {
        throw new DatasourceMgmtServiceException( "Access Denied" );
      }
      file = repository.getFileById( id );
    } catch ( UnifiedRepositoryException ure ) {
      throw new DatasourceMgmtServiceException(
        Messages
          .getInstance()
          .getErrorString(
            "DatasourceMgmtService.ERROR_0003_UNABLE_TO_UPDATE_DATASOURCE", databaseConnection.getName(), ure.getLocalizedMessage() ), ure ); //$NON-NLS-1$
    }
    return updateDatasource( file, databaseConnection );
  }

  public String updateDatasourceByName( String name, IDatabaseConnection databaseConnection )
    throws NonExistingDatasourceException, DatasourceMgmtServiceException {
    RepositoryFile file = null;
    try {
      if ( !hasDataAccessPermission() ) {
        throw new DatasourceMgmtServiceException( "Access Denied" );
      }
      if ( databaseConnection.getId() != null ) {
        file = repository.getFileById( databaseConnection.getId() );
      } else {
        file = repository.getFile( getPath( name ) );
      }
    } catch ( UnifiedRepositoryException ure ) {
      throw new DatasourceMgmtServiceException(
        Messages
          .getInstance()
          .getErrorString(
            "DatasourceMgmtService.ERROR_0003_UNABLE_TO_UPDATE_DATASOURCE", databaseConnection.getName(), ure.getLocalizedMessage() ), ure ); //$NON-NLS-1$
    }
    return updateDatasource( file, databaseConnection );
  }

  private String updateDatasource( RepositoryFile file, IDatabaseConnection databaseConnection )
    throws NonExistingDatasourceException, DatasourceMgmtServiceException {
    try {
      // IPasswordService passwordService = PentahoSystem.get(IPasswordService.class,
      // PentahoSessionHolder.getSession());
      // Store the new encrypted password in the datasource object
      // databaseMeta.setPassword(passwordService.encrypt(databaseMeta.getPassword()));

      if ( !hasDataAccessPermission() ) {
        throw new DatasourceMgmtServiceException( "Access Denied" );
      }

      if ( file != null ) {
        if ( isConnector( databaseConnection ) ) {
          secure( databaseConnection, saved( file ) );
        }
        file =
          new RepositoryFile.Builder( file ).versionId( file.getVersionId() ).id( file.getId() ).title(
            RepositoryFile.DEFAULT_LOCALE, databaseConnection.getName() ).build();
        file =
          repository.updateFile( file, new NodeRepositoryFileData( databaseHelper
            .databaseConnectionToDataNode( databaseConnection ) ), null );
        renameIfNecessary( databaseConnection, file );
        return file.getId().toString();
      } else {
        throw new NonExistingDatasourceException( Messages.getInstance().getErrorString(
          "DatasourceMgmtService.ERROR_0006_DATASOURCE_DOES_NOT_EXIST", databaseConnection.getName() ) ); //$NON-NLS-1$
      }

      // } catch(PasswordServiceException pse) {
      // throw new DatasourceMgmtServiceException(Messages.getInstance()
      //      .getErrorString("DatasourceMgmtService.ERROR_0007_UNABLE_TO_ENCRYPT_PASSWORD"), pse ); //$NON-NLS-1$
    } catch ( UnifiedRepositoryException ure ) {
      throw new DatasourceMgmtServiceException(
        Messages
          .getInstance()
          .getErrorString(
            "DatasourceMgmtService.ERROR_0003_UNABLE_TO_UPDATE_DATASOURCE", databaseConnection.getName(), ure.getLocalizedMessage() ), ure ); //$NON-NLS-1$
    }
  }

  private String getDatabaseParentFolderPath() {
    return ClientRepositoryPaths.getEtcFolderPath() + RepositoryFile.SEPARATOR + FOLDER_PDI + RepositoryFile.SEPARATOR
      + FOLDER_DATABASES;
  }

  /**
   * The id of /etc/pdi/databases, or null when it can't be found. A missing folder means "no connections" for reads,
   * so that the platform still starts (CWBA-759); it is looked up again on the next call, and not cached as missing.
   */
  /** The missing folder is logged once, not on every call that finds it missing. */
  private final java.util.concurrent.atomic.AtomicBoolean missingFolderLogged =
    new java.util.concurrent.atomic.AtomicBoolean();

  /** Whether the missing folder was logged (for tests). */
  boolean missingFolderLogged() {
    return missingFolderLogged.get();
  }

  private Serializable getDatabaseParentFolderId() {
    if ( cachedDatabaseParentFolderId == null ) {
      try {
        RepositoryFile f = repository.getFile( getDatabaseParentFolderPath() );
        if ( f == null ) {
          if ( missingFolderLogged.compareAndSet( false, true ) ) {
            LOG.warn( "No " + getDatabaseParentFolderPath() + " folder in the repository, or the caller can't read it, "
              + "so no database connections are listed. The folder is made when the repository is first set up "
              + "(CWBA-759). Logged once." );
          }
          return null;
        }
        cachedDatabaseParentFolderId = f.getId();
      } catch ( UnifiedRepositoryException ure ) {
        return cachedDatabaseParentFolderId;
      }
    }
    return cachedDatabaseParentFolderId;
  }

  /** The folder to create a connection in; refuses with a clear message, not a NullPointerException, without one. */
  private Serializable requireDatabaseParentFolderId() throws DatasourceMgmtServiceException {
    Serializable id = getDatabaseParentFolderId();
    if ( id == null ) {
      throw new DatasourceMgmtServiceException( "The repository has no " + getDatabaseParentFolderPath()
        + " folder to keep database connections in (CWBA-759)." );
    }
    return id;
  }

  private List<RepositoryFile> getRepositoryFiles() {
    Serializable folderId = getDatabaseParentFolderId();
    if ( folderId != null ) {
      return repository.getChildren( folderId, "*" + RepositoryObjectType.DATABASE.getExtension() );
    } else {
      return null;
    }

  }

  private String getPath( final String name ) {
    String escapedName = RepositoryFilenameUtils.escape( name, cachedReservedChars );
    return getDatabaseParentFolderPath() + RepositoryFile.SEPARATOR + escapedName
      + RepositoryObjectType.DATABASE.getExtension();
  }

  private void renameIfNecessary( final IDatabaseConnection databaseConnection, final RepositoryFile file ) {
    if ( !isRenamed( databaseConnection, file ) ) {
      return;
    }
    StringBuilder buf = new StringBuilder( file.getPath().length() );
    buf.append( getParentPath( file.getPath() ) );
    buf.append( RepositoryFile.SEPARATOR );
    buf.append( RepositoryFilenameUtils.escape( databaseConnection.getName(), cachedReservedChars ) );
    buf.append( RepositoryObjectType.DATABASE.getExtension() );
    repository.moveFile( file.getId(), buf.toString(), null );
  }

  private boolean isRenamed( final IDatabaseConnection databaseConnection, final RepositoryFile file ) {
    String filename = databaseConnection.getName() + RepositoryObjectType.DATABASE.getExtension();
    if ( !file.getName().equals( RepositoryFilenameUtils.escape( filename, cachedReservedChars ) ) ) {
      return true;
    }
    return false;
  }

  protected String getParentPath( final String path ) {
    if ( path == null ) {
      throw new IllegalArgumentException();
    } else if ( RepositoryFile.SEPARATOR.equals( path ) ) {
      return null;
    }
    int lastSlashIndex = path.lastIndexOf( RepositoryFile.SEPARATOR );
    if ( lastSlashIndex == 0 ) {
      return RepositoryFile.SEPARATOR;
    } else if ( lastSlashIndex > 0 ) {
      return path.substring( 0, lastSlashIndex );
    } else {
      throw new IllegalArgumentException();
    }
  }

  @VisibleForTesting
  /**
   * CWBA-620: a connector connection's secrets are stored encrypted with the server's key, never in clear. A connection
   * of a connector that isn't installed can't be saved: its secrets wouldn't be known.
   */
  private void secure( IDatabaseConnection connection, IDatabaseConnection saved ) throws DatasourceMgmtServiceException {
    if ( !isConnector( connection ) ) {
      return;
    }
    IDatabaseDialect dialect = databaseDialectService == null ? null : databaseDialectService.getDialect( connection );
    if ( !( dialect instanceof IConnectorDialect ) ) {
      throw new DatasourceMgmtServiceException( "The connector of " + connection.getName() + " isn't installed" );
    }
    IConnectorSecrets secrets;
    try {
      secrets = PentahoSystem.required( IConnectorSecrets.class );
    } catch ( IllegalStateException e ) { // CWBA-1285: nothing provides them on this server
      throw new DatasourceMgmtServiceException( "The connection's secrets couldn't be stored: this server has no "
        + "connector secrets service (" + e.getMessage() + ")" );
    }
    try {
      secrets.beforeSave( (IConnectorDialect) dialect, connection, saved );
    } catch ( IConnectorSecrets.Refused e ) {
      // the cause stays, so callers can tell the sender's mistake from a failure (CWBA-801)
      throw new DatasourceMgmtServiceException( e.getMessage(), e );
    } catch ( IllegalStateException e ) { // the key file
      throw new DatasourceMgmtServiceException( "The connection's secrets couldn't be stored: " + e.getMessage() );
    }
  }

  private static boolean isConnector( IDatabaseConnection connection ) {
    String type = connection.getDatabaseType() == null ? null : connection.getDatabaseType().getShortName();
    return type != null && type.startsWith( "CONNECTOR_" );
  }

  /** The connection as stored now; only read for connector connections. */
  private IDatabaseConnection saved( RepositoryFile file ) {
    NodeRepositoryFileData data = repository.getDataForRead( file.getId(), NodeRepositoryFileData.class );
    return data == null ? null : databaseHelper.dataNodeToDatabaseConnection( file.getId(), file.getTitle(), data.getNode() );
  }

  public boolean hasDataAccessPermission() {
    if ( policy != null && policy.isAllowed( "org.pentaho.platform.dataaccess.datasource.security.manage" ) ) {
      return true;
    }
    return false;
  }
}
