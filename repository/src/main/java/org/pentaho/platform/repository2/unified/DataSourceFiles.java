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

import org.pentaho.platform.api.repository2.unified.RepositoryFileSid;
import org.pentaho.platform.api.repository2.unified.RepositoryFileAcl;
import org.apache.commons.io.FilenameUtils;
import org.apache.commons.lang3.StringUtils;
import org.pentaho.platform.api.engine.IAuthorizationPolicy;
import org.pentaho.platform.api.repository2.unified.IAclNodeHelper;
import org.pentaho.platform.api.repository2.unified.IUnifiedRepository;
import org.pentaho.platform.api.repository2.unified.RepositoryFile;
import org.pentaho.platform.api.repository2.unified.RepositoryFilePermission;
import org.pentaho.platform.api.repository2.unified.UnifiedRepositoryException;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.engine.security.SecurityHelper;
import org.pentaho.platform.repository2.messages.Messages;
import org.pentaho.platform.repository2.unified.jcr.JcrAclNodeHelper;
import org.pentaho.platform.security.policy.rolebased.actions.AdministerSecurityAction;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.function.Predicate;

/**
 * The files of analysis models and metadata domains, which are kept in folders of the repository. A data source has
 * permissions of its own, apart from those of its files. There are two rules:
 * <ul>
 * <li>Whoever reads or changes such a file needs the data source's permission for it. Every call to the repository
 * goes by this ({@link ExceptionLoggingDecorator}).</li>
 * <li>Working with them as files, rather than through Data Sources, also takes the right to manage data sources, and
 * replacing one takes permission to change and to delete it. This is for whatever takes a path or an id from a user:
 * the file addresses, the web services, imports and publishing.</li>
 * </ul>
 */
public class DataSourceFiles {
  public static final String MANAGE_DATA_SOURCES = "org.pentaho.platform.dataaccess.datasource.security.manage";

  private static final String MODELS = "/etc/mondrian";
  private static final String DOMAINS = "/etc/metadata";
  /** Files of datasets; some of them, such as the lineage index, are for administrators only. */
  private static final String DATASETS = "/etc/datasets";
  /** The property of a domain's files that says which domain they belong to. */
  private static final String DOMAIN_ID = "domain-id";
  /** The property, and its value, of the one file of a domain that holds its permissions; the others are its texts. */
  private static final String FILE_TYPE = "file-type";
  private static final String TYPE_DOMAIN = "domain";
  /** A domain's annotations have the id of its file and this for a name. */
  private static final String DOMAIN_ANNOTATIONS = "-annotations";

  private static final EnumSet<RepositoryFilePermission> READ = EnumSet.of( RepositoryFilePermission.READ );
  private static final EnumSet<RepositoryFilePermission> REPLACE =
    EnumSet.of( RepositoryFilePermission.WRITE, RepositoryFilePermission.DELETE );

  private final IUnifiedRepository repository;
  private final IAclNodeHelper permissions;

  public DataSourceFiles( IUnifiedRepository repository ) {
    this( repository, new JcrAclNodeHelper( repository ) );
  }

  DataSourceFiles( IUnifiedRepository repository, IAclNodeHelper permissions ) {
    this.repository = repository;
    this.permissions = permissions;
  }

  // ~ The data source's own permissions, for every call to the repository ============================================

  /** Before a file's content is read. */
  void checkRead( Serializable fileId ) {
    checkPermission( pathOf( fileId ), READ );
  }

  /** For whoever hands out streams that only read the content later: refuses at once. */
  public void checkReadByPath( String path ) {
    checkPermission( normalize( path ), READ );
  }

  /** Before a file changes, or gets a new file in it. */
  void checkWrite( Serializable fileId ) {
    checkStored( fileId, RepositoryFilePermission.WRITE );
  }

  /** Before a file is removed for good. */
  void checkDelete( Serializable fileId ) {
    checkStored( fileId, RepositoryFilePermission.DELETE );
  }

  /** Before a file goes to the user's trash, where the user can read it. */
  void checkTrash( Serializable fileId ) {
    checkDelete( fileId );
    checkRead( fileId );
  }

