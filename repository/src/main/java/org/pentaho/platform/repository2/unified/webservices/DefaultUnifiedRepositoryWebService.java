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



package org.pentaho.platform.repository2.unified.webservices;

import java.io.Serializable;
import org.pentaho.platform.api.audit.AuditEvent;
import org.pentaho.platform.api.repository2.unified.RepositoryFileAcl;
import org.pentaho.platform.engine.core.audit.AuditTrail;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.function.Predicate;

import jakarta.jws.WebService;

import org.pentaho.platform.api.engine.IAuthorizationPolicy;
import org.pentaho.platform.api.mimetype.IPlatformMimeResolver;
import org.pentaho.platform.api.repository2.unified.IUnifiedRepository;
import org.pentaho.platform.api.repository2.unified.RepositoryFile;
import org.pentaho.platform.api.repository2.unified.RepositoryFileAce;
import org.pentaho.platform.api.repository2.unified.RepositoryFileTree;
import org.pentaho.platform.api.repository2.unified.RepositoryRequest;
import org.pentaho.platform.api.repository2.unified.UnifiedRepositoryAccessDeniedException;
import org.pentaho.platform.api.repository2.unified.VersionSummary;
import org.pentaho.platform.api.repository2.unified.data.node.NodeRepositoryFileData;
import com.crosswalkdata.platform.repository.PluginFileTypes;
import org.pentaho.platform.repository2.unified.DataSourceFiles;
import org.pentaho.platform.api.repository2.unified.webservices.RepositoryFileAclDto;
import org.pentaho.platform.api.repository2.unified.webservices.RepositoryFileDto;
import org.pentaho.platform.api.repository2.unified.webservices.NodeRepositoryFileDataDto;
import org.pentaho.platform.api.repository2.unified.webservices.RepositoryFileTreeDto;
import org.pentaho.platform.api.repository2.unified.webservices.RepositoryFileAclAceDto;
import org.pentaho.platform.api.repository2.unified.webservices.VersionSummaryDto;
import org.pentaho.platform.api.repository2.unified.webservices.StringKeyStringValueDto;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.repository2.locale.PentahoLocale;
import org.pentaho.platform.security.policy.rolebased.actions.AdministerSecurityAction;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Implementation of {@link IUnifiedRepositoryWebService} that delegates to an {@link IUnifiedRepository} instance.
 * 
 * @author mlowery
 */
@WebService( endpointInterface = "org.pentaho.platform.repository2.unified.webservices.IUnifiedRepositoryWebService",
    serviceName = "unifiedRepository", portName = "unifiedRepositoryPort",
    targetNamespace = "http://www.pentaho.org/ws/1.0" )
public class DefaultUnifiedRepositoryWebService implements IUnifiedRepositoryWebService {

  private static Logger logger = LoggerFactory.getLogger( DefaultUnifiedRepositoryWebService.class );

  protected IUnifiedRepository repo;

  protected IPlatformMimeResolver platformMimeResolver;

  protected RepositoryFileAdapter repositoryFileAdapter = new RepositoryFileAdapter();

  protected NodeRepositoryFileDataAdapter nodeRepositoryFileDataAdapter = new NodeRepositoryFileDataAdapter();

  protected RepositoryFileAclAdapter repositoryFileAclAdapter = new RepositoryFileAclAdapter();

  protected RepositoryFileAclAceAdapter repositoryFileAclAceAdapter = new RepositoryFileAclAceAdapter();

  protected VersionSummaryAdapter versionSummaryAdapter = new VersionSummaryAdapter();

  protected RepositoryFileTreeAdapter repositoryFileTreeAdapter;

  private SharedConnectionPasswords sharedConnectionPasswords;

  // ~ Constructors
  // ====================================================================================================

  /**
   * No-arg constructor for when in Pentaho BI Server.
   */
  public DefaultUnifiedRepositoryWebService() {
    super();
    // repo = new MockUnifiedRepository();
    repo = PentahoSystem.get( IUnifiedRepository.class );
    platformMimeResolver = PentahoSystem.get( IPlatformMimeResolver.class );
    if ( repo == null ) {
      throw new IllegalStateException();
    }
  }

