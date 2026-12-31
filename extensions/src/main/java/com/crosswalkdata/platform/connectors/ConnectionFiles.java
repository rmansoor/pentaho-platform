/* SPDX-FileCopyrightText: 2026 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.platform.connectors;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.DirectoryNotEmptyException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Stream;

/**
 * The files in one connection's files folder (CWBA-1370), such as a DuckDB connection's, for uploads from the console.
 * Only data files ({@link #TYPES}) directly or in sub-folders of the folder; nothing outside it, through a link or
 * otherwise. Uploads go to a temporary file in the target's own folder and are moved into place in one step, so a
 * query never reads half a file; an upload over the limit stops there and leaves nothing behind.
 *
 * <p>Messages name the file and sizes only, never content.
 */
public final class ConnectionFiles {

  /** The file types a connection's SQL reads by name. */
  public static final Set<String> TYPES = Set.of( "csv", "parquet", "json", "jsonl", "ndjson" );
  /** The most files a listing returns. */
  public static final int MAX_LISTED = 1000;
  static final String TEMP_PREFIX = ".upload-";
  private static final int MAX_NAME = 1024;
  private static final int MAX_DEPTH = 16;

  /** One file: its name relative to the folder, with {@code /}. */
  public record Entry( String path, long size, Instant modified ) { }

  /** A listing; {@code truncated} when there were more than {@link #MAX_LISTED}. */
  public record Listing( List<Entry> files, boolean truncated ) {
    public Listing {
      files = List.copyOf( files );
    }
  }

  /** A refusal, with the HTTP status and a code for the console. */
  public static final class Refused extends RuntimeException {
    private static final long serialVersionUID = 1L;
    private final int status;
    private final String code;

    public Refused( int status, String code, String message ) {
      super( message, null, false, false );
      this.status = status;
      this.code = code;
    }

    public int status() {
      return status;
    }

    public String code() {
      return code;
    }
  }

  private final Path real;

  /** {@code folder}: the connection's files folder, as its connector gave it; it must exist. */
  public ConnectionFiles( Path folder ) throws IOException {
    this.real = folder.toAbsolutePath().normalize().toRealPath();
    if ( !Files.isDirectory( real ) ) {
      throw new NoSuchFileException( "the files folder" );
    }
  }

  /**
   * Checks a file name from a request: relative, with {@code /}; no empty, {@code .} or {@code ..} segment, no segment
   * starting with a dot, no backslash, colon or control character; one of {@link #TYPES}. Returns it unchanged.
   */
  public static String checkName( String name ) {
    if ( name == null || name.isEmpty() || name.length() > MAX_NAME ) {
      throw bad( "the file name is empty or too long" );
    }
    if ( name.startsWith( "/" ) ) {
      throw bad( "the file name must be relative to the connection's files folder" );
    }
    for ( int i = 0; i < name.length(); i++ ) {
      char c = name.charAt( i );
      if ( c == '\\' || c == ':' || c < 0x20 || c == 0x7f ) {
        throw bad( "the file name has a character that isn't allowed (\\, : or a control character)" );
      }
    }
    for ( String segment : name.split( "/", -1 ) ) {
      if ( segment.isEmpty() || segment.startsWith( "." ) ) {
        throw bad( "the file name has an empty part or a part starting with a dot (such as ..)" );
      }
    }
    int dot = name.lastIndexOf( '.' );
    String type = dot < 0 ? "" : name.substring( dot + 1 ).toLowerCase( Locale.ROOT );
    if ( !TYPES.contains( type ) ) {
      throw new Refused( 415, "FILE_TYPE", "only .csv, .parquet, .json, .jsonl and .ndjson files can be uploaded" );
    }
    return name;
  }

  /** The data files in the folder and its sub-folders, by name; links and other files are left out. */
  public Listing list() throws IOException {
    List<Entry> out = new ArrayList<>();
    boolean[] more = { false };
    try ( Stream<Path> walk = Files.walk( real, MAX_DEPTH ) ) {
      walk.filter( p -> !p.equals( real ) ).forEach( p -> {
        String rel = real.relativize( p ).toString().replace( p.getFileSystem().getSeparator(), "/" );
        try {
          checkName( rel );
        } catch ( Refused notOurs ) {
          return;
        }
        try {
          BasicFileAttributes a = Files.readAttributes( p, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS );
          if ( !a.isRegularFile() ) {
            return;
          }
          if ( out.size() >= MAX_LISTED ) {
            more[ 0 ] = true;
            return;
          }
          out.add( new Entry( rel, a.size(), a.lastModifiedTime().toInstant() ) );
        } catch ( IOException gone ) {
          // removed while listing
        }
      } );
    }
    out.sort( Comparator.comparing( Entry::path ) );
    return new Listing( out, more[ 0 ] );
  }

