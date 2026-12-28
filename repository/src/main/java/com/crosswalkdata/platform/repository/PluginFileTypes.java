/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.repository;

import com.crosswalkdata.platform.api.permissions.IPluginAccess;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.pentaho.platform.api.engine.IAuthorizationPolicy;
import org.pentaho.platform.api.repository2.unified.IUnifiedRepository;
import org.pentaho.platform.api.repository2.unified.RepositoryFile;
import org.pentaho.platform.api.repository2.unified.UnifiedRepositoryAccessDeniedException;
import org.pentaho.platform.engine.core.system.PentahoSystem;
import org.pentaho.platform.security.policy.rolebased.actions.AdministerSecurityAction;

import java.io.Serializable;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;

/**
 * Plugin permissions on the repository's own services (CWBA-1155): the SOAP and GWT unifiedRepository services, which
 * the PDI client's repository connection uses, see the same file types as the REST API (CWBA-1130). A file of a type
 * a plugin guards is left out of listings and refused to read for a user without the view permission, and refused to
 * create, change, move or remove without the edit permission, including a file that only gets the type by a new name.
 * Folders are never affected. Repository permissions still apply on top; this only takes away.
 *
 * <p>When the guarded types can't be read (the server's plugin access isn't there, or fails), files are refused to
 * read and write for anyone but an administrator, as the web filter refuses what it can't check. Listings still show
 * the files, as the REST listings do; opening one is what's refused.</p>
 *
 * <p>Made for one call of one user: what it asks is kept only for that call.</p>
 */
public class PluginFileTypes {

  static final String CANNOT_CHECK = "Plugin permissions can't be checked now; try again later";

  private static final Log logger = LogFactory.getLog( PluginFileTypes.class );

  private final IUnifiedRepository repository;
  private final IPluginAccess access;
  private final BooleanSupplier administrator;
  private Set<String> guarded;
  private boolean unavailable;
  private Set<String> hidden;

  /** @param access the server's plugin access; null when it can't be got, which refuses files to non-administrators */
  public PluginFileTypes( IUnifiedRepository repository, IPluginAccess access, BooleanSupplier administrator ) {
    this.repository = repository;
    this.access = access;
    this.administrator = administrator;
  }

  /** On the server: the plugin access the server published, and the signed-in user's Administer Security. */
  public static PluginFileTypes onThisServer( IUnifiedRepository repository ) {
    IPluginAccess access;
    try {
      access = PentahoSystem.get( IPluginAccess.class );
    } catch ( RuntimeException e ) {
      logger.error( "Plugin permissions: the plugin access can't be got", e );
      access = null;
    }
    return new PluginFileTypes( repository, access, PluginFileTypes::isAdministrator );
  }

  private static boolean isAdministrator() {
    try {
      IAuthorizationPolicy policy = PentahoSystem.get( IAuthorizationPolicy.class );
      return policy != null && policy.isAllowed( AdministerSecurityAction.NAME );
    } catch ( RuntimeException e ) {
      return false;
    }
  }

  /** The paths, or names, the user may see; asks for the hidden types once. */
  public Predicate<String> listed() {
    Set<String> h = guarded().isEmpty() ? Set.of() : hidden();
    return path -> h.isEmpty() || path == null || !h.contains( type( path ) );
  }

  /** Before a file, or something about it, is handed out by its id. */
  public void checkViewById( Serializable fileId ) {
    check( nameOf( fileId ), "view" );
  }

  /** Before a file is created, changed, moved, restored or removed, by its id. */
  public void checkEditById( Serializable fileId ) {
    check( nameOf( fileId ), "edit" );
  }

  /** Before a file of this name or path is created, or a file gets this name. */
  public void checkEdit( String nameOrPath ) {
    check( nameOrPath, "edit" );
  }

  /**
   * Before a file is moved or copied to {@code destination}: when that's an existing folder the file keeps its name;
   * otherwise it's the file's new path, and its new type needs the edit permission too. Folders are never affected.
   */
  public void checkDestination( Serializable fileId, String destination ) {
    if ( destination == null || nameOf( fileId ) == null ) {
      return;
    }
    RepositoryFile there = repository.getFile( destination );
    if ( there == null || !there.isFolder() ) {
      checkEdit( destination );
    }
  }

  private void check( String name, String action ) {
    if ( name == null ) {
      return;
    }
    Set<String> g = guarded();
    if ( unavailable ) {
      refuseUnlessAdministrator();
      return;
    }
    if ( !g.contains( type( name ) ) ) {
      return;
    }
    Optional<IPluginAccess.Missing> missing;
    try {
      missing = access.missingForCurrentUser( name, action );
    } catch ( RuntimeException e ) {
      logger.error( "Plugin permissions: " + action + " of " + name + " can't be checked, so it is refused", e );
      refuseUnlessAdministrator();
      return;
    }
    if ( missing.isPresent() ) {
      throw new UnifiedRepositoryAccessDeniedException( "You need the " + missing.get().name() + " permission" );
    }
  }

  private void refuseUnlessAdministrator() {
    if ( !administrator.getAsBoolean() ) {
      throw new UnifiedRepositoryAccessDeniedException( CANNOT_CHECK );
    }
  }

  private Set<String> guarded() {
    if ( guarded == null ) {
      if ( access == null ) {
        unavailable = true;
        guarded = Set.of();
      } else {
        try {
          guarded = access.guardedTypes();
        } catch ( RuntimeException e ) {
          logger.error( "Plugin permissions: the guarded file types can't be read", e );
          unavailable = true;
          guarded = Set.of();
        }
      }
    }
    return guarded;
  }

  private Set<String> hidden() {
    if ( hidden == null ) {
      try {
        hidden = access.hiddenTypesForCurrentUser();
      } catch ( RuntimeException e ) {
        hidden = Set.of(); // listings show them; opening one is checked, and refused if it can't be
      }
    }
    return hidden;
  }

  /** The name of a file (never a folder), or null; not looked up when nothing is guarded and nothing fails. */
  private String nameOf( Serializable fileId ) {
    if ( fileId == null || repository == null ) {
      return null;
    }
    if ( guarded().isEmpty() && !unavailable ) {
      return null;
    }
    RepositoryFile file = repository.getFileById( fileId );
    return file == null || file.isFolder() ? null : file.getName();
  }

  /** A file's type: what follows the last dot of its name, lower case; "" for none. */
  static String type( String path ) {
    String name = path.substring( path.lastIndexOf( '/' ) + 1 );
    int dot = name.lastIndexOf( '.' );
    return dot < 0 ? "" : name.substring( dot + 1 ).toLowerCase( Locale.ROOT );
  }
}