  /**
   * Before a file moves. A data source with permissions of its own can get another name, but nothing in it can go
   * elsewhere, because its permissions would no longer apply there.
   */
  void checkMove( Serializable fileId, String destination ) {
    checkDelete( fileId );
    String from = pathOf( fileId );
    String to = target( fileId, destination );
    if ( isInside( from ) && !parentOf( from ).equals( parentOf( to ) ) ) {
      for ( RepositoryFile file : dataSourceFiles( from ) ) {
        if ( permissions.getAclFor( file ) != null ) {
          throw refused( "DataSourceFiles.ERROR_0005_MOVE", from );
        }
      }
    }
    checkStored( to, RepositoryFilePermission.WRITE );
  }

  /** Before a file is copied. */
  void checkCopy( Serializable fileId, String destination ) {
    checkRead( fileId );
    checkStored( target( fileId, destination ), RepositoryFilePermission.WRITE );
  }

  /** The path a file gets, when it goes into a folder or to a new path. */
  private String target( Serializable fileId, String destination ) {
    String clean = normalize( destination );
    RepositoryFile folder = clean == null ? null : repository.getFile( clean );
    RepositoryFile file = folder != null && folder.isFolder() ? repository.getFileById( fileId ) : null;
    return file == null ? clean : normalize( clean + RepositoryFile.SEPARATOR + file.getName() );
  }

  private static String parentOf( String path ) {
    return StringUtils.substringBeforeLast( path, RepositoryFile.SEPARATOR );
  }

  void checkWriteByPath( String path ) {
    checkStored( normalize( path ), RepositoryFilePermission.WRITE );
  }

  private void checkStored( Serializable fileId, RepositoryFilePermission permission ) {
    checkStored( pathOf( fileId ), permission );
  }

  private void checkStored( String path, RepositoryFilePermission permission ) {
    // removing a metadata domain takes the permission that changing it does, see PentahoMetadataDomainRepository
    checkPermission( path, EnumSet.of( isIn( DOMAINS, path ) ? RepositoryFilePermission.WRITE : permission ) );
  }

  private void checkPermission( String path, EnumSet<RepositoryFilePermission> needed ) {
    checkKeptForAdministrators( path );
    if ( isInside( path ) && !hasPermission( path, needed ) ) {
      throw refused( needed.equals( READ ) ? "DataSourceFiles.ERROR_0002_READ" : "DataSourceFiles.ERROR_0003_CHANGE", path );
    }
  }

  // ~ What a user finds out about them, by the data source's permissions ===============================================


  /**
   * The paths, out of these, that the user may know of. Files elsewhere don't cost anything, and a domain's texts are
   * only asked for once.
   */
  public Predicate<String> listed() {
    Map<Serializable, Boolean> domains = new HashMap<>();
    return path -> {
      if ( !isInside( path ) ) {
        return true;
      }
      Serializable domain = isIn( DOMAINS, path ) ? domainOfText( path ) : null;
      if ( domain == null ) {
        return hasPermission( path, READ );
      }
      return domains.computeIfAbsent( domain, id -> hasPermission( path, READ ) );
    };
  }

  /** The domain that a file is a text of, or null. */
  private Serializable domainOfText( String path ) {
    RepositoryFile file = repository.getFile( path );
    Map<String, Serializable> about = file == null ? Map.of() : about( file );
    return TYPE_DOMAIN.equals( about.get( FILE_TYPE ) ) ? null : about.get( DOMAIN_ID );
  }

  /** Before something about a file, other than its content, is handed out by its id. */
  public void checkListed( Serializable fileId ) {
    checkRead( fileId );
  }

  /** Whether a folder has data sources in it, at any depth. */
  public static boolean holdsDataSources( String path ) {
    return isFolderOfDataSources( path ) || isAbove( path );
  }

