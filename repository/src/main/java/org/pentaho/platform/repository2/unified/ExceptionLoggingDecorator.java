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



package org.pentaho.platform.repository2.unified;

import java.io.Serializable;
import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.Callable;

import org.apache.commons.lang3.exception.ExceptionUtils;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.pentaho.platform.api.locale.IPentahoLocale;
import org.pentaho.platform.api.repository2.unified.IRepositoryFileData;
import org.pentaho.platform.api.repository2.unified.IUnifiedRepository;
import org.pentaho.platform.api.repository2.unified.RepositoryFile;
import org.pentaho.platform.api.repository2.unified.RepositoryFileAce;
import org.pentaho.platform.api.repository2.unified.RepositoryFileAcl;
import org.pentaho.platform.api.repository2.unified.RepositoryFilePermission;
import org.pentaho.platform.api.repository2.unified.RepositoryFileTree;
import org.pentaho.platform.api.repository2.unified.RepositoryRequest;
import org.pentaho.platform.api.repository2.unified.UnifiedRepositoryAccessDeniedException;
import org.pentaho.platform.api.repository2.unified.UnifiedRepositoryCreateFileException;
import org.pentaho.platform.api.repository2.unified.UnifiedRepositoryException;
import org.pentaho.platform.api.repository2.unified.UnifiedRepositoryUpdateFileException;
import org.pentaho.platform.api.repository2.unified.VersionSummary;
import org.pentaho.platform.repository2.messages.Messages;
import org.springframework.util.Assert;

/**
 * Decorates another {@code IUnifiedRepository} instance and logs exceptions if they occur. Also, a new non-chained
 * exception is thrown. (The root cause will not leave this class.)
 * 
 * @author mlowery
 */
public class ExceptionLoggingDecorator implements IUnifiedRepository {

  // ~ Static fields/initializers
  // ======================================================================================

  private static final Log logger = LogFactory.getLog( ExceptionLoggingDecorator.class );

  // ~ Instance fields
  // =================================================================================================

  private final IUnifiedRepository delegatee;

  /** Folders of the system under /etc, which no other user reaches. */
  private final SystemFolders kept;
  /** Changes under /etc, for administrators and the system, but for the folders users publish to. */
  private final EtcWrites etc;
  /** Every caller, plugins included, goes by the permissions of the data source that a file belongs to. */
  private final DataSourceFiles dataSources;
  // Each change is counted in SharedObjectsGeneration once it is done (CWDI-367): a file made in a folder, or changed,
  // under /etc/pdi, and every delete, move, copy, restore and undelete, whose path isn't looked up.

  private final Map<String, ExceptionConverter> exceptionConverterMap;

  // ~ Constructors
  // ====================================================================================================

  public ExceptionLoggingDecorator( final IUnifiedRepository delegatee,
      final Map<String, ExceptionConverter> exceptionConverterMap ) {
    super();
    Assert.notNull( delegatee, "Delegatee must not be null" );
    this.delegatee = delegatee;
    this.kept = new SystemFolders( delegatee );
    this.etc = new EtcWrites( delegatee );
    this.dataSources = new DataSourceFiles( delegatee );
    this.exceptionConverterMap = exceptionConverterMap;
  }

  // ~ Methods
  // =========================================================================================================

  public boolean canUnlockFile( final Serializable fileId ) {
    return callLogThrow( new Callable<Boolean>() {
      public Boolean call() throws Exception {
        kept.checkId( fileId );
        return delegatee.canUnlockFile( fileId );
      }
    }, Messages.getInstance().getString( "ExceptionLoggingDecorator.canUnlockFile", fileId ) ); //$NON-NLS-1$
  }

  public RepositoryFile createFile( final Serializable parentFolderId, final RepositoryFile file,
      final IRepositoryFileData data, final String versionMessage ) {
    Constructor exceptionConstructor = null;
    try {
      exceptionConstructor = UnifiedRepositoryCreateFileException.class.getConstructor( String.class, Throwable.class );
    } catch ( NoSuchMethodException e ) {
      logger.error( e );
    }
    return callLogThrow( new Callable<RepositoryFile>() {
      public RepositoryFile call() throws Exception {
        kept.checkNew( parentFolderId, file.getName() );
        etc.checkNew( parentFolderId, file.getName() );
        dataSources.checkWrite( parentFolderId );
        boolean shared = sharedObjects( parentFolderId );
        return counted( shared, delegatee.createFile( parentFolderId, file, data, versionMessage ) );
      }
    }, Messages.getInstance().getString( "ExceptionLoggingDecorator.createFile", file.getName() ), exceptionConstructor ); //$NON-NLS-1$
  }

  public RepositoryFile createFolder( final Serializable parentFolderId, final RepositoryFile file,
      final String versionMessage ) {
    return callLogThrow( new Callable<RepositoryFile>() {
      public RepositoryFile call() throws Exception {
        kept.checkNew( parentFolderId, file.getName() );
        etc.checkNew( parentFolderId, file.getName() );
        dataSources.checkWrite( parentFolderId );
        boolean shared = sharedObjects( parentFolderId );
        return counted( shared, delegatee.createFolder( parentFolderId, file, versionMessage ) );
      }
    }, Messages.getInstance().getString( "ExceptionLoggingDecorator.createFolder", file.getName() ) ); //$NON-NLS-1$
  }

