/* Copyright (c) 2026 CrossWalk Data. All rights reserved. */

package com.crosswalkdata.helix.samples;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.transform.OutputKeys;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

/**
 * The samples packages' importer (CWBA-1119; design: Confluence 7799913, sections 4, 6 and 7). Runs once at every
 * start, after the plugins' default content, as the system.
 *
 * <p>A samples package is a plugin the Plugin Manager installed (so its signature was checked, or the server's own
 * {@code allow-unsigned} let it in) whose folder holds {@code samples/samples.json} (see
 * {@code assemblies/pentaho-samples}). For each one that is not disabled, the files are first checked against the
 * checksums the manager wrote at install, then each piece the package has never written is handled once:</p>
 *
 * <ul>
 *   <li>nothing at the target: it is imported (never over anything: the import doesn't overwrite);</li>
 *   <li>the target holds the package's version, or one of its earlier versions: it is adopted, as if imported;</li>
 *   <li>the target holds something else: the user's version is kept, and recorded as such ({@code kept}).</li>
 * </ul>
 *
 * <p>Every piece imported is read back; one that isn't in the repository afterwards is not recorded, and the package is
 * tried again at the next start. A package that fails at {@value #MAX_FAILED_STARTS} starts in a row (same version) is
 * not tried again, and its record and the log say so; a new version starts again. A failure never stops the other
 * packages or the start. What was done is in {@code /etc/samples/<id>.json} (administrators only) and in the audit log
 * {@value SamplesAudit#LOGGER}. A piece the record has is never touched again here: a deleted sample stays deleted, an
 * edited one stays edited (upgrade and removal are CWBA-1121).</p>
 */
public final class SamplePackages {

  /** A package that fails at this many starts in a row is not tried again until a new version is installed. */
  public static final int MAX_FAILED_STARTS = 3;
  static final int RECORD_FORMAT = 1;
  static final int SAMPLES_FORMAT = 1;
  /** Files the repository keeps as nodes, not bytes: their state is their version, not a hash. */
  static final Set<String> NODE_FILES = Set.of( "ktr", "kjb" );
  private static final Pattern ID = Pattern.compile( "[a-z0-9][a-z0-9._-]{0,63}" );
  private static final Pattern ZIP_NAME = Pattern.compile( "[a-z0-9][a-z0-9_-]{0,63}\\.zip" );
  private static final ObjectMapper JSON = new ObjectMapper().enable( SerializationFeature.INDENT_OUTPUT )
    .enable( SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS );
  private static final Logger log = LoggerFactory.getLogger( SamplePackages.class );

  /** A samples package the Plugin Manager installed: its id, version and folder ({@code system/<id>}). */
  public record Installed( String id, String version, Path folder ) {
  }

  /** What the importer needs from the server; {@code PlatformSamplesEnvironment} is the real one. */
  public interface Environment {

    /** The installed, enabled samples packages (manager records, a {@code samples/samples.json}, no skip marker). */
    List<Installed> installed() throws IOException;

    /** The checksums the Plugin Manager wrote at install, by path relative to the plugin folder; empty when none. */
    Optional<Map<String, String>> installedChecksums( Path folder ) throws IOException;

    /**
     * The state of a repository file: {@code sha256:<hex>} of its bytes, or for a file kept as nodes
     * ({@link #NODE_FILES}) {@code node:<version id>:<last modified ms>}; empty when there is none.
     */
    Optional<String> fileState( String path ) throws IOException;

    /** {@code sha256:<hex>} of a metadata model's stored XMI; empty when there is none. */
    Optional<String> domainState( String domainId ) throws IOException;

    /** {@code sha256:<hex>} of a Mondrian catalog's stored schema; empty when there is none. */
    Optional<String> catalogState( String catalog ) throws IOException;

    /**
     * {@code sha256:<hex>} of a connection's identifying fields ({@link #connectionFields}), never its password or
     * port; empty when there is none.
     */
    Optional<String> connectionState( String name ) throws IOException;

    /** True when the repository has a folder at that path. */
    boolean folderExists( String path ) throws IOException;