  /**
   * Writes {@code content} to {@code name}, at most {@code maxBytes} bytes: over that, it stops, deletes what it wrote
   * and refuses (413). An existing file is replaced only with {@code replace} (else 409); a link or a folder is never
   * replaced. Returns the new file.
   */
  public Entry write( String name, InputStream content, long maxBytes, boolean replace ) throws IOException {
    checkName( name );
    Path parent = parentInside( name, true );
    Path dest = parent.resolve( fileName( name ) );
    boolean existed = existingFile( dest, name );
    if ( existed && !replace ) {
      throw new Refused( 409, "EXISTS", name + " is already there" );
    }
    Path tmp = Files.createTempFile( parent, TEMP_PREFIX, ".part" );
    try {
      long n = 0;
      try ( OutputStream out = Files.newOutputStream( tmp ) ) {
        byte[] buf = new byte[ 64 * 1024 ];
        for ( int r; ( r = content.read( buf ) ) >= 0; ) {
          n += r;
          if ( n > maxBytes ) {
            throw new Refused( 413, "TOO_LARGE", name + " is larger than " + mb( maxBytes ) + ", the most this server "
              + "accepts" );
          }
          out.write( buf, 0, r );
        }
      }
      // a link may have been made since the check: look again just before the move
      Path again = parentInside( name, false );
      if ( !again.equals( parent ) ) {
        throw outside();
      }
      if ( replace ) {
        existingFile( dest, name );
        Files.move( tmp, dest, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING );
      } else {
        try {
          Files.move( tmp, dest );
        } catch ( FileAlreadyExistsException e ) {
          throw new Refused( 409, "EXISTS", name + " is already there" );
        }
      }
      BasicFileAttributes a = Files.readAttributes( dest, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS );
      return new Entry( name, a.size(), a.lastModifiedTime().toInstant() );
    } finally {
      Files.deleteIfExists( tmp );
    }
  }

  /** Deletes the file {@code name}; returns its size. Folders and links are refused. */
  public long delete( String name ) throws IOException {
    checkName( name );
    Path parent;
    try {
      parent = parentInside( name, false );
    } catch ( NoSuchFileException e ) {
      throw notThere( name );
    }
    Path dest = parent.resolve( fileName( name ) );
    if ( !existingFile( dest, name ) ) {
      throw notThere( name );
    }
    long size = Files.size( dest );
    try {
      Files.delete( dest );
    } catch ( NoSuchFileException e ) {
      throw notThere( name );
    } catch ( DirectoryNotEmptyException e ) {
      throw new Refused( 409, "NOT_A_FILE", name + " is not a file" );
    }
    return size;
  }

  /**
   * The real folder {@code name} goes in, made when {@code make}: every part of it, links followed, must stay inside the
   * files folder, checked before making anything and again after.
   */
  private Path parentInside( String name, boolean make ) throws IOException {
    Path wanted = real.resolve( name ).normalize().getParent();
    if ( wanted == null || !wanted.startsWith( real ) ) {
      throw outside();
    }
    Path existing = wanted;
    while ( !Files.exists( existing, LinkOption.NOFOLLOW_LINKS ) ) {
      existing = existing.getParent();
    }
    if ( !existing.toRealPath().startsWith( real ) ) {
      throw outside();
    }
    if ( make ) {
      Files.createDirectories( wanted );
    } else if ( !Files.exists( wanted ) ) {
      throw new NoSuchFileException( "the folder" );
    }
    Path r = wanted.toRealPath();
    if ( !r.startsWith( real ) || !Files.isDirectory( r ) ) {
      throw outside();
    }
    return r;
  }

  /** True when a regular file is at {@code dest}; a link or anything else there is refused. */
  private static boolean existingFile( Path dest, String name ) throws IOException {
    if ( !Files.exists( dest, LinkOption.NOFOLLOW_LINKS ) ) {
      return false;
    }
    BasicFileAttributes a = Files.readAttributes( dest, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS );
    if ( !a.isRegularFile() ) {
      throw new Refused( 409, "NOT_A_FILE", name + " is not a file (a folder or a link)" );
    }
    return true;
  }

  private static String fileName( String name ) {
    return name.substring( name.lastIndexOf( '/' ) + 1 );
  }

  private static String mb( long bytes ) {
    return bytes % ( 1024 * 1024 ) == 0 ? bytes / ( 1024 * 1024 ) + " MB" : bytes + " bytes";
  }

  private static Refused bad( String message ) {
    return new Refused( 400, "BAD_NAME", message );
  }

  private static Refused outside() {
    return new Refused( 400, "OUTSIDE", "the file name leads outside the connection's files folder" );
  }

  private static Refused notThere( String name ) {
    return new Refused( 404, "NOT_FOUND", name + " is not there" );
  }
}
