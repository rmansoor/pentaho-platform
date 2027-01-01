/* SPDX-FileCopyrightText: 2027 CrossWalk Data
 * SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary */

package com.crosswalkdata.helix.brand;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * The brand packs of one tenant on disk (CWBA-1480). Layout, under the brand folder (system/helix-brand or
 * HELIX_BRAND_DIR):
 *
 * <pre>
 *   &lt;tenant&gt;/current.json             {"revision": N}: which revision is published (absent: the Helix default)
 *   &lt;tenant&gt;/revisions/&lt;N&gt;/           brand.json, meta.json and the files; the published one and the 10 before it
 *   &lt;tenant&gt;/draft/                    brand.json, meta.json and the files of the draft
 *   &lt;tenant&gt;/.lock                     held while anything is written
 * </pre>
 *
 * A revision folder is written in full under a temporary name and then renamed, and only after that does current.json
 * (replaced atomically) point at it, so a crash never leaves a half-written published pack. Only pack paths
 * ({@link BrandPack#PATH}) are read; anything else in a folder, and symbolic links, are ignored.
 */
public final class BrandStore {

  /** Earlier revisions kept besides the published one. */
  public static final int KEEP = 10;
  public static final String DEFAULT_TENANT = "default";
  static final Pattern TENANT = Pattern.compile( "^[a-z0-9][a-z0-9-]{0,63}$" );
  private static final Pattern REVISION_DIR = Pattern.compile( "^[0-9]{1,9}$" );
  private static final ObjectMapper JSON = new ObjectMapper();
  private static final Object JVM_LOCK = new Object();

  /** A stored revision: its number, its pack and meta.json (action, by, at, from). */
  public record Revision( int revision, BrandPack pack, JsonNode meta ) {
  }

  /** The draft and its meta.json (savedBy, savedAt, baseRevision). */
  public record Draft( BrandPack pack, JsonNode meta ) {
  }

  /** The published revision changed since the caller looked. */
  public static final class ConflictException extends Exception {
    public final int current;

    public ConflictException( int current ) {
      super( "The published brand is now revision " + current );
      this.current = current;
    }
  }

  private final Path dir;

  public BrandStore( Path brandFolder, String tenant ) {
    if ( !TENANT.matcher( tenant ).matches() ) {
      throw new IllegalArgumentException( "Not a tenant key: " + tenant );
    }
    this.dir = brandFolder.resolve( tenant );
  }

  public Path folder() {
    return dir;
  }

  Path revisionsDir() {
    return dir.resolve( "revisions" );
  }

  Path draftDir() {
    return dir.resolve( "draft" );
  }

  Path pointer() {
    return dir.resolve( "current.json" );
  }

  // ------------------------------------------------------------------ reading

  /** The published revision number; empty when nothing was ever published. Throws when current.json is unreadable. */
  public OptionalInt current() throws IOException {
    Path p = pointer();
    if ( !Files.exists( p, LinkOption.NOFOLLOW_LINKS ) ) {
      return OptionalInt.empty();
    }
    JsonNode n = JSON.readTree( Files.readAllBytes( p ) );
    if ( n == null || !n.path( "revision" ).canConvertToInt() || n.path( "revision" ).asInt() < 1 ) {
      throw new IOException( "current.json holds no revision" );
    }
    return OptionalInt.of( n.path( "revision" ).asInt() );
  }

  /** A kept revision, or empty when it isn't kept. Throws when it is there but can't be read. */
  public Optional<Revision> revision( int n ) throws IOException {
    Path d = revisionsDir().resolve( String.valueOf( n ) );
    if ( n < 1 || !Files.isDirectory( d, LinkOption.NOFOLLOW_LINKS ) ) {
      return Optional.empty();
    }
    return Optional.of( new Revision( n, readPack( d ), readMeta( d ) ) );
  }

  /** The kept revision numbers, newest first. */
  public List<Integer> revisions() throws IOException {
    List<Integer> out = new ArrayList<>();
    if ( !Files.isDirectory( revisionsDir() ) ) {
      return out;
    }
    try ( DirectoryStream<Path> s = Files.newDirectoryStream( revisionsDir() ) ) {
      for ( Path p : s ) {
        String name = p.getFileName().toString();
        if ( REVISION_DIR.matcher( name ).matches() && Files.isDirectory( p, LinkOption.NOFOLLOW_LINKS ) ) {
          out.add( Integer.parseInt( name ) );
        }
      }
    }
    out.sort( Comparator.reverseOrder() );
    return out;
  }

  /** The kept revisions' meta.json, newest first, with "revision" added. */
  public List<JsonNode> revisionMetas() throws IOException {
    List<JsonNode> out = new ArrayList<>();
    for ( int n : revisions() ) {
      ObjectNode m = readMeta( revisionsDir().resolve( String.valueOf( n ) ) ).deepCopy();
      m.put( "revision", n );
      out.add( m );
    }
    return out;
  }

  public Optional<Draft> draft() throws IOException {
    Path d = draftDir();
    if ( !Files.isRegularFile( d.resolve( "brand.json" ), LinkOption.NOFOLLOW_LINKS ) ) {
      return Optional.empty();
    }
    return Optional.of( new Draft( readPack( d ), readMeta( d ) ) );
  }

  static BrandPack readPack( Path d ) throws IOException {
    JsonNode brand = JSON.readTree( Files.readAllBytes( d.resolve( "brand.json" ) ) );
    if ( brand == null || !brand.isObject() ) {
      throw new IOException( "brand.json is not a JSON object" );
    }
    Map<String, byte[]> files = new TreeMap<>();
    for ( String folder : List.of( "logos", "signin", "fonts", "client" ) ) {
      Path f = d.resolve( folder );
      if ( !Files.isDirectory( f, LinkOption.NOFOLLOW_LINKS ) ) {
        continue;
      }
      try ( DirectoryStream<Path> s = Files.newDirectoryStream( f ) ) {
        for ( Path p : s ) {
          String path = folder + "/" + p.getFileName();
          if ( BrandPack.PATH.matcher( path ).matches() && Files.isRegularFile( p, LinkOption.NOFOLLOW_LINKS ) ) {
            files.put( path, Files.readAllBytes( p ) );
          }
        }
      }
    }
    return new BrandPack( brand, files );
  }

  private static JsonNode readMeta( Path d ) throws IOException {
    Path m = d.resolve( "meta.json" );
    if ( !Files.isRegularFile( m, LinkOption.NOFOLLOW_LINKS ) ) {
      return JSON.createObjectNode();
    }
    JsonNode n = JSON.readTree( Files.readAllBytes( m ) );
    return n != null && n.isObject() ? n : JSON.createObjectNode();
  }

  // ------------------------------------------------------------------ writing

  /**
   * Stores {@code pack} as the next revision and publishes it. {@code expected}, when given, must be the published
   * revision (0 for the Helix default). Keeps the published one and the {@value #KEEP} before it.
   *
   * @return the new revision number
   */
  public int commit( BrandPack pack, String action, String user, Integer from, Integer expected, Instant at )
    throws IOException, ConflictException {
    try {
      return commitLocked( pack, action, user, from, expected, at );
    } catch ( ConflictWrapper w ) {
      throw (ConflictException) w.getCause();
    }
  }

  private int commitLocked( BrandPack pack, String action, String user, Integer from, Integer expected, Instant at )
    throws IOException {
    return locked( () -> {
      int cur;
      try {
        cur = current().orElse( 0 );
      } catch ( IOException e ) {
        cur = 0;   // an unreadable pointer serves the Helix default (revision 0); publishing repairs it
      }
      if ( expected != null && expected != cur ) {
        throw new ConflictException( cur );
      }
      int next = Math.max( cur, revisions().stream().mapToInt( Integer::intValue ).max().orElse( 0 ) ) + 1;
      ObjectNode brand = pack.brand();
      brand.put( "revision", next );
      ObjectNode meta = JSON.createObjectNode();
      meta.put( "action", action );
      meta.put( "by", user );
      meta.put( "at", at.toString() );
      if ( from != null ) {
        meta.put( "from", from );
      }
      Files.createDirectories( revisionsDir() );
      Path tmp = dir.resolve( ".tmp-" + UUID.randomUUID() );
      writePack( tmp, pack.withBrand( brand ), meta );
      move( tmp, revisionsDir().resolve( String.valueOf( next ) ) );
      writeAtomically( pointer(), JSON.writeValueAsBytes( JSON.createObjectNode().put( "revision", next ) ) );
      prune( next );
      return next;
    } );
  }

  /** Replaces the draft's brand.json (revision removed). Creates the draft, with the published files, when none. */
  public void saveDraft( JsonNode brand, BrandPack base, int baseRevision, String user, Instant at ) throws IOException {
    locked( () -> {
      ObjectNode b = brand.deepCopy();
      b.remove( "revision" );
      ensureDraft( base, baseRevision, user, at );
      writeAtomically( draftDir().resolve( "brand.json" ), JSON.writerWithDefaultPrettyPrinter().writeValueAsBytes( b ) );
      touchDraft( user, at );
      return null;
    } );
  }

  /** Stores (bytes) or removes (null) one file of the draft; creates the draft from {@code base} when none. */
  public void draftFile( String path, byte[] bytes, BrandPack base, int baseRevision, String user, Instant at )
    throws IOException {
    if ( !BrandPack.PATH.matcher( path ).matches() ) {
      throw new IllegalArgumentException( "Not a pack path: " + path );
    }
    locked( () -> {
      ensureDraft( base, baseRevision, user, at );
      Path target = draftDir().resolve( path );
      if ( bytes == null ) {
        Files.deleteIfExists( target );
      } else {
        Files.createDirectories( target.getParent() );
        writeAtomically( target, bytes );
      }
      touchDraft( user, at );
      return null;
    } );
  }

  /** Replaces the whole draft (import). */
  public void replaceDraft( BrandPack pack, int baseRevision, String user, Instant at ) throws IOException {
    locked( () -> {
      Path tmp = dir.resolve( ".tmp-" + UUID.randomUUID() );
      ObjectNode b = pack.brand();
      b.remove( "revision" );
      writePack( tmp, pack.withBrand( b ), draftMeta( baseRevision, user, at ) );
      deleteTree( draftDir() );
      move( tmp, draftDir() );
      return null;
    } );
  }

  public void discardDraft() throws IOException {
    locked( () -> {
      deleteTree( draftDir() );
      return null;
    } );
  }

  private void ensureDraft( BrandPack base, int baseRevision, String user, Instant at ) throws IOException {
    if ( Files.isRegularFile( draftDir().resolve( "brand.json" ), LinkOption.NOFOLLOW_LINKS ) ) {
      return;
    }
    Path tmp = dir.resolve( ".tmp-" + UUID.randomUUID() );
    ObjectNode b = base.brand();
    b.remove( "revision" );
    writePack( tmp, base.withBrand( b ), draftMeta( baseRevision, user, at ) );
    deleteTree( draftDir() );
    move( tmp, draftDir() );
  }

  private ObjectNode draftMeta( int baseRevision, String user, Instant at ) {
    ObjectNode meta = JSON.createObjectNode();
    meta.put( "baseRevision", baseRevision );
    meta.put( "savedBy", user );
    meta.put( "savedAt", at.toString() );
    return meta;
  }

  private void touchDraft( String user, Instant at ) throws IOException {
    ObjectNode meta = readMeta( draftDir() ).deepCopy();
    meta.put( "savedBy", user );
    meta.put( "savedAt", at.toString() );
    writeAtomically( draftDir().resolve( "meta.json" ), JSON.writeValueAsBytes( meta ) );
  }

  private static void writePack( Path d, BrandPack pack, JsonNode meta ) throws IOException {
    Files.createDirectories( d );
    Files.write( d.resolve( "brand.json" ), JSON.writerWithDefaultPrettyPrinter().writeValueAsBytes( pack.brand() ) );
    Files.write( d.resolve( "meta.json" ), JSON.writeValueAsBytes( meta ) );
    for ( Map.Entry<String, byte[]> e : pack.files().entrySet() ) {
      Path f = d.resolve( e.getKey() );
      Files.createDirectories( f.getParent() );
      Files.write( f, e.getValue() );
    }
  }

  private void prune( int newest ) throws IOException {
    for ( int n : revisions() ) {
      if ( n < newest - KEEP ) {
        deleteTree( revisionsDir().resolve( String.valueOf( n ) ) );
      }
    }
    // leftovers of a write that crashed
    try ( DirectoryStream<Path> s = Files.newDirectoryStream( dir, ".tmp-*" ) ) {
      for ( Path p : s ) {
        deleteTree( p );
      }
    }
  }

  static void writeAtomically( Path target, byte[] bytes ) throws IOException {
    Path tmp = target.resolveSibling( "." + target.getFileName() + "." + UUID.randomUUID() + ".tmp" );
    Files.write( tmp, bytes, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE );
    try {
      Files.move( tmp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING );
    } catch ( AtomicMoveNotSupportedException e ) {
      Files.move( tmp, target, StandardCopyOption.REPLACE_EXISTING );
    }
  }

  private static void move( Path from, Path to ) throws IOException {
    try {
      Files.move( from, to, StandardCopyOption.ATOMIC_MOVE );
    } catch ( AtomicMoveNotSupportedException e ) {
      Files.move( from, to );
    }
  }

  static void deleteTree( Path p ) throws IOException {
    if ( !Files.exists( p, LinkOption.NOFOLLOW_LINKS ) ) {
      return;
    }
    if ( Files.isSymbolicLink( p ) || !Files.isDirectory( p, LinkOption.NOFOLLOW_LINKS ) ) {
      Files.delete( p );
      return;
    }
    try ( Stream<Path> walk = Files.walk( p ) ) {
      for ( Path x : (Iterable<Path>) walk.sorted( Comparator.reverseOrder() )::iterator ) {
        Files.delete( x );
      }
    }
  }

  /** Runs {@code work} holding this JVM's lock and the tenant folder's file lock (other server nodes). */
  private <T> T locked( Callable<T> work ) throws IOException {
    synchronized ( JVM_LOCK ) {
      Files.createDirectories( dir );
      try ( FileChannel ch = FileChannel.open( dir.resolve( ".lock" ), StandardOpenOption.CREATE,
        StandardOpenOption.WRITE ); FileLock ignored = ch.lock() ) {
        return work.call();
      } catch ( IOException | RuntimeException e ) {
        throw e;
      } catch ( ConflictException e ) {
        throw new ConflictWrapper( e );
      } catch ( Exception e ) {
        throw new UncheckedIOException( new IOException( e ) );
      }
    }
  }

  /** Carries a {@link ConflictException} through {@link #locked}. */
  static final class ConflictWrapper extends RuntimeException {
    ConflictWrapper( ConflictException e ) {
      super( e );
    }
  }
}