  /**
   * Under {@link #DATASETS}, a file whose own permissions let only the administrator role in is kept for
   * administrators, and the system: the repository's rule for {@code /etc} would otherwise let everybody with the
   * right to read content read it, and those with the right to create content change it.
   */
  private void checkKeptForAdministrators( String path ) {
    if ( path == null || !isIn( DATASETS, path ) || isAllowed( AdministerSecurityAction.NAME ) ) {
      return;
    }
    RepositoryFileAcl acl;
    try {
      acl = SecurityHelper.getInstance().runAsSystem( (Callable<RepositoryFileAcl>) () -> {
        RepositoryFile file = repository.getFile( path );
        return file == null ? null : repository.getAcl( file.getId() );
      } );
    } catch ( Exception e ) {
      throw refused( "DataSourceFiles.ERROR_0006_ADMINISTRATORS", path ); // can't tell: closed
    }
    // with no entries at all, a file is not taken for one kept for administrators
    if ( acl != null && !acl.isEntriesInheriting() && !acl.getAces().isEmpty() && acl.getAces().stream().allMatch(
      ace -> ace.getSid().getType() == RepositoryFileSid.Type.ROLE && ace.getSid().getName().equals( adminRole() ) ) ) {
      throw refused( "DataSourceFiles.ERROR_0006_ADMINISTRATORS", path );
    }
  }

  /** The administrator role, looked up once. */
  private static String adminRole() {
    String role = adminRole;
    if ( role == null ) {
      role = PentahoSystem.get( String.class, "singleTenantAdminAuthorityName", null );
      role = role == null || role.isBlank() ? "Administrator" : role;
      adminRole = role;
    }
    return role;
  }

  private static volatile String adminRole;

  // ~ Working with them as files =====================================================================================

  /** Before the file at a path is made, replaced or changed for a user who named the path. */
  public void checkFileChange( String path ) {
    String clean = normalize( path );
    if ( isInside( clean ) || isFolderOfDataSources( clean ) ) {
      checkManages();
      checkReplace( clean );
    }
  }

  public void checkFileChangeById( Serializable fileId ) {
    checkFileChange( pathOf( fileId ) );
  }

  /** Like {@link #checkFileChange}, for a file that comes with its data source, stored just before. */
  public void checkFileOfDataSource( String path ) {
    checkReplace( normalize( path ) );
  }

  /** Before a file is removed, renamed, moved, or gets other permissions, with all that's in it. */
  public void checkTreeChange( String path ) {
    String clean = normalize( path );
    checkWhole( clean );
    checkFileChange( clean );
  }

  public void checkTreeChangeById( Serializable fileId ) {
    checkTreeChange( pathOf( fileId ) );
  }

  /** Before a file is copied, with all that's in it, or its content is handed out. */
  public void checkTreeRead( String path ) {
    String clean = normalize( path );
    checkWhole( clean );
    if ( isInside( clean ) ) {
      checkManages();
      checkPermission( clean, READ );
    }
  }

  public void checkTreeReadById( Serializable fileId ) {
    checkTreeRead( pathOf( fileId ) );
  }

  /** Before a file goes to a path. This may be its new path, or a folder that it goes into. */
  public void checkDestination( Serializable fileId, String destination ) {
    checkFileChange( destination );
    RepositoryFile file = repository.getFileById( fileId );
    if ( file != null ) {
      checkFileChange( destination + RepositoryFile.SEPARATOR + file.getName() );
    }
  }

  /** Before a deleted file goes back to where it was. */
  public void checkUndelete( Serializable fileId ) {
    List<RepositoryFile> deleted = repository.getAllDeletedFiles();
    for ( RepositoryFile file : deleted == null ? Collections.<RepositoryFile>emptyList() : deleted ) {
      if ( String.valueOf( fileId ).equals( String.valueOf( file.getId() ) ) ) {
        checkTreeChange( file.getOriginalParentFolderPath() + RepositoryFile.SEPARATOR + file.getName() );
      }
    }
  }

  /** The folders themselves, and those above them, hold data sources of others too. */
  private void checkWhole( String path ) {
    if ( ( isFolderOfDataSources( path ) || isAbove( path ) ) && !isAllowed( AdministerSecurityAction.NAME ) ) {
      throw refused( "DataSourceFiles.ERROR_0004_FOLDER", path );
    }
  }

  private void checkManages() {
    if ( !isAllowed( MANAGE_DATA_SOURCES ) && !isAllowed( AdministerSecurityAction.NAME ) ) {
      throw refused( "DataSourceFiles.ERROR_0001_MANAGE", null );
    }
  }