  public void deleteFile( final Serializable fileId, final boolean permanent, final String versionMessage ) {
    callLogThrow( new Callable<Void>() {
      public Void call() throws Exception {
        kept.checkWhole( fileId );
        etc.checkId( fileId );
        if ( permanent ) {
          dataSources.checkDelete( fileId );
        } else {
          dataSources.checkTrash( fileId );
        }
        delegatee.deleteFile( fileId, permanent, versionMessage );
        SharedObjectsGeneration.changed();
        return null;
      }
    }, Messages.getInstance().getString( "ExceptionLoggingDecorator.deleteFile", fileId ) ); //$NON-NLS-1$
  }

  public void deleteFile( final Serializable fileId, final String versionMessage ) {
    callLogThrow( new Callable<Void>() {
      public Void call() throws Exception {
        kept.checkWhole( fileId );
        etc.checkId( fileId );
        dataSources.checkTrash( fileId );
        delegatee.deleteFile( fileId, versionMessage );
        SharedObjectsGeneration.changed();
        return null;
      }
    }, Messages.getInstance().getString( "ExceptionLoggingDecorator.deleteFile", fileId ) ); //$NON-NLS-1$
  }

  public void deleteFileAtVersion( final Serializable fileId, final Serializable versionId ) {
    callLogThrow( new Callable<Void>() {
      public Void call() throws Exception {
        kept.checkId( fileId );
        etc.checkId( fileId );
        dataSources.checkDelete( fileId );
        delegatee.deleteFileAtVersion( fileId, versionId );
        SharedObjectsGeneration.changed();
        return null;
      }
    }, Messages.getInstance().getString( "ExceptionLoggingDecorator.deleteFileAtVersion", fileId, versionId ) ); //$NON-NLS-1$
  }

  public RepositoryFileAcl getAcl( final Serializable fileId ) {
    return callLogThrow( new Callable<RepositoryFileAcl>() {
      public RepositoryFileAcl call() throws Exception {
        kept.checkId( fileId );
        return delegatee.getAcl( fileId );
      }
    }, Messages.getInstance().getString( "ExceptionLoggingDecorator.getAcl", fileId ) ); //$NON-NLS-1$
  }

  @Override
  public List<RepositoryFile> getChildren( final RepositoryRequest repositoryRequest ) {
    return callLogThrow( new Callable<List<RepositoryFile>>() {
      public List<RepositoryFile> call() throws Exception {
        kept.checkId( repositoryRequest.getPath() ); // a folder's id
        return kept.visible( delegatee.getChildren( repositoryRequest ) );
      }
    }, Messages.getInstance().getString( "ExceptionLoggingDecorator.getChildren", repositoryRequest.getPath() ) ); //$NON-NLS-1$
  }

  @Deprecated
  public List<RepositoryFile> getChildren( final Serializable folderId ) {
    return getChildren( folderId, "", false );
  }

  @Deprecated
  public List<RepositoryFile> getChildren( final Serializable folderId, final String filter ) {
    return getChildren( folderId, filter, false );
  }

  @Deprecated
  public List<RepositoryFile> getChildren( final Serializable folderId, final String filter, final Boolean showHiddenFiles ) {
    return getChildren( new RepositoryRequest( folderId.toString(), showHiddenFiles, -1, filter ) );
  }

  public <T extends IRepositoryFileData> T getDataAtVersionForExecute( final Serializable fileId,
      final Serializable versionId, final Class<T> dataClass ) {
    return callLogThrow( new Callable<T>() {
      public T call() throws Exception {
        kept.checkId( fileId );
        dataSources.checkRead( fileId );
        return delegatee.getDataAtVersionForExecute( fileId, versionId, dataClass );
      }
    }, Messages.getInstance().getString( "ExceptionLoggingDecorator.getDataAtVersion", fileId, versionId ) ); //$NON-NLS-1$
  }

  public <T extends IRepositoryFileData> T getDataAtVersionForRead( final Serializable fileId,
      final Serializable versionId, final Class<T> dataClass ) {
    return callLogThrow( new Callable<T>() {
      public T call() throws Exception {
        kept.checkId( fileId );
        dataSources.checkRead( fileId );
        return delegatee.getDataAtVersionForRead( fileId, versionId, dataClass );
      }
    }, Messages.getInstance().getString( "ExceptionLoggingDecorator.getDataAtVersion", fileId, versionId ) ); //$NON-NLS-1$
  }

  public <T extends IRepositoryFileData> T getDataForExecute( final Serializable fileId, final Class<T> dataClass ) {
    return callLogThrow( new Callable<T>() {
      public T call() throws Exception {
        kept.checkId( fileId );
        dataSources.checkRead( fileId );
        return delegatee.getDataForExecute( fileId, dataClass );
      }
    }, Messages.getInstance().getString( "ExceptionLoggingDecorator.getData", fileId ) ); //$NON-NLS-1$
  }