  public DefaultUnifiedRepositoryWebService( final IUnifiedRepository repo ) {
    this( repo, PentahoSystem.get( IPlatformMimeResolver.class ) );
  }

  public DefaultUnifiedRepositoryWebService( final IUnifiedRepository repo,
      final IPlatformMimeResolver platformMimeResolver ) {
    super();
    this.repo = repo;
    this.platformMimeResolver = platformMimeResolver;
  }

  public static Logger getLogger() {
    return logger;
  }

  @Override
  public List<RepositoryFileDto> getChildrenFromRequest( RepositoryRequest repositoryRequest ) {
    return marshalFiles( repo.getChildren( repositoryRequest ), repositoryRequest );
  }

  @Deprecated
  public List<RepositoryFileDto> getChildren( String folderId ) {
    return getChildrenWithFilter( folderId, null );
  }

  @Deprecated
  public List<RepositoryFileDto> getChildrenWithFilter( String folderId, String filter ) {
    return getChildrenWithFilterAndHidden( folderId, filter, false );
  }

  @Deprecated
  public List<RepositoryFileDto>
    getChildrenWithFilterAndHidden( String folderId, String filter, Boolean showHiddenFiles ) {
    return marshalFiles( repo.getChildren( new RepositoryRequest( folderId, showHiddenFiles, 0, filter ) ) );
  }

  public NodeRepositoryFileDataDto getDataAsNodeForRead( final String fileId ) {
    dataSourceFiles().checkTreeReadById( fileId );
    pluginTypes().checkViewById( fileId );
    NodeRepositoryFileData fileData = repo.getDataForRead( fileId, NodeRepositoryFileData.class );
    return fileData != null ? passwords().out( fileId, nodeRepositoryFileDataAdapter.marshal( fileData ) ) : null;
  }

  /** The passwords of shared connections, as they go out and come back (the repository may be set in tests). */
  private SharedConnectionPasswords passwords() {
    if ( sharedConnectionPasswords == null ) {
      sharedConnectionPasswords = new SharedConnectionPasswords( repo );
    }
    return sharedConnectionPasswords;
  }

  public List<NodeRepositoryFileDataDto> getDataAsNodeForReadInBatch( final List<RepositoryFileDto> files ) {
    files.forEach( file -> dataSourceFiles().checkTreeReadById( file.getId() ) );
    PluginFileTypes types = pluginTypes();
    files.forEach( file -> types.checkViewById( file.getId() ) );
    List<NodeRepositoryFileDataDto> data = new ArrayList<NodeRepositoryFileDataDto>( files.size() );
    for ( RepositoryFileDto f : files ) {
      if ( f.getVersionId() == null ) {
        data.add( passwords().out( f.getId(), nodeRepositoryFileDataAdapter
            .marshal( repo.getDataForRead( f.getId(), NodeRepositoryFileData.class ) ) ) );
      } else {
        data.add( passwords().out( f.getId(), nodeRepositoryFileDataAdapter.marshal(
            repo.getDataAtVersionForRead( f.getId(), f.getVersionId(), NodeRepositoryFileData.class ) ) ) );
      }
    }
    return data;
  }

  public RepositoryFileDto getFile( String path ) {
    validateEtcReadAccess( path );
    RepositoryFile file = repo.getFile( path );
    return isListed( file ) ? repositoryFileAdapter.marshal( file ) : null;
  }

  public RepositoryFileDto getFileById( String fileId ) {
    RepositoryFile file = repo.getFileById( fileId );
    return isListed( file ) ? repositoryFileAdapter.marshal( file ) : null;
  }

  @Override
  public RepositoryFileDto getFile( String path, boolean loadLocaleMaps, PentahoLocale locale ) {
    RepositoryFile file = this.repo.getFile( path, loadLocaleMaps, locale );
    return isListed( file ) ? this.repositoryFileAdapter.marshal( file ) : null;
  }