    /**
     * The content types the server serves (file extensions, lower case): those of the plugins' content types,
     * registered from each plugin's {@code plugin.xml} (CWBA-1120).
     */
    Set<String> servedTypes() throws IOException;

    /**
     * The repository paths that schedules run (each schedule's input file); empty when the scheduler can't be asked.
     * An unchanged sample a schedule runs is never removed: the schedule would break.
     */
    Optional<Set<String>> scheduledFiles() throws IOException;

    /** Removes a repository file for good (an unchanged sample whose engine is gone). */
    void deleteFile( String path ) throws IOException;

    /** Removes a repository folder for good when it is there and empty; true when it removed it. */
    boolean deleteFolderIfEmpty( String path ) throws IOException;

    /** The record {@code /etc/samples/<id>.json}; empty when there is none. */
    Optional<String> readRecord( String id ) throws IOException;

    void writeRecord( String id, String json ) throws IOException;

    /** Imports a repository export zip; never overwrites what is there. */
    void importZip( String name, byte[] zip ) throws Exception;

    default Instant now() {
      return Instant.now();
    }
  }

  /** Something wrong with one package: logged, counted, and the package is tried again at the next start. */
  static final class Failure extends Exception {
    private static final long serialVersionUID = 1L;

    Failure( String message ) {
      super( message );
    }

    Failure( String message, Throwable cause ) {
      super( message, cause );
    }
  }

  private SamplePackages() {
  }

  /**
   * Handles every installed samples package. Never throws: a failure is logged, recorded and counted.
   *
   * @return one line per package, for the log
   */
  public static List<String> run( Environment env ) {
    List<String> lines = new ArrayList<>();
    List<Installed> packages;
    try {
      packages = env.installed();
    } catch ( IOException | RuntimeException e ) {
      log.error( "Samples packages: can't list the installed packages: {}", e.toString() );
      return lines;
    }
    for ( Installed p : packages ) {
      try {
        lines.add( handle( env, p ) );
      } catch ( RuntimeException | LinkageError e ) {
        // a bug, not a failure of the package: never stop the others or the start
        log.error( "Samples package {}: {}", p.id(), e.toString(), e );
        lines.add( p.id() + ": " + e );
      }
    }
    return lines;
  }

  static String handle( Environment env, Installed p ) {
    ObjectNode record = readRecord( env, p.id() );
    boolean sameVersion = p.version().equals( record.path( "version" ).asText( null ) );
    int failed = sameVersion ? record.path( "failedStarts" ).asInt( 0 ) : 0;
    if ( failed >= MAX_FAILED_STARTS ) {
      String why = record.path( "lastFailure" ).asText( "" );
      log.warn( "Samples package {} {}: not tried again, it failed at {} starts in a row ({}). Install another version "
        + "of the package to try again.", p.id(), p.version(), failed, why );
      return p.id() + ": stopped after " + failed + " failed starts";
    }
    record.put( "formatVersion", RECORD_FORMAT );
    record.put( "id", p.id() );
    record.put( "version", p.version() );
    ObjectNode pieces = record.has( "pieces" ) && record.get( "pieces" ).isObject() ? (ObjectNode) record.get( "pieces" )
      : record.putObject( "pieces" );
    Counts counts = new Counts();
    try {
      importNew( env, p, record, pieces, counts );
      record.put( "failedStarts", 0 );
      record.remove( "lastFailure" );
      record.remove( "stopped" );
      record.put( "lastStart", env.now().toString() );
      writeRecord( env, p.id(), record );
      String line = p.id() + " " + p.version() + ": " + counts;
      if ( counts.changed() ) {
        SamplesAudit.line( "import", p.id(), p.version(), counts.toString() );
        log.info( "Samples package {}", line );
      }
      return line;
    } catch ( Failure | IOException | RuntimeException e ) {
      int now = failed + 1;
      record.put( "failedStarts", now );
      record.put( "lastFailure", String.valueOf( e.getMessage() ) );
      record.put( "lastStart", env.now().toString() );
      if ( now >= MAX_FAILED_STARTS ) {
        record.put( "stopped", true );
      }
      try {
        writeRecord( env, p.id(), record );          // with what was imported before the failure
      } catch ( IOException | RuntimeException w ) {
        log.error( "Samples package {}: can't write its record: {}", p.id(), w.toString() );
      }
      String what = now >= MAX_FAILED_STARTS ? "stopped" : "failed";
      SamplesAudit.line( what, p.id(), p.version(), "start=" + now + " " + counts + " reason=" + e.getMessage() );
      log.error( "Samples package {} {}: {} (failed start {} of {}{}): {}", p.id(), p.version(),
        now >= MAX_FAILED_STARTS ? "stopped" : "will be tried again at the next start", now, MAX_FAILED_STARTS,
        now >= MAX_FAILED_STARTS ? "; not tried again until another version is installed" : "", e.getMessage() );
      return p.id() + ": " + what + " (" + e.getMessage() + ")";
    }
  }