  public <T extends IRepositoryFileData> java.util.List<T> getDataForExecuteInBatch( final List<RepositoryFile> files,
      final Class<T> dataClass ) {
    return callLogThrow( new Callable<List<T>>() {
      public List<T> call() throws Exception {
        files.forEach( kept::checkFile );
        files.forEach( file -> dataSources.checkRead( file.getId() ) );
        return delegatee.getDataForReadInBatch( files, dataClass );
      }
    }, Messages.getInstance().getString( "ExceptionLoggingDecorator.getDataInBatch" ) ); //$NON-NLS-1$
  }

  public <T extends IRepositoryFileData> T getDataForRead( final Serializable fileId, final Class<T> dataClass ) {
    return callLogThrow( new Callable<T>() {
      public T call() throws Exception {
        kept.checkId( fileId );
        dataSources.checkRead( fileId );
        return delegatee.getDataForRead( fileId, dataClass );
      }
    }, Messages.getInstance().getString( "ExceptionLoggingDecorator.getData", fileId ) ); //$NON-NLS-1$
  }

  public <T extends IRepositoryFileData> List<T> getDataForReadInBatch( final List<RepositoryFile> files,
      final Class<T> dataClass ) {
    return callLogThrow( new Callable<List<T>>() {
      public List<T> call() throws Exception {
        files.forEach( kept::checkFile );
        files.forEach( file -> dataSources.checkRead( file.getId() ) );
        return delegatee.getDataForReadInBatch( files, dataClass );
      }
    }, Messages.getInstance().getString( "ExceptionLoggingDecorator.getDataInBatch" ) ); //$NON-NLS-1$
  }

  public List<RepositoryFile> getDeletedFiles( final String origParentFolderPath ) {
    return callLogThrow( new Callable<List<RepositoryFile>>() {
      public List<RepositoryFile> call() throws Exception {
        return kept.visibleDeleted( delegatee.getDeletedFiles( origParentFolderPath ) );
      }
    }, Messages.getInstance().getString( "ExceptionLoggingDecorator.getDeletedFilesInFolder", origParentFolderPath ) ); //$NON-NLS-1$
  }

  public List<RepositoryFile> getDeletedFiles( final String origParentFolderPath, final String filter ) {
    return callLogThrow( new Callable<List<RepositoryFile>>() {
      public List<RepositoryFile> call() throws Exception {
        return kept.visibleDeleted( delegatee.getDeletedFiles( origParentFolderPath, filter ) );
      }
    }, Messages.getInstance().getString( "ExceptionLoggingDecorator.getDeletedFilesInFolder", origParentFolderPath ) ); //$NON-NLS-1$
  }

  public List<RepositoryFile> getDeletedFiles() {
    return callLogThrow( new Callable<List<RepositoryFile>>() {
      public List<RepositoryFile> call() throws Exception {
        return kept.visibleDeleted( delegatee.getDeletedFiles() );
      }
    }, Messages.getInstance().getString( "ExceptionLoggingDecorator.getDeletedFiles" ) ); //$NON-NLS-1$
  }

  public List<RepositoryFile> getAllDeletedFiles() {
    return callLogThrow( new Callable<List<RepositoryFile>>() {
      public List<RepositoryFile> call() throws Exception {
        return kept.visibleDeleted( delegatee.getAllDeletedFiles() );
      }
    }, Messages.getInstance().getString( "ExceptionLoggingDecorator.getAllDeletedFiles" ) ); //$NON-NLS-1$
  }

  public List<RepositoryFileAce> getEffectiveAces( final Serializable fileId ) {
    return callLogThrow( new Callable<List<RepositoryFileAce>>() {
      public List<RepositoryFileAce> call() throws Exception {
        kept.checkId( fileId );
        return delegatee.getEffectiveAces( fileId );
      }
    }, Messages.getInstance().getString( "ExceptionLoggingDecorator.getEffectiveAces", fileId ) ); //$NON-NLS-1$
  }

  public List<RepositoryFileAce> getEffectiveAces( final Serializable fileId, final boolean forceEntriesInheriting ) {
    return callLogThrow( new Callable<List<RepositoryFileAce>>() {
      public List<RepositoryFileAce> call() throws Exception {
        kept.checkId( fileId );
        return delegatee.getEffectiveAces( fileId, forceEntriesInheriting );
      }
    }, Messages.getInstance().getString( "ExceptionLoggingDecorator.getEffectiveAces", fileId ) ); //$NON-NLS-1$
  }

  public RepositoryFile getFile( final String path ) {
    return callLogThrow( new Callable<RepositoryFile>() {
      public RepositoryFile call() throws Exception {
        kept.checkPath( path );
        return delegatee.getFile( path );
      }
    }, Messages.getInstance().getString( "ExceptionLoggingDecorator.getFile", path ) ); //$NON-NLS-1$
  }