  @Override
  public RepositoryFileDto getFileById( String fileId, boolean loadLocaleMaps, PentahoLocale locale ) {
    RepositoryFile file = this.repo.getFileById( fileId, loadLocaleMaps, locale );
    return isListed( file ) ? this.repositoryFileAdapter.marshal( file ) : null;
  }

  public RepositoryFileTreeDto getTree( final String path, final int depth, final String filter,
                                       final boolean showHidden ) {

    RepositoryRequest repositoryRequest = new RepositoryRequest( path, showHidden, depth, filter );
    return getTreeFromRequest( repositoryRequest );
  }

  public RepositoryFileTreeDto getTreeFromRequest( final RepositoryRequest repositoryRequest ) {
    // RepositoryFileTree tree = repo.getTree( path, depth, filter, showHidden );
    IAuthorizationPolicy policy = PentahoSystem.get( IAuthorizationPolicy.class );
    boolean isAdmin = policy.isAllowed( AdministerSecurityAction.NAME );
    // Filter system folders from non-admin users.
    // PDI uses this web-service and system folders must be returned to admin repository database connections.
    if ( !isAdmin ) {
      repositoryRequest.setIncludeSystemFolders( false ); //Non Admin users can never get system folders
      getLogger().warn( "User does not have administrator privileges; setting includeSystemFolders to false." );
    }
    RepositoryFileTree tree = repo.getTree( repositoryRequest );
    if ( tree != null ) {
      tree = withoutClosedDataSources( tree, dataSourceFiles().listed() );
      tree = withoutHiddenTypes( tree, pluginTypes().listed() );
    }

    if ( tree != null ) {
      return new RepositoryFileTreeAdapter( repositoryRequest ).marshal( tree );
    } else {
      return null;
    }
  }

  protected List<RepositoryFileDto> marshalFiles( List<RepositoryFile> files ) {
    ArrayList<RepositoryFileDto> fileDtos = new ArrayList<RepositoryFileDto>();
    Predicate<String> listed = dataSourceFiles().listed();
    Predicate<String> pluginListed = pluginTypes().listed();
    for ( RepositoryFile file : files ) {
      if ( listed.test( file.getPath() ) && shown( file, pluginListed ) ) {
        fileDtos.add( repositoryFileAdapter.marshal( file ) );
      }
    }
    return fileDtos;
  }

  private List<RepositoryFileDto> marshalFiles( List<RepositoryFile> files, RepositoryRequest repositoryRequest ) {
    ArrayList<RepositoryFileDto> fileDtos = new ArrayList<RepositoryFileDto>();
    RepositoryFileAdapter filteringRepositoryFileAdapter = new RepositoryFileAdapter( repositoryRequest );
    Predicate<String> listed = dataSourceFiles().listed();
    Predicate<String> pluginListed = pluginTypes().listed();
    for ( RepositoryFile file : files ) {
      if ( listed.test( file.getPath() ) && shown( file, pluginListed ) ) {
        fileDtos.add( filteringRepositoryFileAdapter.marshal( file ) );
      }
    }
    return fileDtos;
  }

  private List<RepositoryFileAclAceDto> marshalAces( List<RepositoryFileAce> aces ) {
    ArrayList<RepositoryFileAclAceDto> aceDtos = new ArrayList<RepositoryFileAclAceDto>();
    for ( RepositoryFileAce ace : aces ) {
      aceDtos.add( repositoryFileAclAceAdapter.marshal( ace ) );
    }
    return aceDtos;
  }

  public RepositoryFileDto createFolder( String parentFolderId, RepositoryFileDto file, String versionMessage ) {
    checkNewFile( parentFolderId, file );
    RepositoryFile newFile =
        repo.createFolder( parentFolderId, repositoryFileAdapter.unmarshal( file ), versionMessage );
    return newFile != null ? repositoryFileAdapter.marshal( newFile ) : null;
  }

  public RepositoryFileDto createFolderWithAcl( String parentFolderId, RepositoryFileDto file,
                                               RepositoryFileAclDto acl, String versionMessage ) {
    checkNewFile( parentFolderId, file );
    RepositoryFile newFile =
        repo.createFolder( parentFolderId, repositoryFileAdapter.unmarshal( file ), repositoryFileAclAdapter
            .unmarshal( acl ), versionMessage );
    return newFile != null ? repositoryFileAdapter.marshal( newFile ) : null;
  }