  /** What one start did with a package. */
  static final class Counts {
    int imported;
    int adopted;
    int kept;
    int removed;

    boolean changed() {
      return imported + adopted + kept + removed > 0;
    }

    @Override
    public String toString() {
      return "imported=" + imported + " adopted=" + adopted + " kept=" + kept + ( removed > 0 ? " removed=" + removed : "" );
    }
  }

  // ------------------------------------------------------------------------------------------------ one package

  /** One piece of samples.json. */
  record Piece( String group, String kind, String name, String sha256, String dataSource ) {

    /** The piece's key in the record. */
    String key() {
      return kind + ":" + name;
    }
  }

  static void importNew( Environment env, Installed p, ObjectNode record, ObjectNode pieces, Counts counts )
    throws Failure, IOException {
    Path samples = p.folder().resolve( "samples" );
    byte[] indexBytes = readPlain( samples.resolve( "samples.json" ) );
    Map<String, String> sums = env.installedChecksums( p.folder() ).orElseThrow( () -> new Failure(
      "the Plugin Manager's checksums of the package are missing" ) );
    check( sums, "samples/samples.json", indexBytes );
    JsonNode index = parse( indexBytes );
    if ( index.path( "formatVersion" ).asInt( -1 ) != SAMPLES_FORMAT ) {
      throw new Failure( "samples.json has format " + index.path( "formatVersion" ) + ", this server reads " + SAMPLES_FORMAT );
    }
    if ( !p.id().equals( index.path( "id" ).asText() ) ) {
      throw new Failure( "samples.json is for " + index.path( "id" ).asText() + ", not " + p.id() );
    }
    String folder = index.path( "folder" ).asText( "" );
    if ( !folder.startsWith( "/public/" ) || folder.contains( ".." ) || folder.contains( "\\" ) || folder.endsWith( "/" ) ) {
      throw new Failure( "samples.json names the folder '" + folder + "', which isn't a folder under /public" );
    }
    Map<String, List<String>> earlier = new TreeMap<>();
    index.path( "earlierVersions" ).fields().forEachRemaining( e -> {
      List<String> l = new ArrayList<>();
      e.getValue().forEach( h -> l.add( h.asText() ) );
      earlier.put( e.getKey(), l );
    } );
    Map<String, List<Piece>> byGroup = new LinkedHashMap<>();
    Map<String, String> zips = new LinkedHashMap<>();
    Map<String, List<String>> needs = new LinkedHashMap<>();
    for ( JsonNode g : index.path( "groups" ) ) {
      String zip = g.path( "zip" ).asText();
      if ( !ZIP_NAME.matcher( zip ).matches() ) {
        throw new Failure( "samples.json names the zip '" + zip + "'" );
      }
      zips.put( g.path( "id" ).asText(), zip );
      byGroup.put( g.path( "id" ).asText(), new ArrayList<>() );
      List<String> types = new ArrayList<>();
      g.path( "needs" ).forEach( t -> types.add( t.asText().toLowerCase( java.util.Locale.ROOT ) ) );
      needs.put( g.path( "id" ).asText(), types );
    }
    for ( JsonNode n : index.path( "pieces" ) ) {
      String kind = n.path( "kind" ).asText();
      String name = kind.equals( "file" ) ? n.path( "path" ).asText() : n.path( "id" ).asText();
      if ( kind.equals( "file" ) && !name.startsWith( folder + "/" ) ) {
        throw new Failure( "the piece " + name + " is outside the package's folder " + folder );
      }
      Piece piece = new Piece( n.path( "group" ).asText(), kind, name, n.path( "sha256" ).asText( "" ),
        n.path( "dataSource" ).asText( "" ) );
      List<Piece> list = byGroup.get( piece.group() );
      if ( list == null ) {
        throw new Failure( "the piece " + piece.key() + " is in the group " + piece.group() + ", which samples.json hasn't" );
      }
      list.add( piece );
    }
    // a connection has no checksum in samples.json: the package's own is its group's data source, by its fields
    for ( Map.Entry<String, List<Piece>> group : byGroup.entrySet() ) {
      List<Piece> list = group.getValue();
      for ( int i = 0; i < list.size(); i++ ) {
        Piece piece = list.get( i );
        if ( piece.kind().equals( "connection" ) && piece.sha256().isEmpty() ) {
          String zip = zips.get( group.getKey() );
          byte[] zipBytes = readPlain( samples.resolve( zip ) );
          check( sums, "samples/" + zip, zipBytes );
          list.set( i, new Piece( piece.group(), piece.kind(), piece.name(), packageConnection( zipBytes, piece.name() ),
            piece.dataSource() ) );
        }
      }
    }

    // CWBA-1120: a group is wanted when the server serves every content type it needs (shared needs none). One that
    // isn't waits: it is imported at the first start after its engine arrives, as nothing of it is in the record
    Set<String> served = new HashSet<>();
    for ( String t : env.servedTypes() ) {
      served.add( t.toLowerCase( java.util.Locale.ROOT ) );
    }
    ObjectNode waiting = JSON.createObjectNode();
    for ( Map.Entry<String, List<String>> n : needs.entrySet() ) {
      List<String> missing = n.getValue().stream().filter( t -> !served.contains( t ) ).sorted().toList();
      if ( !missing.isEmpty() ) {
        missing.forEach( waiting.putArray( n.getKey() )::add );
      }
    }
    if ( !waiting.equals( record.path( "waiting" ) ) && !( waiting.isEmpty() && record.path( "waiting" ).isMissingNode() ) ) {
      if ( waiting.isEmpty() ) {
        log.info( "Samples package {} {}: every group's engine is there", p.id(), p.version() );
      } else {
        log.info( "Samples package {} {}: waiting for the content types {} (by group)", p.id(), p.version(), waiting );
      }
    }
    if ( waiting.isEmpty() ) {
      record.remove( "waiting" );
    } else {
      record.set( "waiting", waiting );
    }

    // shared first (the folder, the data source, models and catalogs), then the others, in the index's order
    for ( Map.Entry<String, List<Piece>> group : byGroup.entrySet() ) {
      if ( waiting.has( group.getKey() ) ) {
        removeWithoutEngine( env, p, folder, group.getValue(), pieces, counts );
        continue;
      }
      List<Piece> toImport = new ArrayList<>();
      for ( Piece piece : group.getValue() ) {
        if ( pieces.has( piece.key() ) ) {
          continue;                                    // handled at an earlier start: never touched again here
        }
        Optional<String> now = state( env, piece );
        if ( now.isEmpty() ) {
          toImport.add( piece );
        } else if ( ours( piece, now.get(), earlier ) ) {
          pieces.set( piece.key(), entry( piece, "owned", now.get(), "adopted" ) );
          counts.adopted++;
        } else {
          pieces.set( piece.key(), entry( piece, "kept", now.get(), "kept user version" ) );
          counts.kept++;
          SamplesAudit.line( "kept", p.id(), p.version(), piece.key() + " (kept user version)" );
        }
      }
      if ( toImport.isEmpty() ) {
        continue;
      }
      String zip = zips.get( group.getKey() );
      byte[] zipBytes = readPlain( samples.resolve( zip ) );
      check( sums, "samples/" + zip, zipBytes );
      byte[] filtered = filter( zipBytes, toImport, env::folderExists );
      try {
        env.importZip( p.id() + "-" + zip, filtered );
      } catch ( Exception e ) {
        throw new Failure( group.getKey() + ": the import failed: " + e.getMessage(), e );
      }
      // the importer logs and goes on when one piece fails: what isn't there now wasn't imported
      List<String> missing = new ArrayList<>();
      for ( Piece piece : toImport ) {
        Optional<String> now = state( env, piece );
        if ( now.isPresent() ) {
          pieces.set( piece.key(), entry( piece, "owned", now.get(), "imported" ) );
          counts.imported++;
        } else {
          missing.add( piece.key() );
        }
      }
      if ( !missing.isEmpty() ) {
        throw new Failure( group.getKey() + ": not in the repository after the import: " + String.join( ", ", missing ) );
      }
    }
  }