  public RepositoryFile getFile( final String path, final boolean loadLocaleMaps ) {
    return callLogThrow( new Callable<RepositoryFile>() {
      public RepositoryFile call() throws Exception {
        kept.checkPath( path );
        return delegatee.getFile( path, loadLocaleMaps );
      }
    }, Messages.getInstance().getString( "ExceptionLoggingDecorator.getFile", path ) ); //$NON-NLS-1$
  }

  public RepositoryFile getFileAtVersion( final Serializable fileId, final Serializable versionId ) {
    return callLogThrow( new Callable<RepositoryFile>() {
      public RepositoryFile call() throws Exception {
        kept.checkId( fileId );
        return delegatee.getFileAtVersion( fileId, versionId );
      }
    }, Messages.getInstance().getString( "ExceptionLoggingDecorator.getFileAtVersion", fileId, versionId ) ); //$NON-NLS-1$
  }

  public RepositoryFile getFileById( final Serializable fileId ) {
    return callLogThrow( new Callable<RepositoryFile>() {
      public RepositoryFile call() throws Exception {
        kept.checkId( fileId );
        return delegatee.getFileById( fileId );
      }
    }, Messages.getInstance().getString( "ExceptionLoggingDecorator.getFileById", fileId ) ); //$NON-NLS-1$
  }

  public RepositoryFile getFileById( final Serializable fileId, final boolean loadLocaleMaps ) {
    return callLogThrow( new Callable<RepositoryFile>() {
      public RepositoryFile call() throws Exception {
        kept.checkId( fileId );
        return delegatee.getFileById( fileId, loadLocaleMaps );
      }
    }, Messages.getInstance().getString( "ExceptionLoggingDecorator.getFileById", fileId ) ); //$NON-NLS-1$
  }

  @Override
  public RepositoryFile getFile( final String path, final IPentahoLocale locale ) {
    return callLogThrow( new Callable<RepositoryFile>() {
      public RepositoryFile call() throws Exception {
        kept.checkPath( path );
        return delegatee.getFile( path, locale );
      }
    }, Messages.getInstance().getString( "ExceptionLoggingDecorator.getFile", path ) ); //$NON-NLS-1$
  }

  @Override
  public RepositoryFile getFileById( final Serializable fileId, final IPentahoLocale locale ) {
    return callLogThrow( new Callable<RepositoryFile>() {
      public RepositoryFile call() throws Exception {
        kept.checkId( fileId );
        return delegatee.getFileById( fileId, locale );
      }
    }, Messages.getInstance().getString( "ExceptionLoggingDecorator.getFileById", fileId ) ); //$NON-NLS-1$
  }

  @Override
  public RepositoryFile getFile( final String path, final boolean loadLocaleMaps, final IPentahoLocale locale ) {
    return callLogThrow( new Callable<RepositoryFile>() {
      public RepositoryFile call() throws Exception {
        kept.checkPath( path );
        return delegatee.getFile( path, loadLocaleMaps, locale );
      }
    }, Messages.getInstance().getString( "ExceptionLoggingDecorator.getFile", path ) ); //$NON-NLS-1$
  }

  @Override
  public RepositoryFile getFileById( final Serializable fileId, final boolean loadLocaleMaps,
      final IPentahoLocale locale ) {
    return callLogThrow( new Callable<RepositoryFile>() {
      public RepositoryFile call() throws Exception {
        kept.checkId( fileId );
        return delegatee.getFileById( fileId, loadLocaleMaps, locale );
      }
    }, Messages.getInstance().getString( "ExceptionLoggingDecorator.getFileById", fileId ) ); //$NON-NLS-1$
  }

  public List<VersionSummary> getVersionSummaries( final Serializable fileId ) {
    return callLogThrow( new Callable<List<VersionSummary>>() {
      public List<VersionSummary> call() throws Exception {
        kept.checkId( fileId );
        return delegatee.getVersionSummaries( fileId );
      }
    }, Messages.getInstance().getString( "ExceptionLoggingDecorator.getVersionSummaries", fileId ) ); //$NON-NLS-1$
  }

  public VersionSummary getVersionSummary( final Serializable fileId, final Serializable versionId ) {
    return callLogThrow( new Callable<VersionSummary>() {
      public VersionSummary call() throws Exception {
        kept.checkId( fileId );
        return delegatee.getVersionSummary( fileId, versionId );
      }
    }, Messages.getInstance().getString( "ExceptionLoggingDecorator.getVersionSummary", fileId, versionId ) ); //$NON-NLS-1$
  }

  public List<VersionSummary> getVersionSummaryInBatch( final List<RepositoryFile> files ) {
    return callLogThrow( new Callable<List<VersionSummary>>() {
      public List<VersionSummary> call() throws Exception {
        files.forEach( kept::checkFile );
        return delegatee.getVersionSummaryInBatch( files );
      }
    }, Messages.getInstance().getString( "ExceptionLoggingDecorator.getVersionSummaryInBatch" ) ); //$NON-NLS-1$
  }