  public void deleteFile( String fileId, String versionMessage ) {
    dataSourceFiles().checkTreeChangeById( fileId );
    pluginTypes().checkEditById( fileId );
    String path = pathOf( fileId );
    repo.deleteFile( fileId, versionMessage );
    audit( AuditEvent.DELETE, path, "moved to the trash" );
  }

  public void deleteFileAtVersion( String fileId, String versionId ) {
    dataSourceFiles().checkTreeChangeById( fileId );
    pluginTypes().checkEditById( fileId );
    repo.deleteFileAtVersion( fileId, versionId );
  }

  public void deleteFileWithPermanentFlag( String fileId, boolean permanent, String versionMessage ) {
    dataSourceFiles().checkTreeChangeById( fileId );
    pluginTypes().checkEditById( fileId );
    String path = pathOf( fileId );
    repo.deleteFile( fileId, permanent, versionMessage );
    audit( AuditEvent.DELETE, path, permanent ? "deleted for good" : "moved to the trash" );
  }

  public List<RepositoryFileDto> getDeletedFiles() {
    return marshalFiles( repo.getAllDeletedFiles() );
  }

  public List<RepositoryFileDto> getDeletedFilesInFolder( String folderPath ) {
    return marshalFiles( repo.getDeletedFiles( folderPath ) );
  }

  public List<RepositoryFileDto> getDeletedFilesInFolderWithFilter( String folderPath, String filter ) {
    return marshalFiles( repo.getDeletedFiles( folderPath, filter ) );
  }

  public void lockFile( String fileId, String message ) {
    dataSourceFiles().checkFileChangeById( fileId );
    pluginTypes().checkEditById( fileId );
    repo.lockFile( fileId, message );
  }

  public void moveFile( String fileId, String destAbsPath, String versionMessage ) {
    dataSourceFiles().checkTreeChangeById( fileId );
    pluginTypes().checkEditById( fileId );
    dataSourceFiles().checkDestination( fileId, destAbsPath );
    pluginTypes().checkDestination( fileId, destAbsPath ); // CWBA-1155: a new name can give a guarded type
    // Validate MIME only for files (not folders) being moved, and only if not to /etc child or existing folder
    if ( isFile( fileId ) && !isEtcChildPath( destAbsPath ) && !isExistingFolderPath( destAbsPath ) ) {
      validateMimeTypeForWriteOperation( destAbsPath );
    }
    repo.moveFile( fileId, destAbsPath, versionMessage );
  }

  public void copyFile( String fileId, String destAbsPath, String versionMessage ) {
    dataSourceFiles().checkTreeReadById( fileId );
    pluginTypes().checkViewById( fileId );
    pluginTypes().checkEditById( fileId ); // CWBA-1155: a copy is a new file of the same type
    dataSourceFiles().checkDestination( fileId, destAbsPath );
    pluginTypes().checkDestination( fileId, destAbsPath ); // CWBA-1155: a new name can give a guarded type
    // Validate MIME only for files (not folders) being copied, and only if not to /etc child or existing folder
    if ( isFile( fileId ) && !isEtcChildPath( destAbsPath ) && !isExistingFolderPath( destAbsPath ) ) {
      validateMimeTypeForWriteOperation( destAbsPath );
    }
    repo.copyFile( fileId, destAbsPath, versionMessage );
  }

  public void undeleteFile( String fileId, String versionMessage ) {
    dataSourceFiles().checkUndelete( fileId );
    pluginTypes().checkEditById( fileId ); // CWBA-1155
    repo.undeleteFile( fileId, versionMessage );
    audit( AuditEvent.DELETE, pathOf( fileId ), "restored from the trash" );
  }

  public void unlockFile( String fileId ) {
    repo.unlockFile( fileId );
  }

