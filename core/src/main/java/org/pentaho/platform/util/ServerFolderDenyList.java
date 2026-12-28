/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package org.pentaho.platform.util;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.pentaho.platform.engine.core.system.PentahoSystem;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * The server's own folders, which no folder of the server offered to users may reach (CWDI-232, CWBA-1080): where it
 * is installed and its parts (pentaho-solutions, its system folder with the studio secrets and the repository,
 * tomcat) and the Kettle and Pentaho homes. Compared as real paths, so a symbolic link can't hide one.
 * <ul>
 *   <li>{@link #hit}: the denied folder a path is in, for a file browser that leaves entries out of its listings.</li>
 *   <li>{@link #overlap}: also the denied folder a path <em>contains</em>, for a root whose listings can't leave
 *   anything out (a VFS connection's folder).</li>
 * </ul>
 * Moved here from Studio Pipelines' file browser, so that every plugin keeps out the same folders.
 */
public final class ServerFolderDenyList {

  private static final Log LOG = LogFactory.getLog( ServerFolderDenyList.class );

  private final List<Path> paths;

  public ServerFolderDenyList( Collection<Path> paths ) {
    Set<Path> out = new LinkedHashSet<>();
    for ( Path p : paths ) {
      if ( p != null ) {
        out.add( canonical( p ) );
      }
    }
    this.paths = List.copyOf( out );
  }

  /** The denied folders, as real paths. */
  public List<Path> paths() {
    return paths;
  }

  /** The denied folder that {@code real} (a real path) is in, or null. */
  public Path hit( Path real ) {
    for ( Path d : paths ) {
      if ( real.startsWith( d ) ) {
        return d;
      }
    }
    return null;
  }

  public boolean denies( Path real ) {
    return hit( real ) != null;
  }

  /** The denied folder that {@code real} (a real path) is in or contains, or null. */
  public Path overlap( Path real ) {
    for ( Path d : paths ) {
      if ( real.startsWith( d ) || d.startsWith( real ) ) {
        return d;
      }
    }
    return null;
  }

  /**
   * A real path even for a folder that doesn't exist (yet): the real path of its nearest existing parent, then the
   * remaining names.
   */
  public static Path canonical( Path p ) {
    Path abs = p.toAbsolutePath().normalize();
    Path existing = abs;
    List<Path> rest = new ArrayList<>();
    while ( existing != null && !Files.exists( existing ) ) {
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
    } catch ( IOException e ) {
      return abs;
    }
  }

  /** This server's: where it is installed (found through pentaho-solutions), tomcat, and the Kettle home. */
  public static ServerFolderDenyList forServer() {
    String solutions = null;
    try {
      var ctx = PentahoSystem.getApplicationContext();
      solutions = ctx == null ? null : ctx.getSolutionPath( "" );
    } catch ( RuntimeException | LinkageError e ) {
      LOG.warn( "The server's own folders couldn't be found, so only the Kettle home and tomcat are kept out", e );
    }
    return forServer( solutions );
  }

  /** As {@link #forServer()}, for a server whose pentaho-solutions folder is {@code solutions} (null: not known). */
  public static ServerFolderDenyList forServer( String solutions ) {
    List<Path> out = new ArrayList<>();
    if ( solutions != null && !solutions.isBlank() ) {
      Path s = Path.of( solutions ).toAbsolutePath().normalize();
      out.add( s.resolve( "system" ) );
      out.add( s.resolve( "system" ).resolve( "studio-secrets" ) );
      // The install: pentaho-solutions' parent (it holds tomcat, jars and licences).
      if ( s.getParent() != null ) {
        out.add( s.getParent() );
        out.add( s.getParent().resolve( "tomcat" ) );
      }
      out.add( s );
    }
    for ( String prop : new String[] { "catalina.base", "catalina.home" } ) {
      String v = System.getProperty( prop );
      if ( v != null && !v.isBlank() ) {
        out.add( Path.of( v ) );
      }
    }
    for ( String v : new String[] { System.getProperty( "KETTLE_HOME" ), System.getenv( "KETTLE_HOME" ) } ) {
      if ( v != null && !v.isBlank() ) {
        out.add( Path.of( v, ".kettle" ) );
      }
    }
    String home = System.getProperty( "user.home" );
    if ( home != null && !home.isBlank() ) {
      out.add( Path.of( home, ".kettle" ) );
      out.add( Path.of( home, ".pentaho" ) );
    }
    return new ServerFolderDenyList( out );
  }
}