  public boolean hasAccess( final String path, final EnumSet<RepositoryFilePermission> permissions ) {
    return callLogThrow( new Callable<Boolean>() {
      public Boolean call() throws Exception {
        kept.checkPath( path );
        return delegatee.hasAccess( path, permissions );
      }
    }, Messages.getInstance().getString( "ExceptionLoggingDecorator.hasAccess", path ) ); //$NON-NLS-1$
  }

  public void lockFile( final Serializable fileId, final String message ) {
    callLogThrow( new Callable<Void>() {
      public Void call() throws Exception {
        kept.checkId( fileId );
        etc.checkId( fileId );
        delegatee.lockFile( fileId, message );
        return null;
      }
    }, Messages.getInstance().getString( "ExceptionLoggingDecorator.lockFile", fileId ) ); //$NON-NLS-1$
  }

  public void moveFile( final Serializable fileId, final String destAbsPath, final String versionMessage ) {
    callLogThrow( new Callable<Void>() {
      public Void call() throws Exception {
        kept.checkWhole( fileId );
        kept.checkTarget( fileId, destAbsPath );
        etc.checkId( fileId );
        etc.checkTarget( fileId, destAbsPath );
        dataSources.checkMove( fileId, destAbsPath );
        delegatee.moveFile( fileId, destAbsPath, versionMessage );
        SharedObjectsGeneration.changed();
        return null;
      }
    }, Messages.getInstance().getString( "ExceptionLoggingDecorator.moveFile", fileId, destAbsPath ) ); //$NON-NLS-1$
  }

  public void copyFile( final Serializable fileId, final String destAbsPath, final String versionMessage ) {
    callLogThrow( new Callable<Void>() {
      public Void call() throws Exception {
        kept.checkWhole( fileId );
        kept.checkTarget( fileId, destAbsPath );
        etc.checkTarget( fileId, destAbsPath );
        dataSources.checkCopy( fileId, destAbsPath );
        delegatee.copyFile( fileId, destAbsPath, versionMessage );
        SharedObjectsGeneration.changed();
        return null;
      }
    }, Messages.getInstance().getString( "ExceptionLoggingDecorator.copyFile", fileId, destAbsPath ) ); //$NON-NLS-1$
  }

  public void
    restoreFileAtVersion( final Serializable fileId, final Serializable versionId, final String versionMessage ) {
    callLogThrow( new Callable<Void>() {
      public Void call() throws Exception {
        kept.checkId( fileId );
        etc.checkId( fileId );
        dataSources.checkWrite( fileId );
        delegatee.restoreFileAtVersion( fileId, versionId, versionMessage );
        SharedObjectsGeneration.changed();
        return null;
      }
    }, Messages.getInstance().getString( "ExceptionLoggingDecorator.restoreFileAtVersion", fileId, versionId ) ); //$NON-NLS-1$
  }

  public void undeleteFile( final Serializable fileId, final String versionMessage ) {
    callLogThrow( new Callable<Void>() {
      public Void call() throws Exception {
        kept.checkId( fileId );
        etc.checkRestore( fileId );
        delegatee.undeleteFile( fileId, versionMessage );
        SharedObjectsGeneration.changed();
        return null;
      }
    }, Messages.getInstance().getString( "ExceptionLoggingDecorator.undeleteFile", fileId ) ); //$NON-NLS-1$
  }

  public void unlockFile( final Serializable fileId ) {
    callLogThrow( new Callable<Void>() {
      public Void call() throws Exception {
        kept.checkId( fileId );
        etc.checkId( fileId );
        delegatee.unlockFile( fileId );
        return null;
      }
    }, Messages.getInstance().getString( "ExceptionLoggingDecorator.unlockFile", fileId ) ); //$NON-NLS-1$
  }

  public RepositoryFileAcl updateAcl( final RepositoryFileAcl acl ) {
    return callLogThrow( new Callable<RepositoryFileAcl>() {
      public RepositoryFileAcl call() throws Exception {
        kept.checkId( acl.getId() );
        etc.checkId( acl.getId() );
        dataSources.checkWrite( acl.getId() );
        return delegatee.updateAcl( acl );
      }
    }, Messages.getInstance().getString( "ExceptionLoggingDecorator.updateAcl", acl != null ? acl.getId() : null ) ); //$NON-NLS-1$
  }

  public RepositoryFile updateFile( final RepositoryFile file, final IRepositoryFileData data,
      final String versionMessage ) {
    Constructor exceptionConstructor = null;
    try {
      exceptionConstructor = UnifiedRepositoryUpdateFileException.class.getConstructor( String.class, Throwable.class );
    } catch ( NoSuchMethodException e ) {
      logger.error( e );
    }
    return callLogThrow( new Callable<RepositoryFile>() {
      public RepositoryFile call() throws Exception {
        kept.checkFile( file );
        etc.checkId( file.getId() );
        dataSources.checkWrite( file.getId() );
        boolean shared = sharedObjects( file.getId() );
        return counted( shared, delegatee.updateFile( file, data, versionMessage ) );
      }
    }, Messages.getInstance().getString( "ExceptionLoggingDecorator.updateFile", file != null ? file.getId() : null ), exceptionConstructor ); //$NON-NLS-1$
  }

