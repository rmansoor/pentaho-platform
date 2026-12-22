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

import org.apache.commons.io.FilenameUtils;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.pentaho.platform.api.engine.IAuthorizationPolicy;
import org.pentaho.platform.api.repository2.unified.IUnifiedRepository;
import org.pentaho.platform.api.repository2.unified.RepositoryFile;
import org.pentaho.platform.api.repository2.unified.RepositoryFileTree;
import org.pentaho.platform.engine.core.system.PentahoSessionHolder;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.engine.security.SecurityHelper;
import org.pentaho.platform.repository2.messages.Messages;
import org.pentaho.platform.security.policy.rolebased.actions.AdministerSecurityAction;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;

/**
 * Folders under {@code /etc} that only the system and administrators use, such as the files of single sign-on. Any
 * other user's call that reaches into one of them, by path or by id, or that moves, copies or removes a folder above
 * them, is refused, and listings leave them out. The repository's own rule for {@code /etc} gives read and write
 * there to everybody who may read or create content, so the files' own permissions can't keep them closed.
 */
class SystemFolders {
  private static final Log logger = LogFactory.getLog( SystemFolders.class );

  /** Read and written only as the system: */
  static final List<String> FOLDERS = List.of(
    "/etc/helix-sso", // single sign-on's users and access tokens
    "/etc/plugin-manager", // the Plugin Manager's tokens for scripts (CWBA-565)
    "/etc/datasets", // Datasets: definitions (one folder per dataset), run logs, versions, refreshes, lineage, settings and secrets
    "/etc/studio-dashboards", // Studio Dashboards: copies of its settings kept there before
    "/etc/studio-reporting/sources.json", // Studio Reporting: the copy of its data source list kept there before
    "/etc/studio-pipelines", // Studio Pipelines: its settings and run history
    "/etc/studio-models/versions" // Studio Models: the versions it keeps of models
  );

  private final IUnifiedRepository repository;

  SystemFolders( IUnifiedRepository repository ) {
    this.repository = repository;
  }

  // ~ Checks =========================================================================================================

  /** Before a call that names a path. */
  void checkPath( String path ) {
    String clean = normalize( path );
    if ( isKept( clean ) && !mayEnter() ) {
      throw refused( clean );
    }
  }

  /** Before a call that names a file by its id. */
  void checkId( Serializable fileId ) {
    if ( fileId != null && !mayEnter() ) {
      String path = pathOf( fileId );
      if ( isKept( path ) ) {
        throw refused( path );
      }
    }
  }

  /** Before a call that takes a file: its id counts, not the path the caller put in it. */
  void checkFile( RepositoryFile file ) {
    if ( file != null ) {
      checkId( file.getId() );
    }
  }

  /** Before a file or folder is moved, copied or removed: the folders above them count as well. */
  void checkWhole( Serializable fileId ) {
    if ( fileId != null && !mayEnter() ) {
      String path = pathOf( fileId );
      if ( isKept( path ) || isAbove( path ) ) {
        throw refused( path );
      }
    }
  }

  /** Before a file is made in a folder, or a file is moved or copied to a path. */
  void checkNew( Serializable parentFolderId, String name ) {
    if ( parentFolderId != null && !mayEnter() ) {
      String parent = pathOf( parentFolderId );
      String path = parent == null || name == null ? parent : normalize( parent + RepositoryFile.SEPARATOR + name );
      if ( isKept( parent ) || isKept( path ) ) {
        throw refused( path );
      }
    }
  }

  /** Before a file is moved or copied to a path: the path, or a folder that it goes into under its own name. */
  void checkTarget( Serializable fileId, String destination ) {
    if ( destination == null || mayEnter() ) {
      return;
    }
    checkPath( destination );
    String from = fileId == null ? null : pathOf( fileId );
    if ( from != null ) {
      checkPath( destination + RepositoryFile.SEPARATOR + FilenameUtils.getName( from ) );
    }
  }

  // ~ Listings =======================================================================================================

  List<RepositoryFile> visible( List<RepositoryFile> files ) {
    if ( files == null || mayEnter() ) {
      return files;
    }
    List<RepositoryFile> out = new ArrayList<>( files.size() );
    for ( RepositoryFile file : files ) {
      if ( file == null || !isKept( normalize( file.getPath() ) ) ) {
        out.add( file );
      }
    }
    return out;
  }