  private void checkReplace( String path ) {
    checkPermission( path, REPLACE );
  }

  // ~ Helpers ========================================================================================================

  private static boolean isAllowed( String right ) {
    IAuthorizationPolicy policy = PentahoSystem.get( IAuthorizationPolicy.class );
    return policy != null && policy.isAllowed( right );
  }

  private static DataSourceFileRefusedException refused( String message, String path ) {
    return new DataSourceFileRefusedException( Messages.getInstance().getString( message, path ) );
  }

  private String pathOf( Serializable fileId ) {
    RepositoryFile file = fileId == null ? null : repository.getFileById( fileId );
    return file == null ? null : file.getPath();
  }

  private static String normalize( String path ) {
    if ( path == null ) {
      return null;
    }
    String clean = FilenameUtils.normalizeNoEndSeparator(
      ( RepositoryFile.SEPARATOR + path ).replace( '\\', '/' ).replaceAll( "/+", "/" ), true );
    if ( clean == null ) {
      throw refused( "DataSourceFiles.ERROR_0004_FOLDER", path ); // it leads out of the repository
    }
    return clean;
  }

  private static boolean isIn( String folder, String path ) {
    return path != null && path.startsWith( folder + RepositoryFile.SEPARATOR );
  }

  private static boolean isInside( String path ) {
    return isIn( MODELS, path ) || isIn( DOMAINS, path );
  }

  private static boolean isFolderOfDataSources( String path ) {
    return MODELS.equals( path ) || DOMAINS.equals( path );
  }

  private static boolean isAbove( String path ) {
    return RepositoryFile.SEPARATOR.equals( path ) || isIn( String.valueOf( path ), MODELS );
  }

  private boolean hasPermission( String path, EnumSet<RepositoryFilePermission> needed ) {
    for ( RepositoryFile file : dataSourceFiles( path ) ) {
      if ( !permissions.canAccess( file, needed ) ) {
        return false;
      }
    }
    return true;
  }

  /** The files that can hold the permissions of the data source a path belongs to; none if it's a new one. */
  private List<RepositoryFile> dataSourceFiles( String path ) {
    String folder = isIn( MODELS, path ) ? MODELS : DOMAINS;
    String name = StringUtils.substringBefore( path.substring( folder.length() + 1 ), RepositoryFile.SEPARATOR );
    try {
      return SecurityHelper.getInstance().runAsSystem( (Callable<List<RepositoryFile>>) () -> {
        List<RepositoryFile> files = new ArrayList<>();
        RepositoryFile file = repository.getFile( folder + RepositoryFile.SEPARATOR + name );
        if ( file == null ) {
          return files;
        }
        files.add( file );
        if ( DOMAINS.equals( folder ) && name.endsWith( DOMAIN_ANNOTATIONS ) ) {
          RepositoryFile domainFile =
            repository.getFileById( StringUtils.removeEnd( name, DOMAIN_ANNOTATIONS ) );
          if ( domainFile != null ) {
            files.add( domainFile );
          }
          return files;
        }
        Map<String, Serializable> about = DOMAINS.equals( folder ) ? about( file ) : Map.of();
        Serializable domain = about.get( DOMAIN_ID );
        if ( domain != null && !TYPE_DOMAIN.equals( about.get( FILE_TYPE ) ) ) {
          for ( RepositoryFile other : repository.getChildren( repository.getFile( folder ).getId() ) ) {
            if ( !other.getId().equals( file.getId() ) && domain.equals( about( other ).get( DOMAIN_ID ) ) ) {
              files.add( other );
            }
          }
        }
        return files;
      } );
    } catch ( RuntimeException e ) {
      throw e;
    } catch ( Exception e ) {
      throw new UnifiedRepositoryException( "Can't tell which data source " + path + " belongs to", e );
    }
  }

  private Map<String, Serializable> about( RepositoryFile file ) {
    Map<String, Serializable> metadata = repository.getFileMetadata( file.getId() );
    return metadata == null ? Map.of() : metadata;
  }
}