  @Override
  public RepositoryFileTree getTree( final RepositoryRequest repositoryRequest ) {
    return callLogThrow( new Callable<RepositoryFileTree>() {
      public RepositoryFileTree call() throws Exception {
        kept.checkPath( repositoryRequest.getPath() );
        return kept.visible( delegatee.getTree( repositoryRequest ) );
      }
    }, Messages.getInstance().getString( "ExceptionLoggingDecorator.getTree", repositoryRequest.getPath() ) ); //$NON-NLS-1$
  }

  @Deprecated
  public RepositoryFileTree getTree( final String path, final int depth,
                                     final String filter, final boolean showHidden ) {
    return getTree( new RepositoryRequest( path, showHidden, depth, filter ) );
  }

  public RepositoryFile createFile( final Serializable parentFolderId, final RepositoryFile file,
      final IRepositoryFileData data, final RepositoryFileAcl acl, final String versionMessage ) {
    Constructor exceptionConstructor = null;
    try {
      exceptionConstructor = UnifiedRepositoryCreateFileException.class.getConstructor( String.class, Throwable.class );
    } catch ( NoSuchMethodException e ) {
      logger.error( e );
    }
    return callLogThrow( new Callable<RepositoryFile>() {
      public RepositoryFile call() throws Exception {
        kept.checkNew( parentFolderId, file.getName() );
        etc.checkNew( parentFolderId, file.getName() );
        dataSources.checkWrite( parentFolderId );
        boolean shared = sharedObjects( parentFolderId );
        return counted( shared, delegatee.createFile( parentFolderId, file, data, acl, versionMessage ) );
      }
    }, Messages.getInstance().getString( "ExceptionLoggingDecorator.createFile", file.getName() ), exceptionConstructor  ); //$NON-NLS-1$
  }

  public RepositoryFile createFolder( final Serializable parentFolderId, final RepositoryFile file,
      final RepositoryFileAcl acl, final String versionMessage ) {
    return callLogThrow( new Callable<RepositoryFile>() {
      public RepositoryFile call() throws Exception {
        kept.checkNew( parentFolderId, file.getName() );
        etc.checkNew( parentFolderId, file.getName() );
        dataSources.checkWrite( parentFolderId );
        boolean shared = sharedObjects( parentFolderId );
        return counted( shared, delegatee.createFolder( parentFolderId, file, acl, versionMessage ) );
      }
    }, Messages.getInstance().getString( "ExceptionLoggingDecorator.createFolder", file.getName() ) ); //$NON-NLS-1$
  }

  /**
   * Calls the Callable and returns the value it returns. If an exception occurs, it is logged and a new
   * non-chained exception is thrown.
   * 
   * @param <T>
   *          return type
   * @param callable
   *          code to call
   * @param message
   *          verbose description of operation
   * @return return value of Callable
   */
  private <T> T callLogThrow( final Callable<T> callable, final String message ) {
    return callLogThrow( callable, message, null );
  }

  /**
   * Calls the Callable and returns the value it returns. If an exception occurs, it is logged and a new
   * non-chained exception is thrown.
   *
   * @param <T>
   *          return type
   * @param callable
   *          code to call
   * @param message
   *          verbose description of operation
   * @param exceptionConstructor
   *          Constructor of specific exception to use
   * @return return value of Callable
   */
  private <T> T callLogThrow( final Callable<T> callable, final String message, Constructor<UnifiedRepositoryException> exceptionConstructor ) {
    try {
      return callable.call();
    } catch ( UnifiedRepositoryAccessDeniedException e ) {
      // already a refusal (the repository's own checks, CWBA-1067, and the refusals whose message is for the user):
      // wrapped as a general error it answered 500 instead of 403
      throw e;
    } catch ( Exception e ) {
      // generate reference #
      String refNum = UUID.randomUUID().toString();
      if ( logger.isDebugEnabled() ) {
        logger.debug( Messages.getInstance().getString( "ExceptionLoggingDecorator.referenceNumber", refNum ), e ); //$NON-NLS-1$
      }

      // list all exceptions in stack
      @SuppressWarnings( "unchecked" )
      List<Throwable> throwablesInStack = ExceptionUtils.getThrowableList( e );
      // reverse them so most specific exception (root cause) comes first
      Collections.reverse( throwablesInStack );

      for ( Throwable t : throwablesInStack ) {
        ExceptionConverter converter = converterFor( t );
        if ( converter != null && t instanceof Exception ) {
          throw converter.convertException( (Exception) t, message, refNum );
        }
      }

      if ( exceptionConstructor != null ) {
        try {
          throw exceptionConstructor.newInstance( message, e );
        } catch ( InstantiationException | IllegalAccessException | InvocationTargetException e1 ) {
          logger.error( e1 );
        }
      }

      // no converter; throw general exception
      throw new UnifiedRepositoryException( Messages.getInstance().getString(
          "ExceptionLoggingDecorator.generalException", message, refNum ), e ); //$NON-NLS-1$

    }
  }

