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
package org.pentaho.platform.tray;

import java.io.InputStream;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.pentaho.platform.api.repository2.unified.IUnifiedRepository;
import org.pentaho.platform.api.repository2.unified.RepositoryFile;
import org.pentaho.platform.api.repository2.unified.RepositoryFileTree;
import org.pentaho.platform.api.repository2.unified.data.simple.SimpleRepositoryFileData;

/**
 * Looks through the repository for reports, CDA files, dashboards and action sequences that read rows from a
 * transformation (PipelineReaders), as the person who asks: only what they may read is listed. Reads files, runs nothing.
 */
public final class PipelineReadersScan {

  static final String FILTER = "*.prpt|*.prpti|*.cda|*.xaction";
  static final int MAX_FILES = 50_000;
  static final long MAX_FILE = 50L * 1024 * 1024;
  private static final List<String> DASHBOARDS = List.of( ".wcdf", ".xcdf", ".cdfde" );

  /** One thing a listed file reads, and whether that exists for the person asking. */
  public record Found( String target, PipelineReaders.State state, boolean rows, boolean job, String via, Boolean exists ) {
  }

  /** A file that reads from a transformation. kind: report, cda, dashboard, action. */
  public record Entry( String kind, String path, String owner, List<Found> uses ) {
  }

  /**
   * @param looked     files of these kinds the person may read
   * @param unreadable files that couldn't be read (damaged), by path
   * @param tooLarge   files too large to check: over the size, entry or unpacked limits, by path
   * @param notYours   files of these kinds the person may not read: a count, nothing more
   */
  public record Result( String finished, int looked, List<Entry> entries, List<String> unreadable, List<String> tooLarge, int notYours, boolean cut ) {
  }

  private PipelineReadersScan() {
  }

  /**
   * @param repo      the repository as the person asking
   * @param allFiles  how many files of these kinds the repository holds in all (counted as the system); -1 if unknown
   */
  public static Result scan( IUnifiedRepository repo, int allFiles ) {
    List<RepositoryFile> files = new ArrayList<>();
    collect( repo.getTree( "/", -1, FILTER, true ), files );
    boolean cut = files.size() > MAX_FILES;
    if ( cut ) {
      files = files.subList( 0, MAX_FILES );
    }
    Map<String, Entry> byPath = new LinkedHashMap<>();
    List<String> unreadable = new ArrayList<>();
    List<String> tooLarge = new ArrayList<>();
    for ( RepositoryFile f : files ) {
      try {
        if ( f.getFileSize() > MAX_FILE ) {
          throw new PipelineReaders.TooLarge( "larger than " + MAX_FILE + " bytes" );
        }
        byte[] content;
        try ( InputStream in = repo.getDataForRead( f.getId(), SimpleRepositoryFileData.class ).getInputStream() ) {
          content = in.readNBytes( (int) MAX_FILE + 1 );
        }
        List<PipelineReaders.Use> uses = PipelineReaders.uses( f.getPath(), content );
        if ( !uses.isEmpty() ) {
          byPath.put( f.getPath(), new Entry( kind( f.getPath() ), f.getPath(), owner( repo, f ), found( repo, uses ) ) );
        }
      } catch ( PipelineReaders.TooLarge e ) {
        tooLarge.add( f.getPath() );
      } catch ( Exception | LinkageError e ) {
        unreadable.add( f.getPath() );
      }
    }
    // Reports that read through a CDA file count only when that CDA file reads a transformation.
    Set<String> cdaWithKettle = new HashSet<>();
    byPath.values().stream().filter( e -> e.kind().equals( "cda" ) ).forEach( e -> cdaWithKettle.add( e.path() ) );
    List<Entry> out = new ArrayList<>();
    for ( Entry e : byPath.values() ) {
      List<Found> kept = e.uses().stream().filter( u -> !"cda".equals( u.via() ) || cdaWithKettle.contains( u.target() ) ).toList();
      if ( !kept.isEmpty() ) {
        out.add( new Entry( e.kind(), e.path(), e.owner(), kept ) );
      }
    }
    // Dashboards built on such a CDA file: the files next to it with the same name.
    for ( String cda : cdaWithKettle ) {
      String base = cda.substring( 0, cda.length() - ".cda".length() );
      for ( String ext : DASHBOARDS ) {
        RepositoryFile d = repo.getFile( base + ext );
        if ( d != null ) {
          out.add( new Entry( "dashboard", d.getPath(), owner( repo, d ), List.of( new Found( cda, PipelineReaders.State.PATH, true, false, "cda", true ) ) ) );
        }
      }
    }
    int mine = files.size();
    return new Result( Instant.now().toString(), mine, List.copyOf( out ), List.copyOf( unreadable ), List.copyOf( tooLarge ), allFiles < 0 ? -1 : Math.max( 0, allFiles - mine ), cut );
  }

  /** How many files of these kinds a repository holds; for the count of those the person may not read. */
  public static int count( IUnifiedRepository repo ) {
    List<RepositoryFile> files = new ArrayList<>();
    collect( repo.getTree( "/", -1, FILTER, true ), files );
    return files.size();
  }

  private static List<Found> found( IUnifiedRepository repo, List<PipelineReaders.Use> uses ) {
    List<Found> out = new ArrayList<>();
    for ( PipelineReaders.Use u : uses ) {
      Boolean exists = null;
      if ( u.state() == PipelineReaders.State.PATH ) {
        exists = repo.getFile( u.target() ) != null || !u.job() && u.via() == null && repo.getFile( u.target() + ".ktr" ) != null;
      }
      out.add( new Found( u.target(), u.state(), u.rows(), u.job(), u.via(), exists ) );
    }
    return out;
  }

  private static void collect( RepositoryFileTree tree, List<RepositoryFile> out ) {
    if ( tree == null || out.size() > MAX_FILES ) {
      return;
    }
    RepositoryFile f = tree.getFile();
    if ( f != null && !f.isFolder() && PipelineReaders.looksAt( f.getPath() ) ) {
      out.add( f );
    }
    if ( tree.getChildren() != null ) {
      for ( RepositoryFileTree c : tree.getChildren() ) {
        collect( c, out );
      }
    }
  }

  private static String kind( String path ) {
    String p = path.toLowerCase( java.util.Locale.ROOT );
    return p.endsWith( ".cda" ) ? "cda" : p.endsWith( ".xaction" ) ? "action" : "report";
  }

  private static String owner( IUnifiedRepository repo, RepositoryFile f ) {
    try {
      return repo.getAcl( f.getId() ).getOwner().getName();
    } catch ( RuntimeException e ) {
      return null;
    }
  }
}