  public RepositoryFileDto createFile( String parentFolderId, RepositoryFileDto file, NodeRepositoryFileDataDto data,
      String versionMessage ) {
    checkNewFile( parentFolderId, file );
    validateEtcWriteAccess( parentFolderId );
    if ( !file.isFolder() && !isEtcChildFolderId( parentFolderId ) ) {
      validateMimeTypeForWriteOperation( file.getName() );
    }
    RepositoryFileDto created = repositoryFileAdapter.marshal( repo.createFile( parentFolderId,
        repositoryFileAdapter.unmarshal( file ), nodeRepositoryFileDataAdapter.unmarshal( data ), versionMessage ) );
    auditSaved( created, "saved (new)" );
    return created;
  }

  public RepositoryFileDto createFileWithAcl( String parentFolderId, RepositoryFileDto file,
      NodeRepositoryFileDataDto data, RepositoryFileAclDto acl, String versionMessage ) {
    checkNewFile( parentFolderId, file );
    validateEtcWriteAccess( parentFolderId );
    if ( !file.isFolder() && !isEtcChildFolderId( parentFolderId ) ) {
      validateMimeTypeForWriteOperation( file.getName() );
    }
    RepositoryFileDto created = repositoryFileAdapter.marshal( repo.createFile( parentFolderId,
        repositoryFileAdapter.unmarshal( file ), nodeRepositoryFileDataAdapter.unmarshal( data ),
        repositoryFileAclAdapter.unmarshal( acl ), versionMessage ) );
    auditSaved( created, "saved (new)" );
    return created;
  }

  public RepositoryFileDto updateFile( RepositoryFileDto file, NodeRepositoryFileDataDto data, String versionMessage ) {
    dataSourceFiles().checkFileChangeById( file.getId() );
    pluginTypes().checkEditById( file.getId() );
    if ( !file.isFolder() ) {
      pluginTypes().checkEdit( file.getName() ); // CWBA-1155: a save can rename the file to a guarded type
    }
    NodeRepositoryFileDataDto kept = passwords().in( file.getId(), data );
    RepositoryFileDto saved = repositoryFileAdapter.marshal( repo.updateFile( repositoryFileAdapter.unmarshal( file ),
        nodeRepositoryFileDataAdapter.unmarshal( kept ), versionMessage ) );
    auditSaved( saved, "saved over the earlier version" );
    return saved;
  }

  public boolean canUnlockFile( String fileId ) {
    return repo.canUnlockFile( fileId );
  }

  public RepositoryFileAclDto getAcl( String fileId ) {
    if ( repo == null ) {
      // many tests do not have a repo setup.
      return null;
    }
    dataSourceFiles().checkListed( fileId );
    pluginTypes().checkViewById( fileId );
    return repositoryFileAclAdapter.marshal( repo.getAcl( fileId ) );
  }

  public NodeRepositoryFileDataDto getDataAsNodeForReadAtVersion( String fileId, String versionId ) {
    dataSourceFiles().checkTreeReadById( fileId );
    pluginTypes().checkViewById( fileId );
    return passwords().out( fileId, nodeRepositoryFileDataAdapter.marshal( repo.getDataAtVersionForRead( fileId,
        versionId, NodeRepositoryFileData.class ) ) );
  }

  public List<RepositoryFileAclAceDto> getEffectiveAces( String fileId ) {
    dataSourceFiles().checkListed( fileId );
    pluginTypes().checkViewById( fileId );
    return marshalAces( repo.getEffectiveAces( fileId ) );
  }

  public List<RepositoryFileAclAceDto> getEffectiveAcesWithForceFlag( String fileId, boolean forceEntriesInheriting ) {
    dataSourceFiles().checkListed( fileId );
    pluginTypes().checkViewById( fileId );
    return marshalAces( repo.getEffectiveAces( fileId, forceEntriesInheriting ) );
  }

  public RepositoryFileDto getFileAtVersion( String fileId, String versionId ) {
    dataSourceFiles().checkListed( fileId );
    pluginTypes().checkViewById( fileId );
    return repositoryFileAdapter.marshal( repo.getFileAtVersion( fileId, versionId ) );
  }

  public void restoreFileAtVersion( String fileId, String versionId, String versionMessage ) {
    dataSourceFiles().checkFileChangeById( fileId );
    pluginTypes().checkEditById( fileId );
    repo.restoreFileAtVersion( fileId, versionId, versionMessage );
  }