  /**
   * A group whose engine is gone (CWBA-1120, with CWBA-1121's rules): each of its files the importer wrote is removed
   * when it is unchanged (its state is what the record stored) and dropped from the record, so it comes back with
   * the engine. One a user changed is kept ("kept user version"); one a user deleted stays deleted. Then the group's
   * folders inside the package's folder go, when empty.
   */
  static void removeWithoutEngine( Environment env, Installed p, String packageFolder, List<Piece> group,
                                   ObjectNode pieces, Counts counts ) throws IOException {
    Set<String> folders = new java.util.TreeSet<>( java.util.Comparator.reverseOrder() );   // deepest first
    Optional<Set<String>> scheduled = null;           // asked once, when there is something to remove
    for ( Piece piece : group ) {
      JsonNode entry = pieces.path( piece.key() );
      if ( !piece.kind().equals( "file" ) || !"owned".equals( entry.path( "state" ).asText() ) ) {
        continue;                                      // never written, or kept: nothing to do
      }
      Optional<String> now = env.fileState( piece.name() );
      if ( now.isEmpty() ) {
        continue;                                      // deleted by a user: stays deleted, and stays in the record
      }
      if ( now.get().equals( entry.path( "stored" ).asText() ) ) {
        if ( scheduled == null ) {
          scheduled = env.scheduledFiles();
        }
        if ( scheduled.isEmpty() ) {
          // nothing is removed without knowing: the record stays as it is, and the next start asks again
          log.warn( "Samples package {} {}: {} isn't removed, as the schedules can't be checked", p.id(), p.version(),
            piece.name() );
          continue;
        }
        if ( scheduled.get().contains( piece.name() ) ) {
          pieces.set( piece.key(), entry( piece, "kept", now.get(), "kept: scheduled" ) );
          counts.kept++;
          SamplesAudit.line( "kept", p.id(), p.version(), piece.key() + " (kept: scheduled; its engine is gone)" );
          continue;
        }
        env.deleteFile( piece.name() );
        pieces.remove( piece.key() );
        counts.removed++;
        SamplesAudit.line( "removed", p.id(), p.version(), piece.key() + " (its engine is gone)" );
        for ( String f = parent( piece.name() ); f.startsWith( packageFolder + "/" ); f = parent( f ) ) {
          folders.add( f );
        }
      } else {
        pieces.set( piece.key(), entry( piece, "kept", now.get(), "kept user version" ) );
        counts.kept++;
        SamplesAudit.line( "kept", p.id(), p.version(), piece.key() + " (kept user version; its engine is gone)" );
      }
    }
    for ( String f : folders ) {
      env.deleteFolderIfEmpty( f );
    }
  }

