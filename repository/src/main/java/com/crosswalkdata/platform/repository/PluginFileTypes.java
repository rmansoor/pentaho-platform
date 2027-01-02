/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.repository;

import com.crosswalkdata.platform.api.permissions.IPluginAccess;
import org.pentaho.platform.api.repository2.unified.IUnifiedRepository;
import org.pentaho.platform.api.repository2.unified.RepositoryFile;
import org.pentaho.platform.api.repository2.unified.UnifiedRepositoryAccessDeniedException;
import org.pentaho.platform.engine.core.system.PentahoSystem;

import java.io.Serializable;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;

/**
 * Plugin permissions on the repository's own services (CWBA-1155): the SOAP and GWT unifiedRepository services, which
 * the PDI client's repository connection uses, see the same file types as the REST API (CWBA-1130). A file of a type
 * a plugin guards is left out of listings and refused to read for a user without the view permission, and refused to
 * create, change, move or remove without the edit permission. Folders are never affected. Repository permissions still
 * apply on top; this only takes away.
 */
public class PluginFileTypes {

  private final IUnifiedRepository repository;
  private final IPluginAccess access;
  private Set<String> hidden;

  public PluginFileTypes( IUnifiedRepository repository, IPluginAccess access ) {
    this.repository = repository;
    this.access = access;
  }

  /** On the server: the plugin access the server published; none (nothing guarded) when there is none. */
  public static PluginFileTypes onThisServer( IUnifiedRepository repository ) {
    IPluginAccess access;
    try {
      access = PentahoSystem.get( IPluginAccess.class );
    } catch ( RuntimeException e ) {
      access = null;
    }
    return new PluginFileTypes( repository, access );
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

  /** Before a file of this name or path is created. */
  public void checkEdit( String nameOrPath ) {
    check( nameOrPath, "edit" );
  }

  private void check( String name, String action ) {
    if ( name == null || !guarded().contains( type( name ) ) ) {
      return;
    }
    Optional<IPluginAccess.Missing> missing = access.missingForCurrentUser( name, action );
    if ( missing.isPresent() ) {
      throw new UnifiedRepositoryAccessDeniedException( "You need the " + missing.get().name() + " permission" );
    }
  }

  private Set<String> hidden() {
    if ( hidden == null ) {
      hidden = access == null ? Set.of() : access.hiddenTypesForCurrentUser();
    }
    return hidden;
  }

  private Set<String> guarded;

  private Set<String> guarded() {
    if ( guarded == null ) {
      guarded = access == null ? Set.of() : access.guardedTypes();
    }
    return guarded;
  }

  /** The name of a file (never a folder), or null; not looked up when nothing is guarded. */
  private String nameOf( Serializable fileId ) {
    if ( guarded().isEmpty() || fileId == null || repository == null ) {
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
