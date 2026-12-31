/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LGPL-2.1-only */

package org.pentaho.platform.api.engine;

import java.nio.file.Path;
import java.util.List;

/**
 * The server's own folders, which must stay out of every user-visible folder list (CWDI-232, CWBA-1080): its
 * installation, the solution folder and the like. Paths given to it are real paths ({@link Path#toRealPath}).
 *
 * <p>The platform provides it as an object of this type. A caller that finds none must refuse the listing it guards
 * (fail closed), never show the folders unchecked.</p>
 */
public interface IServerFolderDenyList {

  /** The denied folders. */
  List<Path> paths();

  /** The denied folder {@code real} is in, or is, or null. */
  Path hit( Path real );

  /** Whether {@code real} is a denied folder or inside one. */
  boolean denies( Path real );

  /** The denied folder that {@code real} is in, or contains, or is; null when they don't touch. */
  Path overlap( Path real );

  /**
   * A real path even for a folder that doesn't exist (yet): the real path of its nearest existing parent, then the
   * remaining names.
   */
  static Path canonical( Path p ) {
    Path abs = p.toAbsolutePath().normalize();
    Path existing = abs;
    java.util.List<Path> rest = new java.util.ArrayList<>();
    while ( existing != null && !java.nio.file.Files.exists( existing ) ) {
      rest.add( 0, existing.getFileName() );
      existing = existing.getParent();
    }
    if ( existing == null ) {
      return abs;
    }
    try {
      Path real = existing.toRealPath();
      for ( Path r : rest ) {
        real = real.resolve( r );
      }
      return real;
    } catch ( java.io.IOException e ) {
      return abs;
    }
  }
}