  private static String parent( String path ) {
    int slash = path.lastIndexOf( '/' );
    return slash <= 0 ? "" : path.substring( 0, slash );
  }

  /** True when what is there is the package's version or one of its earlier ones (bytes only: never a node file). */
  static boolean ours( Piece piece, String state, Map<String, List<String>> earlier ) {
    if ( !state.startsWith( "sha256:" ) ) {
      return false;
    }
    String sha = state.substring( "sha256:".length() );
    if ( sha.equals( piece.sha256() ) ) {
      return true;
    }
    return piece.kind().equals( "file" ) && earlier.getOrDefault( piece.name(), List.of() ).contains( sha );
  }

  static Optional<String> state( Environment env, Piece piece ) throws IOException, Failure {
    switch ( piece.kind() ) {
      case "file":
        return env.fileState( piece.name() );
      case "domain":
        return env.domainState( piece.name() );
      case "catalog":
        return env.catalogState( piece.name() );
      case "connection":
        return env.connectionState( piece.name() );
      default:
        throw new Failure( "samples.json has a piece of kind '" + piece.kind() + "', which this server doesn't know" );
    }
  }

  static ObjectNode entry( Piece piece, String state, String stored, String how ) {
    ObjectNode e = JSON.createObjectNode();
    e.put( "group", piece.group() );
    e.put( "state", state );
    e.put( "stored", stored );
    e.put( "how", how );
    if ( !piece.sha256().isEmpty() ) {
      e.put( "packageSha256", piece.sha256() );
    }
    return e;
  }

