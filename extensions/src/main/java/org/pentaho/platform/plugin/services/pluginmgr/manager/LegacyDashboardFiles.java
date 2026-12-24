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

package org.pentaho.platform.plugin.services.pluginmgr.manager;

import org.pentaho.platform.api.repository2.unified.IUnifiedRepository;
import org.pentaho.platform.api.repository2.unified.RepositoryFile;
import org.pentaho.platform.api.repository2.unified.RepositoryFileAcl;
import org.pentaho.platform.api.repository2.unified.RepositoryRequest;
import org.pentaho.platform.api.repository2.unified.data.simple.SimpleRepositoryFileData;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Date;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * The upgrade check for the Legacy dashboards (CWBA-774): the repository files that need CDF, CDE or CDA, so an
 * administrator of a server upgraded from Pentaho can decide to install the Legacy dashboards packages (CWBA-773) or
 * rebuild them in Studio Dashboards. Nothing is installed automatically.
 * <p>
 * Listed: CDF dashboards ({@code .xcdf}), CDE dashboards and their layouts ({@code .wcdf}, {@code .cdfde}), CDA
 * queries ({@code .cda}), and action sequences ({@code .xaction}) that use CDF: those that name CDF in their content,
 * and those in a folder with a CDF or CDE dashboard (CDF dashboards call the action sequences next to them).
 * {@code /public} and {@code /home} are searched; {@code /etc} is the server's own.
 */
public final class LegacyDashboardFiles {
  private static final Logger log = LoggerFactory.getLogger( LegacyDashboardFiles.class );


  /** The packages that, all installed, keep these files working. */
  public static final List<String> PACKAGES = List.of( "pentaho-cdf", "cda", "cgg", "pentaho-cdf-dd" );

  static final int MAX_FILES = 2000;
  static final int MAX_VISITED = 200_000;
  static final int MAX_XACTION_BYTES = 1 << 20;

  private static final Set<String> DASHBOARDS = Set.of( "xcdf", "wcdf", "cdfde" );
  private static final Set<String> KINDS = Set.of( "xcdf", "wcdf", "cdfde", "cda", "xaction" );
  /** CDF named in an action sequence: its require paths, the plugin's address or its classes. */
  private static final Pattern USES_CDF = Pattern.compile( "cdf/|pentaho-cdf|org\\.pentaho\\.cdf" );

  /** A file found: its path, kind (the extension), owner and last change. */
  public record Found( String path, String kind, String owner, Date lastModified ) {
  }

  /** What was found, whether the search stopped early, and whether the packages are installed. */
  public record Result( boolean installed, List<Found> files, boolean truncated ) {
  }

  /** The repository, as far as the search needs it. */
  public interface Source {
    List<RepositoryFile> children( String folderPath );

    String text( RepositoryFile file, int maxBytes ) throws IOException;

    String owner( RepositoryFile file );
  }

  private LegacyDashboardFiles() {
  }

  public static Result find( Source source, Collection<String> registeredPlugins ) {
    boolean installed = registeredPlugins.containsAll( PACKAGES );
    List<Found> files = new ArrayList<>();
    boolean truncated = false;
    int visited = 0;
    Deque<String> folders = new ArrayDeque<>( List.of( "/public", "/home" ) );
    walk:
    while ( !folders.isEmpty() ) {
      String folder = folders.pop();
      List<RepositoryFile> children = source.children( folder );
      boolean dashboardHere = children.stream().anyMatch( f -> !f.isFolder() && DASHBOARDS.contains( kind( f ) ) );
      List<String> subfolders = new ArrayList<>();
      for ( RepositoryFile f : children ) {
        if ( ++visited > MAX_VISITED ) {
          truncated = true;
          break walk;
        }
        if ( f.isFolder() ) {
          subfolders.add( f.getPath() );
          continue;
        }
        String kind = kind( f );
        if ( !KINDS.contains( kind ) || "xaction".equals( kind ) && !dashboardHere && !usesCdf( source, f ) ) {
          continue;
        }
        if ( files.size() >= MAX_FILES ) {
          truncated = true;
          break walk;
        }
        Date changed = f.getLastModifiedDate() != null ? f.getLastModifiedDate() : f.getCreatedDate();
        files.add( new Found( f.getPath(), kind, source.owner( f ), changed ) );
      }
      // depth first, in name order
      subfolders.sort( null );
      for ( int i = subfolders.size() - 1; i >= 0; i-- ) {
        folders.push( subfolders.get( i ) );
      }
    }
    return new Result( installed, files, truncated );
  }

  private static boolean usesCdf( Source source, RepositoryFile f ) {
    try {
      return USES_CDF.matcher( source.text( f, MAX_XACTION_BYTES ) ).find();
    } catch ( IOException | RuntimeException e ) {
      return false;
    }
  }

  static String kind( RepositoryFile f ) {
    String name = f.getName() == null ? "" : f.getName();
    int dot = name.lastIndexOf( '.' );
    return dot < 0 ? "" : name.substring( dot + 1 ).toLowerCase( Locale.ROOT );
  }

  /** The search over the server's repository, as the signed-in administrator. */
  public static Source of( IUnifiedRepository repo ) {
    return new Source() {
      @Override
      public List<RepositoryFile> children( String folderPath ) {
        try {
          // A RepositoryRequest names the folder by its id, not its path
          RepositoryFile folder = repo.getFile( folderPath );
          if ( folder == null || !folder.isFolder() ) {
            return List.of();
          }
          return repo.getChildren( new RepositoryRequest( String.valueOf( folder.getId() ), true, 1, "*" ) );
        } catch ( RuntimeException e ) {
          log.warn( "Plugin Manager: the legacy dashboards check could not list " + folderPath, e );
          return List.of();
        }
      }

      @Override
      public String text( RepositoryFile file, int maxBytes ) throws IOException {
        SimpleRepositoryFileData data = repo.getDataForRead( file.getId(), SimpleRepositoryFileData.class );
        if ( data == null ) {
          return "";
        }
        try ( InputStream in = data.getInputStream() ) {
          return new String( in.readNBytes( maxBytes ), StandardCharsets.UTF_8 );
        }
      }

      @Override
      public String owner( RepositoryFile file ) {
        try {
          RepositoryFileAcl acl = repo.getAcl( file.getId() );
          return acl == null || acl.getOwner() == null ? null : acl.getOwner().getName();
        } catch ( RuntimeException e ) {
          return null;
        }
      }
    };
  }

  /** The list as CSV: path, kind, owner, last change (ISO-8601), one file a line, with a header. */
  public static String csv( Result r ) {
    StringBuilder sb = new StringBuilder( "path,kind,owner,lastModified\n" );
    Set<String> seen = new HashSet<>();
    for ( Found f : r.files() ) {
      if ( seen.add( f.path() ) ) {
        sb.append( cell( f.path() ) ).append( ',' ).append( f.kind() ).append( ',' ).append( cell( f.owner() ) )
          .append( ',' ).append( f.lastModified() == null ? "" : f.lastModified().toInstant().toString() ).append( '\n' );
      }
    }
    return sb.toString();
  }

  private static String cell( String s ) {
    if ( s == null ) {
      return "";
    }
    // a leading =, +, - or @ would be a formula in a spreadsheet
    String safe = !s.isEmpty() && "=+-@".indexOf( s.charAt( 0 ) ) >= 0 ? "'" + s : s;
    boolean quote = safe.chars().anyMatch( c -> c == '"' || c == ',' || c == '\r' || c == '\n' );
    return quote ? "\"" + safe.replace( "\"", "\"\"" ) + "\"" : safe;
  }
}