  public RepositoryFileAclDto updateAcl( RepositoryFileAclDto acl ) {
    dataSourceFiles().checkTreeChangeById( acl.getId() );
    pluginTypes().checkEditById( acl.getId() );
    RepositoryFileAcl before = auditing() ? repo.getAcl( acl.getId() ) : null;
    RepositoryFileAcl after = repo.updateAcl( repositoryFileAclAdapter.unmarshal( acl ) );
    if ( auditing() ) {
      audit( AuditEvent.PERMISSION, pathOf( acl.getId() ), AclChange.describe( before, after ) );
    }
    return repositoryFileAclAdapter.marshal( after );
  }

  // --- CWBA-1020: the audit trail

  /** Whether anything will be recorded (not while recording is held back for a larger action). */
  private static boolean auditing() {
    return !AuditTrail.isQuiet();
  }

  private String pathOf( Serializable fileId ) {
    if ( !auditing() ) {
      return null;
    }
    try {
      RepositoryFile file = repo.getFileById( fileId );
      return file != null ? file.getPath() : "id " + fileId;
    } catch ( RuntimeException e ) {
      return "id " + fileId;
    }
  }

  private static void audit( String type, String target, String detail ) {
    if ( auditing() ) {
      AuditTrail.record( AuditEvent.of( type ).target( target ).detail( detail ) );
    }
  }

  private static void auditSaved( RepositoryFileDto file, String detail ) {
    if ( file != null && !file.isFolder() ) {
      audit( AuditEvent.PUBLISH, file.getPath(), detail );
    }
  }

  public List<VersionSummaryDto> getVersionSummaries( String fileId ) {
    dataSourceFiles().checkListed( fileId );
    pluginTypes().checkViewById( fileId );
    return marshalVersionSummaries( repo.getVersionSummaries( fileId ) );
  }

  private List<VersionSummaryDto> marshalVersionSummaries( List<VersionSummary> versionSummaries ) {
    List<VersionSummaryDto> versionSummaryDtos = new ArrayList<VersionSummaryDto>();
    for ( VersionSummary versionSummary : versionSummaries ) {
      versionSummaryDtos.add( versionSummaryAdapter.marshal( versionSummary ) );
    }
    return versionSummaryDtos;
  }

  public VersionSummaryDto getVersionSummary( String fileId, String versionId ) {
    dataSourceFiles().checkListed( fileId );
    pluginTypes().checkViewById( fileId );
    return versionSummaryAdapter.marshal( repo.getVersionSummary( fileId, versionId ) );
  }

  public List<VersionSummaryDto> getVersionSummaryInBatch( final List<RepositoryFileDto> files ) {
    List<VersionSummaryDto> versions = new ArrayList<VersionSummaryDto>( files.size() );
    for ( RepositoryFileDto file : files ) {
      dataSourceFiles().checkListed( file.getId() );
      pluginTypes().checkViewById( file.getId() );
      versions.add( versionSummaryAdapter.marshal( repo.getVersionSummary( file.getId(), file.getVersionId() ) ) );
    }
    return versions;
  }

  public boolean hasAccess( String path, List<Integer> permissions ) {
    return repo.hasAccess( path, RepositoryFileAclAceAdapter.toPerms( permissions ) );
  }

  public List<RepositoryFileDto> getReferrers( String fileId ) {
    List<RepositoryFileDto> fileList = new ArrayList<RepositoryFileDto>();

    Predicate<String> pluginListed = pluginTypes().listed(); // CWBA-1155
    for ( RepositoryFile file : repo.getReferrers( fileId ) ) {
      if ( shown( file, pluginListed ) ) {
        fileList.add( repositoryFileAdapter.marshal( file ) );
      }
    }
    return fileList;
  }