  // ------------------------------------------------------------------------------------------------ the zip

  /** Whether a repository folder exists, for {@link #filter}. */
  @FunctionalInterface
  interface FolderCheck {
    boolean exists( String path ) throws IOException;
  }

  /**
   * The group's zip with only the pieces to import: their manifest entries and files, the group's folders that aren't
   * there yet (entries and directory entries), and the information element. The data source, models and catalogs not
   * to import are left out of the manifest, so the import doesn't touch them. A folder that is there is left out too:
   * the importer never overwrites, and would only log that it exists.
   */
  static byte[] filter( byte[] zip, List<Piece> toImport ) throws Failure, IOException {
    return filter( zip, toImport, path -> false );
  }

  static byte[] filter( byte[] zip, List<Piece> toImport, FolderCheck folders ) throws Failure, IOException {
    Map<String, byte[]> entries = new LinkedHashMap<>();
    try ( ZipInputStream in = new ZipInputStream( new ByteArrayInputStream( zip ), StandardCharsets.UTF_8 ) ) {
      for ( ZipEntry e; ( e = in.getNextEntry() ) != null; ) {
        if ( entries.put( e.getName(), in.readAllBytes() ) != null ) {
          throw new Failure( "a group zip has " + e.getName() + " twice" );
        }
      }
    }
    byte[] manifestBytes = entries.get( "exportManifest.xml" );
    if ( manifestBytes == null ) {
      throw new Failure( "a group zip has no exportManifest.xml" );
    }
    Set<String> files = new HashSet<>();
    Set<String> domains = new HashSet<>();
    Set<String> catalogs = new HashSet<>();
    Set<String> connections = new HashSet<>();
    for ( Piece p : toImport ) {
      switch ( p.kind() ) {
        case "file" -> files.add( p.name().substring( 1 ) );
        case "domain" -> domains.add( p.name() );
        case "catalog" -> catalogs.add( p.name() );
        case "connection" -> connections.add( p.name() );
        default -> throw new Failure( "unknown piece kind " + p.kind() );
      }
    }
    Document manifest = parseXml( manifestBytes );
    Element root = manifest.getDocumentElement();
    Set<String> keepFiles = new HashSet<>();
    List<Node> drop = new ArrayList<>();
    for ( Node n = root.getFirstChild(); n != null; n = n.getNextSibling() ) {
      if ( !( n instanceof Element ) ) {
        continue;
      }
      Element e = (Element) n;
      switch ( e.getTagName() ) {
        case "ExportManifestInformation":
          break;
        case "ExportManifestEntity": {
          String path = e.getAttribute( "path" );
          if ( isFolder( e ) ) {
            if ( folders.exists( "/" + path ) ) {
              drop.add( e );
            } else {
              keepFiles.add( path + "/" );
            }
          } else if ( files.contains( path ) ) {
            keepFiles.add( path );
          } else {
            drop.add( e );
          }
          break;
        }
        case "ExportManifestMetadata":
          if ( domains.contains( e.getAttribute( "domainId" ) ) ) {
            keepFiles.add( e.getAttribute( "file" ) );
          } else {
            drop.add( e );
          }
          break;
        case "ExportManifestMondrian":
          if ( catalogs.contains( text( e, "catalogName" ) ) ) {
            keepFiles.add( e.getAttribute( "file" ) );
          } else {
            drop.add( e );
          }
          break;
        case "ExportManifestDatasource":
          if ( !connections.contains( text( e, "name" ) ) ) {
            drop.add( e );
          }
          break;
        default:
          drop.add( e );                               // nothing else is taken from a samples package
      }
    }
    for ( Node n : drop ) {
      root.removeChild( n );
    }
    for ( String f : files ) {
      if ( !entries.containsKey( f ) ) {
        throw new Failure( "the group zip has no " + f );
      }
    }
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    try ( ZipOutputStream z = new ZipOutputStream( out, StandardCharsets.UTF_8 ) ) {
      z.putNextEntry( new ZipEntry( "exportManifest.xml" ) );
      z.write( serialize( manifest ) );
      z.closeEntry();
      for ( Map.Entry<String, byte[]> e : entries.entrySet() ) {
        if ( keepFiles.contains( e.getKey() ) ) {
          z.putNextEntry( new ZipEntry( e.getKey() ) );
          z.write( e.getValue() );
          z.closeEntry();
        }
      }
    }
    return out.toByteArray();
  }