  /** Files in the trash: where they were counts. */
  List<RepositoryFile> visibleDeleted( List<RepositoryFile> files ) {
    if ( files == null || mayEnter() ) {
      return files;
    }
    List<RepositoryFile> out = new ArrayList<>( files.size() );
    for ( RepositoryFile file : files ) {
      String from = file == null ? null : normalize( file.getOriginalParentFolderPath() );
      if ( file == null || !( isKept( from ) || isKept( normalize( from + RepositoryFile.SEPARATOR + file.getName() ) ) ) ) {
        out.add( file );
      }
    }
    return out;
  }

  RepositoryFileTree visible( RepositoryFileTree tree ) {
    if ( tree == null || mayEnter() ) {
      return tree;
    }
    return prune( tree );
  }

  private static RepositoryFileTree prune( RepositoryFileTree tree ) {
    if ( tree.getChildren() == null ) {
      return tree;
    }
    List<RepositoryFileTree> children = new ArrayList<>( tree.getChildren().size() );
    for ( RepositoryFileTree child : tree.getChildren() ) {
      if ( child.getFile() == null || !isKept( normalize( child.getFile().getPath() ) ) ) {
        children.add( prune( child ) );
      }
    }
    RepositoryFileTree pruned = new RepositoryFileTree( tree.getFile(), children );
    pruned.setVersionCommentEnabled( tree.getVersionCommentEnabled() );
    pruned.setVersioningEnabled( tree.getVersioningEnabled() );
    return pruned;
  }

  // ~ Helpers ========================================================================================================

  /** Administrators, and the system, which has every right. */
  private static boolean mayEnter() {
    IAuthorizationPolicy policy = PentahoSystem.get( IAuthorizationPolicy.class );
    return policy != null && policy.isAllowed( AdministerSecurityAction.NAME );
  }

  static boolean isKept( String path ) {
    if ( path == null ) {
      return false;
    }
    for ( String folder : FOLDERS ) {
      if ( path.equals( folder ) || path.startsWith( folder + RepositoryFile.SEPARATOR ) ) {
        return true;
      }
    }
    return false;
  }

  private static boolean isAbove( String path ) {
    if ( path == null ) {
      return false;
    }
    for ( String folder : FOLDERS ) {
      if ( RepositoryFile.SEPARATOR.equals( path ) || folder.startsWith( path + RepositoryFile.SEPARATOR ) ) {
        return true;
      }
    }
    return false;
  }

  /** Looked up as the system: a file the user can't see is still where it is. */
  private String pathOf( Serializable fileId ) {
    // As the user first: a file the user sees is where it is. Only one the user can't see is looked up as the system,
    // so that it can't hide where it is; most calls then need no session of the system's.
    RepositoryFile seen = repository.getFileById( fileId );
    if ( seen != null ) {
      return normalize( seen.getPath() );
    }
    try {
      RepositoryFile file = SecurityHelper.getInstance().runAsSystem(
        (Callable<RepositoryFile>) () -> repository.getFileById( fileId ) );
      return file == null ? null : normalize( file.getPath() );
    } catch ( RuntimeException e ) {
      throw e;
    } catch ( Exception e ) {
      throw new SystemFolderRefusedException( Messages.getInstance().getString( "SystemFolders.ERROR_0001_REFUSED", fileId ) );
    }
  }

  static String normalize( String path ) {
    if ( path == null ) {
      return null;
    }
    String clean = FilenameUtils.normalizeNoEndSeparator(
      ( RepositoryFile.SEPARATOR + path ).replace( '\\', '/' ).replaceAll( "/+", "/" ), true );
    return clean == null ? RepositoryFile.SEPARATOR : clean; // past the root: as good as the root
  }

  private static SystemFolderRefusedException refused( String path ) {
    String user = PentahoSessionHolder.getSession() == null ? null : PentahoSessionHolder.getSession().getName();
    logger.warn( "Refused " + user + " access to " + path + ": only the system and administrators use it" );
    return new SystemFolderRefusedException( Messages.getInstance().getString( "SystemFolders.ERROR_0001_REFUSED", path ) );
  }
}