  @Override
  public void setFileMetadata( final String fileId, final List<StringKeyStringValueDto> fileMetadataMap ) {
    dataSourceFiles().checkFileChangeById( fileId );
    pluginTypes().checkEditById( fileId );
    Map<String, Serializable> metadataMap = new HashMap<String, Serializable>( fileMetadataMap.size() );
    for ( final StringKeyStringValueDto dto : fileMetadataMap ) {
      metadataMap.put( dto.getKey(), dto.getValue() );
    }
    repo.setFileMetadata( fileId, metadataMap );
  }

  @Override
  public List<StringKeyStringValueDto> getFileMetadata( final String fileId ) {
    dataSourceFiles().checkListed( fileId );
    pluginTypes().checkViewById( fileId );
    final Map<String, Serializable> metadataMap = repo.getFileMetadata( fileId );
    final List<StringKeyStringValueDto> fileMetadataMap = new ArrayList<StringKeyStringValueDto>( metadataMap.size() );
    for ( final String key : metadataMap.keySet() ) {
      fileMetadataMap.add( new StringKeyStringValueDto( key, metadataMap.get( key ).toString() ) );
    }
    return fileMetadataMap;
  }

  @Override
  public List<Character> getReservedChars() {
    return repo.getReservedChars();
  }

  private boolean isListed( RepositoryFile file ) {
    return file != null && dataSourceFiles().listed().test( file.getPath() )
      && shown( file, pluginTypes().listed() );
  }

  /** Leaves out the data sources that the user may not read. Nothing else in the tree is looked at. */
  private static RepositoryFileTree withoutClosedDataSources( RepositoryFileTree tree, Predicate<String> listed ) {
    if ( !listed.test( tree.getFile().getPath() ) ) {
      return null;
    }
    if ( tree.getChildren() == null || !DataSourceFiles.holdsDataSources( tree.getFile().getPath() ) ) {
      return tree;
    }
    List<RepositoryFileTree> children = new ArrayList<>();
    for ( RepositoryFileTree child : tree.getChildren() ) {
      RepositoryFileTree open = withoutClosedDataSources( child, listed );
      if ( open != null ) {
        children.add( open );
      }
    }
    RepositoryFileTree rest = new RepositoryFileTree( tree.getFile(), children );
    rest.setVersioningEnabled( tree.getVersioningEnabled() );
    rest.setVersionCommentEnabled( tree.getVersionCommentEnabled() );
    return rest;
  }

  protected DataSourceFiles dataSourceFiles() {
    return new DataSourceFiles( repo );
  }

  /**
   * CWBA-1155: the file types plugins guard, for the signed-in user. This service is also the PDI client's repository
   * connection, so it sees what the REST API sees (CWBA-1130): no listing or reading of a type without its view
   * permission, no saving, moving or removing one without its edit permission.
   */
  protected PluginFileTypes pluginTypes() {
    return PluginFileTypes.onThisServer( repo );
  }

  /** The files a listing keeps: folders always, files whose type the user may view. */
  private static boolean shown( RepositoryFile file, Predicate<String> pluginListed ) {
    return file.isFolder() || pluginListed.test( file.getName() );
  }

  /** CWBA-1155: takes the files of hidden types out of a tree, at every depth; folders stay. */
  private static RepositoryFileTree withoutHiddenTypes( RepositoryFileTree tree, Predicate<String> pluginListed ) {
    if ( tree.getChildren() == null ) {
      return tree;
    }
    List<RepositoryFileTree> kept = new ArrayList<RepositoryFileTree>();
    for ( RepositoryFileTree child : tree.getChildren() ) {
      if ( child.getFile() != null && !shown( child.getFile(), pluginListed ) ) {
        continue;
      }
      kept.add( withoutHiddenTypes( child, pluginListed ) );
    }
    return new RepositoryFileTree( tree.getFile(), kept );
  }

  protected void checkNewFile( String parentFolderId, RepositoryFileDto file ) {
    RepositoryFile parent = repo.getFileById( parentFolderId );
    if ( parent != null ) {
      dataSourceFiles().checkFileChange( parent.getPath() + RepositoryFile.SEPARATOR + file.getName() );
    }
    if ( !file.isFolder() ) {
      pluginTypes().checkEdit( file.getName() ); // CWBA-1155
    }
  }