  private static boolean isFolder( Element entity ) {
    var md = entity.getElementsByTagName( "EntityMetaData" );
    return md.getLength() > 0 && "true".equals( ( (Element) md.item( 0 ) ).getAttribute( "isFolder" ) );
  }

  private static String text( Element e, String child ) {
    for ( Node n = e.getFirstChild(); n != null; n = n.getNextSibling() ) {
      if ( n instanceof Element && localName( (Element) n ).equals( child ) ) {
        return n.getTextContent().trim();
      }
    }
    return "";
  }

  private static Element childElement( Element e, String child ) {
    for ( Node n = e.getFirstChild(); n != null; n = n.getNextSibling() ) {
      if ( n instanceof Element && localName( (Element) n ).equals( child ) ) {
        return (Element) n;
      }
    }
    return null;
  }

  private static String localName( Element e ) {
    String tag = e.getTagName();
    return tag.substring( tag.indexOf( ':' ) + 1 );
  }

  /**
   * What identifies a connection, the same on the package's side and the server's: its type, host, database, user and
   * access, as {@code sha256:<hex>}. Never the password; never the port, which the server moves to its own HSQLDB port
   * for the bundled databases.
   */
  public static String connectionFields( String type, String host, String database, String user, String access ) {
    String joined = String.join( "\n", lower( type ), lower( host ), nz( database ), nz( user ), lower( access ) );
    return "sha256:" + sha256( joined.getBytes( StandardCharsets.UTF_8 ) );
  }

  private static String nz( String s ) {
    return s == null ? "" : s.trim();
  }

  private static String lower( String s ) {
    return nz( s ).toLowerCase( java.util.Locale.ROOT );
  }

  /** The package's own connection {@code name}: from its group zip's manifest, as {@link #connectionFields}. */
  static String packageConnection( byte[] zip, String name ) throws Failure, IOException {
    byte[] manifest = null;
    try ( ZipInputStream in = new ZipInputStream( new ByteArrayInputStream( zip ), StandardCharsets.UTF_8 ) ) {
      for ( ZipEntry e; ( e = in.getNextEntry() ) != null; ) {
        if ( e.getName().equals( "exportManifest.xml" ) ) {
          manifest = in.readAllBytes();
        }
      }
    }
    if ( manifest == null ) {
      throw new Failure( "a group zip has no exportManifest.xml" );
    }
    Element root = parseXml( manifest ).getDocumentElement();
    for ( Node n = root.getFirstChild(); n != null; n = n.getNextSibling() ) {
      if ( n instanceof Element && localName( (Element) n ).equals( "ExportManifestDatasource" )
        && text( (Element) n, "name" ).equals( name ) ) {
        Element ds = (Element) n;
        Element type = childElement( ds, "databaseType" );
        String access = text( ds, "accessTypeValue" ).isEmpty() ? text( ds, "accessType" ) : text( ds, "accessTypeValue" );
        return connectionFields( type == null ? "" : text( type, "shortName" ), text( ds, "hostname" ),
          text( ds, "databaseName" ), text( ds, "username" ), access ).substring( "sha256:".length() );
      }
    }
    throw new Failure( "the group zip's manifest has no data source " + name );
  }