  /**
   * The converter registered for the exception's class or the nearest of its superclasses (CWBA-989). Spring
   * Security 6 throws AuthorizationDeniedException, a subclass of the AccessDeniedException the access-denied converter
   * is registered for; matched by exact name it was missed, and a refused write answered 500 instead of 403.
   */
  private ExceptionConverter converterFor( final Throwable t ) {
    if ( exceptionConverterMap == null ) {
      return null;
    }
    for ( Class<?> c = t.getClass(); c != null && c != Object.class; c = c.getSuperclass() ) {
      ExceptionConverter converter = exceptionConverterMap.get( c.getName() );
      if ( converter != null ) {
        return converter;
      }
    }
    return null;
  }

  public List<RepositoryFile> getReferrers( final Serializable fileId ) {
    return callLogThrow( new Callable<List<RepositoryFile>>() {
      public List<RepositoryFile> call() throws Exception {
        kept.checkId( fileId );
        return kept.visible( delegatee.getReferrers( fileId ) );
      }
    }, Messages.getInstance().getString( "ExceptionLoggingDecorator.getReferrers", fileId ) ); //$NON-NLS-1$
  }

  public void setFileMetadata( final Serializable fileId, final Map<String, Serializable> metadataMap ) {
    callLogThrow( new Callable<Void>() {
      public Void call() throws Exception {
        kept.checkId( fileId );
        etc.checkId( fileId );
        dataSources.checkWrite( fileId );
        delegatee.setFileMetadata( fileId, metadataMap );
        return null;
      }
    }, Messages.getInstance().getString( "ExceptionLoggingDecorator.setFileMetadata", fileId, metadataMap ) ); //$NON-NLS-1$
  }

  public Map<String, Serializable> getFileMetadata( final Serializable fileId ) {
    return callLogThrow( new Callable<Map<String, Serializable>>() {
      public Map<String, Serializable> call() throws Exception {
        kept.checkId( fileId );
        return delegatee.getFileMetadata( fileId );
      }
    }, Messages.getInstance().getString( "ExceptionLoggingDecorator.getFileMetadata", fileId ) ); //$NON-NLS-1$
  }

  public List<Character> getReservedChars() {
    return callLogThrow( new Callable<List<Character>>() {
      public List<Character> call() throws Exception {
        return delegatee.getReservedChars();
      }
    }, Messages.getInstance().getString( "ExceptionLoggingDecorator.getReservedChars" ) ); //$NON-NLS-1$
  }

  /**
   * Converts an exception before throwing to callers.
   */
  public static interface ExceptionConverter {

    /**
     * Converts the exception.
     * 
     * @param exception
     *          exception
     * @param activityMessage
     *          message describing activity in progress when exception occurred
     * @param refNum
     *          reference number generated on server for this exception
     * @return converted exception
     */
    UnifiedRepositoryException convertException( final Exception exception, final String activityMessage,
        final String refNum );

  }

  @Override
  public List<Locale> getAvailableLocalesForFileById( final Serializable fileId ) {
    return callLogThrow( new Callable<List<Locale>>() {
      public List<Locale> call() throws Exception {
        kept.checkId( fileId );
        return delegatee.getAvailableLocalesForFileById( fileId );
      }
    }, Messages.getInstance().getString( "ExceptionLoggingDecorator.getAvailableLocalesForFile", fileId ) ); //$NON-NLS-1$
  }

  @Override
  public List<Locale> getAvailableLocalesForFileByPath( final String relPath ) {
    return callLogThrow( new Callable<List<Locale>>() {
      public List<Locale> call() throws Exception {
        kept.checkPath( relPath );
        return delegatee.getAvailableLocalesForFileByPath( relPath );
      }
    }, Messages.getInstance().getString( "ExceptionLoggingDecorator.getAvailableLocalesForFile", relPath ) ); //$NON-NLS-1$
  }

  @Override
  public List<Locale> getAvailableLocalesForFile( final RepositoryFile repositoryFile ) {
    return callLogThrow( new Callable<List<Locale>>() {
      public List<Locale> call() throws Exception {
        kept.checkFile( repositoryFile );
        return delegatee.getAvailableLocalesForFile( repositoryFile );
      }
    }, Messages.getInstance()
        .getString( "ExceptionLoggingDecorator.getAvailableLocalesForFile", repositoryFile.getId() ) ); //$NON-NLS-1$
  }

  @Override
  public Properties getLocalePropertiesForFileById( final Serializable fileId, final String locale ) {
    return callLogThrow( new Callable<Properties>() {
      public Properties call() throws Exception {
        kept.checkId( fileId );
        return delegatee.getLocalePropertiesForFileById( fileId, locale );
      }
    }, Messages.getInstance().getString( "ExceptionLoggingDecorator.getLocalePropertiesForFile", fileId ) ); //$NON-NLS-1$
  }