  protected void validateEtcWriteAccess( String parentFolderId ) {
    RepositoryFile etcFolder = repo.getFile( "/etc" );
    if ( etcFolder != null ) {
      String etcFolderId = etcFolder.getId().toString();
      if ( etcFolderId.equals( parentFolderId ) ) {
        // CWBA-826: a refusal, which the REST API answers with a 403
        throw new UnifiedRepositoryAccessDeniedException( "This service is not allowed to access the ETC folder in JCR." );
      }
    }
  }

  protected void validateMimeTypeForWriteOperation( String fileName ) {
    if ( platformMimeResolver == null ) {
      throw new IllegalStateException( "No platformMimeResolver available to validate mime types." );
    }
    if ( platformMimeResolver.resolveMimeForFileName( fileName ) == null ) {
      throw new RuntimeException( "This service is not allowed to write unsupported file types." );
    }
  }

  protected boolean isEtcChildPath( String path ) {
    return path != null && path.startsWith( "/etc/" );
  }

  protected boolean isExistingFolderPath( String path ) {
    if ( repo == null || path == null ) {
      return false;
    }
    RepositoryFile destination = repo.getFile( path );
    return destination != null && destination.isFolder();
  }

  protected boolean isEtcChildFolderId( String parentFolderId ) {
    if ( repo == null || parentFolderId == null ) {
      return false;
    }
    RepositoryFile parentFolder = repo.getFileById( parentFolderId );
    return parentFolder != null && isEtcChildPath( parentFolder.getPath() );
  }

  protected boolean isFile( String fileId ) {
    if ( repo == null || fileId == null ) {
      return false;
    }
    RepositoryFile file = repo.getFileById( fileId );
    return file != null && !file.isFolder();
  }

  protected void validateEtcReadAccess( String path ) {
    IAuthorizationPolicy policy = PentahoSystem.get( IAuthorizationPolicy.class );
    boolean isAdmin = policy.isAllowed( AdministerSecurityAction.NAME );
    if ( !isAdmin && path.startsWith( "/etc" ) ) {
      // CWBA-826: a refusal, which the REST API answers with a 403
      throw new UnifiedRepositoryAccessDeniedException( "This user is not allowed to access the ETC folder in JCR." );
    }
  }

  @Override
  public List<PentahoLocale> getAvailableLocalesForFileById( String fileId ) {
    dataSourceFiles().checkListed( fileId );
    pluginTypes().checkViewById( fileId );
    List<PentahoLocale> pentahoLocales = new ArrayList<PentahoLocale>();
    List<Locale> locales = repo.getAvailableLocalesForFileById( fileId );
    if ( locales != null && !locales.isEmpty() ) {
      for ( Locale locale : locales ) {
        pentahoLocales.add( new PentahoLocale( locale ) );
      }
    }
    return pentahoLocales;
  }

  @Override
  public PropertiesWrapper getLocalePropertiesForFileById( String fileId, String locale ) {
    dataSourceFiles().checkListed( fileId );
    pluginTypes().checkViewById( fileId );
    return new PropertiesWrapper( repo.getLocalePropertiesForFileById( fileId, locale ) );
  }

  @Override
  public void setLocalePropertiesForFileByFileId( String fileId, String locale, Properties properties ) {
    dataSourceFiles().checkFileChangeById( fileId );
    pluginTypes().checkEditById( fileId );
    repo.setLocalePropertiesForFileById( fileId, locale, properties );
  }

  @Override
  public void deleteLocalePropertiesForFile( String fileId, String locale ) {
    dataSourceFiles().checkFileChangeById( fileId );
    pluginTypes().checkEditById( fileId );
    repo.deleteLocalePropertiesForFile( repo.getFileById( fileId ), locale );
  }

  @Override
  public RepositoryFileDto updateFolder( RepositoryFileDto folder, String versionMessage ) {
    dataSourceFiles().checkFileChangeById( folder.getId() );
    pluginTypes().checkEditById( folder.getId() );
    // TODO Auto-generated method stub
    return repositoryFileAdapter
        .marshal( repo.updateFolder( repositoryFileAdapter.unmarshal( folder ), versionMessage ) );
  }

}