  static Document parseXml( byte[] xml ) throws Failure {
    try {
      DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
      f.setFeature( XMLConstants.FEATURE_SECURE_PROCESSING, true );
      f.setFeature( "http://apache.org/xml/features/disallow-doctype-decl", true );
      f.setExpandEntityReferences( false );
      f.setNamespaceAware( true );   // the manifest's root is ns2:ExportManifest; keeps the namespace on the way out
      return f.newDocumentBuilder().parse( new ByteArrayInputStream( xml ) );
    } catch ( Exception e ) {
      throw new Failure( "a group's exportManifest.xml can't be read: " + e.getMessage(), e );
    }
  }

  static byte[] serialize( Document d ) throws Failure {
    try {
      TransformerFactory tf = TransformerFactory.newInstance();
      tf.setAttribute( XMLConstants.ACCESS_EXTERNAL_DTD, "" );
      tf.setAttribute( XMLConstants.ACCESS_EXTERNAL_STYLESHEET, "" );
      var t = tf.newTransformer();
      t.setOutputProperty( OutputKeys.ENCODING, "UTF-8" );
      StringWriter w = new StringWriter();
      t.transform( new DOMSource( d ), new StreamResult( w ) );
      return w.toString().getBytes( StandardCharsets.UTF_8 );
    } catch ( Exception e ) {
      throw new Failure( "can't write a group's manifest: " + e.getMessage(), e );
    }
  }

  // ------------------------------------------------------------------------------------------------ helpers

  static ObjectNode readRecord( Environment env, String id ) {
    try {
      Optional<String> text = env.readRecord( id );
      if ( text.isPresent() ) {
        JsonNode n = JSON.readTree( text.get() );
        if ( n instanceof ObjectNode && n.path( "formatVersion" ).asInt( -1 ) == RECORD_FORMAT ) {
          return (ObjectNode) n;
        }
        log.error( "Samples package {}: its record /etc/samples/{}.json isn't in a format this server reads; it is "
          + "started again, and nothing that is in the repository is overwritten", id, id );
      }
    } catch ( IOException | RuntimeException e ) {
      log.error( "Samples package {}: can't read its record ({}); nothing that is in the repository is overwritten",
        id, e.toString() );
    }
    return JSON.createObjectNode();
  }

  static void writeRecord( Environment env, String id, ObjectNode record ) throws IOException {
    env.writeRecord( id, JSON.writeValueAsString( record ) );
    // the record is in /etc, which the repository's REST API doesn't serve: DEBUG shows it (no secret is in it)
    log.debug( "Samples package {}: record {}", id, record );
  }

  /** A plain file of the package (no link), at most 64 MB. */
  static byte[] readPlain( Path file ) throws Failure, IOException {
    if ( !Files.isRegularFile( file, LinkOption.NOFOLLOW_LINKS ) ) {
      throw new Failure( file.getFileName() + " is missing from the package, or isn't a plain file" );
    }
    if ( Files.size( file ) > 64L << 20 ) {
      throw new Failure( file.getFileName() + " is larger than 64 MB" );
    }
    return Files.readAllBytes( file );
  }

  static void check( Map<String, String> sums, String path, byte[] bytes ) throws Failure {
    String want = sums.get( path );
    if ( want == null ) {
      throw new Failure( path + " isn't among the files the Plugin Manager installed" );
    }
    if ( !want.equalsIgnoreCase( sha256( bytes ) ) ) {
      throw new Failure( path + " was changed after the Plugin Manager installed it" );
    }
  }

  static JsonNode parse( byte[] json ) throws Failure {
    try {
      return JSON.readTree( json );
    } catch ( IOException e ) {
      throw new Failure( "samples.json can't be read: " + e.getMessage(), e );
    }
  }

  static boolean validId( String id ) {
    return id != null && ID.matcher( id ).matches();
  }

  static String sha256( byte[] b ) {
    try {
      return HexFormat.of().formatHex( MessageDigest.getInstance( "SHA-256" ).digest( b ) );
    } catch ( NoSuchAlgorithmException e ) {
      throw new IllegalStateException( e );
    }
  }
}