  @Override
  public Properties getLocalePropertiesForFileByPath( final String relPath, final String locale ) {
    return callLogThrow( new Callable<Properties>() {
      public Properties call() throws Exception {
        kept.checkPath( relPath );
        return delegatee.getLocalePropertiesForFileByPath( relPath, locale );
      }
    }, Messages.getInstance().getString( "ExceptionLoggingDecorator.getLocalePropertiesForFile", relPath ) ); //$NON-NLS-1$
  }

  @Override
  public Properties getLocalePropertiesForFile( final RepositoryFile repositoryFile, final String locale ) {
    return callLogThrow( new Callable<Properties>() {
      public Properties call() throws Exception {
        kept.checkFile( repositoryFile );
        return delegatee.getLocalePropertiesForFile( repositoryFile, locale );
      }
    }, Messages.getInstance()
        .getString( "ExceptionLoggingDecorator.getLocalePropertiesForFile", repositoryFile.getId() ) ); //$NON-NLS-1$
  }

  @Override
  public void setLocalePropertiesForFileById( final Serializable fileId, final String locale,
      final Properties properties ) {
    callLogThrow( new Callable<Void>() {
      public Void call() throws Exception {
        kept.checkId( fileId );
        etc.checkId( fileId );
        dataSources.checkWrite( fileId );
        delegatee.setLocalePropertiesForFileById( fileId, locale, properties );
        return null;
      }
    }, Messages.getInstance().getString( "ExceptionLoggingDecorator.setLocalePropertiesForFile", fileId ) ); //$NON-NLS-1$
  }

  @Override
  public void setLocalePropertiesForFileByPath( final String relPath, final String locale,
                                                final Properties properties ) {
    callLogThrow( new Callable<Void>() {
      public Void call() throws Exception {
        kept.checkPath( relPath );
        etc.checkPathOf( relPath );
        dataSources.checkWriteByPath( relPath );
        delegatee.setLocalePropertiesForFileByPath( relPath, locale, properties );
        return null;
      }
    }, Messages.getInstance().getString( "ExceptionLoggingDecorator.setLocalePropertiesForFile", relPath ) ); //$NON-NLS-1$
  }

  @Override
  public void setLocalePropertiesForFile( final RepositoryFile repositoryFile, final String locale,
      final Properties properties ) {
    callLogThrow( new Callable<Void>() {
      public Void call() throws Exception {
        kept.checkFile( repositoryFile );
        etc.checkId( repositoryFile.getId() );
        dataSources.checkWrite( repositoryFile.getId() );
        delegatee.setLocalePropertiesForFile( repositoryFile, locale, properties );
        return null;
      }
    }, Messages.getInstance()
        .getString( "ExceptionLoggingDecorator.setLocalePropertiesForFile", repositoryFile.getId() ) ); //$NON-NLS-1$
  }

  @Override
  public void deleteLocalePropertiesForFile( final RepositoryFile repositoryFile, final String locale ) {
    callLogThrow( new Callable<Void>() {
      public Void call() throws Exception {
        kept.checkFile( repositoryFile );
        etc.checkId( repositoryFile.getId() );
        dataSources.checkWrite( repositoryFile.getId() );
        delegatee.deleteLocalePropertiesForFile( repositoryFile, locale );
        return null;
      }
    }, Messages.getInstance().getString(
        "ExceptionLoggingDecorator.deleteLocalePropertiesForFile", repositoryFile.getId() ) ); //$NON-NLS-1$
  }

  @Override
  public RepositoryFile updateFolder( final RepositoryFile folder, final String versionMessage ) {
    return callLogThrow( new Callable<RepositoryFile>() {
      public RepositoryFile call() throws Exception {
        kept.checkWhole( folder.getId() );
        etc.checkId( folder.getId() );
        dataSources.checkWrite( folder.getId() );
        boolean shared = sharedObjects( folder.getId() );
        return counted( shared, delegatee.updateFolder( folder, versionMessage ) );
      }
    }, Messages.getInstance()
        .getString( "ExceptionLoggingDecorator.updateFile", folder != null ? folder.getId() : null ) ); //$NON-NLS-1$
  }

  /**
   * Whether a write in this folder, or to this file, may change PDI's shared objects (CWDI-367). Decided before the
   * write from a lookup of its own: the file that a write gives back is never read here, since it may be a proxy that
   * loads itself later, and reading it now would fix its path while the file still exists. Not known counts.
   */
  private boolean sharedObjects( Serializable fileId ) {
    if ( fileId == null ) {
      return true;
    }
    try {
      RepositoryFile file = delegatee.getFileById( fileId );
      return file == null || SharedObjectsGeneration.isSharedObjects( file.getPath() );
    } catch ( RuntimeException e ) {
      return true;
    }
  }

  /** After a write that worked: counts it when it may have changed shared objects. */
  private static <T> T counted( boolean shared, T written ) {
    if ( shared ) {
      SharedObjectsGeneration.changed();
    }
    return written;
  }
}
