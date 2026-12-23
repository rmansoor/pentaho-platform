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
import org.pentaho.platform.engine.core.system.PentahoSessionHolder;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.engine.security.SecurityHelper;
import org.pentaho.platform.repository2.messages.Messages;
import org.pentaho.platform.security.policy.rolebased.actions.AdministerSecurityAction;

import java.io.Serializable;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Changes under {@code /etc} are for administrators and the system. Other users may change files only in the folders
 * that hold what they publish themselves: analysis models ({@code /etc/mondrian}) and metadata domains
 * ({@code /etc/metadata}), each going by the data source's own permissions, remote OLAP servers
 * ({@code /etc/olap-servers}), which the OLAP service lets data source managers add, and PDI's shared objects
 * ({@code /etc/pdi}). Reading is not affected. Each refusal is logged once per user and path.
 */
class EtcWrites {
  private static final Log logger = LogFactory.getLog( EtcWrites.class );

  static final String ETC = "/etc";
  /** Where users who aren't administrators may still change files. */
  static final List<String> OPEN = List.of( "/etc/mondrian", "/etc/metadata", "/etc/olap-servers", "/etc/pdi" );

  /** How many refusals are remembered, so that each is logged once; past it, the list starts over. */
  static final int LOGGED_MAX = 10_000;

  private final IUnifiedRepository repository;
  private final Set<String> logged = ConcurrentHashMap.newKeySet();

  EtcWrites( IUnifiedRepository repository ) {
    this.repository = repository;
  }

  /** Before a file named by its id is changed, moved, removed or locked. */
  void checkId( Serializable fileId ) {
    if ( fileId != null && !mayChangeAll() ) {
      checkPath( pathOf( fileId ) );
    }
  }

  /** Before a file is made in a folder, or under a name in it. */
  void checkNew( Serializable parentFolderId, String name ) {
    if ( parentFolderId != null && !mayChangeAll() ) {
      String parent = pathOf( parentFolderId );
      checkPath( parent == null || name == null ? parent : parent + RepositoryFile.SEPARATOR + name );
    }
  }

  /** Before a file is moved or copied to a path: the path, or a folder it goes into under its own name. */
  void checkTarget( Serializable fileId, String destination ) {
    if ( destination == null || mayChangeAll() ) {
      return;
    }
    checkPath( destination );
    String from = fileId == null ? null : pathOf( fileId );
    if ( from != null ) {
      checkPath( destination + RepositoryFile.SEPARATOR + FilenameUtils.getName( from ) );
    }
  }

  /** Before a file comes back from the trash: where it was. */
  void checkRestore( Serializable fileId ) {
    if ( fileId == null || mayChangeAll() ) {
      return;
    }
    RepositoryFile file = fileById( fileId );
    if ( file != null ) {
      String from = file.getOriginalParentFolderPath();
      checkPath( from == null ? file.getPath() : from + RepositoryFile.SEPARATOR + file.getName() );
    }
  }

  /** Before a change to a path. */
  void checkPathOf( String path ) {
    if ( !mayChangeAll() ) {
      checkPath( path );
    }
  }

  private void checkPath( String path ) {
    String clean = normalize( path );
    if ( isClosed( clean ) ) {
      throw refused( clean );
    }
  }

  static boolean isClosed( String path ) {
    if ( path == null || !( path.equals( ETC ) || path.startsWith( ETC + RepositoryFile.SEPARATOR ) ) ) {
      return false;
    }
    for ( String open : OPEN ) {
      if ( path.equals( open ) || path.startsWith( open + RepositoryFile.SEPARATOR ) ) {
        return false;
      }
    }
    return true;
  }

  /** Administrators, and the system, which has every right. */
  private static boolean mayChangeAll() {
    IAuthorizationPolicy policy = PentahoSystem.get( IAuthorizationPolicy.class );
    return policy != null && policy.isAllowed( AdministerSecurityAction.NAME );
  }

  /** As the user, and as the system only for a file the user can't see, which is still where it is. */
  private String pathOf( Serializable fileId ) {
    RepositoryFile file = fileById( fileId );
    return file == null ? null : file.getPath();
  }

  private RepositoryFile fileById( Serializable fileId ) {
    RepositoryFile seen = repository.getFileById( fileId );
    return seen != null ? seen : asSystem( () -> repository.getFileById( fileId ) );
  }

  private <T> T asSystem( Callable<T> work ) {
    try {
      return SecurityHelper.getInstance().runAsSystem( work );
    } catch ( RuntimeException e ) {
      throw e;
    } catch ( Exception e ) {
      throw new EtcWriteRefusedException( Messages.getInstance().getString( "EtcWrites.ERROR_0001_REFUSED", ETC ) );
    }
  }

  static String normalize( String path ) {
    if ( path == null ) {
      return null;
    }
    String clean = FilenameUtils.normalizeNoEndSeparator(
      ( RepositoryFile.SEPARATOR + path ).replace( '\\', '/' ).replaceAll( "/+", "/" ), true );
    return clean == null ? RepositoryFile.SEPARATOR : clean;
  }

  private EtcWriteRefusedException refused( String path ) {
    String user = PentahoSessionHolder.getSession() == null ? null : PentahoSessionHolder.getSession().getName();
    if ( logged.size() >= LOGGED_MAX ) {
      logged.clear();
    }
    if ( logged.add( user + "|" + path ) ) {
      logger.warn( "Refused a change by " + user + " to " + path + ": under /etc only administrators may change it" );
    }
    return new EtcWriteRefusedException( Messages.getInstance().getString( "EtcWrites.ERROR_0001_REFUSED", path ) );
  }

  /** For tests: how many refusals were logged. */
  int loggedCount() {
    return logged.size();
  }
}
